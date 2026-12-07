"""OpenMeteoWeather — WeatherProvider поверх наявного services/weather.get_weather (кеш 10 хв).

Частково закриває борг ЛР5: сервіс контексту бачить лише інтерфейс WeatherProvider.
"""
from app.domain.context import DayWeather
from app.services.weather import get_weather


class OpenMeteoWeather:
    async def day(self, city: str, date: str | None) -> DayWeather | None:
        forecast = await get_weather(city)  # ExternalServiceError / CityNotFoundError — далі
        days = forecast.days
        if not days:
            return None
        day = days[0] if date is None else next((d for d in days if d.date == date), None)
        if day is None:
            return None
        return DayWeather(date=day.date, description=day.description, t_max=day.t_max,
                          rain_probability=day.rain_probability)
