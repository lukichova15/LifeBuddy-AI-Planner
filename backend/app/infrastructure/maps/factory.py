"""Composition root для карт і погоди в плані (ЛР6): за конфігурацією збирає ContextService.

maps_provider=osm       → NominatimGeocoder + FallbackRouter(OsrmRouter, EstimatedRouter)
maps_provider=estimate  → без мережі: місця лише координатами з context.places, час — за відстанню
maps_provider=off       → дорогу не рахуємо (геокодер завжди «недоступний»), погода — за налаштуванням
"""
from app.core.config import Settings
from app.infrastructure.maps.estimate import EstimatedRouter, FallbackRouter, OfflineGeocoder
from app.infrastructure.maps.nominatim import NominatimGeocoder
from app.infrastructure.maps.osrm import OsrmRouter
from app.infrastructure.maps.weather import OpenMeteoWeather
from app.services.context_service import ContextService


def build_context_service(settings: Settings) -> ContextService:
    weather = OpenMeteoWeather() if settings.weather_in_plan else None
    if settings.maps_provider == "osm":
        geocoder = NominatimGeocoder(settings.nominatim_url, settings.maps_user_agent, settings.maps_timeout_seconds)
        router = FallbackRouter(OsrmRouter(settings.osrm_url, settings.maps_user_agent,
                                           settings.maps_timeout_seconds), EstimatedRouter())
    else:
        geocoder, router = OfflineGeocoder(), EstimatedRouter()
    if settings.maps_provider == "off":
        return ContextService(OfflineGeocoder(), _NoRouter(), weather)
    return ContextService(geocoder, router, weather)


class _NoRouter:
    async def travel(self, a, b, transport):
        from app.domain.errors import MapsUnavailableError
        raise MapsUnavailableError("maps are disabled")
