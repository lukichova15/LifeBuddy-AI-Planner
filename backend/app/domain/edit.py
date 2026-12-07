"""ЛР6, варіант Б — доменні моделі правок плану через чат.

AI (або mock) лише перетворює фразу на операції EditOp. Застосовує їх детермінований редактор
(services/plan_editor.py), тому AI ніколи не будує розклад сам — інваріант 1 з ЛР1 зберігається.
"""
from dataclasses import dataclass
from typing import Literal

from pydantic import BaseModel, Field, field_validator, model_validator

from app.domain.models import TIME_RE, Category, Load, _coerce_category

OpType = Literal["move", "resize", "delete", "add"]


@dataclass(frozen=True)
class EditQuery:
    command: str
    titles: list[str]  # назви справ поточного плану (без «Вільного часу»)
    day_start: str
    day_end: str


class EditOp(BaseModel):
    """Одна операція. Поля, що не стосуються операції, ігноруються редактором.

    move   — target + (start | earliest/deadline | after)
    resize — target + duration_min (нова тривалість) або delta_min (на скільки змінити, ± хв)
    delete — target
    add    — title + duration_min (+ start | earliest/deadline), category, load
    """
    op: OpType
    target: str | None = None
    title: str | None = Field(None, max_length=100)
    start: str | None = None
    earliest: str | None = None
    deadline: str | None = None
    after: str | None = None
    duration_min: int | None = None
    delta_min: int | None = None
    category: Category = "other"
    load: Load = "medium"

    @field_validator("start", "earliest", "deadline", mode="before")
    @classmethod
    def drop_bad_time(cls, v):
        return v if isinstance(v, str) and TIME_RE.match(v) else None

    @field_validator("duration_min", mode="before")
    @classmethod
    def clamp_duration(cls, v):
        if v is None:
            return None
        try:
            return max(5, min(600, int(v)))
        except (TypeError, ValueError):
            return None

    @field_validator("delta_min", mode="before")
    @classmethod
    def clamp_delta(cls, v):
        if v is None:
            return None
        try:
            v = max(-600, min(600, int(v)))
        except (TypeError, ValueError):
            return None
        return v or None

    @field_validator("category", mode="before")
    @classmethod
    def coerce_category(cls, v):
        return _coerce_category(v)

    @field_validator("load", mode="before")
    @classmethod
    def coerce_load(cls, v):
        return v if v in ("low", "medium", "high") else "medium"

    @field_validator("target", "title", "after", mode="before")
    @classmethod
    def clean_text(cls, v):
        if not isinstance(v, str):
            return None
        v = " ".join(v.split())[:100]
        return v or None

    @model_validator(mode="after")
    def check_required(self) -> "EditOp":
        if self.op in ("move", "resize", "delete") and not self.target:
            raise ValueError("target is required")
        if self.op == "resize" and self.duration_min is None and self.delta_min is None:
            raise ValueError("duration_min or delta_min is required for resize")
        if self.op == "move" and not (self.start or self.earliest or self.deadline or self.after):
            raise ValueError("move needs start, earliest, deadline or after")
        if self.op == "add" and not self.title:
            raise ValueError("title is required for add")
        return self


class EditParseResult(BaseModel):
    ops: list[EditOp] = []
    understood: bool = True
    reply: str = ""  # коротка відповідь Бадді (коли не зрозумів — що спитати)
    provider: str | None = None
    fallback_used: bool = False

    @field_validator("ops", mode="before")
    @classmethod
    def drop_invalid_ops(cls, v):
        """Операцію, яку неможливо виконати (немає target тощо), відкидаємо, а не валимо весь запит."""
        if not isinstance(v, list):
            return []
        good = []
        for item in v[:5]:
            try:
                good.append(EditOp.model_validate(item))
            except ValueError:
                continue
        return good
