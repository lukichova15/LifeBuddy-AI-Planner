"""Налаштування з environment variables (або файлу .env)."""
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


@lru_cache
def get_settings() -> Settings:
    return Settings()
