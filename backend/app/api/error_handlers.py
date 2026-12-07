"""Централізоване перетворення помилок на HTTP-відповіді {"error": "...", "code": "..."}.

Доменні помилки → статус і код з таблиці DOMAIN_ERRORS. Перший збіг за isinstance перемагає,
тому підкласи стоять вище за базові класи. Коди й статуси збігаються з ЛР4 — Android не змінювався.
"""
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from app.core.logging import get_logger
from app.domain.errors import AIServiceError, CityNotFoundError, DomainError, ExternalServiceError

logger = get_logger()

DOMAIN_ERRORS: list[tuple[type[DomainError], int, str]] = [
    (CityNotFoundError, 404, "not_found"),
    (ExternalServiceError, 503, "external_unavailable"),
    (AIServiceError, 503, "ai_unavailable"),  # timeout, мережа, ключ, некоректний JSON — для клієнта однаково
]
INTERNAL_ERROR = (500, "Внутрішня помилка сервера. Спробуйте пізніше.", "internal_error")


def error_response(status: int, message: str, code: str, **extra) -> JSONResponse:
    return JSONResponse(status_code=status, content={"error": message, "code": code, **extra})


def map_domain_error(exc: DomainError) -> tuple[int, str, str]:
    """(HTTP-статус, текст для користувача, код) для доменної помилки."""
    for err_type, status, code in DOMAIN_ERRORS:
        if isinstance(exc, err_type):
            return status, exc.user_message, code
    return INTERNAL_ERROR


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
        return error_response(422, details[0]["message"], "validation_error", details=details)

    @app.exception_handler(DomainError)
    async def domain_handler(_: Request, exc: DomainError):
        status, message, code = map_domain_error(exc)
        # технічна причина — тільки в лог сервера
        logger.warning("%s → %s %s: %s (cause: %r)", type(exc).__name__, status, code, exc.detail, exc.__cause__)
        return error_response(status, message, code)

    @app.exception_handler(StarletteHTTPException)
    async def http_handler(_: Request, exc: StarletteHTTPException):
        return error_response(exc.status_code, str(exc.detail), "http_error")

    @app.exception_handler(Exception)
    async def unhandled_handler(_: Request, exc: Exception):
        logger.exception("Unhandled error")
        status, message, code = INTERNAL_ERROR
        return error_response(status, message, code)
