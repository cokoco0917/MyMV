import json
import time
from collections import defaultdict, deque
from fastapi import APIRouter, Depends, HTTPException
from pydantic import TypeAdapter, ValidationError

from ..auth import require_auth
from ..database import SCHEMA_VERSION, db_session
from ..schemas import BackupImportRequest, ReleaseDate
from ..services.sortkeys import build_sort_keys

router = APIRouter(prefix="/api/backup", tags=["backup"])


def match_backup_records(records, by_fingerprint):
    """Reserve exact copies for the entire batch before matching relocated content."""
    targets = {}
    used_ids = set()
    for fields in (("folder_path", "title"), ("folder_path",), ("title",), ()):
        for index, record in enumerate(records):
            if index in targets:
                continue
            for video in by_fingerprint.get(record["fingerprint"], ()):
                if video["id"] in used_ids:
                    continue
                if all(record.get(key) and record[key] == video[key] for key in fields):
                    targets[index] = video["id"]
                    used_ids.add(video["id"])
                    break
    return targets


def apply_backup_to_video(
    conn,
    video_id: int,
    record: dict,
    tag_name_to_id: dict[str, int],
    series_name_to_id: dict[str, int] | None = None,
) -> None:
    if "release_date" in record:
        release_date = record["release_date"]
        source = record.get("release_date_source")
        if source not in {"manual", "ai", "unverified"}:
            # Older backups carried no source marker. A stored date there was in
            # practice entered by a person, so keep it and protect it from AI.
            source = "manual" if release_date else "unverified"
        locked = record.get("release_date_locked")
        if locked is None:
            locked = 1 if source == "manual" else 0
        conn.execute(
            "UPDATE videos SET release_date = ?, release_date_source = ?, release_date_locked = ? "
            "WHERE id = ?",
            (release_date, source, 1 if locked else 0, video_id),
        )
    if "watch_progress" in record:
        conn.execute(
            "UPDATE videos SET watch_progress = ?, last_watched_at = ? WHERE id = ?",
            (float(record.get("watch_progress") or 0), record.get("last_watched_at"), video_id),
        )

    # Series membership travels by name so a restored library can recreate the
    # virtual folders even when IDs changed.
    if "series_name" in record:
        series_name = (record.get("series_name") or "").strip()
        if series_name:
            if series_name_to_id is None:
                series_name_to_id = {}
            series_id = series_name_to_id.get(series_name)
            if not series_id:
                row = conn.execute(
                    "SELECT id FROM series WHERE name_key = ?", (series_name.lower(),)
                ).fetchone()
                if row:
                    series_id = row["id"]
                else:
                    series_id = conn.execute(
                        "INSERT INTO series (name, name_key, sort_name) VALUES (?, ?, ?)",
                        (series_name, series_name.lower(), build_sort_keys(series_name)[1]),
                    ).lastrowid
                series_name_to_id[series_name] = series_id
            conn.execute(
                "UPDATE videos SET series_id = ?, season_number = ?, episode_number = ?, "
                "episode_order = ? WHERE id = ?",
                (
                    series_id,
                    record.get("season_number"),
                    record.get("episode_number"),
                    record.get("episode_order"),
                    video_id,
                ),
            )
        else:
            conn.execute(
                "UPDATE videos SET series_id = NULL, season_number = NULL, "
                "episode_number = NULL, episode_order = NULL WHERE id = ?",
                (video_id,),
            )

    for tname in record.get("tags", []):
        tid = tag_name_to_id.get(tname)
        if tid:
            conn.execute(
                "INSERT OR IGNORE INTO video_tags (video_id, tag_id) VALUES (?, ?)",
                (video_id, tid),
            )

    hs_list = record.get("hotspots", [])
    if hs_list:
        conn.execute("DELETE FROM hotspots WHERE video_id = ?", (video_id,))
        for hs in hs_list:
            conn.execute(
                "INSERT INTO hotspots (video_id, timestamp_sec, label) VALUES (?, ?, ?)",
                (video_id, float(hs.get("timestamp_sec", 0)), str(hs.get("label", ""))),
            )


@router.get("/export")
def export_backup(_user: str = Depends(require_auth)):
    with db_session() as conn:
        # Include either side of a concurrent pending-to-indexed restore exactly once.
        conn.execute("BEGIN")
        tags = [
            dict(r)
            for r in conn.execute(
                "SELECT name, color, sort_order FROM tags ORDER BY sort_order ASC, id ASC"
            ).fetchall()
        ]
        series_rows = [
            {"name": r["name"], "note": r["note"]}
            for r in conn.execute("SELECT name, note FROM series ORDER BY id ASC").fetchall()
        ]
        videos_rows = conn.execute(
            "SELECT v.id, v.fingerprint, v.title, v.folder_path, v.watch_progress, "
            "v.last_watched_at, v.release_date, v.release_date_source, v.release_date_locked, "
            "s.name AS series_name, v.season_number, v.episode_number, v.episode_order "
            "FROM videos v LEFT JOIN series s ON s.id = v.series_id"
        ).fetchall()

        tags_by_video = defaultdict(list)
        for row in conn.execute(
            "SELECT vt.video_id, t.name FROM video_tags vt JOIN tags t ON t.id = vt.tag_id "
            "ORDER BY vt.video_id, t.sort_order, t.id"
        ):
            tags_by_video[row["video_id"]].append(row["name"])
        hotspots_by_video = defaultdict(list)
        for row in conn.execute("SELECT video_id, timestamp_sec, label FROM hotspots ORDER BY video_id, timestamp_sec, id"):
            hotspots_by_video[row["video_id"]].append({"timestamp_sec": row["timestamp_sec"], "label": row["label"]})
        video_records = []
        for vr in videos_rows:
            vid = vr["id"]
            video_records.append(
                {
                    "fingerprint": vr["fingerprint"],
                    "title": vr["title"],
                    "release_date": vr["release_date"],
                    "release_date_source": vr["release_date_source"],
                    "release_date_locked": vr["release_date_locked"],
                    "series_name": vr["series_name"],
                    "season_number": vr["season_number"],
                    "episode_number": vr["episode_number"],
                    "episode_order": vr["episode_order"],
                    "folder_path": vr["folder_path"],
                    "watch_progress": vr["watch_progress"],
                    "last_watched_at": vr["last_watched_at"],
                    "tags": tags_by_video[vid],
                    "hotspots": hotspots_by_video[vid],
                }
            )

        pending = conn.execute("SELECT payload FROM pending_backups ORDER BY id")
        video_records.extend(json.loads(row["payload"]) for row in pending)

    return {
        "version": 2,
        "schema_version": SCHEMA_VERSION,
        "exported_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "tags": tags,
        "series": series_rows,
        "videos": video_records,
    }


@router.post("/import")
def import_backup(req: BackupImportRequest, _user: str = Depends(require_auth)):
    from pathlib import Path
    from ..services.scanner import compute_fingerprint, compute_legacy_fingerprint

    payload = req.data
    tags_data = payload.get("tags", [])
    videos_data = payload.get("videos", [])
    validator = TypeAdapter(ReleaseDate | None)
    for record in videos_data:
        if "release_date" in record:
            try:
                validator.validate_python(record["release_date"])
            except ValidationError as exc:
                raise HTTPException(422, "备份中存在无效的发布日期") from exc

    restored_tags = 0
    matched_videos = 0
    pending_videos = 0
    conflict_videos = 0

    with db_session() as conn:
        conn.execute("BEGIN IMMEDIATE")
        tag_name_to_id: dict[str, int] = {}
        for t in tags_data:
            name = str(t.get("name", "")).strip()
            if not name:
                continue
            color = t.get("color", "#3b82f6")
            sort_order = int(t.get("sort_order", 0))
            conn.execute(
                """
                INSERT INTO tags (name, color, sort_order) VALUES (?, ?, ?)
                ON CONFLICT(name) DO UPDATE SET color = excluded.color, sort_order = excluded.sort_order
                """,
                (name, color, sort_order),
            )
            restored_tags += 1

        for row in conn.execute("SELECT id, name FROM tags").fetchall():
            tag_name_to_id[row["name"]] = row["id"]

        series_name_to_id: dict[str, int] = {}
        for s in payload.get("series", []) or []:
            name = str(s.get("name", "")).strip()
            if not name:
                continue
            row = conn.execute("SELECT id FROM series WHERE name_key = ?", (name.lower(),)).fetchone()
            if row:
                series_id = row["id"]
            else:
                series_id = conn.execute(
                    "INSERT INTO series (name, name_key, sort_name, note) VALUES (?, ?, ?, ?)",
                    (name, name.lower(), build_sort_keys(name)[1], str(s.get("note", "") or "")),
                ).lastrowid
            series_name_to_id[name] = series_id

        all_videos = conn.execute(
            "SELECT id, fingerprint, title, folder_path, video_path, file_size, video_mtime, is_missing "
            "FROM videos ORDER BY id"
        ).fetchall()

        by_fingerprint = defaultdict(list)
        requested = {r["fingerprint"] for r in videos_data if r.get("fingerprint")}
        live_paths = {v["video_path"] for v in all_videos if not v["is_missing"]}
        library_folders = set()
        for av in all_videos:
            library_folders.add(av["folder_path"])
            if av["is_missing"] and av["video_path"] in live_paths:
                continue
            if av["fingerprint"] not in requested and av["file_size"] >= 128 * 1024:
                continue
            path = Path(av["video_path"])
            try:
                if path.stat().st_size != av["file_size"]:
                    continue
                fingerprints = {compute_fingerprint(path)[1]}
                if av["file_size"] < 128 * 1024:
                    fingerprints.add(compute_legacy_fingerprint(path)[1])
                if av["fingerprint"] not in fingerprints:
                    continue
            except FileNotFoundError:
                # Keep the indexed identity of missing media for restore-before-remount.
                fingerprints = {av["fingerprint"]}
            except OSError:
                continue
            for fp in fingerprints & requested:
                by_fingerprint[fp].append(av)

        records = [record for record in videos_data if record.get("fingerprint")]
        targets = match_backup_records(records, by_fingerprint)

        previous_pending = defaultdict(deque)
        for row in conn.execute("SELECT id, fingerprint, folder_path, title FROM pending_backups ORDER BY id"):
            previous_pending[(row["fingerprint"], row["folder_path"], row["title"])].append(row["id"])

        for index, v in enumerate(records):
            fp = v["fingerprint"]
            rec_folder = v.get("folder_path") or ""
            rec_title = v.get("title") or ""
            previous = previous_pending[(fp, rec_folder, rec_title)]
            pending_id = previous.popleft() if previous else None
            if index in targets:
                apply_backup_to_video(conn, targets[index], v, tag_name_to_id, series_name_to_id)
                if pending_id is not None:
                    conn.execute("DELETE FROM pending_backups WHERE id = ?", (pending_id,))
                matched_videos += 1
                continue

            pending_videos += 1
            if rec_folder in library_folders and not by_fingerprint.get(fp):
                conflict_videos += 1
            payload_json = json.dumps(v, ensure_ascii=False)
            if pending_id is not None:
                conn.execute(
                    "UPDATE pending_backups SET payload = ?, updated_at = datetime('now') WHERE id = ?",
                    (payload_json, pending_id),
                )
            else:
                conn.execute(
                    """
                    INSERT INTO pending_backups (fingerprint, folder_path, title, payload, updated_at)
                    VALUES (?, ?, ?, ?, datetime('now'))
                    """,
                    (fp, rec_folder, rec_title, payload_json),
                )

    return {
        "ok": True,
        "restored_tags": restored_tags,
        "matched_videos": matched_videos,
        "pending_videos": pending_videos,
        "conflict_videos": conflict_videos,
    }
