from fastapi import APIRouter
from pydantic import BaseModel

from app.config import settings

router = APIRouter()


class FeatureFlagsResponse(BaseModel):
    emandi_6r_9r_enabled: bool


@router.get("", response_model=FeatureFlagsResponse, summary="Public feature flags")
async def get_features():
    return FeatureFlagsResponse(emandi_6r_9r_enabled=settings.EMANDI_6R_9R_ENABLED)
