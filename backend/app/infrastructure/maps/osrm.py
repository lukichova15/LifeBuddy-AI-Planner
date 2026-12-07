"""OsrmRouter — час дороги по реальних дорогах через публічні сервери OSRM (FOSSGIS, routing.openstreetmap.de).

Окремі профілі: routed-foot (пішки), routed-bike, routed-car. Громадського транспорту в OSRM немає,
тому для transit — автомобільний час × 1,5 + 8 хв очікування (оцінка, див. docs/lab6/context.md).
"""
import httpx

from app.domain.context import GeoPoint, TravelEstimate, Transport
from app.domain.errors import MapsUnavailableError
from app.infrastructure.maps._http import Throttle, TTLCache, round_up_5

PROFILE = {"walk": "foot", "bike": "bike", "car": "car", "transit": "car"}
CAR_PARKING_MIN = 5
TRANSIT_FACTOR, TRANSIT_WAIT_MIN = 1.5, 8


def adjust_for_transport(drive_minutes: float, transport: Transport) -> float:
    if transport == "car":
        return drive_minutes + CAR_PARKING_MIN
    if transport == "transit":
        return drive_minutes * TRANSIT_FACTOR + TRANSIT_WAIT_MIN
    return drive_minutes


class OsrmRouter:
    def __init__(self, base_url: str, user_agent: str, timeout: float = 5.0,
                 transport: httpx.AsyncBaseTransport | None = None):
        self._base = base_url.rstrip("/")
        self._headers = {"User-Agent": user_agent}
        self._timeout = timeout
        self._transport = transport
        self._throttle = Throttle(1.0)
        self._cache = TTLCache(24 * 3600)

    async def travel(self, a: GeoPoint, b: GeoPoint, transport: Transport) -> TravelEstimate:
        profile = PROFILE[transport]
        key = (profile, round(a.lat, 4), round(a.lon, 4), round(b.lat, 4), round(b.lon, 4))
        seconds = self._cache.get(key)
        if seconds is None:
            url = f"{self._base}/routed-{profile}/route/v1/driving/{a.lon},{a.lat};{b.lon},{b.lat}"
            await self._throttle.wait()
            try:
                async with httpx.AsyncClient(timeout=self._timeout, headers=self._headers,
                                             transport=self._transport) as client:
                    r = await client.get(url, params={"overview": "false"})
                    r.raise_for_status()
                    data = r.json()
                if data.get("code") != "Ok" or not data.get("routes"):
                    raise ValueError(f"osrm code {data.get('code')}")
                seconds = float(data["routes"][0]["duration"])
            except (httpx.HTTPError, ValueError, KeyError, TypeError, IndexError) as e:
                raise MapsUnavailableError(f"osrm: {type(e).__name__}: {e}") from e
            self._cache.put(key, seconds)
        return TravelEstimate(round_up_5(adjust_for_transport(seconds / 60, transport)), "osrm")
