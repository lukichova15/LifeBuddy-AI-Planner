"""Прогноз погоди через Open-Meteo (безкоштовно, без API-ключа) + порада на день."""
import time

import httpx

from app.domain.errors import CityNotFoundError, ExternalServiceError
from app.schemas.weather import WeatherDay, WeatherResponse

GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search"
FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
CACHE_SECONDS = 600
_cache: dict[str, tuple[float, WeatherResponse]] = {}

# Коди погоди WMO → опис українською
WMO = {
    0: "Ясно", 1: "Переважно ясно", 2: "Мінлива хмарність", 3: "Хмарно",
    45: "Туман", 48: "Туман з памороззю",
    51: "Легка мряка", 53: "Мряка", 55: "Сильна мряка",
    61: "Невеликий дощ", 63: "Дощ", 65: "Сильний дощ",
    66: "Крижаний дощ", 67: "Сильний крижаний дощ",
    71: "Невеликий сніг", 73: "Сніг", 75: "Сильний сніг", 77: "Снігова крупа",
    80: "Короткочасний дощ", 81: "Злива", 82: "Сильна злива",
    85: "Снігопад", 86: "Сильний снігопад",
    95: "Гроза", 96: "Гроза з градом", 99: "Сильна гроза з градом",
}


def _describe(code) -> str:
    return WMO.get(int(code), "Без опису") if code is not None else "Без опису"


def _tip(today: WeatherDay) -> str:
    if today.rain_probability >= 50:
        return "Імовірний дощ — візьми парасолю і заклади трохи більше часу на дорогу."
    if today.t_max <= 0:
        return "Морозно — одягнися тепліше, а гарячий чай увечері стане гарним відпочинком."
    if today.t_max >= 28:
        return "Спекотно — пий більше води і не плануй важкої фізичної роботи вдень."
    if today.t_max >= 12:
        return "Гарна погода — 15–20 хвилин прогулянки після роботи допоможуть перемкнутися."
    return "Прохолодно — тепла куртка не завадить, а прогулянку краще зробити вдень."


async def get_weather(city: str) -> WeatherResponse:
    key = city.strip().lower()
    cached = _cache.get(key)
    if cached and time.time() - cached[0] < CACHE_SECONDS:
        return cached[1]

    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            geo = await client.get(GEOCODING_URL, params={"name": city.strip(), "count": 1, "language": "uk"})
            geo.raise_for_status()
            results = geo.json().get("results") or []
            if not results:
                raise CityNotFoundError("Місто не знайдено. Перевір назву в налаштуваннях.")
            place = results[0]
            forecast = await client.get(FORECAST_URL, params={
                "latitude": place["latitude"],
                "longitude": place["longitude"],
                "current": "temperature_2m,weather_code",
                "daily": "temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code",
                "timezone": "auto",
                "forecast_days": 3,
            })
            forecast.raise_for_status()
            data = forecast.json()
    except ExternalServiceError:
        raise
    except (httpx.HTTPError, ValueError, KeyError) as e:
        raise ExternalServiceError("Сервіс погоди тимчасово недоступний.") from e

    try:
        daily = data["daily"]
        days = [
            WeatherDay(
                date=daily["time"][i],
                t_min=daily["temperature_2m_min"][i],
                t_max=daily["temperature_2m_max"][i],
                rain_probability=daily["precipitation_probability_max"][i] or 0,
                description=_describe(daily["weather_code"][i]),
            )
            for i in range(len(daily["time"]))
        ]
        result = WeatherResponse(
            city=place.get("name", city),
            current_temp=data["current"]["temperature_2m"],
            description=_describe(data["current"]["weather_code"]),
            days=days,
            tip=_tip(days[0]) if days else "",
        )
    except (KeyError, IndexError, TypeError, ValueError) as e:
        raise ExternalServiceError("Сервіс погоди повернув некоректні дані.") from e

    _cache[key] = (time.time(), result)
    return result
