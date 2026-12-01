from fastapi import APIRouter
from app.api.v1.endpoints import auth, sync, soundbox, events, emandi, features

api_router = APIRouter()

api_router.include_router(auth.router, prefix="/auth", tags=["Authentication & MPIN"])
api_router.include_router(sync.router, prefix="/sync", tags=["Offline-to-Cloud Sync"])
api_router.include_router(soundbox.router, prefix="/soundbox", tags=["Soundbox Voice Broadcast"])
api_router.include_router(events.router, prefix="/events", tags=["Analytics Events"])
api_router.include_router(emandi.router, prefix="/emandi", tags=["eMandi"])
api_router.include_router(features.router, prefix="/features", tags=["Feature Flags"])
