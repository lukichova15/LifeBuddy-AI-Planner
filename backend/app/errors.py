"""Контрольовані помилки: зрозумілий текст для користувача, без stack trace."""
import logging

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

logger = logging.getLogger("lifebuddy")


class AIServiceError(Exception):
    """AI недоступний, не налаштований або повернув некоректну відповідь."""


class ExternalServiceError(Exception):
    """Зовнішній сервіс (погода) недоступний. Текст безпечно показувати користувачу."""

    def __init__(self, message: str, status: int = 503):
        super().__init__(message)
        self.message = message
        self.status = status


def _error(status: int, message: str, code: str, **extra) -> JSONResponse:
    return JSONResponse(status_code=status, content={"error": message, "code": code, **extra})


def _human_message(err: dict) -> tuple[str, str]:
    loc = [str(x) for x in err.get("loc", []) if x != "body"]
    field = ".".join(loc)
    etype = err.get("type", "")

    if etype == "json_invalid":
        msg = "Тіло запиту не є коректним JSON"
    elif etype == "missing":
        msg = f"Поле «{field}» є обов'язковим" if field else "Тіло запиту відсутнє"
    elif etype == "value_error":
        msg = err.get("msg", "").removeprefix("Value error, ")
    elif etype == "string_type":
        msg = f"Поле «{field}» має бути рядком"
    elif etype in ("model_attributes_type", "dict_type"):
        msg = "Тіло запиту має бути JSON-об'єктом"
    else:
        msg = f"Некоректне значення поля «{field}»" if field else "Некоректний запит"
    return field, msg


def register_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(RequestValidationError)
    async def validation_handler(_: Request, exc: RequestValidationError):
        details = [{"field": f, "message": m} for f, m in map(_human_message, exc.errors())]
        return _error(422, details[0]["message"], "validation_error", details=details)

    @app.exception_handler(AIServiceError)
    async def ai_handler(_: Request, exc: AIServiceError):
        logger.warning("AI error: %s", exc)  # деталі тільки в лог сервера
        return _error(503, "AI-сервіс тимчасово недоступний. Спробуйте ще раз.", "ai_unavailable")

    @app.exception_handler(ExternalServiceError)
    async def external_handler(_: Request, exc: ExternalServiceError):
        logger.warning("External service error: %s (cause: %r)", exc.message, exc.__cause__)
        return _error(exc.status, exc.message, "not_found" if exc.status == 404 else "external_unavailable")

    @app.exception_handler(StarletteHTTPException)
    async def http_handler(_: Request, exc: StarletteHTTPException):
        return _error(exc.status_code, str(exc.detail), "http_error")

    @app.exception_handler(Exception)
    async def unhandled_handler(_: Request, exc: Exception):
        logger.exception("Unhandled error")
        return _error(500, "Внутрішня помилка сервера. Спробуйте пізніше.", "internal_error")
