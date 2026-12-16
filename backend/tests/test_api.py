import hashlib
import os
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

# Synthetic inputs for the temporary test database only.
TEST_PIN, CHANGED_PIN, WRONG_PIN = ("1" * 4, "2" * 4, "3" * 4)


@pytest.fixture()
def test_env(tmp_path: Path):
    media_dir = tmp_path / "media"
    config_dir = tmp_path / "config"
    media_dir.mkdir()
    config_dir.mkdir()

    # Create sample subfolder 1: has cover.jpg + aaa.png + one video
    sub1 = media_dir / "Movie Alpha"
    sub1.mkdir()
    (sub1 / "aaa.png").write_bytes(b"png-dummy")
    (sub1 / "cover.jpg").write_bytes(b"jpg-cover-data")
    (sub1 / "main_feature.mp4").write_bytes(b"ABCDEFGHIJ" * 30)  # 300 bytes

    # Create sample subfolder 2: no cover image, 1 video
    sub2 = media_dir / "Movie Beta"
    sub2.mkdir()
    (sub2 / "beta.mkv").write_bytes(b"XYZ" * 80)

    os.environ["MEDIA_DIR"] = str(media_dir)
    os.environ["CONFIG_DIR"] = str(config_dir)

    for mod in list(sys.modules.keys()):
        if mod == "app" or mod.startswith("app."):
            del sys.modules[mod]

    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
    from app.database import db_session, init_db, set_setting
    from app.main import app

    init_db()
    # Scans now require an explicit root; make the fixture's intent explicit.
    with db_session() as conn:
        set_setting(conn, "scan_roots", [str(media_dir)])
    with TestClient(app) as client:
        yield client, media_dir, config_dir, tmp_path


@pytest.mark.parametrize("failure", ["offline", "empty_mount", "read_error"])
def test_incomplete_scan_preserves_only_affected_root(test_env, monkeypatch, failure):
    from app.database import db_session, set_setting
    from app.services import scanner

    client, media_dir, _, tmp_path = test_env
    first, second = media_dir / "library-A", media_dir / "library-B"
    first.mkdir()
    second.mkdir()
    (media_dir / "Movie Alpha").rename(first / "Movie Alpha")
    (media_dir / "Movie Beta").rename(second / "Movie Beta")
    with db_session() as conn:
        set_setting(conn, "scan_roots", [str(first), str(second)])
    assert scanner.scan_library()["added"] == 2
    alpha, = [v for v in client.get("/api/videos").json()["items"] if v["title"] == "Movie Alpha"]
    progress_url = f"/api/videos/{alpha['id']}/progress"
    client.put(progress_url, json={"watch_progress": 19}).raise_for_status()
    tag = client.post("/api/tags", json={"name": "保留", "color": "#222222"}).json()
    client.post(f"/api/videos/{alpha['id']}/tags/{tag['id']}").raise_for_status()

    (second / "Movie Beta" / "beta.mkv").unlink()
    # A newly found copy on the online volume must not claim the offline row.
    copy = second / "Copy"
    copy.mkdir()
    (copy / "copy.mp4").write_bytes(b"ABCDEFGHIJ" * 30)
    parked = tmp_path / "parked"
    if failure == "read_error":
        walk = scanner.os.walk

        def fail_first(folder, **kwargs):
            if first in folder.parents:
                kwargs["onerror"](PermissionError(str(folder)))
            yield from walk(folder, **kwargs)

        monkeypatch.setattr(scanner.os, "walk", fail_first)
    else:
        first.rename(parked)
        if failure == "empty_mount":
            first.mkdir()
    status = scanner.scan_library()
    assert str(first) in status["error"]
    assert status["missing"] == 1
    items = {v["title"]: v for v in client.get("/api/videos").json()["items"]}
    assert items["Movie Alpha"]["id"] == alpha["id"]
    assert items["Copy"]["watch_progress"] == 0
    if failure != "read_error":
        # Simulate an incorrect missing flag persisted by an older server.
        with db_session() as conn:
            conn.execute("UPDATE videos SET is_missing=1 WHERE id=?", (alpha["id"],))
    assert client.get("/api/videos/missing/count").json()["count"] == 1
    assert client.post("/api/videos/prune-missing").json()["deleted"] == 1
    if failure == "empty_mount":
        first.rmdir()
    if failure == "read_error":
        monkeypatch.undo()
    else:
        parked.rename(first)
    assert scanner.scan_library()["error"] is None
    restored = client.get(f"/api/videos/{alpha['id']}").json()
    assert restored["is_missing"] == 0
    assert restored["watch_progress"] == 19
    assert [t["id"] for t in restored["tags"]] == [tag["id"]]


@pytest.mark.parametrize("legacy", [False, True])
def test_import_waits_for_original_content(test_env, legacy):
    from app.database import db_session
    from app.services.scanner import compute_legacy_fingerprint, scan_library

    client, media_dir, _, _ = test_env
    folder = media_dir / "Movie Alpha"
    current = folder / "main_feature.mp4"
    original = current.read_bytes()
    scan_library()
    backup = client.get("/api/backup/export").json()
    record = next(v for v in backup["videos"] if v["folder_path"] == str(folder))
    if legacy:
        record["fingerprint"] = compute_legacy_fingerprint(current)[1]
    record.update(watch_progress=19, tags=["原片"], hotspots=[{"timestamp_sec": 3, "label": "A"}])
    backup.update(videos=[record], tags=[{"name": "原片"}])
    previous_mtime = current.stat().st_mtime
    current.write_bytes(b"X" * len(original))
    os.utime(current, (previous_mtime + 5, previous_mtime + 5))
    # Import before the first rescan too: the index may still describe the old file.
    for _ in range(2):
        result = client.post("/api/backup/import", json={"data": backup}).json()
        assert (result["matched_videos"], result["pending_videos"], result["conflict_videos"]) == (0, 1, 1)
        scan_library()
    replacement = next(v for v in client.get("/api/videos").json()["items"] if v["title"] == "Movie Alpha")
    assert replacement["watch_progress"] == 0
    assert replacement["tags"] == replacement["hotspots"] == []
    with db_session() as conn:
        assert conn.execute("SELECT count(*) FROM pending_backups").fetchone()[0] == 1

    current.write_bytes(original)
    scan_library()
    restored = next(v for v in client.get("/api/videos").json()["items"] if v["title"] == "Movie Alpha")
    assert restored["id"] != replacement["id"]
    assert restored["watch_progress"] == 19
    assert restored["hotspots"][0]["label"] == "A"
    assert restored["tags"][0]["name"] == "原片"
    folder.rename(media_dir / "Renamed")
    scan_library()
    client.put(f"/api/videos/{restored['id']}/progress", json={"watch_progress": 0}).raise_for_status()
    result = client.post("/api/backup/import", json={"data": backup}).json()
    assert result["matched_videos"] == 1
    assert client.get(f"/api/videos/{restored['id']}").json()["watch_progress"] == 19


def test_same_path_replacement_keeps_two_separate_histories(test_env):
    from app.services.scanner import scan_library

    client, media, _, _ = test_env
    file = media / "Movie Alpha" / "main_feature.mp4"
    original = file.read_bytes()
    old_time = file.stat().st_mtime_ns
    replacement = b"Z" * len(original)

    def active_alpha():
        return next(v for v in client.get("/api/videos").json()["items"] if v["title"] == "Movie Alpha")

    scan_library()
    first = active_alpha()["id"]
    client.put(f"/api/videos/{first}/progress", json={"watch_progress": 19}).raise_for_status()
    client.post(f"/api/videos/{first}/hotspots", json={"timestamp_sec": 2, "label": "A"}).raise_for_status()
    file.write_bytes(replacement)
    os.utime(file, ns=(old_time, old_time))
    assert scan_library()["added"] == 1
    second = active_alpha()
    assert second["id"] != first and second["watch_progress"] == 0 and second["hotspots"] == []
    assert client.get(f"/api/media/stream/{first}").status_code == 404
    assert client.get(f"/api/videos/{first}").json()["is_missing"] == 1
    client.put(f"/api/videos/{second['id']}/progress", json={"watch_progress": 7}).raise_for_status()

    # Restore A at its original path and keep B at another path in the same scan.
    other = media / "Relocated"
    other.mkdir()
    file.rename(other / "renamed.mp4")
    file.write_bytes(original)
    assert scan_library()["added"] == 0
    assert active_alpha()["id"] == first and active_alpha()["watch_progress"] == 19
    assert active_alpha()["hotspots"][0]["label"] == "A"
    moved = client.get(f"/api/videos/{second['id']}").json()
    assert moved["title"] == "Relocated" and moved["watch_progress"] == 7


@pytest.mark.parametrize("reverse", [False, True])
def test_pending_copies_reserve_original_before_renamed(test_env, reverse):
    from app.services.scanner import compute_fingerprint, scan_library

    client, media, _, _ = test_env
    src = media / "Movie Alpha" / "main_feature.mp4"
    folder = media / "A moved"
    folder.mkdir()
    (folder / "copy.mp4").write_bytes(src.read_bytes())
    fingerprint = compute_fingerprint(src)[1]
    records = [
        {"fingerprint": fingerprint, "folder_path": str(src.parent), "title": "Movie Alpha", "watch_progress": 11},
        {"fingerprint": fingerprint, "folder_path": str(media / "Old"), "title": "Old", "watch_progress": 23},
    ]
    if reverse:
        records.reverse()
    response = client.post("/api/backup/import", json={"data": {"videos": records}})
    assert response.json()["pending_videos"] == 2
    scan_library()
    films = {v["title"]: v for v in client.get("/api/videos").json()["items"]}
    assert films["Movie Alpha"]["watch_progress"] == 11
    assert films["A moved"]["watch_progress"] == 23


def test_sql_pages_match_full_list_and_all_filtered_ids(test_env):
    from app.services.scanner import scan_library

    client, _, _, _ = test_env
    scan_library()
    for sort in ("recent", "title", "release_date", "random"):
        query = {"sort": sort, "seed": 59, "direction": "desc"}
        full = client.get("/api/videos", params=query).json()["items"]
        pages = [client.get("/api/videos", params={**query, "limit": 1, "offset": i}).json()
                 for i in range(len(full))]
        assert [p["items"][0]["id"] for p in pages] == [v["id"] for v in full]
        assert all(p["total"] == len(full) for p in pages)
        assert client.get("/api/videos", params={**query, "offset": len(full)}).json()["items"] == []
    expected = client.get("/api/videos", params={"q": "Alpha"}).json()["items"]
    assert client.get("/api/videos/ids", params={"q": "Alpha"}).json() == [v["id"] for v in expected]
    vids = [v["id"] for v in full]
    for index, vid in enumerate(vids):
        client.post("/api/series/assign", json={"video_ids": [vid], "name": f"Group {index}"}).raise_for_status()
    tag = client.post("/api/tags", json={"name":"T", "color":"#222222"}).json()["id"]
    client.post(f"/api/videos/{vids[1]}/tags/{tag}").raise_for_status()
    filtered = client.get("/api/series", params={"q":"group", "tag_ids":tag, "limit":1}).json()
    assert filtered["total"] == 1 and filtered["items"][0]["name"] == "Group 1"
    second = client.get("/api/series", params={"offset":1, "limit":1}).json()
    assert second["total"] == 2 and second["items"][0]["name"] == "Group 1"
    options = client.get("/api/series", params={"compact":True}).json()
    assert [s["name"] for s in options["items"]] == ["Group 0", "Group 1"]


@pytest.mark.parametrize("seconds", [1, 30, 31, 3600, 12000, 12001, 30001, 360000])
def test_sprite_layout_covers_last_interval(seconds):
    from app.services import thumbnails as thumbs

    interval, count, rows = thumbs._layout(seconds)
    assert (count - 1) * interval < seconds <= count * interval
    assert count <= rows * thumbs.COLUMNS
    assert rows * thumbs.THUMB_HEIGHT <= 4096
    assert interval == 30 if seconds <= 12000 else interval > 30


def test_sprite_regenerates_truncated_cache_and_reuses_valid_output(test_env, monkeypatch):
    import json
    import subprocess
    from app.services import thumbnails as thumbs

    client, media, _, _ = test_env
    source = media / "Movie Beta" / "beta.mkv"
    old = dict(video_id=991, duration=32400, interval=30, cols=10, rows=100, count=1000,
               source_mtime=1, thumb_width=160, thumb_height=90, version=1)
    thumbs._sprite_path(991).write_bytes(b"old")
    thumbs._meta_path(991).write_text(json.dumps(old))
    assert thumbs.get_thumb_info(991) is None
    calls = []

    def render(cmd, **kwargs):
        calls.append(cmd)
        Path(cmd[-1]).write_bytes(b"new")
        return subprocess.CompletedProcess(cmd, 0)

    monkeypatch.setattr(thumbs, "ffmpeg_exists", lambda: True)
    # The background encoder probe also calls subprocess.run on Linux.
    monkeypatch.setattr(thumbs, "subprocess", SimpleNamespace(
        run=render, TimeoutExpired=subprocess.TimeoutExpired,
    ))
    info = thumbs.ensure_thumbnail(991, str(source), 32400, 1)
    assert info["interval"] == 81 and info["count"] == 400
    assert "fps=1/81:start_time=0:round=up" in calls[0][calls[0].index("-vf") + 1]
    assert client.get("/api/media/thumb-info/991").json() == info
    assert thumbs.ensure_thumbnail(991, str(source), 32400, 1) == info
    assert len(calls) == 1
    assert thumbs.ensure_thumbnail(991, str(source), 61, 1)["count"] == 3
    assert len(calls) == 2


@pytest.mark.parametrize("duration, budget", [(61, 300), (2076, 1038), (7536, 1800), (32400, 1800)])
def test_sprite_keyframe_input_and_timeout(test_env, monkeypatch, duration, budget):
    import subprocess
    from app.services import thumbnails as thumbs

    _, media, *_ = test_env
    source = media / "Movie Beta" / "beta.mkv"
    tmp = thumbs._sprite_path(992).with_suffix(".jpg.part")
    calls = []

    def timeout_render(cmd, **kwargs):
        calls.append(cmd)
        opt = cmd.index("-skip_frame")
        assert cmd[opt + 1] == "nokey" and opt < cmd.index("-i")
        assert kwargs["timeout"] == budget
        Path(cmd[-1]).write_bytes(b"partial")
        raise subprocess.TimeoutExpired(cmd, budget)

    monkeypatch.setattr(thumbs, "ffmpeg_exists", lambda: True)
    # The background encoder probe also calls subprocess.run on Linux.
    monkeypatch.setattr(thumbs, "subprocess", SimpleNamespace(
        run=timeout_render, TimeoutExpired=subprocess.TimeoutExpired,
    ))
    assert thumbs.ensure_thumbnail(992, str(source), duration, 1) is None
    assert len(calls) == 1
    assert not tmp.exists()
    assert not thumbs._sprite_path(992).exists()
    assert not thumbs._meta_path(992).exists()


def test_sprite_uses_last_keyframe_for_partial_interval(test_env):
    import shutil
    import subprocess
    from app.services import thumbnails as thumbs

    if not shutil.which("ffmpeg"):
        pytest.skip("requires FFmpeg")
    _, media, *_ = test_env
    source = media / "tail.mp4"
    # The final keyframe before 30s is red. Padding after fps alone would duplicate blue.
    pattern = "color=blue:s=160x90:r=1:d=31,drawbox=c=red:t=fill:enable='gte(t,20)'"
    ff = ["ffmpeg", "-nostdin", "-loglevel", "error"]
    subprocess.run([*ff, "-f", "lavfi", "-i", pattern, "-c:v", "mpeg4",
                    "-g", "7", str(source)], check=True, timeout=15)
    assert thumbs.ensure_thumbnail(993, str(source), 31, 1)["count"] == 2
    samples = subprocess.check_output(
        [*ff, "-i", str(thumbs._sprite_path(993)), "-vf", "crop=320:90:0:0",
         "-pix_fmt", "rgb24", "-f", "rawvideo", "-"], timeout=15)
    assert samples[80 * 3 + 2] > 170 and samples[240 * 3] > 170


def test_sprite_poll_does_not_restart_worker(test_env, monkeypatch):
    from app.routers import media

    client, *_ = test_env
    calls = []
    monkeypatch.setattr(media, "schedule_thumbnail_generation", lambda: calls.append(1))
    assert client.get("/api/media/thumb-info/998").status_code == 404
    assert client.get("/api/media/thumb-info/998?schedule=false").status_code == 404
    assert calls == [1]


def test_thumbnail_worker_coalesces_scans(monkeypatch):
    import threading
    from app.services import thumbnails as thumbs

    passes = []
    def generate():
        passes.append(1)
        if len(passes) == 1:
            thumbs.schedule_thumbnail_generation(after_scan=True)
            thumbs.schedule_thumbnail_generation(after_scan=True)
        thumbs.schedule_thumbnail_generation()

    monkeypatch.setattr(thumbs, "_worker", threading.current_thread())
    monkeypatch.setattr(thumbs, "_rescan_requested", False)
    monkeypatch.setattr(thumbs, "_generate_all", generate)
    thumbs._run_worker()
    assert passes == [1, 1]
    assert thumbs._worker is None


def test_health_and_thumbnail_job_status(test_env):
    client, _, _, _ = test_env

    health = client.get("/api/health")
    assert health.status_code == 200
    assert health.json()["status"] == "ok"
    assert health.json()["version"]

    status = client.get("/api/media/thumbs/status")
    assert status.status_code == 200
    data = status.json()
    for key in ("running", "total", "processed", "succeeded", "failed", "cached"):
        assert key in data
    assert data["cached"] >= 0

    jobs = client.get("/api/jobs")
    assert jobs.status_code == 200
    assert "items" in jobs.json()
    assert "latest" in jobs.json()

    from app.database import SCHEMA_VERSION

    assert SCHEMA_VERSION >= 4


def test_scan_requires_explicit_root(test_env):
    client, _, _, _ = test_env
    from app.database import db_session, set_setting
    from app.services.scanner import scan_library

    with db_session() as conn:
        set_setting(conn, "scan_roots", [])

    response = client.post("/api/videos/scan")
    assert response.status_code == 200
    body = response.json()
    assert body["started"] is False
    assert body["reason"] == "no_scan_roots"

    status = scan_library()
    assert status["running"] is False
    assert status["total_scanned"] == 0
    assert "未配置扫描目录" in status["error"]


def test_scan_fingerprint_rename_duplicate_and_streaming(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import compute_fingerprint, scan_library

    # 1. Default auth is disabled
    r = client.get("/api/auth/status")
    assert r.status_code == 200
    assert r.json()["authenticated"] is True

    # 2. Initial scan
    st = scan_library()
    assert st["total_scanned"] == 2
    assert st["added"] == 2

    # 3. Incremental scan on unchanged files skips update (I01)
    st_inc = scan_library()
    assert st_inc["unchanged"] == 2
    assert st_inc["updated"] == 0

    res = client.get("/api/videos")
    items = res.json()["items"]
    assert len(items) == 2

    alpha = next(v for v in items if v["title"] == "Movie Alpha")
    assert alpha["has_cover"] is True
    assert alpha["cover_source"] == "local"
    assert alpha["cover_path"].endswith("cover.jpg")
    assert alpha["file_size"] == 300

    # 4. Short file fingerprint matches literal head 64KB + tail 64KB (I03)
    short_file = media_dir / "Movie Beta" / "short_96k.mp4"
    payload_96k = (b"A" * 65536) + (b"B" * 32768)
    short_file.write_bytes(payload_96k)
    sz, fp = compute_fingerprint(short_file)
    expected_md5 = hashlib.md5(payload_96k[:65536] + payload_96k[-65536:]).hexdigest()
    assert fp == f"{sz}_{expected_md5}"
    short_file.unlink()

    # 5. Verify HTTP 206 Range streaming
    stream_res = client.get(
        f"/api/media/stream/{alpha['id']}",
        headers={"Range": "bytes=0-9"},
    )
    assert stream_res.status_code == 206
    assert stream_res.headers["Content-Range"] == "bytes 0-9/300"
    assert stream_res.content == b"ABCDEFGHIJ"

    # 6. Create tags, bind to alpha, add hotspot & progress
    t1 = client.post("/api/tags", json={"name": "Sci-Fi", "color": "#3b82f6"}).json()
    t2 = client.post("/api/tags", json={"name": "4K", "color": "#10b981"}).json()
    client.post(f"/api/videos/{alpha['id']}/tags/{t1['id']}")
    client.post(f"/api/videos/{alpha['id']}/tags/{t2['id']}")
    client.put(f"/api/videos/{alpha['id']}/progress", json={"watch_progress": 42.5})
    client.post(f"/api/videos/{alpha['id']}/hotspots", json={"timestamp_sec": 12.0, "label": "Intro"})

    # 7. Rename subfolder on disk -> re-scan -> fingerprint preserves tags, progress, hotspots
    (media_dir / "Movie Alpha").rename(media_dir / "Movie Alpha Renamed")
    st2 = scan_library()
    assert st2["updated"] == 1
    assert st2["unchanged"] == 1

    alpha_after = client.get(f"/api/videos/{alpha['id']}").json()
    assert alpha_after["title"] == "Movie Alpha Renamed"
    assert alpha_after["watch_progress"] == 42.5
    assert len(alpha_after["tags"]) == 2
    assert len(alpha_after["hotspots"]) == 1

    # 8. Duplicate video in a second folder -> both coexist without overwriting (D02)
    dup_dir = media_dir / "Movie Alpha Copy"
    dup_dir.mkdir()
    (dup_dir / "main_feature.mp4").write_bytes(b"ABCDEFGHIJ" * 30)
    st3 = scan_library()
    assert st3["added"] == 1
    all_titles = {v["title"] for v in client.get("/api/videos").json()["items"]}
    assert "Movie Alpha Renamed" in all_titles
    assert "Movie Alpha Copy" in all_titles


def test_backup_before_scan_fulfillment(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import compute_fingerprint, scan_library

    _, fp = compute_fingerprint(media_dir / "Movie Alpha" / "main_feature.mp4")
    backup_payload = {
        "version": 1,
        "tags": [{"name": "Fav", "color": "#ef4444", "sort_order": 0}],
        "videos": [
            {
                "fingerprint": fp,
                "title": "Movie Alpha",
                "watch_progress": 19.5,
                "last_watched_at": None,
                "tags": ["Fav"],
                "hotspots": [{"timestamp_sec": 7.0, "label": "Peak"}],
            }
        ],
    }

    # Import into empty DB BEFORE scanning (D01)
    imp = client.post("/api/backup/import", json={"data": backup_payload})
    assert imp.status_code == 200
    assert imp.json()["pending_videos"] == 1

    # Now scan -> pending backup is automatically applied!
    scan_library()
    items = client.get("/api/videos").json()["items"]
    alpha = next(v for v in items if v["title"] == "Movie Alpha")
    assert alpha["watch_progress"] == 19.5
    assert [t["name"] for t in alpha["tags"]] == ["Fav"]
    assert len(alpha["hotspots"]) == 1
    assert alpha["hotspots"][0]["label"] == "Peak"


def test_auth_token_invalidation_and_session_security(test_env):
    client, _, _, _ = test_env
    from app.auth import create_access_token

    # Anonymous token crafted before lock screen is enabled
    anon_token = create_access_token("anonymous", 1)

    # Enable PIN lock screen -> bumps token_version
    setup = client.post("/api/auth/setup", json={"auth_enabled": True, "pin": TEST_PIN})
    assert setup.status_code == 200
    first_token = setup.json()["access_token"]

    # Anonymous token must be rejected (S02)
    assert client.get("/api/videos", headers={"Authorization": f"Bearer {anon_token}"}).status_code == 401
    assert client.get("/api/videos").status_code == 401

    # Valid token works
    assert client.get("/api/videos", headers={"Authorization": f"Bearer {first_token}"}).status_code == 200

    # Change PIN -> invalidates previous token!
    setup2 = client.post(
        "/api/auth/setup",
        json={"auth_enabled": True, "pin": CHANGED_PIN},
        headers={"Authorization": f"Bearer {first_token}"},
    )
    assert setup2.status_code == 200
    second_token = setup2.json()["access_token"]
    assert client.get("/api/videos", headers={"Authorization": f"Bearer {first_token}"}).status_code == 401
    assert client.get("/api/videos", headers={"Authorization": f"Bearer {second_token}"}).status_code == 200


def test_v1_db_inplace_migration_and_duplicate_backup_restore(test_env):
    client, media_dir, config_dir, _ = test_env
    import sqlite3
    from app.database import init_db
    from app.services.scanner import compute_fingerprint, compute_legacy_fingerprint, scan_library

    # Create a duplicate copy of Movie Alpha so two folders share identical video content
    dup_dir = media_dir / "Movie Alpha Copy"
    dup_dir.mkdir()
    (dup_dir / "main_feature.mp4").write_bytes(b"ABCDEFGHIJ" * 30)

    # Create a short 96KB video in Movie Beta to test legacy v1 fingerprint compatibility
    short_file = media_dir / "Movie Beta" / "short_96k.mp4"
    short_file.write_bytes((b"A" * 65536) + (b"B" * 32768))

    # 1. Test D01: two identical-video folders with distinct progress/tags/hotspots
    scan_library()
    items = client.get("/api/videos").json()["items"]
    alpha = next(v for v in items if v["title"] == "Movie Alpha")
    copy_v = next(v for v in items if v["title"] == "Movie Alpha Copy")

    t_a = client.post("/api/tags", json={"name": "TagA", "color": "#111111"}).json()
    t_c = client.post("/api/tags", json={"name": "TagC", "color": "#222222"}).json()
    client.post(f"/api/videos/{alpha['id']}/tags/{t_a['id']}")
    client.post(f"/api/videos/{copy_v['id']}/tags/{t_c['id']}")
    client.put(f"/api/videos/{alpha['id']}/progress", json={"watch_progress": 2.0})
    client.put(f"/api/videos/{copy_v['id']}/progress", json={"watch_progress": 11.0})
    client.post(f"/api/videos/{alpha['id']}/hotspots", json={"timestamp_sec": 1.0, "label": "HA"})
    client.post(f"/api/videos/{copy_v['id']}/hotspots", json={"timestamp_sec": 5.0, "label": "HC"})

    exported = client.get("/api/backup/export").json()

    # Replace Movie Beta's entries in exported with a legacy v1 fingerprint to simulate v1 export
    _, legacy_fp = compute_legacy_fingerprint(short_file)
    exported["videos"] = [v for v in exported["videos"] if "Movie Beta" not in v["title"]]
    exported["videos"].append(
        {
            "fingerprint": legacy_fp,
            "title": "Movie Beta",
            "watch_progress": 0.5,
            "tags": ["TagA"],
            "hotspots": [{"timestamp_sec": 0.2, "label": "LegacyHS"}],
        }
    )

    db_file = config_dir / "media.db"
    conn = sqlite3.connect(str(db_file))
    conn.executescript("DELETE FROM hotspots; DELETE FROM video_tags; DELETE FROM tags; DELETE FROM videos; DELETE FROM pending_backups;")
    conn.commit()
    conn.close()

    imp = client.post("/api/backup/import", json={"data": exported})
    assert imp.status_code == 200
    assert imp.json()["pending_videos"] >= 3

    scan_library()
    items2 = client.get("/api/videos").json()["items"]
    a2 = next(v for v in items2 if v["title"] == "Movie Alpha")
    c2 = next(v for v in items2 if v["title"] == "Movie Alpha Copy")
    b2 = next(v for v in items2 if v["file_size"] == 98304)

    assert a2["watch_progress"] == 2.0
    assert [t["name"] for t in a2["tags"]] == ["TagA"]
    assert a2["hotspots"][0]["label"] == "HA"

    assert c2["watch_progress"] == 11.0
    assert [t["name"] for t in c2["tags"]] == ["TagC"]
    assert c2["hotspots"][0]["label"] == "HC"

    assert b2["watch_progress"] == 0.5
    assert [t["name"] for t in b2["tags"]] == ["TagA"]
    assert b2["hotspots"][0]["label"] == "LegacyHS"

    # 2. Test I01: adding poster.jpg to Movie Beta updates cover on incremental scan
    (media_dir / "Movie Beta" / "poster.jpg").write_bytes(b"poster-bytes")
    st_cov = scan_library()
    assert st_cov["updated"] == 2  # both videos of that folder pick up the new cover
    b3 = client.get(f"/api/videos/{b2['id']}").json()
    assert b3["cover_source"] == "local"
    assert b3["cover_path"].endswith("poster.jpg")

    # 3. Test R1: simulate v1 DB schema (fingerprint UNIQUE, no video_mtime) and migrate in-place
    conn = sqlite3.connect(str(db_file))
    conn.executescript(
        """
        PRAGMA foreign_keys=OFF;
        DROP TABLE IF EXISTS pending_backups;
        CREATE TABLE videos_v1 (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            fingerprint TEXT NOT NULL UNIQUE,
            title TEXT NOT NULL,
            folder_path TEXT NOT NULL,
            video_path TEXT NOT NULL,
            cover_path TEXT,
            cover_source TEXT DEFAULT 'none',
            file_size INTEGER NOT NULL DEFAULT 0,
            duration REAL DEFAULT 0,
            width INTEGER DEFAULT 0,
            height INTEGER DEFAULT 0,
            video_codec TEXT DEFAULT '',
            audio_codec TEXT DEFAULT '',
            watch_progress REAL DEFAULT 0,
            last_watched_at TEXT,
            is_missing INTEGER DEFAULT 0,
            created_at TEXT NOT NULL DEFAULT (datetime('now')),
            updated_at TEXT NOT NULL DEFAULT (datetime('now'))
        );
        INSERT INTO videos_v1 (
            id, fingerprint, title, folder_path, video_path,
            cover_path, cover_source, file_size, duration, width, height,
            video_codec, audio_codec, watch_progress, last_watched_at, is_missing
        )
        SELECT id, fingerprint, title, folder_path, video_path,
            cover_path, cover_source, file_size, duration, width, height,
            video_codec, audio_codec, watch_progress, last_watched_at, is_missing
        FROM videos WHERE title != 'Movie Alpha Copy';
        DROP TABLE videos;
        ALTER TABLE videos_v1 RENAME TO videos;
        PRAGMA foreign_keys=ON;
        """
    )
    conn.commit()
    conn.close()

    init_db()
    st_mig = scan_library()
    assert st_mig["error"] is None
    assert st_mig["added"] == 1  # Movie Alpha Copy re-added without UNIQUE constraint error


def test_multi_video_folder_indexes_each_file(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import scan_library

    series = media_dir / "Series"
    series.mkdir()
    for i in range(3):
        (series / f"ep{i + 1}.mp4").write_bytes((f"EPISODE-{i}".encode()) * 40)

    scan_library()
    items = client.get("/api/videos").json()["items"]
    titles = sorted(v["title"] for v in items if v["folder_path"].endswith("Series"))
    assert titles == ["Series 1", "Series 2", "Series 3"]
    fps = [v["fingerprint"] for v in items if v["folder_path"].endswith("Series")]
    assert len(set(fps)) == 3

    # A single-video folder keeps the folder name as title
    assert any(v["title"] == "Movie Beta" for v in items)

    # Rescanning is stable and keeps the numbered titles
    st = scan_library()
    assert st["added"] == 0
    again = client.get("/api/videos").json()["items"]
    assert sorted(v["title"] for v in again if v["folder_path"].endswith("Series")) == [
        "Series 1",
        "Series 2",
        "Series 3",
    ]


def test_list_pagination_and_tag_validation(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import scan_library

    scan_library()
    one = client.get("/api/videos?limit=1").json()
    assert len(one["items"]) == 1
    assert one["limit"] == 1

    vid = one["items"][0]["id"]
    assert client.post(f"/api/videos/{vid}/tags/99999").status_code == 404
    assert client.post("/api/videos/99999/tags/1").status_code == 404
    assert client.post(
        "/api/videos/batch-tags", json={"video_ids": [vid], "tag_ids": [99999], "action": "add"}
    ).status_code == 404


def test_progress_is_clamped_to_duration(test_env):
    client, media_dir, config_dir, _ = test_env
    import sqlite3
    from app.services.scanner import scan_library

    scan_library()
    vid = client.get("/api/videos").json()["items"][0]["id"]
    with sqlite3.connect(str(config_dir / "media.db")) as conn:
        conn.execute("UPDATE videos SET duration = 10.0 WHERE id = ?", (vid,))
    res = client.put(f"/api/videos/{vid}/progress", json={"watch_progress": 99.0})
    assert res.status_code == 200
    assert res.json()["watch_progress"] == 10.0


def test_multi_range_streaming(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import scan_library

    scan_library()
    alpha = next(v for v in client.get("/api/videos").json()["items"] if v["title"] == "Movie Alpha")
    res = client.get(
        f"/api/media/stream/{alpha['id']}", headers={"Range": "bytes=0-9,20-29"}
    )
    assert res.status_code == 206
    assert "multipart/byteranges" in res.headers["content-type"]
    body = res.content
    assert b"Content-Range: bytes 0-9/300" in body
    assert b"Content-Range: bytes 20-29/300" in body
    assert b"ABCDEFGHIJ" in body


def test_login_rate_limit(test_env):
    client, _, _, _ = test_env

    setup = client.post("/api/auth/setup", json={"auth_enabled": True, "pin": TEST_PIN})
    assert setup.status_code == 200

    for _ in range(5):
        assert client.post("/api/auth/login", json={"pin": WRONG_PIN}).status_code == 401
    blocked = client.post("/api/auth/login", json={"pin": TEST_PIN})
    assert blocked.status_code == 429
    assert "Retry-After" in blocked.headers


def test_transcode_concurrency_limit(monkeypatch):
    import time as _time
    from app.services import ffmpeg_service as fs

    class AliveProc:
        def poll(self):
            return None

    monkeypatch.setattr(fs, "ffmpeg_exists", lambda: True)
    monkeypatch.setattr(fs, "has_qsv_support", lambda *a, **k: False)
    monkeypatch.setattr(fs, "MAX_CONCURRENT_TRANSCODES", 1)
    monkeypatch.setattr(
        fs,
        "_hls_processes",
        {"7_480p_0": {"process": AliveProc(), "dir": "/tmp/none", "last_access": _time.time()}},
    )
    try:
        fs.start_hls_stream(7, "/tmp/x.mp4", "480p", "", 0)
    except fs.TranscodeBusy:
        pass
    else:
        raise AssertionError("expected TranscodeBusy")


def test_qsv_probe_uses_real_encode(monkeypatch):
    from app.services import ffmpeg_service as fs

    calls = []

    class Result:
        def __init__(self, rc):
            self.returncode = rc

    def fake_run(cmd, capture_output=False, timeout=None):
        calls.append(cmd)
        return Result(1)  # encoder listed but the MFX session fails (driver/group problem)

    monkeypatch.setattr(fs, "_has_dri_device", lambda: True)
    monkeypatch.setattr(fs, "ffmpeg_exists", lambda: True)
    monkeypatch.setattr(fs.subprocess, "run", fake_run)
    monkeypatch.setattr(fs, "_qsv_available", None, raising=False)
    monkeypatch.setattr(fs, "_qsv_checked_at", 0.0, raising=False)

    assert fs.has_qsv_support(force_refresh=True) is False
    assert any("h264_qsv" in c for c in calls[0])
    assert any("lavfi" in " ".join(c) for c in calls)

    # A real successful encode flips the cached result.
    def ok_run(cmd, capture_output=False, timeout=None):
        calls.append(cmd)
        return Result(0)

    monkeypatch.setattr(fs.subprocess, "run", ok_run)
    assert fs.has_qsv_support(force_refresh=True) is True

    # Cached: no extra encode within the TTL.
    before = len(calls)
    assert fs.has_qsv_support() is True
    assert len(calls) == before


def test_encoder_fallback_order(monkeypatch):
    from app.services import ffmpeg_service as fs

    monkeypatch.delenv("HLS_ENCODER", raising=False)
    monkeypatch.setattr(fs, "has_qsv_support", lambda *a, **k: True)
    monkeypatch.setattr(fs, "has_vaapi_support", lambda *a, **k: True)
    assert fs._encoder_candidates("720p") == ["qsv", "vaapi", "cpu"]
    monkeypatch.setattr(fs, "has_qsv_support", lambda *a, **k: False)
    assert fs._encoder_candidates("720p") == ["vaapi", "cpu"]
    assert fs._encoder_candidates("remux") == ["cpu"]
    monkeypatch.setenv("HLS_ENCODER", "cpu")
    assert fs._encoder_candidates("720p") == ["cpu"]


def test_hls_command_encodes_without_qsv_filters():
    from pathlib import Path
    from app.services import ffmpeg_service as fs

    session = Path("/tmp/sess")
    playlist = session / "index.m3u8"
    qsv = fs._build_hls_cmd("in.mkv", "480p", "h264", session, playlist, "qsv", 0)
    assert "-hwaccel" not in qsv
    assert "scale_qsv" not in " ".join(qsv)
    assert "h264_qsv" in qsv
    assert "if(gt(ih,iw),min(480,iw),-2)" in " ".join(qsv)
    assert "if(gt(ih,iw),-2,min(480,ih))" in " ".join(qsv)

    vaapi = fs._build_hls_cmd("in.mkv", "480p", "h264", session, playlist, "vaapi", 0)
    assert "-vaapi_device" in vaapi
    assert "h264_vaapi" in vaapi
    assert "format=nv12,hwupload" in " ".join(vaapi)

    cpu = fs._build_hls_cmd("in.mkv", "480p", "h264", session, playlist, "cpu", 0)
    assert "libx264" in cpu


def test_vaapi_device_env_precedence(monkeypatch):
    from app.services import ffmpeg_service as fs

    monkeypatch.setenv("VAAPI_DEVICE", "/dev/dri/renderD129")
    monkeypatch.setenv("QSV_DEVICE", "/dev/dri/renderD128")
    assert fs._vaapi_device() == "/dev/dri/renderD129"
    monkeypatch.delenv("VAAPI_DEVICE")
    assert fs._vaapi_device() == "/dev/dri/renderD128"
    monkeypatch.delenv("QSV_DEVICE")
    assert fs._vaapi_device().startswith("/dev/dri/")


def test_uhd_hls_playlist_segments_and_stop(test_env, monkeypatch):
    from app.routers import media
    from app.services import ffmpeg_service as fs
    from app.services.scanner import scan_library

    client, *_ = test_env
    scan_library()
    vid = client.get("/api/videos").json()["items"][0]["id"]
    session = media.TRANSCODE_DIR / fs.session_key(vid, "2160p", 0)
    session.mkdir(parents=True)
    playlist = session / "index.m3u8"
    playlist.write_text("#EXTM3U\nseg_00000.ts\n")
    (session / "seg_00000.ts").write_bytes(b"segment")
    for encoder in ("qsv", "vaapi", "cpu"):
        cmd = fs._build_hls_cmd("in.mkv", "2160p", "h264", session, playlist, encoder, 0)
        assert "min(2160,iw)" in cmd[cmd.index("-vf") + 1]
        assert "min(2160,ih)" in cmd[cmd.index("-vf") + 1]

    def open_stream(video_id, path, quality, codec, **kwargs):
        assert video_id == vid and quality == "2160p"
        return playlist

    monkeypatch.setattr(media, "start_hls_stream", open_stream)
    monkeypatch.setattr(media, "stop_hls_session", lambda i, q, *_: i == vid and q == "2160p")
    url = f"/api/media/hls/{vid}/2160p/0"
    assert client.get(f"{url}/index.m3u8").text.startswith("#EXTM3U")
    assert client.get(f"{url}/seg_00000.ts").content == b"segment"
    assert client.delete(url).json()["stopped"] is True


def test_legacy_hls_routes_and_api_404(test_env):
    client, media_dir, _, _ = test_env
    from app.services.scanner import scan_library

    scan_library()
    vid = client.get("/api/videos").json()["items"][0]["id"]

    # Legacy URLs without the start offset must hit the compatibility routes.
    assert client.get(f"/api/media/hls/{vid}/bogus/index.m3u8").status_code == 400
    assert client.get(f"/api/media/hls/{vid}/bogus/seg_00000.ts").status_code == 400

    # A valid-quality legacy segment URL resolves to the segment handler (404 = no file yet),
    # it must not fall through to the SPA catch-all or a 405/422.
    legacy_seg = client.get(f"/api/media/hls/{vid}/720p/seg_00000.ts")
    assert legacy_seg.status_code == 404
    assert "application/json" in legacy_seg.headers.get("content-type", "")

    # Unknown API paths are JSON 404s, never the SPA index.
    missing = client.get("/api/definitely-not-a-route")
    assert missing.status_code == 404


def test_release_date_manual_lock_and_ai_rules(test_env):
    client, _, _, _ = test_env
    from app.services.scanner import scan_library

    scan_library()
    vid = client.get("/api/videos").json()["items"][0]["id"]

    # AI fills an unknown date.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2024-04-07", "expected_release_date": None, "source": "ai"},
    )
    assert r.status_code == 200, r.text
    assert r.json()["release_date_source"] == "ai"
    assert r.json()["release_date_locked"] is False

    # A second AI pass cannot overwrite it.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2024-05-01", "expected_release_date": "2024-04-07", "source": "ai"},
    )
    assert r.status_code == 409

    # Manual edit wins and locks.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2023-12-31", "expected_release_date": "2024-04-07"},
    )
    assert r.status_code == 200, r.text
    assert r.json()["release_date_source"] == "manual"
    assert r.json()["release_date_locked"] is True

    # AI stays blocked even when the expected value matches.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2022-01-01", "expected_release_date": "2023-12-31", "source": "ai"},
    )
    assert r.status_code == 409

    # Stale expected value still raises the concurrency conflict.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2022-01-01", "expected_release_date": None},
    )
    assert r.status_code == 409

    # Manual clearing records "checked, no date" and keeps the lock.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": None, "expected_release_date": "2023-12-31"},
    )
    assert r.status_code == 200
    assert r.json()["release_date"] is None
    assert client.get(f"/api/videos/{vid}").json()["release_date"] is None

    # Explicit unlock lets AI write again.
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": None, "expected_release_date": None, "locked": False},
    )
    assert r.status_code == 200
    r = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2020-02-29", "expected_release_date": None, "source": "ai"},
    )
    assert r.status_code == 200

    # Invalid calendar dates are rejected.
    bad = client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2023-02-30", "expected_release_date": "2020-02-29"},
    )
    assert bad.status_code == 422


def test_sort_title_natural_order_and_unknown_date_last(test_env):
    client, media_dir, config_dir, _ = test_env
    import sqlite3
    from app.services.scanner import scan_library

    for name in ["测试影片", "案例甲", "第2集", "第10集"]:
        folder = media_dir / name
        folder.mkdir()
        (folder / f"{name}.mp4").write_bytes(b"Z" * (100 + len(name)))
    scan_library()

    titles = [v["title"] for v in client.get("/api/videos?sort=title&direction=asc").json()["items"]]
    assert titles.index("案例甲") < titles.index("测试影片")
    assert titles.index("第2集") < titles.index("第10集")

    # Unknown dates go last in both directions; zero rows exist yet, so set two.
    items = client.get("/api/videos?sort=recent").json()["items"]
    with sqlite3.connect(str(config_dir / "media.db")) as conn:
        conn.execute("UPDATE videos SET release_date = '2024-04-07' WHERE id = ?", (items[0]["id"],))
        conn.execute("UPDATE videos SET release_date = '2019-01-01' WHERE id = ?", (items[1]["id"],))
    asc = client.get("/api/videos?sort=release_date&direction=asc").json()["items"]
    desc = client.get("/api/videos?sort=release_date&direction=desc").json()["items"]
    assert asc[0]["release_date"] == "2019-01-01"
    assert desc[0]["release_date"] == "2024-04-07"
    assert asc[-1]["release_date"] is None
    assert desc[-1]["release_date"] is None

    # Same seed yields the same order; different strings still include every id.
    a = client.get("/api/videos?sort=random&seed=42").json()["items"]
    b = client.get("/api/videos?sort=random&seed=42").json()["items"]
    c = client.get("/api/videos?sort=random&seed=43").json()["items"]
    assert [v["id"] for v in a] == [v["id"] for v in b]
    assert sorted(v["id"] for v in a) == sorted(v["id"] for v in c)

    # total is the real filtered count, not the returned page size.
    page = client.get("/api/videos?limit=2").json()
    assert page["total"] == 6
    assert len(page["items"]) == 2


def test_rebuild_migration_keeps_release_date(test_env):
    client, _, config_dir, _ = test_env
    import sqlite3
    from app.database import init_db
    from app.services.scanner import scan_library

    scan_library()
    vid = client.get("/api/videos").json()["items"][0]["id"]
    client.put(
        f"/api/videos/{vid}/release-date",
        json={"release_date": "2018-06-01", "expected_release_date": None},
    )

    # Force the legacy rebuild branch, then re-init twice to prove idempotence.
    with sqlite3.connect(str(config_dir / "media.db")) as conn:
        conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_fp_tmp ON videos(fingerprint)")
    init_db()
    init_db()

    row = client.get(f"/api/videos/{vid}").json()
    assert row["release_date"] == "2018-06-01"
    assert row["release_date_locked"] == 1
    assert client.get("/api/videos").json()["total"] == 2


def test_sort_keys_cover_mixed_titles():
    from app.services.sortkeys import build_sort_keys, prefix_key

    assert build_sort_keys("第2集")[0] < build_sort_keys("第10集")[0]
    assert build_sort_keys("测试")[1].startswith("ceshi")
    assert prefix_key(build_sort_keys("测试")[0], "测试").startswith("c")
    assert build_sort_keys("") == ("", "")


def test_series_grouping_order_and_backup(test_env):
    client, media_dir, config_dir, _ = test_env
    import sqlite3
    from app.services.scanner import scan_library

    folder = media_dir / "测试番"
    folder.mkdir()
    (folder / "cover.jpg").write_bytes(b"J" * 64)
    for name in ["第2集.mp4", "第10集.mp4", "S01E03.mkv"]:
        (folder / name).write_bytes(b"E" * (120 + len(name)))
    scan_library()

    ids = [v["id"] for v in client.get("/api/videos?q=测试番").json()["items"]]
    assert len(ids) == 3

    created = client.post("/api/series/assign", json={"video_ids": ids, "name": "测试番"}).json()
    series_id = created["series_id"]
    assert created["series_name"] == "测试番"

    tag_a = client.post("/api/tags", json={"name": "系列标签A", "color": "#112233"}).json()
    tag_b = client.post("/api/tags", json={"name": "系列标签B", "color": "#445566"}).json()
    client.post(f"/api/videos/{ids[0]}/tags/{tag_a['id']}")
    client.post(f"/api/videos/{ids[1]}/tags/{tag_b['id']}")

    detail = client.get(f"/api/series/{series_id}").json()
    assert detail["episode_count"] == 3
    assert {t["id"] for t in detail["tags"]} == {tag_a["id"], tag_b["id"]}
    assert {e["id"] for e in detail["episodes"] if e["tags"]} == {ids[0], ids[1]}
    assert [e["episode_number"] for e in detail["episodes"]] == [2, 3, 10]
    # 双端系列海报用第一张有封面的分集；封面走已有 /api/media/cover/{id}。
    assert detail["cover_video_id"] == detail["episodes"][0]["id"]

    listing = client.get("/api/series").json()["items"]
    assert listing[0]["episode_count"] == 3
    assert listing[0]["cover_video_id"] == detail["episodes"][0]["id"]
    assert {t["id"] for t in listing[0]["tags"]} == {tag_a["id"], tag_b["id"]}

    # Manual correction: move episode 10 to the front.
    client.put(f"/api/series/{series_id}/episodes", json={"items": [
        {"video_id": detail["episodes"][2]["id"], "season_number": 1, "episode_number": 1, "episode_order": 1}
    ]})
    detail = client.get(f"/api/series/{series_id}").json()
    assert detail["episodes"][0]["episode_number"] == 1

    # Duplicate names are rejected, and the folder name can be reused.
    assert client.post("/api/series", json={"name": "测试番"}).json()["created"] is False
    assert client.post("/api/series", json={"name": "另一个"}).json()["created"] is True

    # Export/import keeps membership by name, not by id.
    exported = client.get("/api/backup/export").json()
    assert exported["series"][0]["name"] == "测试番"
    assert any(v.get("series_name") == "测试番" for v in exported["videos"])

    with sqlite3.connect(str(config_dir / "media.db")) as conn:
        conn.execute("UPDATE videos SET series_id = NULL")
        conn.execute("DELETE FROM series")
    imp = client.post("/api/backup/import", json={"data": exported}).json()
    assert imp["pending_videos"] == 0
    assert client.get("/api/series").json()["items"][0]["name"] == "测试番"

    # Detach removes membership only; the video records survive.
    series_id = client.get("/api/series").json()["items"][0]["id"]
    ep_id = client.get(f"/api/series/{series_id}").json()["episodes"][0]["id"]
    assert client.request("POST", "/api/series/assign",
                          json={"video_ids": [ep_id], "action": "detach"}).status_code == 200
    assert client.get(f"/api/videos/{ep_id}").status_code == 200
    assert client.get("/api/series").json()["items"][0]["episode_count"] == 2


def test_episode_parser_variants():
    from app.services.episode import parse_episode

    assert parse_episode("Show.S02E07.1080p.mkv") == (2, 7)
    assert parse_episode("第02集.mp4") == (None, 2)
    assert parse_episode("第 10 话.mp4") == (None, 10)
    assert parse_episode("EP07.mp4") == (None, 7)
    assert parse_episode("演示系列 3") == (None, 3)
    assert parse_episode("2023") == (None, None)


def test_real_episode_resume_and_filtered_series_stats(test_env):
    client, *_ = test_env
    from app.services.scanner import scan_library
    from app.database import db_session
    scan_library()
    ids = [v["id"] for v in client.get("/api/videos").json()["items"]]
    sid = client.post("/api/series/assign", json={"video_ids": ids, "name": "Show A"}).json()["series_id"]
    client.post("/api/series", json={"name": "Show B"})
    url = f"/api/series/{sid}"
    first, second = [e["id"] for e in client.get(url).json()["episodes"]]
    assert client.get(url).json()["continue_episode_id"] == first
    assert client.get("/api/series").json()["played_series_count"] == 0
    for vid, value, count in [(second, 3.25, 1), (second, 4.7, 1), (first, 1.25, 2)]:
        client.put(f"/api/videos/{vid}/progress", json={"watch_progress": value}).raise_for_status()
        data = client.get(url).json()
        assert (data["watched_count"], data["continue_episode_id"], data["continue_position"]) == (count, vid, value)
    assert client.get("/api/series?limit=1&offset=1").json()["played_series_count"] == 1
    assert client.get("/api/series?q=Show%20B").json()["played_series_count"] == 0
    with db_session() as conn:
        conn.execute("UPDATE videos SET is_missing=1 WHERE id=?", (first,))
    assert client.get(url).json()["continue_episode_id"] == second
    client.put(f"/api/videos/{second}/progress", json={"watch_progress": 0})
    assert client.get("/api/series").json()["played_series_count"] == 0


def test_cache_cleanup_only_known_idle_playlists(test_env):
    client, *_ = test_env
    from app.services import ffmpeg_service as ff
    dirs = [ff.TRANSCODE_DIR / name for name in ("1_720p_0", "2_1080p_0", "3_remux_0", "other")]
    for d in dirs:
        d.mkdir(parents=True)
        (d / "index.m3u8").write_bytes(b"abc")
    # Real FFmpeg sessions always have a log, even when stderr is empty.
    for d in dirs:
        (d / "ffmpeg.log").write_bytes(b"log")
        (d / "seg_00001.ts").write_bytes(b"data")
    (dirs[2] / "keep.txt").write_bytes(b"not cache")
    ff._hls_processes[dirs[1].name] = {"viewers": {}}
    try:
        url = "/api/media/transcode-cache"
        assert client.get(url).json() == {"idle_bytes": 10, "active_bytes": 10, "failed": 0}
        assert client.delete(url).json()["idle_bytes"] == 0
        assert not dirs[0].exists()
        assert all((d / "index.m3u8").exists() for d in dirs[1:])
    finally:
        ff._hls_processes.pop(dirs[1].name, None)


def test_cache_quota_removes_only_oldest_known_idle_session(test_env, monkeypatch):
    from app.services import ffmpeg_service as ff

    dirs = [ff.TRANSCODE_DIR / name for name in ("1_2160p_0", "2_720p_0", "3_remux_0", "other", "4_480p_0")]
    for i, folder in enumerate(dirs):
        folder.mkdir()
        (folder / "ffmpeg.log").write_bytes(b"logs")
        os.utime(folder, (100 + i, 100 + i))
    (dirs[-1] / "original.mp4").write_bytes(b"keep")
    monkeypatch.setattr(ff, "_hls_processes", {dirs[0].name: {}})
    assert ff.enforce_cache_quota(0) == []
    assert ff.enforce_cache_quota(8 / 1024**3) == [dirs[1].name]
    assert [d.exists() for d in dirs] == [True, False, True, True, True]
    assert ff.transcode_cache() == {"idle_bytes": 4, "active_bytes": 4, "failed": 0}
