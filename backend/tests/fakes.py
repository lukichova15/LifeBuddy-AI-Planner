"""Тестові реалізації TaskExtractor: без мережі, ключів і Gemini SDK."""
from app.domain.errors import AIServiceError
from app.domain.models import ExtractedTask, ExtractionQuery, ExtractionResult


def sample_result() -> ExtractionResult:
    return ExtractionResult(
        tasks=[
            ExtractedTask(title="Пари", duration_min=0, type="fixed", load="high", category="study",
                          fixed_start="09:00", fixed_end="12:00"),
            ExtractedTask(title="Обід", duration_min=30, type="flexible", load="low", category="food", priority=1),
            ExtractedTask(title="Лабораторна", duration_min=90, type="flexible", load="high", category="study"),
        ],
        advice="Не забудь відпочити після пар.",
        wake_time="08:00",
        sleep_time="23:00",
    )


class FakeExtractor:
    """Повертає заданий результат або піднімає задану помилку; запам'ятовує отримані запити."""

    def __init__(self, result: ExtractionResult | None = None, error: Exception | None = None, name: str = "fake"):
        self.name = name
        self._result = result if result is not None else sample_result()
        self._error = error
        self.calls: list[ExtractionQuery] = []

    async def extract(self, query: ExtractionQuery) -> ExtractionResult:
        self.calls.append(query)
        if self._error is not None:
            raise self._error
        return self._result


class FakeClock:
    """Детермінований годинник для processing_ms: кожен виклик +0.25 с."""

    def __init__(self):
        self.now = 100.0

    def __call__(self) -> float:
        self.now += 0.25
        return self.now


def failing(error: AIServiceError | Exception, name: str = "gemini") -> FakeExtractor:
    return FakeExtractor(error=error, name=name)


# ---------- ЛР6: фейкові карти й погода (без мережі) ----------

from app.domain.context import DayWeather, GeoPoint, TravelEstimate, distance_km  # noqa: E402
from app.domain.errors import ExternalServiceError, MapsUnavailableError  # noqa: E402

HOME = GeoPoint(49.8397, 24.0297, "Дім")  # синтетична точка в центрі Львова
UNI = GeoPoint(49.8355, 24.0140, "Корпус")  # ~1,2 км від HOME
GYM = GeoPoint(49.7960, 24.0500, "Спортзал")  # ~5 км
SHOP_A = GeoPoint(49.8420, 24.0320, "Сільпо, вул. А")
SHOP_B = GeoPoint(49.8300, 24.0000, "Сільпо, вул. Б")


class FakeGeocoder:
    def __init__(self, places: dict[str, list[GeoPoint]] | None = None, down: bool = False):
        self.places = places or {}
        self.down = down
        self.calls: list[str] = []

    async def search(self, query, near=None, city=None, radius_km=None):
        self.calls.append(query)
        if self.down:
            raise MapsUnavailableError("fake down")
        found = list(self.places.get(query.lower(), []))
        if near is not None and radius_km is not None:
            found = [p for p in found if distance_km(near, p) <= radius_km]
        return found


class FakeRouter:
    """10 хв на кожен кілометр по прямій, округлено вгору до 5 (мінімум 5)."""

    def __init__(self, down: bool = False, source: str = "osrm"):
        self.down = down
        self.source = source

    async def travel(self, a, b, transport):
        if self.down:
            raise MapsUnavailableError("fake down")
        m = max(5, int(-(-distance_km(a, b) * 10 // 5) * 5))
        return TravelEstimate(m, self.source)


class FakeWeather:
    def __init__(self, day: DayWeather | None = None, error: bool = False):
        self._day = day
        self._error = error

    async def day(self, city, date):
        if self._error:
            raise ExternalServiceError("Сервіс погоди тимчасово недоступний.")
        return self._day
