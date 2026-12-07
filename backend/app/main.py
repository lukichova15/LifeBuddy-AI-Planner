"""Точка входу LifeBuddy API. Запуск: uvicorn app.main:app --host 0.0.0.0 --port 8000

Тут лише збирається застосунок: логування, обробники помилок, routers.
Вибір реалізацій залежностей — api/dependencies.py та infrastructure/providers/factory.py.
"""
from fastapi import FastAPI

from app.api.error_handlers import register_error_handlers
from app.api.routes.health import router as health_router
from app.api.routes.plan import router as plan_router
from app.api.routes.weather import router as weather_router
from app.core.logging import setup_logging

setup_logging()

app = FastAPI(
    title="LifeBuddy API",
    version="0.2.0",
    description="Перетворює повідомлення користувача на план дня з урахуванням втоми, "
                "дає поради, прогноз енергії та погоду.",
)
register_error_handlers(app)
app.include_router(health_router)
app.include_router(plan_router)
app.include_router(weather_router)
