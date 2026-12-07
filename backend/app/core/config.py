"""Централізована конфігурація: провайдер AI, модель, timeout, секрети, резервний режим.

Значення беруться з environment variables або файлу backend/.env. Інші модулі не читають
os.environ напряму — лише get_settings().
"""
from functools import lru_cache
from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    # gemini — справжній AI, mock — правила без ключа (для офлайн-демо і тестів)
    ai_provider: Literal["gemini", "mock"] = "mock"
    gemini_api_key: str = ""
    gemini_model: str = "gemini-2.5-flash"
    ai_timeout_seconds: float = 25.0
    # ЛР5: якщо основний AI (Gemini) недоступний — план складає mock і додає попередження
    ai_fallback_enabled: bool = True

    # ЛР6: карти для часу дороги. osm — Nominatim + OSRM (публічні сервери OpenStreetMap, без ключа),
    # estimate — без мережі: місця лише координатами, час за відстанню; off — дорогу не рахувати.
    maps_provider: Literal["osm", "estimate", "off"] = "osm"
    nominatim_url: str = "https://nominatim.openstreetmap.org"
    osrm_url: str = "https://routing.openstreetmap.de"
    # Nominatim вимагає User-Agent, що ідентифікує застосунок (і контакт)
    maps_user_agent: str = "LifeBuddy-student-project/0.6 (lab work)"
    maps_timeout_seconds: float = 5.0
    weather_in_plan: bool = True


@lru_cache
def get_settings() -> Settings:
    return Settings()
