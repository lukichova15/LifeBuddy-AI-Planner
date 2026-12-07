"""Dependency injection для FastAPI: router отримує готовий сервіс, а не створює його сам.

У тестах будь-яку ланку можна підмінити: app.dependency_overrides[get_extractor] = lambda: FakeExtractor(...)
"""
from functools import lru_cache

from fastapi import Depends

from app.core.config import get_settings
from app.domain.interfaces import TaskExtractor
from app.infrastructure.maps.factory import build_context_service
from app.infrastructure.providers.factory import build_edit_parser, build_extractor
from app.services.context_service import ContextService
from app.services.edit_service import EditService
from app.services.plan_service import AnalysisService, PlanService


@lru_cache
def get_extractor() -> TaskExtractor:
    """Один провайдер на процес (клієнт Gemini створюється один раз).

    Якщо створення падає (Gemini без ключа і без fallback), виняток не кешується —
    запит отримує 503, а наступний спробує знову, як і в ЛР4.
    """
    return build_extractor(get_settings())


@lru_cache
def get_context_service() -> ContextService:
    """ЛР6: один на процес — у геокодера й маршрутизатора кеш і обмеження частоти запитів."""
    return build_context_service(get_settings())


def get_plan_service(extractor: TaskExtractor = Depends(get_extractor),
                     context: ContextService = Depends(get_context_service)) -> PlanService:
    return PlanService(extractor, context_service=context)


def get_analysis_service() -> AnalysisService:
    return AnalysisService()


@lru_cache
def get_edit_parser():
    """ЛР6: розбір команд правки — той самий вибір Gemini / mock / резерв, що й для плану."""
    return build_edit_parser(get_settings())


def get_edit_service(parser=Depends(get_edit_parser)) -> EditService:
    return EditService(parser)
