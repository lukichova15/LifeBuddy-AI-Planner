"""FallbackExtractor — контрольне розширення ЛР5: резервний провайдер при збої основного AI.

Обгортає два TaskExtractor і сам реалізує той самий інтерфейс, тому сервіс не знає про резервний режим:
- основний відповів → його результат без змін;
- основний підняв AIServiceError (timeout, мережа, ліміт, некоректний JSON, немає ключа) →
  відповідає резервний, а результат позначається provider=<резервний> і fallback_used=True;
- резервний теж впав → його AIServiceError іде далі (клієнт отримає 503 ai_unavailable);
- будь-який інший виняток — це помилка в коді, а не збій провайдера: його не ховаємо.
"""
from app.core.logging import get_logger
from app.domain.errors import AIServiceError
from app.domain.interfaces import TaskExtractor
from app.domain.models import ExtractionQuery, ExtractionResult

logger = get_logger()


class FallbackExtractor:
    def __init__(self, primary: TaskExtractor, fallback: TaskExtractor):
        self._primary = primary
        self._fallback = fallback
        self.name = primary.name

    async def extract(self, query: ExtractionQuery) -> ExtractionResult:
        try:
            return await self._primary.extract(query)
        except AIServiceError as e:
            logger.warning("AI provider '%s' failed (%s: %s) — using fallback '%s'",
                           self._primary.name, type(e).__name__, e.detail, self._fallback.name)
        result = await self._fallback.extract(query)
        return result.model_copy(update={"provider": self._fallback.name, "fallback_used": True})


class UnavailableExtractor:
    """Заглушка основного провайдера, який неможливо створити (наприклад, немає ключа).

    Кожен виклик піднімає ту саму доменну помилку — FallbackExtractor обробляє це так само, як збій мережі.
    """

    def __init__(self, name: str, error: AIServiceError):
        self.name = name
        self._error = error

    async def extract(self, query: ExtractionQuery) -> ExtractionResult:
        raise type(self._error)(self._error.detail)


class FallbackEditParser:
    """ЛР6: те саме правило резерву для розбору команд правки (Gemini → mock)."""

    def __init__(self, primary, fallback):
        self._primary = primary
        self._fallback = fallback
        self.name = primary.name

    async def parse(self, query):
        try:
            return await self._primary.parse(query)
        except AIServiceError as e:
            logger.warning("Edit parser '%s' failed (%s: %s) — using fallback '%s'",
                           self._primary.name, type(e).__name__, e.detail, self._fallback.name)
        result = await self._fallback.parse(query)
        return result.model_copy(update={"provider": self._fallback.name, "fallback_used": True})


class UnavailableEditParser:
    def __init__(self, name: str, error: AIServiceError):
        self.name = name
        self._error = error

    async def parse(self, query):
        raise type(self._error)(self._error.detail)
