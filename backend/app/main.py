import logging
import threading
import time
from contextlib import asynccontextmanager
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from .config import CORS_ORIGINS, STATIC_DIR, ensure_config_dirs
from .database import db_session, get_setting, init_db
from .routers import auth, backup, jobs, media, series, settings, tags, videos
from .services.ffmpeg_service import start_maintenance_thread
from .services.scanner import scan_library
from .services.tasks import mark_interrupted_jobs, prune_jobs

_stop_event = threading.Event()


class _AccessPathFilter(logging.Filter):
    """Uvicorn's access-log arguments are client, method, target, version and status."""
    def filter(self, record):
        args = record.args
        if isinstance(args, tuple) and len(args) == 5 and isinstance(args[2], str):
            record.args = (*args[:2], args[2].partition("?")[0], *args[3:])
        return True


def _auto_scan_loop() -> None:
    last_run = 0.0
    while not _stop_event.is_set():
        _stop_event.wait(30.0)
        if _stop_event.is_set():
            break
        try:
            with db_session() as conn:
                interval_min = int(get_setting(conn, "auto_scan_interval_min", 0) or 0)
            if interval_min > 0:
                now = time.time()
                if now - last_run >= interval_min * 60:
                    last_run = now
                    scan_library(verify_content=False)
        except Exception:
            pass


def _log_hardware_caps() -> None:
    """Log the encoders that pass a real one-frame encode at startup."""
    try:
        from .services.ffmpeg_service import _has_dri_device, hardware_capabilities

        if _has_dri_device():
            caps = hardware_capabilities()
            logging.getLogger("uvicorn.error").info(
                "Hardware encoders: qsv=%s vaapi=%s device=%s",
                caps["qsv"],
                caps["vaapi"],
                caps["vaapi_device"],
            )
    except Exception:
        pass


@asynccontextmanager
async def lifespan(_app: FastAPI):
    access_log = logging.getLogger("uvicorn.access")
    path_filter = _AccessPathFilter()
    access_log.addFilter(path_filter)
    ensure_config_dirs()
    init_db()
    mark_interrupted_jobs()
    prune_jobs()
    start_maintenance_thread()
    threading.Thread(target=_log_hardware_caps, daemon=True).start()
    from .services.thumbnails import schedule_thumbnail_generation

    schedule_thumbnail_generation()
    t = threading.Thread(target=_auto_scan_loop, daemon=True)
    t.start()
    try:
        yield
    finally:
        _stop_event.set()
        access_log.removeFilter(path_filter)


app = FastAPI(
    title="MyMV API",
    version="2.4.1",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=CORS_ORIGINS,
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(auth.router)
app.include_router(settings.router)
app.include_router(videos.router)
app.include_router(tags.router)
app.include_router(series.router)
app.include_router(backup.router)
app.include_router(media.router)
app.include_router(jobs.router)


@app.get("/api/health")
def health():
    return {"status": "ok", "version": app.version}


if STATIC_DIR.exists() and (STATIC_DIR / "index.html").exists():
    assets_dir = STATIC_DIR / "assets"
    if assets_dir.exists():
        app.mount("/assets", StaticFiles(directory=str(assets_dir)), name="assets")

    @app.get("/{full_path:path}")
    def serve_spa(full_path: str):
        # Unknown API paths must stay API errors: returning index.html here made a
        # wrong/legacy HLS URL look like HTTP 200 and silently broke playback.
        if full_path == "api" or full_path.startswith("api/"):
            raise HTTPException(status_code=404, detail="Not Found")
        # Strictly serve SPA index.html (prevent arbitrary file read outside STATIC_DIR)
        if full_path in {"favicon.ico", "robots.txt"}:
            candidate = (STATIC_DIR / full_path).resolve()
            if candidate.is_relative_to(STATIC_DIR.resolve()) and candidate.is_file():
                return FileResponse(str(candidate))
        # index.html 必须每次校验：否则手机会一直用旧的 assets 引用，功能更新看不到
        return FileResponse(
            str(STATIC_DIR / "index.html"),
            headers={"Cache-Control": "no-cache, must-revalidate"},
        )
