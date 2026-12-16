from pathlib import Path
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query

from ..auth import require_auth
from ..services.series_covers import find_series_cover
from ..database import db_session
from ..schemas import (
    EpisodeOrderRequest,
    SeriesAssignRequest,
    SeriesCreateRequest,
    SeriesUpdateRequest,
)
from ..services.episode import parse_episode
from ..services.sortkeys import build_sort_keys

router = APIRouter(prefix="/api/series", tags=["series"])

# Older backups may only have a progress value. Ignore tiny undated offsets.
_PLAYED = "(v.watch_progress > 0 AND (NULLIF(v.last_watched_at, '') IS NOT NULL OR v.watch_progress > 5))"

_EPISODE_ORDER = (
    "ORDER BY COALESCE(v.season_number, 1) ASC, "
    "COALESCE(v.episode_number, 999999) ASC, "
    "COALESCE(v.episode_order, 999999) ASC, v.id ASC"
)


def _name_key(name: str) -> str:
    return (name or "").strip().lower()


def _sort_name(name: str) -> str:
    return build_sort_keys(name)[1]


def _series_row(conn, series_id: int):
    return conn.execute("SELECT * FROM series WHERE id = ?", (series_id,)).fetchone()


def _episode_payload(row, include_paths: bool = False, tags: Optional[list[dict]] = None) -> dict:
    item = {
        "id": row["id"],
        "title": row["title"],
        "season_number": row["season_number"],
        "episode_number": row["episode_number"],
        "episode_order": row["episode_order"],
        "watch_progress": row["watch_progress"],
        "played": bool(row["played"]),
        "duration": row["duration"],
        "width": row["width"],
        "height": row["height"],
        "has_cover": bool(row["cover_path"]),
        "last_watched_at": row["last_watched_at"],
        "release_date": row["release_date"],
        "sort_initials": row["sort_initials"],
        "sort_pinyin": row["sort_pinyin"],
        "tags": tags or [],
    }
    if include_paths:
        item["video_path"] = row["video_path"]
        item["folder_path"] = row["folder_path"]
    return item


def _tags_for_videos(conn, video_ids: list[int]) -> dict[int, list[dict]]:
    """Tags per episode, in the same shape as the video list API."""
    if not video_ids:
        return {}
    placeholders = ",".join("?" for _ in video_ids)
    rows = conn.execute(
        f"""
        SELECT vt.video_id, t.id, t.name, t.color, t.sort_order
        FROM video_tags vt
        JOIN tags t ON t.id = vt.tag_id
        WHERE vt.video_id IN ({placeholders})
        ORDER BY t.sort_order ASC, t.id ASC
        """,
        video_ids,
    ).fetchall()
    result: dict[int, list[dict]] = {}
    for row in rows:
        result.setdefault(row["video_id"], []).append(
            {
                "id": row["id"],
                "name": row["name"],
                "color": row["color"],
                "sort_order": row["sort_order"],
            }
        )
    return result


def _tags_for_series(conn, series_ids: list[int]) -> dict[int, list[dict]]:
    """Virtual-folder tags = union of all non-missing episode tags."""
    if not series_ids:
        return {}
    placeholders = ",".join("?" for _ in series_ids)
    rows = conn.execute(
        f"""
        SELECT v.series_id AS series_id, t.id, t.name, t.color, t.sort_order
        FROM videos v
        JOIN video_tags vt ON vt.video_id = v.id
        JOIN tags t ON t.id = vt.tag_id
        WHERE v.series_id IN ({placeholders}) AND v.is_missing = 0
        ORDER BY t.sort_order ASC, t.id ASC
        """,
        series_ids,
    ).fetchall()
    result: dict[int, dict[int, dict]] = {}
    for row in rows:
        bucket = result.setdefault(row["series_id"], {})
        bucket[row["id"]] = {
            "id": row["id"],
            "name": row["name"],
            "color": row["color"],
            "sort_order": row["sort_order"],
        }
    return {sid: list(bucket.values()) for sid, bucket in result.items()}


@router.get("")
def list_series(q: str = "", tag_ids: Optional[str] = None,
                match_mode: str = Query("and", pattern="^(and|or)$"), untagged: bool = False,
                limit: Optional[int] = Query(None, ge=1, le=5000), offset: int = Query(0, ge=0),
                compact: bool = False, _user: str = Depends(require_auth)):
    where = " WHERE 1=1"
    params = []
    if q.strip():
        where += " AND instr(s.name_key, ?) > 0"
        params.append(q.strip().lower())
    ids = sorted({int(t) for t in (tag_ids or "").split(",") if t.isdecimal()})
    tagged = (" FROM videos v JOIN video_tags vt ON vt.video_id = v.id"
              " WHERE v.series_id = s.id AND v.is_missing = 0")
    if untagged:
        where += f" AND NOT EXISTS (SELECT 1{tagged})"
    elif ids:
        tagged += f" AND vt.tag_id IN ({','.join('?' for _ in ids)})"
        params.extend(ids)
        if match_mode == "and":
            where += f" AND (SELECT COUNT(DISTINCT vt.tag_id){tagged}) = ?"
            params.append(len(ids))
        else:
            where += f" AND EXISTS (SELECT 1{tagged})"
    order = " ORDER BY COALESCE(NULLIF(s.sort_name, ''), s.name_key), s.id LIMIT ? OFFSET ?"
    with db_session() as conn:
        conn.execute("BEGIN")
        total = conn.execute("SELECT COUNT(*) FROM series s" + where, params).fetchone()[0]
        page_params = [*params, limit if limit is not None else -1, offset]
        if compact:
            rows = conn.execute(
                "SELECT s.id, s.name, (SELECT COUNT(*) FROM videos v WHERE v.series_id=s.id "
                "AND v.is_missing=0) AS episode_count FROM series s" + where + order, page_params)
            return {"items": [dict(r) for r in rows], "total": total}
        played_total = conn.execute(
            "SELECT COUNT(*) FROM series s" + where +
            " AND EXISTS (SELECT 1 FROM videos v WHERE v.series_id=s.id AND v.is_missing=0 AND " +
            _PLAYED + ")", params
        ).fetchone()[0]
        rows = conn.execute(
            f"""
            SELECT s.id, s.name, s.sort_name, s.note, s.created_at,
                   (SELECT COUNT(*) FROM videos v
                     WHERE v.series_id = s.id AND v.is_missing = 0) AS episode_count,
                   (SELECT COUNT(*) FROM videos v
                     WHERE v.series_id = s.id AND v.is_missing = 0
                       AND {_PLAYED}) AS watched_count,
                   (SELECT MAX(v.release_date) FROM videos v
                     WHERE v.series_id = s.id AND v.is_missing = 0) AS latest_release_date,
                   (SELECT v.cover_path FROM videos v
                     WHERE v.series_id = s.id AND v.cover_path IS NOT NULL AND v.is_missing = 0
                     ORDER BY COALESCE(v.season_number, 1),
                              COALESCE(v.episode_number, 999999), v.id
                     LIMIT 1) AS cover_path,
                   (SELECT v.id FROM videos v
                     WHERE v.series_id = s.id AND v.cover_path IS NOT NULL
                       AND v.is_missing = 0
                     ORDER BY COALESCE(v.season_number, 1),
                              COALESCE(v.episode_number, 999999), v.id
                     LIMIT 1) AS cover_video_id
            FROM series s
            """ + where + order, page_params
        ).fetchall()
        tag_map = _tags_for_series(conn, [row["id"] for row in rows])
    items = []
    for row in rows:
        item = dict(row)
        item["has_cover"] = bool(item.pop("cover_path", None)) or (
            find_series_cover(item["name"]) is not None
        )
        item["tags"] = tag_map.get(item["id"], [])
        items.append(item)
    return {"items": items, "total": total, "played_series_count": played_total}


@router.post("")
def create_series(req: SeriesCreateRequest, _user: str = Depends(require_auth)):
    name = req.name.strip()
    with db_session() as conn:
        existing = conn.execute("SELECT * FROM series WHERE name_key = ?", (_name_key(name),)).fetchone()
        if existing:
            return {"id": existing["id"], "name": existing["name"], "note": existing["note"], "created": False}
        cur = conn.execute(
            "INSERT INTO series (name, name_key, sort_name, note) VALUES (?, ?, ?, ?)",
            (name, _name_key(name), _sort_name(name), req.note.strip()),
        )
        series_id = cur.lastrowid
    return {"id": series_id, "name": name, "note": req.note.strip(), "created": True}


@router.put("/{series_id}")
def update_series(series_id: int, req: SeriesUpdateRequest, _user: str = Depends(require_auth)):
    with db_session() as conn:
        row = _series_row(conn, series_id)
        if row is None:
            raise HTTPException(404, "Series not found")
        name = row["name"] if req.name is None else req.name.strip()
        note = row["note"] if req.note is None else req.note.strip()
        dup = conn.execute(
            "SELECT id FROM series WHERE name_key = ? AND id != ?", (_name_key(name), series_id)
        ).fetchone()
        if dup:
            raise HTTPException(409, "已存在同名系列")
        conn.execute(
            "UPDATE series SET name = ?, name_key = ?, sort_name = ?, note = ?, "
            "updated_at = datetime('now') WHERE id = ?",
            (name, _name_key(name), _sort_name(name), note, series_id),
        )
    return {"id": series_id, "name": name, "note": note}


@router.delete("/{series_id}")
def delete_series(series_id: int, _user: str = Depends(require_auth)):
    """Removes the virtual folder only; source files and video rows stay intact."""
    with db_session() as conn:
        if _series_row(conn, series_id) is None:
            raise HTTPException(404, "Series not found")
        detached = conn.execute(
            "UPDATE videos SET series_id = NULL, season_number = NULL, "
            "episode_number = NULL, episode_order = NULL WHERE series_id = ?",
            (series_id,),
        ).rowcount
        conn.execute("DELETE FROM series WHERE id = ?", (series_id,))
    return {"ok": True, "detached": detached}


@router.get("/{series_id}")
def series_detail(series_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        series = _series_row(conn, series_id)
        if series is None:
            raise HTTPException(404, "Series not found")
        episodes = conn.execute(
            f"SELECT v.*, {_PLAYED} AS played FROM videos v WHERE v.series_id = ? AND v.is_missing = 0 {_EPISODE_ORDER}",
            (series_id,),
        ).fetchall()
        tag_map = _tags_for_videos(conn, [row["id"] for row in episodes])
    items = [_episode_payload(row, tags=tag_map.get(row["id"])) for row in episodes]
    series_tags: dict[int, dict] = {}
    for episode in items:
        for tag in episode.get("tags") or []:
            series_tags[tag["id"]] = tag
    tags = sorted(series_tags.values(), key=lambda t: (t["sort_order"], t["id"]))
    watched = [e for e in items if e["played"]]
    latest = max(watched, key=lambda e: ((e["last_watched_at"] or "").replace("T", " "), e["id"]), default=None)
    resume = latest or (items[0] if items else None)
    cover_video_id = next(
        (
            row["id"]
            for row in episodes
            if row["cover_path"]
        ),
        None,
    )
    return {
        "id": series["id"],
        "name": series["name"],
        "note": series["note"],
        "cover_video_id": cover_video_id,
        "has_cover": bool(cover_video_id) or find_series_cover(series["name"]) is not None,
        "episode_count": len(items),
        "watched_count": len(watched),
        "tags": tags,
        "episodes": items,
        "continue_episode_id": resume["id"] if resume else None,
        "continue_position": latest["watch_progress"] if latest else 0,
    }


@router.post("/assign")
def assign_videos(req: SeriesAssignRequest, _user: str = Depends(require_auth)):
    """Add videos to a series (by id or by new name) or detach them.

    Only the database relation changes; NAS files are never touched.
    """
    with db_session() as conn:
        known = {
            r["id"]
            for r in conn.execute(
                f"SELECT id FROM videos WHERE id IN ({','.join('?' for _ in req.video_ids)})",
                req.video_ids,
            ).fetchall()
        }
        missing = [vid for vid in req.video_ids if vid not in known]
        if missing:
            raise HTTPException(404, f"Video not found: {missing[:5]}")

        if req.action == "detach":
            conn.execute(
                f"UPDATE videos SET series_id = NULL, season_number = NULL, "
                f"episode_number = NULL, episode_order = NULL "
                f"WHERE id IN ({','.join('?' for _ in req.video_ids)})",
                req.video_ids,
            )
            return {"ok": True, "affected": len(req.video_ids), "series_id": None}

        series_id: Optional[int] = req.series_id
        series_name: Optional[str] = None
        if series_id is not None:
            row = _series_row(conn, series_id)
            if row is None:
                raise HTTPException(404, "Series not found")
            series_name = row["name"]
        else:
            name = (req.name or "").strip()
            if not name:
                raise HTTPException(422, "需要 series_id 或 name")
            row = conn.execute("SELECT * FROM series WHERE name_key = ?", (_name_key(name),)).fetchone()
            if row:
                series_id = row["id"]
                series_name = row["name"]
            else:
                cur = conn.execute(
                    "INSERT INTO series (name, name_key, sort_name) VALUES (?, ?, ?)",
                    (name, _name_key(name), _sort_name(name))
                )
                series_id = cur.lastrowid
                series_name = name

        rows = conn.execute(
            f"SELECT id, title, video_path, season_number, episode_number, episode_order "
            f"FROM videos WHERE id IN ({','.join('?' for _ in req.video_ids)})",
            req.video_ids,
        ).fetchall()
        next_order = conn.execute(
            "SELECT COALESCE(MAX(episode_order), 0) AS n FROM videos WHERE series_id = ?", (series_id,)
        ).fetchone()["n"]

        for row in rows:
            season, episode = row["season_number"], row["episode_number"]
            if season is None and episode is None:
                # Filename first (S01E02 is explicit), then the scanner title.
                season, episode = parse_episode(Path(row["video_path"]).name)
                if episode is None:
                    season, episode = parse_episode(row["title"])
            order = row["episode_order"]
            if order is None and episode is None:
                next_order += 1
                order = next_order
            conn.execute(
                "UPDATE videos SET series_id = ?, season_number = ?, episode_number = ?, "
                "episode_order = ? WHERE id = ?",
                (series_id, season, episode, order, row["id"]),
            )

    return {
        "ok": True,
        "series_id": series_id,
        "series_name": series_name,
        "affected": len(req.video_ids),
    }


@router.put("/{series_id}/episodes")
def update_episode_order(series_id: int, req: EpisodeOrderRequest, _user: str = Depends(require_auth)):
    """Manual correction of season/episode numbers or explicit ordering."""
    with db_session() as conn:
        if _series_row(conn, series_id) is None:
            raise HTTPException(404, "Series not found")
        for item in req.items:
            row = conn.execute(
                "SELECT series_id FROM videos WHERE id = ?", (item.video_id,)
            ).fetchone()
            if row is None or row["series_id"] != series_id:
                raise HTTPException(404, f"Video {item.video_id} 不属于该系列")
            conn.execute(
                "UPDATE videos SET season_number = ?, episode_number = ?, episode_order = ? WHERE id = ?",
                (item.season_number, item.episode_number, item.episode_order, item.video_id),
            )
    return {"ok": True, "updated": len(req.items)}
