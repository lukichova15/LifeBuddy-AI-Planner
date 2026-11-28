"""Точка входу LifeBuddy API. Запуск: uvicorn app.main:app --host 0.0.0.0 --port 8000"""
import logging

from fastapi import FastAPI

from app.config import get_settings
from app.errors import register_error_handlers
from app.routers.plan import router as plan_router
from app.routers.weather import router as weather_router

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")

app = FastAPI(
    title="LifeBuddy API",
    version="0.1.0",
    description="Перетворює повідомлення користувача на план дня з урахуванням втоми, "
                "дає поради, прогноз енергії та погоду.",
)
register_error_handlers(app)
app.include_router(plan_router)
app.include_router(weather_router)


@app.get("/health", tags=["service"], summary="Перевірка доступності сервісу")
def health() -> dict:
    return {"status": "ok", "ai_provider": get_settings().ai_provider}
