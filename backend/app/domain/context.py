"""ЛР6, варіант А — доменні моделі контексту плану: місця справ, час дороги, погода, уточнення.

Не залежать від FastAPI і від конкретних сервісів карт/погоди (Nominatim, OSRM, Open-Meteo).
"""
import math
import re
from dataclasses import dataclass, field
from typing import Literal

Transport = Literal["walk", "bike", "car", "transit"]
TRANSPORT_UK = {"walk": "пішки", "bike": "велосипедом", "car": "авто", "transit": "громадським транспортом"}
COORDS_RE = re.compile(r"^\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*$")


@dataclass(frozen=True)
class PlanContextInput:
    """Контекст із налаштувань телефона. Без нього план будується точно як до ЛР6."""
    home: str | None = None  # адреса дому (або «lat,lon»)
    city: str | None = None  # місто: погода і пошук місць поблизу
    transport: Transport = "walk"
    date: str | None = None  # YYYY-MM-DD — день плану (для погоди)
    places: dict[str, str] = field(default_factory=dict)  # уточнення: «Сільпо» → «49.81,24.02»


@dataclass(frozen=True)
class GeoPoint:
    lat: float
    lon: float
    label: str
    kind: str = ""  # категорія OSM: shop, amenity… (конкретний заклад) або boundary, place… (район, вулиця)


# Район, місто, вулиця — це одне місце, навіть якщо геокодер повернув кілька його частин: не питаємо
AREA_KINDS = {"boundary", "place", "landuse", "highway", "natural", "waterway", "railway"}


def parse_coords(text: str | None, label: str) -> GeoPoint | None:
    """Варіант уточнення приходить як «lat,lon» — його не треба шукати ще раз."""
    m = COORDS_RE.match(text or "")
    if not m:
        return None
    lat, lon = float(m[1]), float(m[2])
    if -90 <= lat <= 90 and -180 <= lon <= 180:
        return GeoPoint(lat, lon, label)
    return None


def distance_km(a: GeoPoint, b: GeoPoint) -> float:
    """Відстань по прямій (формула гаверсинуса)."""
    r = 6371.0
    p1, p2 = math.radians(a.lat), math.radians(b.lat)
    dp, dl = p2 - p1, math.radians(b.lon - a.lon)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


@dataclass(frozen=True)
class TravelEstimate:
    minutes: int
    source: Literal["osrm", "estimate"]  # osrm — маршрут по дорогах; estimate — оцінка за відстанню


@dataclass(frozen=True)
class DayWeather:
    date: str
    description: str
    t_max: float
    rain_probability: int

    @property
    def rainy(self) -> bool:
        low = self.description.lower()
        return self.rain_probability >= 50 or any(k in low for k in ("дощ", "злива", "сніг", "гроза", "мряка"))

    @property
    def hot(self) -> bool:
        return self.t_max >= 28


@dataclass(frozen=True)
class ClarificationOption:
    label: str
    value: str  # «lat,lon» — Android надсилає його назад у context.places[place]


@dataclass(frozen=True)
class Clarification:
    task: str
    place: str
    reason: Literal["ambiguous", "not_found", "no_home", "home_not_found"]
    question: str
    options: list[ClarificationOption] = field(default_factory=list)


@dataclass(frozen=True)
class Trip:
    task: str  # до якої справи дорога
    place: str  # куди (як сказав користувач)
    minutes: int  # в один бік
    source: str  # osrm | estimate | average (середній час, точного місця немає)
    address: str = ""  # яке саме місце обрав Бадді (показується під справою)


@dataclass
class ContextReport:
    """Що контекст змінив у плані — для відповіді API і пояснення користувачу."""
    transport: Transport = "walk"
    trips: list[Trip] = field(default_factory=list)
    weather: DayWeather | None = None
    adjustments: list[str] = field(default_factory=list)  # людські пояснення змін (ідуть і в warnings)
    clarifications: list[Clarification] = field(default_factory=list)  # з D41 не заповнюється (залишено для сумісності)
    tips: list[str] = field(default_factory=list)  # що дописати Бадді, щоб розклад був точнішим
    # справи, у які вбудовано дорогу: назва → (хв туди, хв назад, назва місця)
    bundles: dict[str, tuple[int, int, str]] = field(default_factory=dict)

    @property
    def travel_total_min(self) -> int:
        return sum(2 * t.minutes for t in self.trips)


# Типи закладів: як користувач їх називає → як їх шукати в OpenStreetMap (спецфраза Nominatim) → як назвати у підказці
VENUE_TYPES: list[tuple[tuple[str, ...], str, str]] = [
    (("спортзал", "тренажер", "фітнес", "gym"), "fitness centre", "спортзал"),
    (("басейн",), "swimming pool", "басейн"),
    (("супермаркет", "магазин", "продукт"), "supermarket", "супермаркет"),
    (("аптек",), "pharmacy", "аптеку"),
    (("пошт",), "post office", "пошту"),
    (("кав'ярн", "кав’ярн", "кафе", "кави", "каву"), "cafe", "кав'ярню"),
    (("поліклінік", "лікар"), "clinic", "поліклініку"),
    (("лікарн",), "hospital", "лікарню"),
    (("банк",), "bank", "банк"),
    (("бібліотек",), "library", "бібліотеку"),
    (("перукар",), "hairdresser", "перукарню"),
]
WORD_RE = re.compile(r"[\w'’]+")


def venue_for(text: str | None) -> tuple[str, str] | None:
    """«спортзал», «купити продукти», «в зал» → ("fitness centre", "спортзал"). None — не тип закладу."""
    if not text:
        return None
    low = text.lower()
    if "зал" in WORD_RE.findall(low) or "залу" in WORD_RE.findall(low):
        return VENUE_TYPES[0][1], VENUE_TYPES[0][2]
    for keys, term, name in VENUE_TYPES:
        if any(k in low for k in keys):
            return term, name
    return None
