"""NominatimGeocoder — пошук місця за назвою через Nominatim (OpenStreetMap), без API-ключа.

Повертає до 5 кандидатів, найближчі до дому — першими. Технічні збої → MapsUnavailableError.
"""
import httpx

from app.domain.context import GeoPoint, distance_km
from app.domain.errors import MapsUnavailableError
from app.infrastructure.maps._http import Throttle, TTLCache

VIEWBOX_DEG = 0.15  # ~15 км навколо дому: пошук віддає перевагу місцям поблизу
NEAR_DEG = 0.04  # ~3–4 км: спершу шукаємо лише тут — для мереж («Сільпо») це дає справді найближчий заклад
LIMIT = 10


def short_label(display_name: str, parts: int = 3) -> str:
    return ", ".join(p.strip() for p in display_name.split(",")[:parts] if p.strip())[:80]


class NominatimGeocoder:
    def __init__(self, base_url: str, user_agent: str, timeout: float = 5.0,
                 transport: httpx.AsyncBaseTransport | None = None):
        self._base = base_url.rstrip("/")
        self._headers = {"User-Agent": user_agent, "Accept-Language": "uk"}
        self._timeout = timeout
        self._transport = transport  # підміна в тестах (httpx.MockTransport)
        self._throttle = Throttle(1.0)
        self._cache = TTLCache(24 * 3600)

    async def search(self, query: str, near: GeoPoint | None = None, city: str | None = None,
                     radius_km: float | None = None) -> list[GeoPoint]:
        q = query.strip()
        # місто додаємо до назв, але не до спецфраз типу закладу («fitness centre») — їх шукаємо в радіусі
        if city and city.lower() not in q.lower() and radius_km is None:
            q = f"{q}, {city}"
        key = (q.lower(), round(near.lat, 3) if near else None, round(near.lon, 3) if near else None, radius_km)
        if (cached := self._cache.get(key)) is not None:
            return cached

        points = []
        if near and radius_km is not None:  # лише в заданому радіусі
            points = await self._query(q, self._viewbox(near, radius_km / 111.0), bounded=True)
        else:
            if near:  # 1) лише поруч
                points = await self._query(q, self._viewbox(near, NEAR_DEG), bounded=True)
            if not points:  # 2) ширше, з перевагою району
                points = await self._query(q, self._viewbox(near, VIEWBOX_DEG) if near else None, bounded=False)

        if near:
            points.sort(key=lambda p: distance_km(near, p))
        self._cache.put(key, points)
        return points

    @staticmethod
    def _viewbox(p: GeoPoint, d: float) -> str:
        return f"{p.lon - d},{p.lat + d},{p.lon + d},{p.lat - d}"

    async def _query(self, q: str, viewbox: str | None, bounded: bool) -> list[GeoPoint]:
        params = {"q": q, "format": "jsonv2", "limit": LIMIT, "addressdetails": 0}
        if viewbox:
            params["viewbox"] = viewbox
            if bounded:
                params["bounded"] = 1
        await self._throttle.wait()
        try:
            async with httpx.AsyncClient(timeout=self._timeout, headers=self._headers,
                                         transport=self._transport) as client:
                r = await client.get(f"{self._base}/search", params=params)
                r.raise_for_status()
                data = r.json()
            return [GeoPoint(float(x["lat"]), float(x["lon"]), short_label(x.get("display_name", q)),
                             str(x.get("category") or x.get("class") or ""))
                    for x in data if "lat" in x and "lon" in x]
        except (httpx.HTTPError, ValueError, KeyError, TypeError) as e:
            raise MapsUnavailableError(f"nominatim: {type(e).__name__}") from e
