"""Формат помилки API: {"error": "...", "code": "..."} — однаковий для всіх endpoint."""
from pydantic import BaseModel


class ErrorResponse(BaseModel):
    error: str
    code: str
