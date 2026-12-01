import time
import uuid
from typing import Optional, Any
import jwt
from fastapi import HTTPException, Security, status
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from passlib.context import CryptContext
from app.config import settings
from app.core.observability import bind_shop

security_bearer = HTTPBearer()

_pwd = CryptContext(schemes=["bcrypt"], deprecated="auto")

def get_password_hash(password: str) -> str:
    return _pwd.hash(password)

def verify_password(plain_password: str, hashed_password: str) -> bool:
    try:
        return _pwd.verify(plain_password, hashed_password)
    except ValueError:
        return False

# Pass tokens are scoped to one of these. signup_pass / login_pass never shipped on a route.
PASS_PURPOSES = ("signup", "new_device", "forgot_mpin", "legacy_reset")


def _encode(claims: dict[str, Any]) -> str:
    """Sign a token. `kid` is in the header and the payload so S0 can rotate keys."""
    body = dict(claims)
    body["kid"] = settings.JWT_KEY_ID
    return jwt.encode(
        body,
        settings.SECRET_KEY,
        algorithm=settings.ALGORITHM,
        headers={"kid": settings.JWT_KEY_ID},
    )


def create_access_token(subject: str, shop_id: Optional[str] = None, role: str = "OWNER") -> str:
    expire = time.time() + (settings.ACCESS_TOKEN_EXPIRE_MINUTES * 60)
    return _encode({
        "sub": subject,
        "shop_id": shop_id,
        "role": role,
        "exp": int(expire),
        "type": "access",
    })

def create_refresh_token(
    subject: str,
    jti: Optional[str] = None,
    *,
    device_id: Optional[str] = None,
    family_id: Optional[str] = None,
) -> tuple[str, str, int]:
    """Returns (token, jti, expires_at_ms). device_id and family_id are omitted when unset."""
    jti = jti or str(uuid.uuid4())
    exp = int(time.time() + settings.REFRESH_TOKEN_EXPIRE_MINUTES * 60)
    claims: dict[str, Any] = {"sub": subject, "jti": jti, "exp": exp, "type": "refresh"}
    if device_id is not None:
        claims["device_id"] = device_id
    if family_id is not None:
        claims["family_id"] = family_id
    return _encode(claims), jti, exp * 1000

def create_pass_token(purpose: str, phone: str, device_id: str) -> tuple[str, str]:
    """Short-lived single-use pass. Returns (token, jti).

    `purpose` is signup, new_device, forgot_mpin, or legacy_reset.
    The claim `type` is always auth_pass. S2 stores the jti and S4 consumes it once.
    `device_id` is the device that did the OTP. Only it can use the pass.
    """
    if purpose not in PASS_PURPOSES:
        raise ValueError(f"purpose must be one of {PASS_PURPOSES}")
    jti = str(uuid.uuid4())
    exp = int(time.time() + settings.AUTH_PASS_EXPIRE_MINUTES * 60)
    token = _encode({
        "type": "auth_pass",
        "purpose": purpose,
        "phone": phone,
        "device_id": device_id,
        "jti": jti,
        "exp": exp,
    })
    return token, jti

def decode_token(token: str) -> dict[str, Any]:
    try:
        payload = jwt.decode(token, settings.SECRET_KEY, algorithms=[settings.ALGORITHM])
        return payload
    except jwt.PyJWTError:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Could not validate credentials or token expired",
            headers={"WWW-Authenticate": "Bearer"},
        )

async def get_current_user_payload(credentials: HTTPAuthorizationCredentials = Security(security_bearer)) -> dict[str, Any]:
    token = credentials.credentials
    payload = decode_token(token)
    if payload.get("type") != "access":
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid access token type",
            headers={"WWW-Authenticate": "Bearer"},
        )
    bind_shop(payload.get("shop_id"))
    return payload
