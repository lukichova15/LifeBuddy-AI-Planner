"""GET /health — статус сервісу, режим AI і чи увімкнено резервний провайдер."""
from fastapi import APIRouter, Depends

from app.core.config import Settings, get_settings

router = APIRouter(tags=["service"])


@router.get("/health", summary="Перевірка доступності сервісу")
def health(settings: Settings = Depends(get_settings)) -> dict:
    return {
        "status": "ok",
        "ai_provider": settings.ai_provider,
        "ai_fallback": settings.ai_provider == "gemini" and settings.ai_fallback_enabled,
        "maps_provider": settings.maps_provider,  # ЛР6
    }
