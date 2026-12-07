"""GET /api/weather — прогноз на 3 дні і порада, що врахувати в плануванні."""
from fastapi import APIRouter, Query

from app.schemas.errors import ErrorResponse
from app.schemas.weather import WeatherResponse
from app.services.weather import get_weather

router = APIRouter(prefix="/api", tags=["weather"])


@router.get(
    "/weather",
    response_model=WeatherResponse,
    responses={404: {"model": ErrorResponse}, 503: {"model": ErrorResponse}},
    summary="Погода в місті на 3 дні",
)
async def weather(city: str = Query(..., min_length=2, max_length=80, description="Назва міста")) -> WeatherResponse:
    return await get_weather(city)
