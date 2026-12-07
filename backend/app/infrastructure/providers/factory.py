"""Composition root для AI-провайдера: єдине місце, де за конфігурацією обирається реалізація TaskExtractor.

ai_provider=mock                         → MockExtractor
ai_provider=gemini, fallback увімкнено   → FallbackExtractor(GeminiExtractor, MockExtractor)
ai_provider=gemini, fallback вимкнено    → GeminiExtractor (збій → 503, як у ЛР4)
"""
from app.core.config import Settings
from app.core.logging import get_logger
from app.domain.errors import AINotConfiguredError
from app.domain.interfaces import TaskExtractor
from app.infrastructure.providers.fallback import FallbackExtractor, UnavailableExtractor
from app.infrastructure.providers.gemini import GeminiExtractor
from app.infrastructure.providers.mock import MockExtractor

logger = get_logger()


def build_extractor(settings: Settings) -> TaskExtractor:
    if settings.ai_provider == "mock":
        return MockExtractor()

    try:
        primary: TaskExtractor = GeminiExtractor(settings.gemini_api_key, settings.gemini_model,
                                                 settings.ai_timeout_seconds)
    except AINotConfiguredError as e:
        if not settings.ai_fallback_enabled:
            raise  # без резерву — як у ЛР4: кожен запит отримає 503 ai_unavailable
        logger.warning("Gemini is not configured (%s) — every plan will be built by the fallback", e.detail)
        primary = UnavailableExtractor("gemini", e)

    if settings.ai_fallback_enabled:
        return FallbackExtractor(primary, MockExtractor())
    return primary


def build_edit_parser(settings: Settings):
    """ЛР6: той самий вибір реалізації для розбору команд правки плану."""
    from app.infrastructure.providers.edit_mock import MockEditParser
    from app.infrastructure.providers.fallback import FallbackEditParser, UnavailableEditParser
    from app.infrastructure.providers.gemini import GeminiEditParser

    if settings.ai_provider == "mock":
        return MockEditParser()
    try:
        primary = GeminiEditParser(settings.gemini_api_key, settings.gemini_model, settings.ai_timeout_seconds)
    except AINotConfiguredError as e:
        if not settings.ai_fallback_enabled:
            raise
        primary = UnavailableEditParser("gemini", e)
    if settings.ai_fallback_enabled:
        return FallbackEditParser(primary, MockEditParser())
    return primary
