"""Доменні помилки. Не залежать від FastAPI: HTTP-статус і код визначає api/error_handlers.py.

Кожна помилка має user_message — текст, який безпечно показати користувачу (без технічних деталей).
Технічна причина (detail) іде лише в лог сервера.
"""

AI_USER_MESSAGE = "AI-сервіс тимчасово недоступний. Спробуйте ще раз."


class DomainError(Exception):
    user_message = "Внутрішня помилка сервера. Спробуйте пізніше."

    def __init__(self, detail: str = ""):
        super().__init__(detail)
        self.detail = detail


# ---------- AI-провайдер (витягування справ з тексту) ----------

class AIServiceError(DomainError):
    """Базова категорія: AI не зміг повернути список справ."""
    user_message = AI_USER_MESSAGE


class AINotConfiguredError(AIServiceError):
    """Обрано Gemini, але немає GEMINI_API_KEY."""


class AITimeoutError(AIServiceError):
    """AI не відповів за ai_timeout_seconds."""


class AIUnavailableError(AIServiceError):
    """Мережа, ліміт запитів, неправильний ключ — будь-який збій виклику SDK."""


class AIInvalidResponseError(AIServiceError):
    """AI відповів, але JSON не відповідає очікуваній структурі."""


# ---------- Зовнішні сервіси (погода) ----------

class ExternalServiceError(DomainError):
    """Зовнішній сервіс недоступний. Текст повідомлення безпечно показувати користувачу."""

    def __init__(self, user_message: str, detail: str = ""):
        super().__init__(detail or user_message)
        self.user_message = user_message


class CityNotFoundError(ExternalServiceError):
    """Геокодер не знайшов місто."""


class MapsUnavailableError(ExternalServiceError):
    """Сервіс карт (геокодер або маршрути) недоступний. Назовні не виходить: ContextService
    перехоплює її і будує план без дороги (або з оцінкою за відстанню)."""

    def __init__(self, detail: str = ""):
        super().__init__("Сервіс карт тимчасово недоступний.", detail)
