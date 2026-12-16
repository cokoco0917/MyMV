import os
from pathlib import Path


def _resolve_dir(env_key: str, default_path: str) -> Path:
    val = os.environ.get(env_key, default_path)
    return Path(val).resolve()


MEDIA_DIR: Path = _resolve_dir("MEDIA_DIR", "/media")
CONFIG_DIR: Path = _resolve_dir("CONFIG_DIR", "/config")
SERIES_COVER_DIR: Path = _resolve_dir(
    "SERIES_COVER_DIR", str(MEDIA_DIR / "series_covers")
)

COVERS_DIR: Path = CONFIG_DIR / "covers"
CACHE_DIR: Path = CONFIG_DIR / "cache"
TRANSCODE_DIR: Path = CACHE_DIR / "transcode"
THUMBS_DIR: Path = CONFIG_DIR / "thumbs"
DB_PATH: Path = CONFIG_DIR / "media.db"
SECRET_FILE: Path = CONFIG_DIR / ".jwt_secret"

# 0 disables the quota. Keep it above the size of the active sessions.
TRANSCODE_CACHE_MAX_GB = float(os.environ.get("TRANSCODE_CACHE_MAX_GB", "10") or 0)

STATIC_DIR: Path = Path(__file__).resolve().parent.parent / "static"

# Comma-separated allowlist. Same-origin WebUI needs no CORS entry; the dev
# server origins are the defaults. Set CORS_ORIGINS=* only for a trusted setup.
CORS_ORIGINS = [
    origin.strip()
    for origin in os.environ.get(
        "CORS_ORIGINS", "http://localhost:5173,http://127.0.0.1:5173"
    ).split(",")
    if origin.strip()
]

VIDEO_EXTENSIONS = {".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".ts", ".flv", ".wmv"}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}
COVER_PRIORITY_NAMES = ("cover", "poster", "folder", "thumb")


def ensure_config_dirs() -> None:
    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
    COVERS_DIR.mkdir(parents=True, exist_ok=True)
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    TRANSCODE_DIR.mkdir(parents=True, exist_ok=True)
    THUMBS_DIR.mkdir(parents=True, exist_ok=True)


def is_within_dir(target: Path, base: Path) -> bool:
    """Return True iff target resolves inside base (prevents symlink escape)."""
    try:
        return target.resolve().is_relative_to(base.resolve())
    except (OSError, ValueError):
        return False


def get_jwt_secret() -> str:
    env_secret = os.environ.get("JWT_SECRET")
    if env_secret:
        return env_secret
    ensure_config_dirs()
    if SECRET_FILE.exists():
        return SECRET_FILE.read_text(encoding="utf-8").strip()
    import secrets
    secret = secrets.token_urlsafe(48)
    SECRET_FILE.write_text(secret, encoding="utf-8")
    return secret
