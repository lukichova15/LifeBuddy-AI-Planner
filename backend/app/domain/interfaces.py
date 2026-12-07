"""Інтерфейси зовнішніх залежностей. Сервіси працюють лише з ними, а не з конкретним SDK чи HTTP-клієнтом."""
from typing import Protocol

from app.domain.context import DayWeather, GeoPoint, TravelEstimate, Transport
from app.domain.edit import EditParseResult, EditQuery
from app.domain.models import ExtractionQuery, ExtractionResult


class TaskExtractor(Protocol):
    """Перетворює текст користувача на список справ (без розкладу — розклад будує планувальник).

    Реалізації: GeminiExtractor (справжній AI), MockExtractor (правила, без мережі),
    FallbackExtractor (основний + резервний), а в тестах — FakeExtractor.
    Контракт: або повертає ExtractionResult, або піднімає AIServiceError (чи її підклас).
    Інші винятки означають помилку в коді, а не збій провайдера.
    """

    name: str

    async def extract(self, query: ExtractionQuery) -> ExtractionResult: ...


# ---------- ЛР6, варіант А: контекст ----------

class Geocoder(Protocol):
    """Назва місця → кандидати (найближчі до near — першими). radius_km — шукати лише в цьому радіусі від near.
    Збій мережі → MapsUnavailableError."""

    async def search(self, query: str, near: GeoPoint | None = None, city: str | None = None,
                     radius_km: float | None = None) -> list[GeoPoint]: ...


class RouteProvider(Protocol):
    """Час дороги між двома точками. Збій → MapsUnavailableError."""

    async def travel(self, a: GeoPoint, b: GeoPoint, transport: Transport) -> TravelEstimate: ...


class WeatherProvider(Protocol):
    """Погода на дату в місті; None — дати немає в прогнозі. Збій → ExternalServiceError."""

    async def day(self, city: str, date: str | None) -> DayWeather | None: ...


# ---------- ЛР6, варіант Б: правки плану через чат ----------

class EditParser(Protocol):
    """Команда користувача («перенеси зал на ранок») → список операцій над планом.

    Реалізації: GeminiEditParser, MockEditParser, FallbackEditParser. Розклад сам не змінює.
    Контракт помилок — як у TaskExtractor (AIServiceError).
    """

    name: str

    async def parse(self, query: EditQuery) -> EditParseResult: ...
