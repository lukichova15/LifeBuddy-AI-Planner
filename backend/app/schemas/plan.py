"""HTTP-схеми POST /api/plan і POST /api/analyze.

ЛР6: у запит додано необов'язкове поле context, у відповідь — блок context (лише якщо context був у запиті).
Запит без context отримує байт-у-байт ту саму відповідь, що й до ЛР6 (див. tests/test_regression_golden.py).

Схема відповідає лише за формат і валідацію JSON. Перетворення в домен — PlanRequest.to_domain(),
з домену — PlanResponse.from_domain(). Сервіс і провайдери про ці класи не знають.
"""
import re
from datetime import date as Date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_serializer, model_validator

from app.domain.context import ContextReport, PlanContextInput, parse_coords
from app.domain.models import (EnergyPoint, PlanInput, PlanResult, PlanWarning, ScheduledTask, check_fatigue_level,
                               check_time, to_minutes)


class PlanContextIn(BaseModel):
    """Контекст із налаштувань телефона (ЛР6). Усі поля необов'язкові."""
    home: str | None = Field(None, max_length=200, description="Адреса дому або «lat,lon»")
    city: str | None = Field(None, max_length=80, description="Місто: погода і пошук місць поблизу")
    transport: Literal["walk", "bike", "car", "transit"] = Field("walk", description="Як користувач пересувається")
    date: str | None = Field(None, description="Дата плану YYYY-MM-DD (для погоди)")
    places: dict[str, str] = Field(default_factory=dict, description="Уточнення місць: назва → «lat,lon»")

    @field_validator("home", "city")
    @classmethod
    def strip_text(cls, v: str | None) -> str | None:
        v = " ".join(v.split()) if v else None
        return v or None

    @field_validator("date")
    @classmethod
    def valid_date(cls, v: str | None) -> str | None:
        if v is None:
            return v
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", v):
            raise ValueError("Дата має бути у форматі РРРР-ММ-ДД")
        try:
            Date.fromisoformat(v)
        except ValueError:
            raise ValueError("Некоректна дата") from None
        return v

    @field_validator("places")
    @classmethod
    def valid_places(cls, v: dict[str, str]) -> dict[str, str]:
        if len(v) > 20:
            raise ValueError("Забагато уточнених місць (максимум 20)")
        for key, value in v.items():
            if not key.strip() or len(key) > 100 or parse_coords(value, key) is None:
                raise ValueError("Уточнене місце має бути у форматі «назва»: «широта,довгота»")
        return v

    def to_domain(self) -> PlanContextInput:
        return PlanContextInput(home=self.home, city=self.city, transport=self.transport, date=self.date,
                                places=dict(self.places))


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
    context: PlanContextIn | None = Field(None, description="ЛР6: дім, місто, транспорт — для дороги й погоди")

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
        return check_time(v)

    @field_validator("fatigue_level")
    @classmethod
    def valid_fatigue_level(cls, v: int | None) -> int | None:
        return check_fatigue_level(v)

    @model_validator(mode="after")
    def check_order(self) -> "PlanRequest":
        if self.day_start and self.day_end and to_minutes(self.day_start) >= to_minutes(self.day_end):
            raise ValueError("Початок дня має бути раніше за кінець дня")
        return self

    def to_domain(self) -> PlanInput:
        return PlanInput(
            message=self.message,
            day_start=self.day_start,
            day_end=self.day_end,
            fallback_day_start=self.fallback_day_start,
            fallback_day_end=self.fallback_day_end,
            fatigue_level=self.fatigue_level,
            context=self.context.to_domain() if self.context else None,
        )


class TripOut(BaseModel):
    task: str
    place: str
    minutes: int  # в один бік
    source: Literal["osrm", "estimate", "average"]
    address: str = ""  # яке місце обрав Бадді


class WeatherOut(BaseModel):
    date: str
    description: str
    t_max: float
    rain_probability: int


class ClarificationOptionOut(BaseModel):
    label: str
    value: str


class ClarificationOut(BaseModel):
    task: str
    place: str
    reason: Literal["ambiguous", "not_found", "no_home", "home_not_found"]
    question: str
    options: list[ClarificationOptionOut] = []


class PlanContextOut(BaseModel):
    transport: str
    travel_total_min: int
    trips: list[TripOut]
    weather: WeatherOut | None
    adjustments: list[str]
    clarifications: list[ClarificationOut]  # з D41 завжди порожній (залишено для сумісності)
    tips: list[str]  # що дописати Бадді, щоб розклад був точнішим

    @classmethod
    def from_domain(cls, r: ContextReport) -> "PlanContextOut":
        return cls(
            transport=r.transport,
            travel_total_min=r.travel_total_min,
            trips=[TripOut(task=t.task, place=t.place, minutes=t.minutes, source=t.source, address=t.address)
                   for t in r.trips],
            tips=list(r.tips),
            weather=WeatherOut(date=r.weather.date, description=r.weather.description, t_max=r.weather.t_max,
                               rain_probability=r.weather.rain_probability) if r.weather else None,
            adjustments=list(r.adjustments),
            clarifications=[ClarificationOut(task=c.task, place=c.place, reason=c.reason, question=c.question,
                                             options=[ClarificationOptionOut(label=o.label, value=o.value)
                                                      for o in c.options])
                            for c in r.clarifications],
        )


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
    context: PlanContextOut | None = None  # ЛР6

    @model_serializer(mode="wrap")
    def _omit_empty_context(self, handler):
        """Без context у запиті відповідь має рівно ті самі поля, що й до ЛР6."""
        data = handler(self)
        if data.get("context") is None:
            data.pop("context", None)
        return data

    @classmethod
    def from_domain(cls, result: PlanResult) -> "PlanResponse":
        return cls(
            day_start=result.day_start,
            day_end=result.day_end,
            tasks=result.tasks,
            unscheduled=result.unscheduled,
            warnings=result.warnings,
            energy=result.energy,
            advice=result.advice,
            provider=result.provider,
            processing_ms=result.processing_ms,
            context=PlanContextOut.from_domain(result.context) if result.context else None,
        )


class AnalyzeRequest(BaseModel):
    day_start: str
    day_end: str
    tasks: list[ScheduledTask] = Field(..., max_length=100)
    fatigue_level: int | None = Field(None, description="Самооцінка стану: 1 — виснажений, 5 — сповнений сил")

    @field_validator("day_start", "day_end")
    @classmethod
    def valid_time(cls, v: str) -> str:
        return check_time(v)

    @field_validator("fatigue_level")
    @classmethod
    def valid_fatigue_level(cls, v: int | None) -> int | None:
        return check_fatigue_level(v)


class AnalyzeResponse(BaseModel):
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]
