"""Lazy/background sprite sheets for the player progress bar.

One bounded JPEG covers the entire video. The background worker runs after
startup and scans, independently of playback.
"""

import json
import logging
import math
import subprocess
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

from ..config import THUMBS_DIR
from ..database import db_session
from .ffmpeg_service import ffmpeg_exists
from .tasks import TaskRun

THUMB_VERSION = 2
MAX_ROWS = 40  # 1600 × 3600, below a 4096px texture limit on mobile.
INTERVAL_SEC = 30
COLUMNS = 10
THUMB_WIDTH = 160
THUMB_HEIGHT = 90
THUMB_QUALITY = 5

_log = logging.getLogger("uvicorn.error")
_worker_lock = threading.Lock()
_worker: Optional[threading.Thread] = None
_rescan_requested = False
_status_lock = threading.Lock()
_status = {
    "running": False,
    "total": 0,
    "processed": 0,
    "succeeded": 0,
    "failed": 0,
    "current_video_id": None,
    "started_at": None,
    "finished_at": None,
    "last_error": None,
    "task_id": None,
}


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def get_thumb_status() -> dict:
    with _status_lock:
        return dict(_status)


def _sprite_path(video_id: int) -> Path:
    return THUMBS_DIR / f"{video_id}.jpg"


def _meta_path(video_id: int) -> Path:
    return THUMBS_DIR / f"{video_id}.json"


def _layout(duration: float) -> tuple[int, int, int]:
    interval = max(INTERVAL_SEC, math.ceil(duration / (COLUMNS * MAX_ROWS)))
    count = max(1, math.ceil(duration / interval))
    return interval, count, math.ceil(count / COLUMNS)


def get_thumb_info(video_id: int) -> Optional[dict]:
    meta_path = _meta_path(video_id)
    sprite = _sprite_path(video_id)
    if not meta_path.is_file() or not sprite.is_file():
        return None
    try:
        data = json.loads(meta_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("video_id") != video_id:
        return None
    try:
        duration = float(data["duration"])
        if not math.isfinite(duration) or duration < 0 or not sprite.stat().st_size:
            return None
        interval, count, rows = _layout(duration)
        if not math.isfinite(float(data["source_mtime"])):
            return None
    except (OSError, KeyError, TypeError, ValueError, OverflowError):
        return None
    version = data.get("version", 1)
    if version == 1:
        # Old fps rounded to nearest. A short final interval was left black.
        if interval != INTERVAL_SEC or 0 < duration % interval < interval / 2:
            return None
    elif version != THUMB_VERSION:
        return None
    expected = dict(interval=interval, count=count, rows=rows, cols=COLUMNS,
                    thumb_width=THUMB_WIDTH, thumb_height=THUMB_HEIGHT)
    if any(data.get(k) != v for k, v in expected.items()):
        return None
    return data


def _write_meta(video_id: int, data: dict) -> None:
    meta_path = _meta_path(video_id)
    tmp = meta_path.with_suffix(".json.part")
    tmp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    tmp.replace(meta_path)


def ensure_thumbnail(
    video_id: int, video_path: str, duration: float, mtime: float
) -> Optional[dict]:
    """Generate the sprite if absent or the source file changed."""
    duration = float(duration or 0.0)
    if not math.isfinite(duration) or duration < 0:
        return None
    existing = get_thumb_info(video_id)
    if (existing and abs(float(existing["source_mtime"]) - mtime) < 1e-6
            and float(existing["duration"]) == duration):
        return existing
    if not ffmpeg_exists():
        return None
    source = Path(video_path)
    if not source.is_file():
        return None

    interval, count, rows = _layout(duration)
    THUMBS_DIR.mkdir(parents=True, exist_ok=True)
    sprite = _sprite_path(video_id)
    tmp = sprite.with_suffix(".jpg.part")
    vf = (
        # A final keyframe at 28s must still feed the 30s sample of a 31s video.
        f"tpad=stop_mode=clone:stop_duration={interval},"
        f"fps=1/{interval}:start_time=0:round=up,scale={THUMB_WIDTH}:{THUMB_HEIGHT}:force_original_aspect_ratio=decrease,"
        f"pad={THUMB_WIDTH}:{THUMB_HEIGHT}:(ow-iw)/2:(oh-ih)/2,"
        # If keyframes are farther apart than the grid, fill only the remaining cells.
        f"tpad=stop_mode=clone:stop={count - 1},tile={COLUMNS}x{rows}:nb_frames={count}"
    )
    cmd = [
        "ffmpeg",
        "-hide_banner",
        "-loglevel",
        "error",
        "-nostdin",
        # Decoder option: skip inter frames before fps selects timeline samples.
        "-skip_frame", "nokey",
        "-i",
        str(source),
        "-map", "0:V:0",
        "-vf",
        vf,
        "-frames:v",
        "1",
        "-c:v", "mjpeg",
        "-q:v",
        str(THUMB_QUALITY),
        "-f",
        "image2",
        "-y",
        str(tmp),
    ]
    timeout = max(300, min(1800, math.ceil(duration / 2)))
    started = time.monotonic()
    try:
        result = subprocess.run(cmd, capture_output=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as exc:
        tmp.unlink(missing_ok=True)
        _log.warning("Thumbnail generation failed for video %s: %s", video_id, exc)
        return None
    if result.returncode != 0 or not tmp.is_file() or not tmp.stat().st_size:
        _log.warning(
            "Thumbnail generation failed for video %s (rc=%s): %s",
            video_id,
            result.returncode,
            result.stderr.decode("utf-8", "replace")[-500:],
        )
        tmp.unlink(missing_ok=True)
        return None
    tmp.replace(sprite)
    data = {
        "video_id": video_id,
        "version": THUMB_VERSION,
        "interval": interval,
        "cols": COLUMNS,
        "rows": rows,
        "thumb_width": THUMB_WIDTH,
        "thumb_height": THUMB_HEIGHT,
        "count": count,
        "source_mtime": mtime,
        "duration": duration,
    }
    _write_meta(video_id, data)
    _log.info("Thumbnail generated for video %s: %d samples in %.1fs",
              video_id, count, time.monotonic() - started)
    return data


def _generate_all() -> None:
    task_id: Optional[int] = None
    run: Optional[TaskRun] = None
    try:
        with db_session() as conn:
            rows = conn.execute(
                "SELECT id, video_path, duration, video_mtime FROM videos "
                "WHERE is_missing = 0 ORDER BY id"
            ).fetchall()
        run = TaskRun("thumbnails", total=len(rows))
        task_id = run.id
        last_flush = time.monotonic()
        with _status_lock:
            _status.update(
                running=True,
                total=len(rows),
                processed=0,
                succeeded=0,
                failed=0,
                current_video_id=None,
                started_at=_now(),
                finished_at=None,
                last_error=None,
                task_id=task_id,
            )
        for row in rows:
            with _status_lock:
                _status["current_video_id"] = row["id"]
            try:
                info = ensure_thumbnail(
                    row["id"],
                    row["video_path"],
                    float(row["duration"] or 0.0),
                    float(row["video_mtime"] or 0.0),
                )
            except (OSError, ValueError, TypeError, OverflowError):
                _log.exception("Thumbnail failed for video %s", row["id"])
                info = None
            with _status_lock:
                _status["processed"] += 1
                _status["current_video_id"] = None
                if info is not None:
                    _status["succeeded"] += 1
                else:
                    _status["failed"] += 1
                    _status["last_error"] = f"video {row['id']}"
                processed = _status["processed"]
                succeeded = _status["succeeded"]
                failed = _status["failed"]
            now = time.monotonic()
            if now - last_flush >= 3 or processed == len(rows):
                run.update(processed=processed, succeeded=succeeded, failed=failed,
                           current_item=str(row["id"]))
                last_flush = now
        if task_id:
            run.done()
    except Exception as exc:  # noqa: BLE001 - a worker must never kill the app
        _log.warning("Thumbnail worker stopped: %s", exc)
        with _status_lock:
            _status["last_error"] = str(exc)
            counts = {name: _status[name] for name in ("processed", "succeeded", "failed")}
        if run is not None:
            run.update(**counts)
            run.fail(str(exc))
    finally:
        with _status_lock:
            _status["running"] = False
            _status["current_video_id"] = None
            _status["finished_at"] = _now()


def _run_worker() -> None:
    global _worker, _rescan_requested
    while True:
        _generate_all()
        with _worker_lock:
            if not _rescan_requested:
                _worker = None
                return
            _rescan_requested = False


def schedule_thumbnail_generation(*, after_scan: bool = False) -> None:
    global _worker, _rescan_requested
    with _worker_lock:
        if _worker is not None and _worker.is_alive():
            # A scan can commit new videos after the worker took its snapshot.
            # Collapse concurrent scans into one follow-up pass. Reads never queue one.
            if after_scan:
                _rescan_requested = True
            return
        _worker = threading.Thread(target=_run_worker, daemon=True)
        _worker.start()
