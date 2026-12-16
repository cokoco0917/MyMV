import hashlib
import json
import os
import stat
import threading
import time
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Optional

from ..config import (
    COVERS_DIR,
    COVER_PRIORITY_NAMES,
    IMAGE_EXTENSIONS,
    MEDIA_DIR,
    VIDEO_EXTENSIONS,
    is_within_dir,
)
from ..database import db_session, get_setting
from ..routers.backup import apply_backup_to_video, match_backup_records
from .ffmpeg_service import extract_frame, probe_video
from .sortkeys import build_sort_keys
from .tasks import TaskRun

CHUNK_SIZE = 64 * 1024  # 64KB
COVER_WORKERS = max(1, min(4, os.cpu_count() or 4))

_scan_lock = threading.Lock()
_scan_status = {
    "running": False,
    "last_scan_at": None,
    "total_scanned": 0,
    "processed": 0,
    "added": 0,
    "updated": 0,
    "unchanged": 0,
    "missing": 0,
    "skipped_roots": [],
    "error": None,
    "task_id": None,
}


def get_scan_status() -> dict:
    return dict(_scan_status)


def compute_fingerprint(file_path: Path) -> tuple[int, str]:
    """
    Compute lightweight fingerprint: exact byte size + MD5 of head 64KB + tail 64KB.
    """
    file_size = file_path.stat().st_size
    md5 = hashlib.md5()
    with open(file_path, "rb") as f:
        head = f.read(CHUNK_SIZE)
        md5.update(head)
        tail_offset = max(0, file_size - CHUNK_SIZE)
        f.seek(tail_offset)
        tail = f.read(CHUNK_SIZE)
        md5.update(tail)
    return file_size, f"{file_size}_{md5.hexdigest()}"


def compute_legacy_fingerprint(file_path: Path) -> tuple[int, str]:
    """
    Legacy v1 fingerprint for <128KB files (non-overlapping tail read).
    Used solely to match old backup JSON exports during migration.
    """
    file_size = file_path.stat().st_size
    md5 = hashlib.md5()
    with open(file_path, "rb") as f:
        head = f.read(CHUNK_SIZE)
        md5.update(head)
        if file_size > CHUNK_SIZE:
            tail_offset = max(CHUNK_SIZE, file_size - CHUNK_SIZE)
            f.seek(tail_offset)
            tail = f.read(CHUNK_SIZE)
            md5.update(tail)
    return file_size, f"{file_size}_{md5.hexdigest()}"


def find_cover_in_folder(folder: Path) -> Optional[Path]:
    """
    Priority: cover/poster/folder/thumb -> first image file in folder.
    Rejects symlinks pointing outside MEDIA_DIR.
    """
    images: list[Path] = []
    try:
        for entry in sorted(folder.iterdir(), key=lambda p: p.name.lower()):
            if (
                entry.is_file()
                and entry.suffix.lower() in IMAGE_EXTENSIONS
                and is_within_dir(entry, MEDIA_DIR)
            ):
                images.append(entry)
    except PermissionError:
        return None

    if not images:
        return None

    for priority in COVER_PRIORITY_NAMES:
        for img in images:
            if img.stem.lower() == priority:
                return img

    return images[0]


def find_videos_in_folder(folder: Path) -> list[Path]:
    """Every video file inside the folder (recursively), sorted by relative path."""
    found: list[Path] = []
    def raise_walk_error(error: OSError) -> None:
        raise error

    for root, _dirs, files in os.walk(folder, followlinks=False, onerror=raise_walk_error):
        root_p = Path(root)
        if not is_within_dir(root_p, MEDIA_DIR):
            continue
        for fname in files:
            fpath = root_p / fname
            if fpath.suffix.lower() in VIDEO_EXTENSIONS and is_within_dir(fpath, MEDIA_DIR):
                found.append(fpath)
    found.sort(key=lambda p: str(p).lower())
    return found


def _resolve_cover_for_video(
    folder: Path,
    video_file: Path,
    fingerprint: str,
    duration: float,
    existing_cover_path: Optional[str],
    existing_cover_source: Optional[str],
) -> tuple[Optional[str], str]:
    if existing_cover_source == "custom" and existing_cover_path and Path(existing_cover_path).exists():
        return existing_cover_path, "custom"

    local_cover = find_cover_in_folder(folder)
    if local_cover:
        return str(local_cover), "local"

    if existing_cover_path and Path(existing_cover_path).exists():
        return existing_cover_path, existing_cover_source or "ffmpeg"

    fallback = COVERS_DIR / f"{fingerprint}.jpg"
    ts = 5.0 if (duration >= 5.0 or duration <= 0) else max(0.0, duration * 0.5)
    if extract_frame(str(video_file), ts, fallback):
        return str(fallback), "ffmpeg"
    return None, "none"


def _restore_pending(conn, candidates):
    pending = [dict(r) for r in conn.execute("SELECT * FROM pending_backups ORDER BY id")]
    if not pending or not candidates:
        return
    by_fingerprint = defaultdict(list)
    for video in candidates:
        for fingerprint in video["fingerprints"]:
            by_fingerprint[fingerprint].append(video)
    tags = {r["name"]: r["id"] for r in conn.execute("SELECT id, name FROM tags")}
    for index, video_id in match_backup_records(pending, by_fingerprint).items():
        row = pending[index]
        apply_backup_to_video(conn, video_id, json.loads(row["payload"]), tags)
        conn.execute("DELETE FROM pending_backups WHERE id = ?", (row["id"],))


def _prepare_media(
    folder: Path,
    video_file: Path,
    previous: Optional[dict],
) -> dict:
    """Heavy work (fingerprint + ffprobe + frame grab) so it can run in a worker thread."""
    stat_res = video_file.stat()
    _, fingerprint = compute_fingerprint(video_file)
    fingerprints = {fingerprint}
    if stat_res.st_size < 2 * CHUNK_SIZE:
        fingerprints.add(compute_legacy_fingerprint(video_file)[1])
    same_content = previous and previous["fingerprint"] in fingerprints
    meta = probe_video(str(video_file))
    cover_path, cover_source = _resolve_cover_for_video(
        folder,
        video_file,
        fingerprint,
        meta["duration"],
        previous["cover_path"] if same_content else None,
        previous["cover_source"] if same_content else None,
    )
    return {
        "fingerprint": fingerprint,
        "fingerprints": fingerprints,
        "file_size": stat_res.st_size,
        "video_mtime": stat_res.st_mtime,
        "meta": meta,
        "cover_path": cover_path,
        "cover_source": cover_source,
    }


def _discover_root(root: Path, previously_indexed: bool) -> list[tuple[Path, Path, str]]:
    """Commit a root's listing only after the whole directory walk succeeds."""
    if not is_within_dir(root, MEDIA_DIR):
        raise OSError("目录不在媒体库内")
    entries = sorted(root.iterdir(), key=lambda p: p.name.lower())
    if not entries and previously_indexed:
        raise OSError("已索引的根目录为空，请确认挂载状态")

    discovered: list[tuple[Path, Path, str]] = []
    for folder in entries:
        if folder.name.startswith(".") or not is_within_dir(folder, MEDIA_DIR):
            continue
        if not stat.S_ISDIR(folder.stat().st_mode):
            continue
        videos = find_videos_in_folder(folder)
        for index, video_file in enumerate(videos, 1):
            title = folder.name if len(videos) == 1 else f"{folder.name} {index}"
            discovered.append((folder, video_file, title))
    return discovered


def scan_library(verify_content: bool = True) -> dict:
    """Scan only explicitly configured scan_roots; never fall back to MEDIA_DIR."""
    with db_session() as conn:
        roots = get_setting(conn, "scan_roots", [])
    if not roots:
        _scan_status.update(
            {
                "running": False,
                "error": "未配置扫描目录，请先在设置中添加扫描根目录",
                "task_id": None,
            }
        )
        return get_scan_status()

    if not _scan_lock.acquire(blocking=False):
        return get_scan_status()

    _scan_status.update(
        {
            "running": True,
            "error": None,
            "total_scanned": 0,
            "processed": 0,
            "added": 0,
            "updated": 0,
            "unchanged": 0,
            "missing": 0,
            "task_id": None,
        }
    )
    run = TaskRun("scan")
    task_id = run.id
    _scan_status["task_id"] = task_id

    try:
        with db_session() as conn:
            roots = get_setting(conn, "scan_roots", [])
            existing_rows = [
                dict(r) for r in conn.execute("SELECT * FROM videos").fetchall()
            ]

        indexed_roots = {Path(row["folder_path"]).parent for row in existing_rows}
        scanned_roots = set()
        root_errors = []
        skipped_roots = []
        by_file = {}
        # A more specific scan root owns the title and folder for overlapping paths.
        for root in sorted(set(map(Path, roots)), key=lambda path: (-len(path.parts), str(path))):
            try:
                candidates = [(item[1].resolve(), item) for item in _discover_root(root, root in indexed_roots)]
                for path, item in candidates:
                    by_file.setdefault(path, item)
                scanned_roots.add(root)
            except OSError as exc:
                skipped_roots.append(str(root))
                root_errors.append(f"{root}（{exc}）")
        discovered = list(by_file.values())
        discovered_paths = {str(video) for _, video, _ in discovered}
        _scan_status["total_scanned"] = len(discovered)
        run.update(total=len(discovered))

        by_path = defaultdict(list)
        for row in existing_rows:
            if not row["is_missing"]:
                by_path[row["video_path"]].append(row)
        duplicate_ids = set()

        # Plan each discovered item; heavy metadata work that needs no DB access is
        # collected and run in a small thread pool (frame grabbing dominates scan time).
        plans: list[dict] = []
        for folder, video_file, title in discovered:
            folder_str = str(folder)
            video_str = str(video_file)
            rows = by_path.get(video_str, [])
            # Older scans could index this exact path once per root. Keep their
            # histories in the DB and expose the row owned by the selected folder.
            row = min(rows, key=lambda r: (r["folder_path"] != folder_str, r["id"]), default=None)
            duplicate_ids.update(r["id"] for r in rows if r is not row)
            plan = {
                "folder": folder,
                "video_file": video_file,
                "folder_str": folder_str,
                "video_str": video_str,
                "title": title,
                "row": row,
                "action": None,
                "prep": None,
            }
            if row is not None:
                stat_res = video_file.stat()
                unchanged = (
                    row["file_size"] == stat_res.st_size
                    and abs((row["video_mtime"] or 0.0) - stat_res.st_mtime) < 1e-6
                    and row["is_missing"] == 0
                )
                if unchanged and verify_content:
                    unchanged = compute_fingerprint(video_file)[1] == row["fingerprint"]
                local_cover = (
                    find_cover_in_folder(folder) if row["cover_source"] != "custom" else None
                )
                cover_changed = bool(local_cover and str(local_cover) != (row["cover_path"] or ""))
                if unchanged and row["folder_path"] != folder_str:
                    plan["action"] = "update"
                elif unchanged and not cover_changed:
                    plan["action"] = "unchanged"
                elif unchanged and cover_changed:
                    plan["action"] = "cover"
                    plan["new_cover"] = str(local_cover)
                else:
                    plan["action"] = "update"
            else:
                plan["action"] = "new"
            plans.append(plan)

        heavy = [p for p in plans if p["action"] in {"update", "new"}]
        if heavy:
            with ThreadPoolExecutor(max_workers=COVER_WORKERS) as pool:
                futures = []
                for plan in heavy:
                    row = plan["row"]
                    futures.append(
                        pool.submit(
                            _prepare_media,
                            plan["folder"],
                            plan["video_file"],
                            row,
                        )
                    )
                for plan, future in zip(heavy, futures):
                    try:
                        plan["prep"] = future.result()
                    except Exception:
                        plan["prep"] = None

        # Free all displaced identities before assigning moves (including two files swapping paths).
        displaced = set()
        for plan in heavy:
            row, prep = plan["row"], plan["prep"]
            if row and prep and row["fingerprint"] not in prep["fingerprints"]:
                displaced.add(row["id"])
                plan["row"] = None
        available = defaultdict(list)
        for row in existing_rows:
            if Path(row["folder_path"]).parent not in scanned_roots:
                continue
            if row["is_missing"] or row["id"] in displaced or row["video_path"] not in discovered_paths:
                available[row["fingerprint"]].append(row)

        # Reserve original paths globally before allowing a relocated duplicate to claim an ID.
        unmatched = [p for p in heavy if p["prep"] and p["row"] is None]
        used_ids = set()
        for field in ("video_path", "folder_path", None):
            for plan in unmatched:
                if plan["row"] is not None:
                    continue
                location = plan["video_str"] if field == "video_path" else plan["folder_str"]
                for fp in sorted(plan["prep"]["fingerprints"]):
                    candidates = available.get(fp, ())
                    match = next((v for v in candidates if v["id"] not in used_ids
                                  and (field is None or v[field] == location)), None)
                    if match:
                        plan["row"] = match
                        used_ids.add(match["id"])
                        break

        added = updated = unchanged = 0
        seen_ids: set[int] = set()
        restore_candidates = []
        with db_session() as conn:
            conn.execute("BEGIN IMMEDIATE")
            for plan in plans:
                _scan_status["processed"] += 1
                row = plan["row"]
                folder_str = plan["folder_str"]
                video_str = plan["video_str"]
                title = plan["title"]

                if plan["action"] == "unchanged":
                    seen_ids.add(row["id"])
                    unchanged += 1
                    if row["title"] != title:
                        initials, pinyin = build_sort_keys(title)
                        conn.execute(
                            "UPDATE videos SET title = ?, sort_initials = ?, sort_pinyin = ?, "
                            "updated_at = datetime('now') WHERE id = ?",
                            (title, initials, pinyin, row["id"]),
                        )
                        updated += 1
                    continue

                if plan["action"] == "cover":
                    seen_ids.add(row["id"])
                    conn.execute(
                        "UPDATE videos SET cover_path = ?, cover_source = 'local', updated_at = datetime('now') WHERE id = ?",
                        (plan["new_cover"], row["id"]),
                    )
                    updated += 1
                    continue

                prep = plan["prep"]
                if not prep:
                    continue
                meta = prep["meta"]

                if row is not None:
                    cover_path, cover_source = prep["cover_path"], prep["cover_source"]
                    # A rename must not lose a custom/local cover that still exists.
                    if cover_source != "local" and row["cover_path"] and Path(row["cover_path"]).exists():
                        existing_source = row["cover_source"] or "ffmpeg"
                        if existing_source == "custom" or not cover_path:
                            cover_path, cover_source = row["cover_path"], existing_source
                    initials, pinyin = build_sort_keys(title)
                    conn.execute(
                        """
                        UPDATE videos
                        SET fingerprint = ?, title = ?, folder_path = ?, video_path = ?,
                            cover_path = ?, cover_source = ?, file_size = ?,
                            video_mtime = ?, duration = ?, width = ?, height = ?,
                            video_codec = ?, audio_codec = ?,
                            sort_initials = ?, sort_pinyin = ?,
                            is_missing = 0, updated_at = datetime('now')
                        WHERE id = ?
                        """,
                        (
                            prep["fingerprint"],
                            title,
                            folder_str,
                            video_str,
                            cover_path,
                            cover_source,
                            prep["file_size"],
                            prep["video_mtime"],
                            meta["duration"],
                            meta["width"],
                            meta["height"],
                            meta["video_codec"],
                            meta["audio_codec"],
                            initials,
                            pinyin,
                            row["id"],
                        ),
                    )
                    video_id = row["id"]
                    updated += 1
                else:
                    initials, pinyin = build_sort_keys(title)
                    cur = conn.execute(
                        """
                        INSERT INTO videos (
                            fingerprint, title, folder_path, video_path,
                            cover_path, cover_source, file_size, video_mtime,
                            duration, width, height, video_codec, audio_codec,
                            sort_initials, sort_pinyin, is_missing
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                        """,
                        (
                            prep["fingerprint"],
                            title,
                            folder_str,
                            video_str,
                            prep["cover_path"],
                            prep["cover_source"],
                            prep["file_size"],
                            prep["video_mtime"],
                            meta["duration"],
                            meta["width"],
                            meta["height"],
                            meta["video_codec"],
                            meta["audio_codec"],
                            initials,
                            pinyin,
                        ),
                    )
                    video_id = cur.lastrowid
                    added += 1
                seen_ids.add(video_id)
                if row is None or row["is_missing"] or plan["action"] == "new":
                    restore_candidates.append({
                        "id": video_id, "fingerprints": prep["fingerprints"],
                        "folder_path": folder_str, "title": title,
                    })

            _restore_pending(conn, restore_candidates)
            # A failed probe still saw the file. An inaccessible root proves nothing about absence.
            missing_count = 0
            for r in existing_rows:
                if (not r["is_missing"] and r["id"] not in seen_ids
                        and (r["id"] in duplicate_ids or
                             ((r["id"] in displaced or r["video_path"] not in discovered_paths)
                              and Path(r["folder_path"]).parent in scanned_roots))):
                    conn.execute("UPDATE videos SET is_missing = 1 WHERE id = ?", (r["id"],))
                    missing_count += 1

        warning = "扫描不完整，已保留以下目录的记录：" + "；".join(root_errors) if root_errors else None
        _scan_status.update(
            {
                "running": False,
                "last_scan_at": time.strftime("%Y-%m-%d %H:%M:%S"),
                "error": warning,
                "skipped_roots": skipped_roots,
                "added": added,
                "updated": updated,
                "unchanged": unchanged,
                "missing": missing_count,
                "processed": len(plans),
            }
        )
        if task_id:
            run.update(
                total=len(discovered),
                processed=len(plans),
                succeeded=added,
            )
            if warning:
                run.fail(warning)
            else:
                run.done()
    except Exception as exc:
        _scan_status.update({"running": False, "error": str(exc)})
        run.fail(str(exc))
    finally:
        _scan_lock.release()

    # Sprites are generated after the scan so they never delay the library
    # response; the worker skips files that are already current.
    from .thumbnails import schedule_thumbnail_generation

    schedule_thumbnail_generation(after_scan=True)
    return get_scan_status()
