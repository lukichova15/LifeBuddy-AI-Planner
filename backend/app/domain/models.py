"""Доменні моделі LifeBuddy: не залежать від FastAPI і формату HTTP-запиту.

- ExtractionQuery / PlanInput / PlanResult — прості dataclass, якими обмінюються сервіс і провайдери.
- ExtractedTask, ExtractionResult, ScheduledTask, PlanWarning, EnergyPoint — value objects на Pydantic:
  Pydantic тут використовується як бібліотека нормалізації (обрізати тривалість, виправити категорію),
  а не як HTTP-схема. Ці правила — частина домену: вони захищають планувальник від «дивної» відповіді AI.
"""
import re
from dataclasses import dataclass, field
from typing import Literal

from pydantic import BaseModel, Field, field_validator, model_validator

TIME_RE = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")
Load = Literal["low", "medium", "high"]
Category = Literal["food", "sleep", "rest", "work", "study", "chores", "commute", "hygiene", "leisure", "free", "other"]
CATEGORIES = {"food", "sleep", "rest", "work", "study", "chores", "commute", "hygiene", "leisure", "free", "other"}
HOME_WORDS = {"дім", "вдома", "дома", "додому", "home"}
TIME_ERROR = "Час має бути у форматі ГГ:ХХ, наприклад 08:00"


def to_minutes(t: str) -> int:
    h, m = t.split(":")
    return int(h) * 60 + int(m)


def to_hhmm(minutes: int) -> str:
    minutes %= 24 * 60  # справи, що заходять за північ, показуються як 00:10
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def check_time(v: str | None) -> str | None:
    if v is not None and not TIME_RE.match(v):
        raise ValueError(TIME_ERROR)
    return v


def check_fatigue_level(v: int | None) -> int | None:
    if v is not None and not 1 <= v <= 5:
        raise ValueError("Рівень втоми має бути від 1 до 5")
    return v


def _coerce_category(v):
    return v if v in CATEGORIES else "other"


# ---------- Вхід сценарію «скласти план» ----------

@dataclass(frozen=True)
class ExtractionQuery:
    """Те, що потрібно провайдеру AI: текст і (необов'язково) примусові межі дня."""
    message: str
    day_start: str | None = None
    day_end: str | None = None


@dataclass(frozen=True)
class PlanInput:
    """Вже перевірений запит на план (валідацію робить HTTP-схема PlanRequest)."""
    message: str
    day_start: str | None = None
    day_end: str | None = None
    fallback_day_start: str | None = None
    fallback_day_end: str | None = None
    fatigue_level: int | None = None
    context: "PlanContextInput | None" = None  # ЛР6: необов'язковий контекст (дім, місто, транспорт, дата)

    def to_query(self) -> ExtractionQuery:
        return ExtractionQuery(message=self.message, day_start=self.day_start, day_end=self.day_end)


# ---------- Що повертає провайдер AI ----------

class ExtractedTask(BaseModel):
    title: str = Field(..., min_length=1, max_length=100)
    duration_min: int
    type: Literal["fixed", "flexible"]
    load: Load
    category: Category = "other"
    priority: int = 2
    fixed_start: str | None = None
    fixed_end: str | None = None
    earliest: str | None = None  # «не раніше ніж», напр. вечеря не раніше 18:00
    deadline: str | None = None  # «закінчити не пізніше», напр. збори — до виходу з дому
    after: str | None = None  # назва справи, яка має бути перед цією (вечеря — після приготування)
    # ЛР6: де відбувається справа (як написав користувач) і чи вона надворі. Задає AI або mock.
    location: str | None = None
    area: str | None = None  # район чи вулиця, якщо названі окремо від закладу («спортзал на Сихові» → «Сихів»)
    outdoor: bool = False
    away: bool = False  # поза домом, але конкретне місце не назване («купити продукти») → середній час дороги
    # ЛР6: службове поле ContextService (не від AI): хвилини дороги туди й назад, вбудовані в справу.
    # Така справа не ділиться на частини, а дорога не скорочується (див. scheduler).
    travel_overhead_min: int = 0

    @field_validator("location", "area", mode="before")
    @classmethod
    def clean_location(cls, v):
        if not isinstance(v, str):
            return None
        v = " ".join(v.split())[:100]
        return v if len(v) >= 2 and v.lower() not in HOME_WORDS else None

    @field_validator("outdoor", "away", mode="before")
    @classmethod
    def coerce_outdoor(cls, v):
        return bool(v) if v is not None else False

    @field_validator("category", mode="before")
    @classmethod
    def coerce_category(cls, v):
        return _coerce_category(v)

    @field_validator("earliest", "deadline", mode="before")
    @classmethod
    def drop_bad_time(cls, v):
        return v if isinstance(v, str) and TIME_RE.match(v) else None

    @field_validator("duration_min", mode="before")
    @classmethod
    def clamp_duration(cls, v):
        return max(5, min(600, int(v)))

    @field_validator("priority", mode="before")
    @classmethod
    def clamp_priority(cls, v):
        return max(1, min(3, int(v)))

    @model_validator(mode="after")
    def normalize_fixed(self) -> "ExtractedTask":
        if self.type == "fixed":
            s, e = self.fixed_start, self.fixed_end
            if s and e and TIME_RE.match(s) and TIME_RE.match(e) and to_minutes(s) < to_minutes(e):
                self.duration_min = to_minutes(e) - to_minutes(s)
            else:
                self.type = "flexible"
                self.fixed_start = self.fixed_end = None
        else:
            self.fixed_start = self.fixed_end = None
        return self


class ExtractionResult(BaseModel):
    tasks: list[ExtractedTask] = []
    advice: str = ""
    wake_time: str | None = None
    sleep_time: str | None = None
    # Заповнює FallbackExtractor, коли відповів резервний провайдер. AI ці поля не задає.
    provider: str | None = None
    fallback_used: bool = False

    @field_validator("wake_time", "sleep_time", mode="before")
    @classmethod
    def drop_bad_time(cls, v):
        return v if isinstance(v, str) and TIME_RE.match(v) else None


# ---------- Розклад, поради, прогноз енергії ----------

class ScheduledTask(BaseModel):
    title: str = Field(..., min_length=1, max_length=100)
    start: str
    end: str
    type: Literal["fixed", "flexible", "rest"]
    load: Load
    category: Category = "other"
    compressed: bool = False  # тривалість скорочено, щоб усе вмістилося
    original_duration: int | None = None
    overflow: bool = False  # не вмістилося навіть після скорочення — стоїть після запланованого часу сну

    @field_validator("category", mode="before")
    @classmethod
    def coerce_category(cls, v):
        return _coerce_category(v)

    @field_validator("start", "end")
    @classmethod
    def valid_time(cls, v: str) -> str:
        return check_time(v)


class PlanWarning(BaseModel):
    level: Literal["info", "warning", "critical"]
    text: str


class EnergyPoint(BaseModel):
    time: str
    level: int


@dataclass
class PlanResult:
    """Результат сценарію «скласти план» — до перетворення на HTTP-відповідь."""
    day_start: str
    day_end: str
    tasks: list[ScheduledTask]
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]
    advice: str
    provider: str
    processing_ms: int
    fallback_used: bool = False
    unscheduled: list[str] = field(default_factory=list)  # для сумісності контракту; завжди порожній
    context: "ContextReport | None" = None  # ЛР6: заповнюється лише якщо в запиті був context


from app.domain.context import ContextReport, PlanContextInput  # noqa: E402,F401  (для анотацій вище)
