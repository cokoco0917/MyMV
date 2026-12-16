import threading
import time
from typing import Optional
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials

from ..auth import (
    create_access_token,
    hash_secret,
    require_auth,
    security_scheme,
    validate_token_for_auth,
    verify_secret,
)
from ..database import db_session, get_setting, set_setting
from ..schemas import AuthLoginRequest, AuthSetupRequest

router = APIRouter(prefix="/api/auth", tags=["auth"])

# Brute-force protection for the 4-digit PIN: 5 failures per client lock the login
# endpoint for 5 minutes. Kept in memory on purpose (single container, no Redis).
MAX_FAILURES = 5
LOCK_SECONDS = 300
_login_failures: dict[str, dict] = {}
_login_lock = threading.Lock()


def _client_key(request: Request) -> str:
    if request.client and request.client.host:
        return request.client.host
    return "unknown"


def _assert_not_locked(key: str) -> None:
    now = time.time()
    with _login_lock:
        rec = _login_failures.get(key)
        if not rec:
            return
        locked_until = rec.get("locked_until", 0.0)
        if locked_until > now:
            retry = int(locked_until - now) + 1
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"登录失败次数过多，请 {retry} 秒后再试",
                headers={"Retry-After": str(retry)},
            )
        if locked_until and locked_until <= now:
            _login_failures.pop(key, None)


def _record_failure(key: str) -> None:
    now = time.time()
    with _login_lock:
        rec = _login_failures.setdefault(key, {"count": 0, "locked_until": 0.0})
        rec["count"] += 1
        if rec["count"] >= MAX_FAILURES:
            rec["locked_until"] = now + LOCK_SECONDS
            rec["count"] = 0


def _clear_failures(key: str) -> None:
    with _login_lock:
        _login_failures.pop(key, None)


@router.get("/status")
def auth_status(
    credentials: Optional[HTTPAuthorizationCredentials] = Depends(security_scheme),
):
    with db_session() as conn:
        enabled = bool(get_setting(conn, "auth_enabled", False))
        has_password = bool(get_setting(conn, "password_hash"))
        has_pin = bool(get_setting(conn, "pin_hash"))
        current_ver = int(get_setting(conn, "token_version", 1) or 1)

    authenticated = not enabled
    if enabled:
        raw_token = credentials.credentials if credentials else None
        if raw_token:
            try:
                validate_token_for_auth(raw_token, current_ver)
                authenticated = True
            except HTTPException:
                authenticated = False

    return {
        "auth_enabled": enabled,
        "has_password": has_password,
        "has_pin": has_pin,
        "authenticated": authenticated,
    }


@router.post("/login")
def login(req: AuthLoginRequest, request: Request):
    client = _client_key(request)
    _assert_not_locked(client)
    with db_session() as conn:
        enabled = bool(get_setting(conn, "auth_enabled", False))
        if not enabled:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Lock screen is not enabled",
            )

        pw_hash = get_setting(conn, "password_hash")
        pin_hash = get_setting(conn, "pin_hash")
        current_ver = int(get_setting(conn, "token_version", 1) or 1)

    valid = False
    if req.password and pw_hash and verify_secret(req.password, pw_hash):
        valid = True
    elif req.pin and pin_hash and verify_secret(req.pin, pin_hash):
        valid = True

    if not valid:
        _record_failure(client)
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid password or PIN",
        )
    _clear_failures(client)
    return {"access_token": create_access_token("admin", current_ver), "token_type": "bearer"}


@router.post("/setup")
def setup_auth(req: AuthSetupRequest, _user: str = Depends(require_auth)):
    with db_session() as conn:
        current_ver = int(get_setting(conn, "token_version", 1) or 1)
        new_ver = current_ver + 1
        set_setting(conn, "token_version", new_ver)

        if req.auth_enabled:
            pw_hash = get_setting(conn, "password_hash")
            pin_hash = get_setting(conn, "pin_hash")
            new_pw = req.password.strip() if req.password else None
            new_pin = req.pin.strip() if req.pin else None

            if not (new_pw or new_pin or pw_hash or pin_hash):
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail="Please provide a password or PIN to enable lock screen",
                )
            if new_pw:
                set_setting(conn, "password_hash", hash_secret(new_pw))
            if new_pin:
                set_setting(conn, "pin_hash", hash_secret(new_pin))
            set_setting(conn, "auth_enabled", True)
            token = create_access_token("admin", new_ver)
            return {"auth_enabled": True, "access_token": token, "token_type": "bearer"}
        else:
            set_setting(conn, "auth_enabled", False)
            if req.password == "":
                set_setting(conn, "password_hash", None)
            if req.pin == "":
                set_setting(conn, "pin_hash", None)
            return {"auth_enabled": False, "access_token": "", "token_type": "bearer"}
