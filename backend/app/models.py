"""Pydantic-моделі запитів, відповідей і проміжного результату AI."""
import re
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

TIME_RE = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")
Load = Literal["low", "medium", "high"]
Category = Literal["food", "sleep", "rest", "work", "study", "chores", "commute", "hygiene", "leisure", "free", "other"]
CATEGORIES = {"food", "sleep", "rest", "work", "study", "chores", "commute", "hygiene", "leisure", "free", "other"}
TIME_ERROR = "Час має бути у форматі ГГ:ХХ, наприклад 08:00"


def to_minutes(t: str) -> int:
    h, m = t.split(":")
    return int(h) * 60 + int(m)


def to_hhmm(minutes: int) -> str:
    minutes %= 24 * 60  # справи, що заходять за північ, показуються як 00:10
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def _check_time(v: str | None) -> str | None:
    if v is not None and not TIME_RE.match(v):
        raise ValueError(TIME_ERROR)
    return v


def _check_fatigue_level(v: int | None) -> int | None:
    if v is not None and not 1 <= v <= 5:
        raise ValueError("Рівень втоми має бути від 1 до 5")
    return v


def _coerce_category(v):
    return v if v in CATEGORIES else "other"


# ---------- POST /api/plan ----------

class PlanRequest(BaseModel):
    model_config = ConfigDict(json_schema_extra={"examples": [{
        "message": "Підйом 7:30, сніданок, душ, 20 хв дорога на роботу, робота 10:00-19:00, "
                   "дорога додому, приготувати вечерю, зробити лабораторну, 23:30 лягти спати",
        "fallback_day_start": "07:00",
        "fallback_day_end": "23:00",
    }]})

    message: str = Field(..., description="Текст користувача природною мовою")
    day_start: str | None = Field(None, description="Примусовий початок дня, ГГ:ХХ")
    day_end: str | None = Field(None, description="Примусовий кінець дня, ГГ:ХХ")
    fallback_day_start: str | None = Field(None, description="Час підйому з налаштувань — якщо в повідомленні його немає")
    fallback_day_end: str | None = Field(None, description="Час сну з налаштувань — якщо в повідомленні його немає")
    fatigue_level: int | None = Field(None, description="Самооцінка стану: 1 — виснажений, 5 — сповнений сил")

    @field_validator("message")
    @classmethod
    def message_not_empty(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("Повідомлення не може бути порожнім")
        if len(v) > 1000:
            raise ValueError("Повідомлення задовге (максимум 1000 символів)")
        return v

    @field_validator("day_start", "day_end", "fallback_day_start", "fallback_day_end")
    @classmethod
    def valid_time(cls, v: str | None) -> str | None:
        return _check_time(v)

    @field_validator("fatigue_level")
    @classmethod
    def valid_fatigue_level(cls, v: int | None) -> int | None:
        return _check_fatigue_level(v)

    @model_validator(mode="after")
    def check_order(self) -> "PlanRequest":
        if self.day_start and self.day_end and to_minutes(self.day_start) >= to_minutes(self.day_end):
            raise ValueError("Початок дня має бути раніше за кінець дня")
        return self


# ---------- Що повертає AI (і mock) ----------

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
        return _check_time(v)


class PlanWarning(BaseModel):
    level: Literal["info", "warning", "critical"]
    text: str


class EnergyPoint(BaseModel):
    time: str
    level: int


class PlanResponse(BaseModel):
    day_start: str
    day_end: str
    tasks: list[ScheduledTask]
    unscheduled: list[str] = []  # залишено для сумісності; тепер завжди порожній
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]
    advice: str
    provider: str
    processing_ms: int


# ---------- POST /api/analyze (після редагування плану користувачем) ----------

class AnalyzeRequest(BaseModel):
    day_start: str
    day_end: str
    tasks: list[ScheduledTask] = Field(..., max_length=100)
    fatigue_level: int | None = Field(None, description="Самооцінка стану: 1 — виснажений, 5 — сповнений сил")

    @field_validator("day_start", "day_end")
    @classmethod
    def valid_time(cls, v: str) -> str:
        return _check_time(v)

    @field_validator("fatigue_level")
    @classmethod
    def valid_fatigue_level(cls, v: int | None) -> int | None:
        return _check_fatigue_level(v)


class AnalyzeResponse(BaseModel):
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]


# ---------- GET /api/weather ----------

class WeatherDay(BaseModel):
    date: str
    t_min: float
    t_max: float
    rain_probability: int
    description: str


class WeatherResponse(BaseModel):
    city: str
    current_temp: float
    description: str
    days: list[WeatherDay]
    tip: str


class ErrorResponse(BaseModel):
    error: str
    code: str
