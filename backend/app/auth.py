import hashlib
import hmac
import os
import secrets
from datetime import datetime, timedelta, timezone
from typing import Optional

import jwt
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from .config import get_jwt_secret
from .database import db_session, get_setting

ALGORITHM = "HS256"
# Long-lived token for a family NAS; override with TOKEN_EXPIRE_DAYS when exposing DDNS.
TOKEN_EXPIRE_DAYS = max(1, int(os.environ.get("TOKEN_EXPIRE_DAYS", "30") or 30))

security_scheme = HTTPBearer(auto_error=False)


def hash_secret(plain: str) -> str:
    salt = secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac("sha256", plain.encode("utf-8"), salt.encode("utf-8"), 100_000)
    return f"{salt}${dk.hex()}"


def verify_secret(plain: str, stored: Optional[str]) -> bool:
    if not stored or "$" not in stored:
        return False
    salt, expected_hex = stored.split("$", 1)
    dk = hashlib.pbkdf2_hmac("sha256", plain.encode("utf-8"), salt.encode("utf-8"), 100_000)
    return hmac.compare_digest(dk.hex(), expected_hex)


def create_access_token(subject: str = "admin", token_version: int = 1) -> str:
    now = datetime.now(timezone.utc)
    payload = {
        "sub": subject,
        "ver": token_version,
        "iat": now,
        "exp": now + timedelta(days=TOKEN_EXPIRE_DAYS),
    }
    return jwt.encode(payload, get_jwt_secret(), algorithm=ALGORITHM)


def decode_token(token: str) -> dict:
    try:
        return jwt.decode(token, get_jwt_secret(), algorithms=[ALGORITHM])
    except jwt.PyJWTError as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired token",
        ) from exc


def get_auth_state() -> tuple[bool, int]:
    with db_session() as conn:
        enabled = bool(get_setting(conn, "auth_enabled", False))
        ver = int(get_setting(conn, "token_version", 1) or 1)
        return enabled, ver


def validate_token_for_auth(raw_token: str, current_ver: int, scope: str = "admin") -> str:
    payload = decode_token(raw_token)
    sub = str(payload.get("sub", ""))
    ver = payload.get("ver")
    if sub != "admin" or ver != current_ver or payload.get("scope", "admin") != scope:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Session invalidated or insufficient privileges",
        )
    return sub or "admin"


def require_auth(
    credentials: Optional[HTTPAuthorizationCredentials] = Depends(security_scheme),
) -> str:
    """
    Validates JWT when auth_enabled is True.
    Rejects anonymous tokens and invalidated token_version sessions.
    """
    enabled, current_ver = get_auth_state()
    if not enabled:
        return "anonymous"

    if not credentials:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Authentication required",
        )
    return validate_token_for_auth(credentials.credentials, current_ver)


MEDIA_COOKIE = "mymv_media"
MEDIA_TTL_SECONDS = 15 * 60


def media_cookie_for(access_token: str) -> str:
    claims = decode_token(access_token)
    now = datetime.now(timezone.utc)
    expires = min(claims["exp"], int(now.timestamp()) + MEDIA_TTL_SECONDS)
    return jwt.encode({"sub": "admin", "scope": "media", "ver": claims["ver"], "exp": expires},
                      get_jwt_secret(), algorithm=ALGORITHM)


def require_media_read(request: Request, credentials: Optional[HTTPAuthorizationCredentials] = Depends(security_scheme)):
    enabled, version = get_auth_state()
    if not enabled:
        return "anonymous"
    if credentials:
        return validate_token_for_auth(credentials.credentials, version)
    cookie = request.cookies.get(MEDIA_COOKIE)
    if cookie:
        return validate_token_for_auth(cookie, version, scope="media")
    raise HTTPException(status_code=401, detail="Authentication required")
