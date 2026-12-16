from datetime import datetime, timezone
import shutil
import threading
import time
from pathlib import Path
from typing import Optional
from fastapi import APIRouter, Depends, HTTPException, Query

from ..auth import require_auth
from ..config import COVERS_DIR, MEDIA_DIR, THUMBS_DIR, TRANSCODE_DIR, is_within_dir
from ..database import db_session, get_setting
from ..schemas import (
    BatchTagRequest,
    ReleaseDateUpdate,
    HotspotCreateRequest,
    HotspotUpdateRequest,
    SetFrameCoverRequest,
    VideoProgressRequest,
)
from ..services.ffmpeg_service import (
    extract_frame,
    has_qsv_support,
    has_vaapi_support,
    needs_remux_or_transcode,
)
from ..services.scanner import get_scan_status, scan_library

router = APIRouter(prefix="/api", tags=["videos"])


def _enrich_videos(conn, rows) -> list[dict]:
    if not rows:
        return []
    video_ids = [r["id"] for r in rows]
    placeholders = ",".join("?" for _ in video_ids)

    tag_rows = conn.execute(
        f"""
        SELECT vt.video_id, t.id, t.name, t.color, t.sort_order
        FROM video_tags vt
        JOIN tags t ON t.id = vt.tag_id
        WHERE vt.video_id IN ({placeholders})
        ORDER BY t.sort_order ASC, t.id ASC
        """,
        video_ids,
    ).fetchall()

    tags_map: dict[int, list[dict]] = {vid: [] for vid in video_ids}
    for tr in tag_rows:
        tags_map[tr["video_id"]].append(
            {
                "id": tr["id"],
                "name": tr["name"],
                "color": tr["color"],
                "sort_order": tr["sort_order"],
            }
        )

    hs_rows = conn.execute(
        f"""
        SELECT id, video_id, timestamp_sec, label
        FROM hotspots
        WHERE video_id IN ({placeholders})
        ORDER BY timestamp_sec ASC
        """,
        video_ids,
    ).fetchall()

    hs_map: dict[int, list[dict]] = {vid: [] for vid in video_ids}
    for hr in hs_rows:
        hs_map[hr["video_id"]].append(
            {
                "id": hr["id"],
                "timestamp_sec": hr["timestamp_sec"],
                "label": hr["label"],
            }
        )

    result = []
    for r in rows:
        item = dict(r)
        item["tags"] = tags_map.get(r["id"], [])
        item["hotspots"] = hs_map.get(r["id"], [])
        item["has_cover"] = bool(r["cover_path"])
        item["needs_remux"] = needs_remux_or_transcode(
            r["video_path"], r["video_codec"], r["audio_codec"]
        )
        result.append(item)
    return result


def _filter_clause(
    q: str = "",
    tag_ids: Optional[str] = None,
    match_mode: str = "and",
    untagged: bool = False,
    include_missing: bool = False,
) -> tuple[str, list]:
    sql = " WHERE 1=1"
    params: list = []

    if not include_missing:
        sql += " AND is_missing = 0"

    if q.strip():
        sql += " AND LOWER(title) LIKE ?"
        params.append(f"%{q.strip().lower()}%")

    if untagged:
        sql += " AND id NOT IN (SELECT DISTINCT video_id FROM video_tags)"
    elif tag_ids:
        parsed_ids = [int(x) for x in tag_ids.split(",") if x.strip().isdigit()]
        if parsed_ids:
            placeholders = ",".join("?" for _ in parsed_ids)
            if match_mode == "or":
                sql += f" AND id IN (SELECT DISTINCT video_id FROM video_tags WHERE tag_id IN ({placeholders}))"
                params.extend(parsed_ids)
            else:
                sql += f"""
                    AND id IN (
                        SELECT video_id FROM video_tags
                        WHERE tag_id IN ({placeholders})
                        GROUP BY video_id
                        HAVING COUNT(DISTINCT tag_id) = ?
                    )
                """
                params.extend(parsed_ids)
                params.append(len(parsed_ids))
    return sql, params


def _order_clause(conn, sort, direction, tier, seed):
    order = "DESC" if direction == "desc" else "ASC"
    if sort == "random":
        import hashlib

        conn.create_function("shuffle_key", 2, lambda seed, id_: hashlib.md5(
            f"{seed}:{id_}".encode()).hexdigest(), deterministic=True)
        return "shuffle_key(?, id), id", [seed]
    if sort == "title":
        column = "sort_pinyin" if tier == "full" else "sort_initials"
        key = f"COALESCE(NULLIF({column}, ''), LOWER(title))"
        if tier == "prefix":
            from ..services.sortkeys import build_sort_keys, prefix_key
            conn.create_function("title_prefix", 2, lambda initials, title: prefix_key(
                initials or build_sort_keys(title)[0], title), deterministic=True)
            key = "title_prefix(sort_initials, title)"
        return f"{key} {order}, id {order}", []
    if sort == "release_date":
        # Missing dates come last and retain ascending ID order in both directions.
        return (f"NULLIF(release_date, '') IS NULL, NULLIF(release_date, '') {order}, "
                f"CASE WHEN COALESCE(release_date, '') != '' THEN id END {order}, id"), []
    return f"id {order}", []


def _query_filtered_videos(
    conn,
    q: str = "",
    tag_ids: Optional[str] = None,
    match_mode: str = "and",
    untagged: bool = False,
    include_missing: bool = False,
    limit: Optional[int] = None,
    offset: int = 0,
    sort: str = "recent",
    direction: str = "desc",
    sort_tier: str = "initials",
    seed: int = 0,
):
    where, params = _filter_clause(q, tag_ids, match_mode, untagged, include_missing)
    order, sort_params = _order_clause(conn, sort, direction, sort_tier, seed)
    return conn.execute(
        f"SELECT * FROM videos{where} ORDER BY {order} LIMIT ? OFFSET ?",
        [*params, *sort_params, -1 if limit is None else limit, offset],
    ).fetchall()


@router.get("/videos/ids")
def filtered_ids(
    q: str = "", tag_ids: Optional[str] = None, match_mode: str = Query("and", pattern="^(and|or)$"),
    untagged: bool = False, _user: str = Depends(require_auth),
):
    where, params = _filter_clause(q, tag_ids, match_mode, untagged)
    with db_session() as conn:
        return [row["id"] for row in conn.execute(f"SELECT id FROM videos{where} ORDER BY id", params)]


@router.get("/videos")
def list_videos(
    q: str = Query(default=""),
    tag_ids: Optional[str] = Query(default=None),
    match_mode: str = Query(default="and", pattern="^(and|or)$"),
    untagged: bool = Query(default=False),
    include_missing: bool = Query(default=False),
    limit: Optional[int] = Query(default=None, ge=1, le=5000),
    offset: int = Query(default=0, ge=0),
    sort: str = Query(default="recent", pattern="^(recent|title|release_date|random)$"),
    direction: str = Query(default="desc", pattern="^(asc|desc)$"),
    sort_tier: str = Query(default="initials", pattern="^(initials|full|prefix)$"),
    seed: int = Query(default=0),
    _user: str = Depends(require_auth),
):
    where, params = _filter_clause(q, tag_ids, match_mode, untagged, include_missing)
    with db_session() as conn:
        conn.execute("BEGIN")
        total = conn.execute(f"SELECT COUNT(*) AS n FROM videos{where}", params).fetchone()["n"]
        rows = _query_filtered_videos(
            conn,
            q,
            tag_ids,
            match_mode,
            untagged,
            include_missing,
            limit,
            offset,
            sort,
            direction,
            sort_tier,
            seed,
        )
        items = _enrich_videos(conn, rows)
    return {"items": items, "total": total, "offset": offset, "limit": limit}


@router.get("/videos/random")
def random_video(
    q: str = Query(default=""),
    tag_ids: Optional[str] = Query(default=None),
    match_mode: str = Query(default="and", pattern="^(and|or)$"),
    untagged: bool = Query(default=False),
    _user: str = Depends(require_auth),
):
    with db_session() as conn:
        rows = _query_filtered_videos(
            conn,
            q,
            tag_ids,
            match_mode,
            untagged,
            False,
            limit=1,
            sort="random",
            seed=int(time.time() * 1000) % 1000000007,
        )
        if not rows:
            raise HTTPException(status_code=404, detail="No matching videos found")
        enriched = _enrich_videos(conn, [rows[0]])[0]
    return enriched


@router.post("/videos/scan")
def trigger_scan(_user: str = Depends(require_auth)):
    with db_session() as conn:
        roots = get_setting(conn, "scan_roots", [])
    if not roots:
        status = get_scan_status()
        status["error"] = "未配置扫描目录，请先在设置中添加扫描根目录"
        return {"started": False, "reason": "no_scan_roots", "status": status}
    status = get_scan_status()
    if status["running"]:
        return {"started": False, "status": status}
    t = threading.Thread(target=scan_library, daemon=True)
    t.start()
    return {"started": True, "status": get_scan_status()}


@router.get("/videos/scan/status")
def scan_status(_user: str = Depends(require_auth)):
    return get_scan_status()


# Older databases may contain missing flags written while a NAS mount was down.
def _prunable_video_ids(conn) -> list[int]:
    roots = set(map(Path, get_setting(conn, "scan_roots", [])))
    roots.difference_update(map(Path, get_scan_status()["skipped_roots"]))
    available = {}
    ids = []
    for row in conn.execute("SELECT id, folder_path, video_path FROM videos WHERE is_missing = 1"):
        root = Path(row["folder_path"]).parent
        if root not in roots:
            continue
        if root not in available:
            try:
                available[root] = is_within_dir(root, MEDIA_DIR) and next(root.iterdir(), None) is not None
            except OSError:
                available[root] = False
        if available[root]:
            path = Path(row["video_path"])
            if not is_within_dir(path, root):
                continue
            try:
                path.stat()
            except FileNotFoundError:
                ids.append(row["id"])
            except OSError:
                continue
    return ids


@router.get("/videos/missing/count")
def missing_videos_count(_user: str = Depends(require_auth)):
    with db_session() as conn:
        count = len(_prunable_video_ids(conn))
    return {"count": count}


@router.post("/videos/prune-missing")
def prune_missing_videos(_user: str = Depends(require_auth)):
    """Explicitly remove DB rows for videos that disappeared from the media tree.

    The NAS files are never touched here (they are already gone). Only generated
    artifacts inside CONFIG_DIR are removed. This is intentionally a manual call;
    scanning itself only flips ``is_missing``.
    """
    with db_session() as conn:
        conn.execute("BEGIN IMMEDIATE")
        video_ids = _prunable_video_ids(conn)
        for vid in video_ids:
            cover = COVERS_DIR / f"video_{vid}_custom.jpg"
            if is_within_dir(cover, COVERS_DIR):
                cover.unlink(missing_ok=True)
            for cache in TRANSCODE_DIR.glob(f"{vid}_*"):
                if cache.is_dir() and is_within_dir(cache, TRANSCODE_DIR):
                    shutil.rmtree(cache, ignore_errors=True)
            for thumb in THUMBS_DIR.glob(f"{vid}.*"):
                if thumb.is_file() and is_within_dir(thumb, THUMBS_DIR):
                    thumb.unlink(missing_ok=True)
        if video_ids:
            placeholders = ",".join("?" for _ in video_ids)
            conn.execute(
                f"DELETE FROM videos WHERE id IN ({placeholders})", video_ids
            )
    return {"ok": True, "deleted": len(video_ids)}


@router.get("/videos/{video_id}")
def get_video(video_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        row = conn.execute("SELECT * FROM videos WHERE id = ?", (video_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Video not found")
        item = _enrich_videos(conn, [row])[0]
    item["qsv_available"] = has_qsv_support()
    item["vaapi_available"] = has_vaapi_support()
    item["hw_available"] = item["qsv_available"] or item["vaapi_available"]
    return item


@router.put("/videos/{video_id}/progress")
def update_progress(
    video_id: int,
    req: VideoProgressRequest,
    _user: str = Depends(require_auth),
):
    with db_session() as conn:
        row = conn.execute("SELECT duration FROM videos WHERE id = ?", (video_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Video not found")
        value = float(req.watch_progress)
        known_duration = float(row["duration"] or 0.0)
        if known_duration > 0:
            value = min(value, known_duration)
        conn.execute(
            """
            UPDATE videos
            SET watch_progress = ?, last_watched_at = ?
            WHERE id = ?
            """,
            (value, datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S.%f") if value else None, video_id),
        )
    return {"ok": True, "watch_progress": value}


@router.post("/videos/{video_id}/cover")
def set_frame_as_cover(
    video_id: int,
    req: SetFrameCoverRequest,
    _user: str = Depends(require_auth),
):
    from pathlib import Path

    with db_session() as conn:
        row = conn.execute(
            "SELECT id, fingerprint, video_path FROM videos WHERE id = ? AND is_missing = 0", (video_id,)
        ).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Video not found")

    video_file = Path(row["video_path"])
    if not is_within_dir(video_file, MEDIA_DIR):
        raise HTTPException(status_code=403, detail="Video path outside MEDIA_DIR")

    output_path = COVERS_DIR / f"video_{video_id}_custom.jpg"
    ok = extract_frame(str(video_file), req.timestamp_sec, output_path)
    if not ok:
        raise HTTPException(status_code=500, detail="Failed to extract frame with FFmpeg")

    with db_session() as conn:
        conn.execute(
            """
            UPDATE videos
            SET cover_path = ?, cover_source = 'custom', updated_at = datetime('now')
            WHERE id = ?
            """,
            (str(output_path), video_id),
        )
    return {"ok": True, "cover_source": "custom"}


@router.post("/videos/{video_id}/tags/{tag_id}")
def attach_tag(video_id: int, tag_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        if not conn.execute("SELECT 1 FROM videos WHERE id = ?", (video_id,)).fetchone():
            raise HTTPException(status_code=404, detail="Video not found")
        if not conn.execute("SELECT 1 FROM tags WHERE id = ?", (tag_id,)).fetchone():
            raise HTTPException(status_code=404, detail="Tag not found")
        conn.execute(
            "INSERT OR IGNORE INTO video_tags (video_id, tag_id) VALUES (?, ?)",
            (video_id, tag_id),
        )
    return {"ok": True}


@router.delete("/videos/{video_id}/tags/{tag_id}")
def detach_tag(video_id: int, tag_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        if not conn.execute("SELECT 1 FROM videos WHERE id = ?", (video_id,)).fetchone():
            raise HTTPException(status_code=404, detail="Video not found")
        conn.execute(
            "DELETE FROM video_tags WHERE video_id = ? AND tag_id = ?",
            (video_id, tag_id),
        )
    return {"ok": True}


@router.put("/videos/{video_id}/release-date")
def update_release_date(video_id: int, req: ReleaseDateUpdate, _user: str = Depends(require_auth)):
    """Write a release date with an optimistic-lock check and a source marker.

    Manual edits set ``source='manual'`` and lock the field by default, so a later
    NAS AI batch can never overwrite a value a person decided. AI writes are
    accepted only while the field is still empty and unlocked.
    """
    with db_session() as conn:
        row = conn.execute(
            "SELECT release_date, release_date_source, release_date_locked FROM videos WHERE id = ?",
            (video_id,),
        ).fetchone()
        if row is None:
            raise HTTPException(404, "Video not found")

        current = row["release_date"]
        if current != req.expected_release_date:
            raise HTTPException(409, "发布日期已修改，请重新读取后再保存")

        if req.source == "ai":
            if row["release_date_locked"]:
                raise HTTPException(409, "该片日期已人工锁定，AI 不得覆盖")
            if current:
                raise HTTPException(409, "该片已有发布日期，AI 只补未知项")

        source = "manual" if req.source == "manual" else "ai"
        locked = req.locked if req.locked is not None else (source == "manual")

        conn.execute(
            """
            UPDATE videos
            SET release_date = ?, release_date_source = ?, release_date_locked = ?,
                updated_at = datetime('now')
            WHERE id = ?
            """,
            (req.release_date, source, 1 if locked else 0, video_id),
        )
    return {
        "id": video_id,
        "release_date": req.release_date,
        "release_date_source": source,
        "release_date_locked": bool(locked),
    }



@router.post("/videos/batch-tags")
def batch_tags(req: BatchTagRequest, _user: str = Depends(require_auth)):
    if not req.video_ids:
        return {"ok": True, "affected": 0}

    with db_session() as conn:
        existing = {
            r["id"]
            for r in conn.execute(
                f"SELECT id FROM videos WHERE id IN ({','.join('?' for _ in req.video_ids)})",
                req.video_ids,
            ).fetchall()
        }
        missing = [vid for vid in req.video_ids if vid not in existing]
        if missing:
            raise HTTPException(status_code=404, detail=f"Video not found: {missing[:5]}")
        if req.action in {"add", "set"} and req.tag_ids:
            known = {
                r["id"]
                for r in conn.execute(
                    f"SELECT id FROM tags WHERE id IN ({','.join('?' for _ in req.tag_ids)})",
                    req.tag_ids,
                ).fetchall()
            }
            unknown = [tid for tid in req.tag_ids if tid not in known]
            if unknown:
                raise HTTPException(status_code=404, detail=f"Tag not found: {unknown[:5]}")
        if req.action == "set":
            placeholders = ",".join("?" for _ in req.video_ids)
            conn.execute(f"DELETE FROM video_tags WHERE video_id IN ({placeholders})", req.video_ids)
            for vid in req.video_ids:
                for tid in req.tag_ids:
                    conn.execute(
                        "INSERT OR IGNORE INTO video_tags (video_id, tag_id) VALUES (?, ?)",
                        (vid, tid),
                    )
        elif req.action == "add":
            for vid in req.video_ids:
                for tid in req.tag_ids:
                    conn.execute(
                        "INSERT OR IGNORE INTO video_tags (video_id, tag_id) VALUES (?, ?)",
                        (vid, tid),
                    )
        elif req.action == "remove":
            for vid in req.video_ids:
                for tid in req.tag_ids:
                    conn.execute(
                        "DELETE FROM video_tags WHERE video_id = ? AND tag_id = ?",
                        (vid, tid),
                    )
    return {"ok": True, "affected": len(req.video_ids)}


@router.post("/videos/{video_id}/hotspots")
def create_hotspot(
    video_id: int,
    req: HotspotCreateRequest,
    _user: str = Depends(require_auth),
):
    with db_session() as conn:
        exists = conn.execute("SELECT 1 FROM videos WHERE id = ?", (video_id,)).fetchone()
        if not exists:
            raise HTTPException(status_code=404, detail="Video not found")
        cur = conn.execute(
            "INSERT INTO hotspots (video_id, timestamp_sec, label) VALUES (?, ?, ?)",
            (video_id, req.timestamp_sec, req.label.strip()),
        )
        hid = cur.lastrowid
    return {"id": hid, "video_id": video_id, "timestamp_sec": req.timestamp_sec, "label": req.label.strip()}


@router.put("/hotspots/{hotspot_id}")
def update_hotspot(
    hotspot_id: int,
    req: HotspotUpdateRequest,
    _user: str = Depends(require_auth),
):
    with db_session() as conn:
        row = conn.execute("SELECT * FROM hotspots WHERE id = ?", (hotspot_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Hotspot not found")
        label = req.label.strip() if req.label is not None else row["label"]
        ts = req.timestamp_sec if req.timestamp_sec is not None else row["timestamp_sec"]
        conn.execute(
            "UPDATE hotspots SET label = ?, timestamp_sec = ? WHERE id = ?",
            (label, ts, hotspot_id),
        )
    return {"id": hotspot_id, "timestamp_sec": ts, "label": label}


@router.delete("/hotspots/{hotspot_id}")
def delete_hotspot(hotspot_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        conn.execute("DELETE FROM hotspots WHERE id = ?", (hotspot_id,))
    return {"ok": True}
