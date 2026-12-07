"""Оцінка часу дороги за відстанню по прямій — без мережі.

Використовується як резерв, коли OSRM недоступний, і в mock-режимі. Коефіцієнт 1,3 враховує, що
дорога довша за пряму. Швидкості — типові міські.
"""
from app.domain.context import GeoPoint, TravelEstimate, Transport, distance_km
from app.domain.errors import MapsUnavailableError
from app.infrastructure.maps._http import round_up_5

DETOUR = 1.3
SPEED_KMH = {"walk": 4.5, "bike": 14.0, "car": 25.0, "transit": 17.0}
EXTRA_MIN = {"walk": 0, "bike": 2, "car": 5, "transit": 8}  # паркування / очікування


class EstimatedRouter:
    async def travel(self, a: GeoPoint, b: GeoPoint, transport: Transport) -> TravelEstimate:
        km = distance_km(a, b) * DETOUR
        return TravelEstimate(round_up_5(km / SPEED_KMH[transport] * 60 + EXTRA_MIN[transport]), "estimate")


class FallbackRouter:
    """OSRM → при збої оцінка за відстанню. Помилки в коді (не MapsUnavailableError) не ховає."""

    def __init__(self, primary, fallback):
        self._primary = primary
        self._fallback = fallback

    async def travel(self, a: GeoPoint, b: GeoPoint, transport: Transport) -> TravelEstimate:
        try:
            return await self._primary.travel(a, b, transport)
        except MapsUnavailableError:
            return await self._fallback.travel(a, b, transport)


class OfflineGeocoder:
    """Геокодер для режиму MAPS_PROVIDER=off: місця можна задати лише координатами (context.places)."""

    async def search(self, query: str, near: GeoPoint | None = None, city: str | None = None,
                     radius_km: float | None = None) -> list[GeoPoint]:
        raise MapsUnavailableError("maps are disabled")
