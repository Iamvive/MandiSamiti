import asyncio
import logging
from fastapi import Depends, FastAPI, Request
from fastapi.exception_handlers import request_validation_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from contextlib import asynccontextmanager
from sqlalchemy import text
from app.config import settings
from app.database import engine, Base, get_db
from app.api.v1.api import api_router
from app.routers.billing import router as billing_router
from app.core.redis_client import get_redis
from app.core.observability import RequestContextMiddleware, init_sentry, setup_logging

logger = logging.getLogger(__name__)
init_sentry()

@asynccontextmanager
async def lifespan(app: FastAPI):
    setup_logging()
    # Verify database connection with retry loop for Docker / production startup
    for attempt in range(1, 15):
        try:
            async with engine.connect() as conn:
                await conn.execute(text("SELECT 1"))
            logger.info("Database connected successfully.")
            break
        except Exception as e:
            logger.warning("Waiting for database connection (attempt %d/15)... error: %s", attempt, e)
            await asyncio.sleep(2)
    else:
        logger.error("Database unreachable after 14 attempts; starting anyway, /health/ready will fail.")
    yield

app = FastAPI(
    title=settings.PROJECT_NAME,
    version=settings.VERSION,
    description="Scalable, offline-first Cloud Backend API for MandiSamiti (Agri-Trade Ledger & Soundbox)",
    lifespan=lifespan
)

# CORS Middleware
if settings.BACKEND_CORS_ORIGINS:
    allow_all = settings.BACKEND_CORS_ORIGINS == ["*"]
    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.BACKEND_CORS_ORIGINS,
        allow_credentials=not allow_all,
        allow_methods=["*"],
        allow_headers=["*"],
    )
app.add_middleware(RequestContextMiddleware)

_PHONE_VALIDATION_PATHS = {
    "/api/v1/auth/check-phone",
    "/api/v1/auth/signup",
    "/api/v1/auth/login",
}


@app.exception_handler(RequestValidationError)
async def phone_validation_is_400(request: Request, exc: RequestValidationError):
    """Bad phones on the login routes are 400 INVALID_PHONE. Other fields stay 422."""
    if request.url.path in _PHONE_VALIDATION_PATHS:
        for err in exc.errors():
            loc = err.get("loc") or ()
            if "phone" in loc or "INVALID_PHONE" in str(err.get("msg") or ""):
                return JSONResponse(status_code=400, content={"detail": "INVALID_PHONE"})
    return await request_validation_exception_handler(request, exc)


app.include_router(api_router, prefix=settings.API_V1_STR)
# Explicit mounting of billing router at /api/v1/billing
app.include_router(billing_router, prefix=f"{settings.API_V1_STR}/billing", tags=["Billing & Quota"])

@app.get("/health", tags=["Health"])
async def health_check():
    return {
        "status": "healthy",
        "service": settings.PROJECT_NAME,
        "version": settings.VERSION,
    }

async def _check(awaitable) -> str:
    try:
        await asyncio.wait_for(awaitable, timeout=2)
        return "ok"
    except Exception:
        return "fail"

@app.get("/health/ready", tags=["Health"])
async def readiness_check(db=Depends(get_db), redis=Depends(get_redis)):
    """Readiness for the uptime monitor: Postgres and Redis both answer within 2s."""
    checks = {"db": await _check(db.execute(text("SELECT 1"))), "redis": await _check(redis.ping())}
    ready = all(v == "ok" for v in checks.values())
    return JSONResponse(
        status_code=200 if ready else 503,
        content={"status": "ready" if ready else "not_ready", "checks": checks},
    )
