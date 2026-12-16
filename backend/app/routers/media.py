import mimetypes
import re
from pathlib import Path
from typing import Annotated, Optional

from fastapi import APIRouter, Depends, Header, HTTPException, Query, Request
from fastapi.responses import FileResponse, Response, StreamingResponse
from fastapi.security import HTTPAuthorizationCredentials

from ..auth import (MEDIA_COOKIE, MEDIA_TTL_SECONDS, media_cookie_for, require_auth,
                    require_media_read, security_scheme)
from ..config import COVERS_DIR, MEDIA_DIR, THUMBS_DIR, TRANSCODE_DIR, is_within_dir
from ..database import db_session
from ..services.ffmpeg_service import (
    HLS_QUALITIES,
    TranscodeBusy,
    transcode_cache,
    session_key,
    start_hls_stream,
    stop_hls_session,
    touch_hls_session,
)
from ..services.series_covers import find_series_cover
from ..services.thumbnails import get_thumb_info, get_thumb_status, schedule_thumbnail_generation

router = APIRouter(prefix="/api/media", tags=["media"])

CHUNK_SIZE = 1024 * 1024  # 1MB chunks for Range streaming
_RANGE_RE = re.compile(r"^\s*(\d*)\s*-\s*(\d*)\s*$")
MAX_RANGES = 16
ViewerLease = Annotated[str, Query(pattern=r"^(?:[a-f0-9]{32})?$")]


@router.get("/transcode-cache")
def cache_status(_user: str = Depends(require_auth)):
    return transcode_cache()


@router.delete("/transcode-cache")
def clear_idle_cache(_user: str = Depends(require_auth)):
    return transcode_cache(clear=True)


@router.post("/session")
def refresh_media_session(request: Request, response: Response, user: str = Depends(require_auth),
                          credentials: Optional[HTTPAuthorizationCredentials] = Depends(security_scheme)):
    # Without a Path attribute the browser scopes this to the external media directory,
    # including any prefix added by a reverse proxy.
    if user != "anonymous" and credentials:
        response.set_cookie(MEDIA_COOKIE, media_cookie_for(credentials.credentials),
                            max_age=MEDIA_TTL_SECONDS, path=None, httponly=True,
                            secure=request.url.scheme == "https", samesite="strict")
    response.headers["Cache-Control"] = "no-store"
    return {"ok": True}


@router.get("/cover/{video_id}")
def get_cover(video_id: int, request: Request, _user: str = Depends(require_media_read)):
    with db_session() as conn:
        row = conn.execute("SELECT cover_path FROM videos WHERE id = ?", (video_id,)).fetchone()
    if not row or not row["cover_path"]:
        raise HTTPException(status_code=404, detail="Cover not found")
    cover_file = Path(row["cover_path"])
    if not (is_within_dir(cover_file, MEDIA_DIR) or is_within_dir(cover_file, COVERS_DIR)):
        raise HTTPException(status_code=403, detail="Cover path outside allowed directories")
    if not cover_file.exists():
        raise HTTPException(status_code=404, detail="Cover file missing")

    stat = cover_file.stat()
    etag = f'"{int(stat.st_mtime)}-{stat.st_size}"'
    if request.headers.get("if-none-match") == etag:
        return Response(status_code=304, headers={"ETag": etag, "Cache-Control": "no-cache"})
    return FileResponse(
        path=str(cover_file),
        headers={"Cache-Control": "no-cache", "ETag": etag},
    )


@router.get("/series-cover/{series_id}")
def get_series_cover(series_id: int, request: Request, _user: str = Depends(require_media_read)):
    """Custom image by series name, falling back to the first episode cover."""
    with db_session() as conn:
        series = conn.execute(
            "SELECT id, name FROM series WHERE id = ?", (series_id,)
        ).fetchone()
        if not series:
            raise HTTPException(status_code=404, detail="Series not found")

        target = find_series_cover(series["name"])
        if target is None:
            row = conn.execute(
                """
                SELECT cover_path FROM videos
                WHERE series_id = ? AND cover_path IS NOT NULL AND is_missing = 0
                ORDER BY COALESCE(season_number, 1),
                         COALESCE(episode_number, 999999), id
                LIMIT 1
                """,
                (series_id,),
            ).fetchone()
            if not row or not row["cover_path"]:
                raise HTTPException(status_code=404, detail="Series cover not found")
            target = Path(row["cover_path"])
            if not (
                is_within_dir(target, MEDIA_DIR) or is_within_dir(target, COVERS_DIR)
            ):
                raise HTTPException(status_code=403, detail="Cover path outside allowed directories")

    if not target.is_file():
        raise HTTPException(status_code=404, detail="Series cover not found")

    stat = target.stat()
    etag = f'"{int(stat.st_mtime)}-{stat.st_size}"'
    if request.headers.get("if-none-match") == etag:
        return Response(status_code=304, headers={"ETag": etag, "Cache-Control": "no-cache"})
    return FileResponse(
        path=str(target),
        headers={"Cache-Control": "no-cache", "ETag": etag},
    )


@router.get("/thumbs/status")
def thumb_status(_user: str = Depends(require_auth)):
    """Progress of the background sprite worker, for admin UI/observability."""
    data = get_thumb_status()
    with db_session() as conn:
        data["total_videos"] = conn.execute(
            "SELECT COUNT(*) FROM videos WHERE is_missing = 0"
        ).fetchone()[0]
    data["cached"] = sum(1 for _ in THUMBS_DIR.glob("*.json"))
    return data


@router.get("/thumb-info/{video_id}")
def thumb_info(video_id: int, _user: str = Depends(require_auth), schedule: bool = True):
    """Sprite layout for the player progress preview.

    Returns 404 until the background worker has produced it; clients should just
    keep the plain slider in that case.
    """
    data = get_thumb_info(video_id)
    if data is None:
        if schedule:
            schedule_thumbnail_generation()
        raise HTTPException(status_code=404, detail="Thumbnail not ready")
    return data


@router.get("/thumb-sprite/{video_id}")
def thumb_sprite(video_id: int, request: Request, _user: str = Depends(require_media_read)):
    target = THUMBS_DIR / f"{video_id}.jpg"
    if not target.is_file():
        schedule_thumbnail_generation()
        raise HTTPException(status_code=404, detail="Thumbnail not ready")
    stat = target.stat()
    etag = f'"{int(stat.st_mtime)}-{stat.st_size}"'
    if request.headers.get("if-none-match") == etag:
        return Response(status_code=304, headers={"ETag": etag, "Cache-Control": "no-cache"})
    return FileResponse(
        path=str(target),
        media_type="image/jpeg",
        headers={"Cache-Control": "no-cache", "ETag": etag},
    )


def _file_iterator(path: Path, start: int, end: int):
    with open(path, "rb") as f:
        f.seek(start)
        remaining = end - start + 1
        while remaining > 0:
            read_len = min(CHUNK_SIZE, remaining)
            data = f.read(read_len)
            if not data:
                break
            remaining -= len(data)
            yield data


def _parse_ranges(range_header: str, file_size: int) -> Optional[list[tuple[int, int]]]:
    """Parse a Range header (single or multiple ranges); None means unsatisfiable."""
    if not range_header.lower().startswith("bytes=") or range_header.count(",") >= MAX_RANGES:
        return None
    ranges: list[tuple[int, int]] = []
    for part in range_header[6:].split(","):
        if not part.strip():
            continue
        m = _RANGE_RE.match(part)
        if not m:
            return None
        first, last = m.group(1), m.group(2)
        if (first == "" and last == "") or max(len(first), len(last)) > 20:
            return None
        if first == "":
            suffix = int(last)
            if suffix <= 0:
                return None
            start = max(0, file_size - suffix)
            end = file_size - 1
        else:
            start = int(first)
            end = int(last) if last else file_size - 1
        if start >= file_size or end < start:
            return None
        ranges.append((start, min(end, file_size - 1)))
    return ranges or None


@router.get("/stream/{video_id}")
def stream_video(
    video_id: int,
    range_header: Optional[str] = Header(default=None, alias="Range"),
    _user: str = Depends(require_media_read),
):
    """Direct Play with HTTP 206 support, including multipart/byteranges for multi-range requests."""
    with db_session() as conn:
        row = conn.execute("SELECT video_path FROM videos WHERE id = ? AND is_missing = 0", (video_id,)).fetchone()
    if not row:
        raise HTTPException(status_code=404, detail="Video not found")

    video_file = Path(row["video_path"])
    if not is_within_dir(video_file, MEDIA_DIR):
        raise HTTPException(status_code=403, detail="Video path outside MEDIA_DIR")
    if not video_file.exists():
        raise HTTPException(status_code=404, detail="Source video file missing")

    file_size = video_file.stat().st_size
    content_type, _ = mimetypes.guess_type(str(video_file))
    if not content_type:
        content_type = "video/mp4"

    if not range_header:
        return StreamingResponse(
            _file_iterator(video_file, 0, file_size - 1),
            status_code=200,
            media_type=content_type,
            headers={"Accept-Ranges": "bytes", "Content-Length": str(file_size)},
        )

    ranges = _parse_ranges(range_header, file_size)
    if ranges is None:
        raise HTTPException(
            status_code=416,
            detail="Requested range not satisfiable",
            headers={"Content-Range": f"bytes */{file_size}"},
        )

    if len(ranges) == 1:
        start, end = ranges[0]
        return StreamingResponse(
            _file_iterator(video_file, start, end),
            status_code=206,
            media_type=content_type,
            headers={
                "Content-Range": f"bytes {start}-{end}/{file_size}",
                "Accept-Ranges": "bytes",
                "Content-Length": str(end - start + 1),
            },
        )

    # Multiple ranges: RFC 9110 multipart/byteranges.
    boundary = "mymvbyteranges"

    def part_header(start, end):
        return (
            f"--{boundary}\r\n"
            f"Content-Type: {content_type}\r\n"
            f"Content-Range: bytes {start}-{end}/{file_size}\r\n\r\n"
        ).encode()

    closing = f"--{boundary}--\r\n".encode()

    def multipart_body():
        for start, end in ranges:
            yield part_header(start, end)
            yield from _file_iterator(video_file, start, end)
            yield b"\r\n"
        yield closing

    size = len(closing) + sum(len(part_header(a, b)) + (b - a + 1) + 2 for a, b in ranges)
    return StreamingResponse(
        content=multipart_body(),
        status_code=206,
        media_type=f"multipart/byteranges; boundary={boundary}",
        headers={"Accept-Ranges": "bytes", "Content-Length": str(size)},
    )


def _load_media_row(video_id: int):
    with db_session() as conn:
        row = conn.execute(
            "SELECT video_path, video_codec, duration FROM videos WHERE id = ? AND is_missing = 0", (video_id,)
        ).fetchone()
    if not row:
        raise HTTPException(status_code=404, detail="Video not found")
    video_file = Path(row["video_path"])
    if not is_within_dir(video_file, MEDIA_DIR):
        raise HTTPException(status_code=403, detail="Video path outside MEDIA_DIR")
    if not video_file.exists():
        raise HTTPException(status_code=404, detail="Source video file missing")
    return row, video_file


@router.get("/hls/{video_id}/{quality}/{start}/index.m3u8")
def get_hls_playlist(
    video_id: int,
    quality: str,
    start: int,
    lease: ViewerLease = "",
    _user: str = Depends(require_media_read),
):
    if quality not in HLS_QUALITIES:
        raise HTTPException(status_code=400, detail="Invalid quality preset")
    if start < 0:
        raise HTTPException(status_code=400, detail="Invalid start offset")

    row, video_file = _load_media_row(video_id)
    duration = float(row["duration"] or 0.0)
    if duration > 0 and start >= duration - 0.5:
        raise HTTPException(status_code=400, detail="Start offset beyond video duration")

    try:
        playlist_path = start_hls_stream(
            video_id, str(video_file), quality, row["video_codec"], start=float(start), lease=lease, duration=duration
        )
    except TranscodeBusy as exc:
        raise HTTPException(status_code=429, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc

    content = playlist_path.read_text(encoding="utf-8")
    if lease:
        content = "\n".join(f"{line}?lease={lease}" if line.endswith(".ts") else line
                            for line in content.splitlines()) + "\n"

    return Response(
        content=content,
        media_type="application/vnd.apple.mpegurl",
        headers={"Cache-Control": "no-cache"},
    )


@router.get("/hls/{video_id}/{quality}/index.m3u8")
def get_hls_playlist_from_start(
    video_id: int, quality: str, lease: ViewerLease = "", _user: str = Depends(require_media_read)
):
    """Compatibility route for clients that still use the pre-offset playlist URL."""
    return get_hls_playlist(video_id, quality, start=0, lease=lease, _user=_user)


@router.delete("/hls/{video_id}/{quality}/{start}")
def stop_hls(
    video_id: int,
    quality: str,
    start: int,
    lease: ViewerLease = "",
    _user: str = Depends(require_auth),
):
    """Stop a transcode and delete its segments when the player leaves."""
    if quality not in HLS_QUALITIES:
        raise HTTPException(status_code=400, detail="Invalid quality preset")
    if start < 0:
        raise HTTPException(status_code=400, detail="Invalid start offset")
    stopped = stop_hls_session(video_id, quality, float(start), lease)
    return {"ok": True, "stopped": stopped}


@router.get("/hls/{video_id}/{quality}/{start}/{segment}")
def get_hls_segment(
    video_id: int,
    quality: str,
    start: int,
    segment: str,
    lease: ViewerLease = "",
    _user: str = Depends(require_media_read),
):
    if quality not in HLS_QUALITIES:
        raise HTTPException(status_code=400, detail="Invalid quality preset")
    if not segment.endswith(".ts") or "/" in segment or "\\" in segment:
        raise HTTPException(status_code=400, detail="Invalid segment name")
    if start < 0:
        raise HTTPException(status_code=400, detail="Invalid start offset")

    touch_hls_session(video_id, quality, float(start), lease)
    seg_path = TRANSCODE_DIR / session_key(video_id, quality, float(start)) / segment
    if not is_within_dir(seg_path, TRANSCODE_DIR):
        raise HTTPException(status_code=400, detail="Invalid segment path")
    if not seg_path.exists():
        raise HTTPException(status_code=404, detail="Segment not found")
    return FileResponse(path=str(seg_path), media_type="video/mp2t")


@router.get("/hls/{video_id}/{quality}/{segment}")
def get_hls_segment_from_start(
    video_id: int, quality: str, segment: str, lease: ViewerLease = "", _user: str = Depends(require_media_read)
):
    """Compatibility route for clients that still use the pre-offset segment URL."""
    return get_hls_segment(video_id, quality, start=0, segment=segment, lease=lease, _user=_user)
