"""HTTP-схеми GET /api/weather (сценарій погоди в ЛР5 не рефакторився — див. docs/known-limitations.md)."""
from pydantic import BaseModel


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
