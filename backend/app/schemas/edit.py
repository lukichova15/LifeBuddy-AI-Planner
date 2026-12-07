"""HTTP-схеми POST /api/plan/edit (ЛР6, варіант Б)."""
from pydantic import BaseModel, Field, field_validator, model_validator

from app.domain.edit import EditOp
from app.domain.models import EnergyPoint, PlanWarning, ScheduledTask, check_fatigue_level, check_time, to_minutes
from app.services.edit_service import EditInput, EditResult


class EditRequest(BaseModel):
    command: str = Field(..., description="Команда природною мовою: «перенеси спортзал на 18:00»")
    day_start: str
    day_end: str
    tasks: list[ScheduledTask] = Field(..., max_length=100, description="Поточний план (з ручними правками)")
    fatigue_level: int | None = None

    @field_validator("command")
    @classmethod
    def command_ok(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("Команда не може бути порожньою")
        if len(v) > 300:
            raise ValueError("Команда задовга (максимум 300 символів)")
        return v

    @field_validator("day_start", "day_end")
    @classmethod
    def valid_time(cls, v: str) -> str:
        return check_time(v)

    @field_validator("fatigue_level")
    @classmethod
    def valid_fatigue_level(cls, v: int | None) -> int | None:
        return check_fatigue_level(v)

    @model_validator(mode="after")
    def check_plan(self) -> "EditRequest":
        if to_minutes(self.day_start) >= to_minutes(self.day_end):
            raise ValueError("Початок дня має бути раніше за кінець дня")
        if not any(t.category != "free" for t in self.tasks):
            raise ValueError("План порожній — спершу склади план дня")
        return self

    def to_domain(self) -> EditInput:
        return EditInput(command=self.command, day_start=self.day_start, day_end=self.day_end,
                         tasks=list(self.tasks), fatigue_level=self.fatigue_level)


class EditResponse(BaseModel):
    applied: bool  # false — команду не зрозуміло або її неможливо виконати; tasks = вхідний план
    message: str
    changes: list[str]
    ops: list[EditOp]
    day_start: str
    day_end: str
    tasks: list[ScheduledTask]
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]
    provider: str
    processing_ms: int

    @classmethod
    def from_domain(cls, r: EditResult, day_start: str, day_end: str) -> "EditResponse":
        return cls(applied=r.applied, message=r.message, changes=r.changes, ops=r.ops, day_start=day_start,
                   day_end=day_end, tasks=r.tasks, warnings=r.warnings, energy=r.energy, provider=r.provider,
                   processing_ms=r.processing_ms)
