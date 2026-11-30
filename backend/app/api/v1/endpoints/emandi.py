import json
from pathlib import Path

from fastapi import APIRouter, Depends

from app.core.security import get_current_user_payload

router = APIRouter()
FIELDMAP_PATH = Path(__file__).resolve().parents[3] / "emandi_fieldmap.json"


@router.get("/fieldmap", summary="eMandi portal field map")
async def get_fieldmap(current_user: dict = Depends(get_current_user_payload)):
    return json.loads(FIELDMAP_PATH.read_text(encoding="utf-8"))
