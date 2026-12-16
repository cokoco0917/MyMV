from pathlib import Path
from fastapi import APIRouter, Depends, HTTPException, Query

from ..auth import require_auth
from ..config import MEDIA_DIR
from ..database import db_session, get_all_settings, get_setting, set_setting
from ..schemas import SettingsUpdateRequest

router = APIRouter(prefix="/api", tags=["settings"])


@router.get("/settings")
def read_settings(_user: str = Depends(require_auth)):
    with db_session() as conn:
        data = get_all_settings(conn)
    # Never expose secret hashes
    data.pop("password_hash", None)
    data.pop("pin_hash", None)
    data["media_dir"] = str(MEDIA_DIR)
    return data


@router.put("/settings")
def update_settings(req: SettingsUpdateRequest, _user: str = Depends(require_auth)):
    with db_session() as conn:
        if req.scan_roots is not None:
            validated_roots = []
            for root in req.scan_roots:
                resolved = Path(root).resolve()
                # Allow MEDIA_DIR or subdirectories under MEDIA_DIR
                if resolved == MEDIA_DIR or MEDIA_DIR in resolved.parents:
                    validated_roots.append(str(resolved))
            set_setting(conn, "scan_roots", validated_roots)

        if req.auto_scan_interval_min is not None:
            set_setting(conn, "auto_scan_interval_min", req.auto_scan_interval_min)

        if req.ui_modules is not None:
            current = get_setting(conn, "ui_modules", {})
            current.update(req.ui_modules)
            set_setting(conn, "ui_modules", current)

        data = get_all_settings(conn)

    data.pop("password_hash", None)
    data.pop("pin_hash", None)
    data["media_dir"] = str(MEDIA_DIR)
    return data


@router.get("/fs/browse")
def browse_media_dirs(
    path: str = Query(default=""),
    _user: str = Depends(require_auth),
):
    """Safely browse directories under MEDIA_DIR (read-only)."""
    if not MEDIA_DIR.exists():
        return {
            "media_dir": str(MEDIA_DIR),
            "current_path": str(MEDIA_DIR),
            "exists": False,
            "directories": [],
        }

    target = Path(path).resolve() if path else MEDIA_DIR
    if target != MEDIA_DIR and MEDIA_DIR not in target.parents:
        raise HTTPException(status_code=403, detail="Access outside MEDIA_DIR is forbidden")

    if not target.exists() or not target.is_dir():
        raise HTTPException(status_code=404, detail="Directory not found")

    dirs = []
    try:
        for entry in sorted(target.iterdir(), key=lambda p: p.name.lower()):
            if entry.is_dir() and not entry.name.startswith("."):
                dirs.append({"name": entry.name, "path": str(entry.resolve())})
    except PermissionError:
        pass

    parent = str(target.parent.resolve()) if target != MEDIA_DIR else None
    return {
        "media_dir": str(MEDIA_DIR),
        "current_path": str(target),
        "parent_path": parent,
        "exists": True,
        "directories": dirs,
    }
