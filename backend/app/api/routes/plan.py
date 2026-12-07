"""POST /api/plan і POST /api/analyze. Router лише приймає запит, викликає сервіс і повертає response model."""
from fastapi import APIRouter, Depends

from app.api.dependencies import get_analysis_service, get_edit_service, get_plan_service
from app.schemas.edit import EditRequest, EditResponse
from app.schemas.errors import ErrorResponse
from app.schemas.plan import AnalyzeRequest, AnalyzeResponse, PlanRequest, PlanResponse
from app.services.edit_service import EditService
from app.services.plan_service import AnalysisService, PlanService

router = APIRouter(prefix="/api", tags=["plan"])


@router.post(
    "/plan",
    response_model=PlanResponse,
    responses={422: {"model": ErrorResponse}, 503: {"model": ErrorResponse}},
    summary="Скласти план дня з повідомлення",
)
async def create_plan(req: PlanRequest, service: PlanService = Depends(get_plan_service)) -> PlanResponse:
    return PlanResponse.from_domain(await service.create_plan(req.to_domain()))


@router.post(
    "/plan/edit",
    response_model=EditResponse,
    responses={422: {"model": ErrorResponse}, 503: {"model": ErrorResponse}},
    summary="ЛР6: змінити план командою природною мовою",
)
async def edit_plan(req: EditRequest, service: EditService = Depends(get_edit_service)) -> EditResponse:
    return EditResponse.from_domain(await service.edit(req.to_domain()), req.day_start, req.day_end)


@router.post(
    "/analyze",
    response_model=AnalyzeResponse,
    responses={422: {"model": ErrorResponse}},
    summary="Перерахувати поради і прогноз енергії для зміненого плану",
)
def analyze_plan(req: AnalyzeRequest, service: AnalysisService = Depends(get_analysis_service)) -> AnalyzeResponse:
    warnings, energy = service.analyze(req.tasks, req.day_start, req.day_end, fatigue_level=req.fatigue_level)
    return AnalyzeResponse(warnings=warnings, energy=energy)
