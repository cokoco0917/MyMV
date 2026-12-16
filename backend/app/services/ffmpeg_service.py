import json
import logging
import re
import os
import shutil
import subprocess
import threading
import time
from concurrent.futures import Future
from pathlib import Path
from typing import Optional

from ..config import TRANSCODE_CACHE_MAX_GB, TRANSCODE_DIR

logger = logging.getLogger("uvicorn.error")

HLS_SHORT_SIDES = {"2160p": 2160, "1080p": 1080, "720p": 720, "480p": 480}
HLS_QUALITIES = frozenset({"remux", *HLS_SHORT_SIDES})

QSV_CACHE_SECONDS = 60.0
# 预览和播放各占一个会话，再留一个余量，避免会话堆积导致 429 或 CPU 打满。
MAX_SESSIONS = 3
IDLE_SESSION_TTL = 600.0
MAX_CONCURRENT_TRANSCODES = max(1, (os.cpu_count() or 4) // 2)
HLS_START_TIMEOUT = 15.0

_qsv_available: Optional[bool] = None
_qsv_checked_at = 0.0
_qsv_lock = threading.Lock()

_vaapi_available: Optional[bool] = None
_vaapi_checked_at = 0.0
_vaapi_lock = threading.Lock()

_hls_lock = threading.RLock()
_hls_processes: dict[str, dict] = {}
_sweeper_lock = threading.Lock()
_sweeper_started = False


class TranscodeBusy(RuntimeError):
    """Raised when the transcode concurrency limit is already reached."""


def ffmpeg_exists() -> bool:
    return shutil.which("ffmpeg") is not None


def ffprobe_exists() -> bool:
    return shutil.which("ffprobe") is not None


def _qsv_device_args() -> list[str]:
    device = os.environ.get("QSV_DEVICE", "").strip()
    return ["-qsv_device", device] if device else []


def _has_dri_device() -> bool:
    return Path(_vaapi_device()).exists() or Path("/dev/dri").exists()


def has_qsv_support(force_refresh: bool = False) -> bool:
    """
    Probe QSV by actually encoding one frame. Grepping `ffmpeg -encoders` only proves
    the binary was built with QSV; it says nothing about the driver or /dev/dri access.
    The result is cached briefly so a driver fix is picked up without a container restart.
    """
    global _qsv_available, _qsv_checked_at
    with _qsv_lock:
        now = time.time()
        if (
            not force_refresh
            and _qsv_available is not None
            and now - _qsv_checked_at < QSV_CACHE_SECONDS
        ):
            return _qsv_available
        if not _has_dri_device() or not ffmpeg_exists():
            _qsv_available = False
            _qsv_checked_at = now
            return False
        cmd = [
            "ffmpeg",
            "-hide_banner",
            "-loglevel",
            "error",
        ]
        cmd += _qsv_device_args()
        cmd += [
            "-f",
            "lavfi",
            "-i",
            "color=black:s=256x256:d=1",
        ]
        cmd += ["-c:v", "h264_qsv", "-frames:v", "1", "-f", "null", "-"]
        try:
            res = subprocess.run(cmd, capture_output=True, timeout=20)
            _qsv_available = res.returncode == 0
        except Exception:
            _qsv_available = False
        _qsv_checked_at = now
        return bool(_qsv_available)


def _render_devices() -> list[str]:
    dri = Path("/dev/dri")
    if not dri.exists():
        return []
    try:
        return sorted(str(p) for p in dri.glob("renderD*"))
    except OSError:
        return []


def _vaapi_device() -> str:
    # VAAPI_DEVICE wins; QSV_DEVICE is still honoured for deployments that used the
    # earlier QSV-only configuration.
    configured = (
        os.environ.get("VAAPI_DEVICE", "").strip()
        or os.environ.get("QSV_DEVICE", "").strip()
    )
    if configured:
        return configured
    devices = _render_devices()
    return devices[0] if devices else "/dev/dri/renderD128"


def has_vaapi_support(force_refresh: bool = False) -> bool:
    """Probe VAAPI by uploading one frame and encoding it with h264_vaapi."""
    global _vaapi_available, _vaapi_checked_at
    with _vaapi_lock:
        now = time.time()
        if (
            not force_refresh
            and _vaapi_available is not None
            and now - _vaapi_checked_at < QSV_CACHE_SECONDS
        ):
            return _vaapi_available
        if not _has_dri_device() or not ffmpeg_exists():
            _vaapi_available = False
            _vaapi_checked_at = now
            return False
        cmd = [
            "ffmpeg",
            "-hide_banner",
            "-loglevel",
            "error",
            "-vaapi_device",
            _vaapi_device(),
            "-f",
            "lavfi",
            "-i",
            "color=black:s=256x256:d=1",
            "-vf",
            "format=nv12,hwupload",
            "-c:v",
            "h264_vaapi",
            "-frames:v",
            "1",
            "-f",
            "null",
            "-",
        ]
        try:
            res = subprocess.run(cmd, capture_output=True, timeout=20)
            _vaapi_available = res.returncode == 0
        except Exception:
            _vaapi_available = False
        _vaapi_checked_at = now
        return bool(_vaapi_available)


def hardware_capabilities() -> dict:
    """Report the encoders that actually work, for logs and the API."""
    return {
        "qsv": has_qsv_support(),
        "vaapi": has_vaapi_support(),
        "render_devices": _render_devices(),
        "vaapi_device": _vaapi_device(),
    }


def probe_video(video_path: str) -> dict:
    """Extract duration, resolution, video/audio codecs via ffprobe."""
    info = {
        "duration": 0.0,
        "width": 0,
        "height": 0,
        "video_codec": "",
        "audio_codec": "",
    }
    if not ffprobe_exists():
        return info

    cmd = [
        "ffprobe",
        "-v",
        "quiet",
        "-print_format",
        "json",
        "-show_format",
        "-show_streams",
        video_path,
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=15)
        if res.returncode != 0:
            return info
        data = json.loads(res.stdout)
        fmt = data.get("format", {})
        if fmt.get("duration"):
            info["duration"] = float(fmt["duration"])

        for stream in data.get("streams", []):
            ctype = stream.get("codec_type")
            if ctype == "video" and not info["video_codec"]:
                info["video_codec"] = stream.get("codec_name", "")
                info["width"] = int(stream.get("width") or 0)
                info["height"] = int(stream.get("height") or 0)
            elif ctype == "audio" and not info["audio_codec"]:
                info["audio_codec"] = stream.get("codec_name", "")
    except Exception:
        pass
    return info


def _try_extract_single(video_path: str, ts: float, output_path: Path) -> bool:
    cmd = [
        "ffmpeg",
        "-hide_banner",
        "-loglevel",
        "error",
        "-ss",
        f"{max(0.0, float(ts)):.3f}",
        "-i",
        video_path,
        "-frames:v",
        "1",
        "-q:v",
        "2",
        "-y",
        str(output_path),
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, timeout=20)
        return res.returncode == 0 and output_path.exists() and output_path.stat().st_size > 0
    except Exception:
        return False


def extract_frame(video_path: str, timestamp_sec: float, output_path: Path) -> bool:
    """Capture a single frame, falling back to earlier decodable timestamps when the exact one has no frame."""
    if not ffmpeg_exists():
        return False

    output_path.parent.mkdir(parents=True, exist_ok=True)
    ts = max(0.0, float(timestamp_sec))
    candidates = [ts]
    if ts > 1.0:
        candidates.append(ts - 1.0)
    if ts > 0.0:
        candidates.append(0.0)

    for cand in candidates:
        if _try_extract_single(video_path, cand, output_path):
            return True
    return False


def needs_remux_or_transcode(video_path: str, video_codec: str, audio_codec: str) -> bool:
    """Heuristic check for whether browser Direct Play is likely unsupported."""
    ext = Path(video_path).suffix.lower()
    if ext not in {".mp4", ".webm", ".m4v"}:
        return True
    v = (video_codec or "").lower()
    a = (audio_codec or "").lower()
    if v and v not in {"h264", "vp8", "vp9", "av1"}:
        return True
    if a and a not in {"aac", "mp3", "opus", "vorbis", "flac"}:
        return True
    return False


def session_key(video_id: int, quality: str, start: float) -> str:
    """One session per (video, quality, start offset); the offset keeps seeking cheap."""
    return f"{video_id}_{quality}_{int(round(max(0.0, float(start)) * 1000))}"


def _active_transcode_count() -> int:
    with _hls_lock:
        return sum(
            1
            for entry in _hls_processes.values()
            if entry.get("ready") is not None
            or (entry.get("process") is not None and entry["process"].poll() is None)
        )


def _touch_viewer(entry: dict, lease: str) -> None:
    now = time.time()
    entry["last_access"] = now
    entry.setdefault("viewers", {})[lease] = now


def touch_hls_session(video_id: int, quality: str, start: float = 0.0, lease: str = "") -> None:
    key = session_key(video_id, quality, start)
    with _hls_lock:
        entry = _hls_processes.get(key)
        if entry:
            _touch_viewer(entry, lease)


def _stop_process(proc) -> None:
    if proc is None or proc.poll() is not None:
        return
    proc.terminate()
    try:
        proc.wait(timeout=2)
    except Exception:
        proc.kill()
        try:
            proc.wait(timeout=2)
        except Exception:
            pass


def stop_hls_session(video_id: int, quality: str, start: float = 0.0, lease: str = "") -> bool:
    # Clients without a lease cannot distinguish two viewers. Let idle cleanup handle them.
    if not lease:
        return False
    key = session_key(video_id, quality, start)
    with _hls_lock:
        entry = _hls_processes.get(key)
        if not entry or lease not in entry["viewers"]:
            return False
        del entry["viewers"][lease]
        if any(time.time() - seen <= IDLE_SESSION_TTL for seen in entry["viewers"].values()):
            return False
        _hls_processes.pop(key)
        _stop_process(entry.get("process"))
        shutil.rmtree(entry["dir"], ignore_errors=True)
        return True


def sweep_idle_sessions(max_idle: float = IDLE_SESSION_TTL) -> list[str]:
    """Drop finished/idle sessions and their segment directories; called periodically."""
    now = time.time()
    removed: list[str] = []
    with _hls_lock:
        for key, entry in list(_hls_processes.items()):
            proc = entry.get("process")
            viewers = entry.get("viewers", {})
            for lease in list(viewers):
                if now - viewers[lease] > max_idle:
                    del viewers[lease]
            if entry.get("ready") is not None or now - entry["last_access"] <= max_idle:
                continue
            _stop_process(proc)
            _hls_processes.pop(key, None)
            shutil.rmtree(entry.get("dir", ""), ignore_errors=True)
            removed.append(key)
    return removed


def _cleanup_old_hls_sessions(max_sessions: int = MAX_SESSIONS) -> None:
    """
    Evict oldest sessions above the cap. A recently accessed session is skipped for this
    round (its segment directory is still in use) but the loop keeps looking at the next
    candidate instead of stopping, so one active session cannot pin the whole cache.
    """
    with _hls_lock:
        if len(_hls_processes) <= max_sessions:
            return
        now = time.time()
        overflow = len(_hls_processes) - max_sessions
        ordered = sorted(_hls_processes.items(), key=lambda kv: kv[1]["last_access"])
        for key, entry in ordered:
            if overflow <= 0:
                break
            if entry.get("ready") is not None:
                continue
            proc = entry.get("process")
            busy = proc is not None and proc.poll() is None
            if now - entry["last_access"] <= IDLE_SESSION_TTL:
                continue
            if busy:
                _stop_process(proc)
            _hls_processes.pop(key, None)
            shutil.rmtree(entry.get("dir", ""), ignore_errors=True)
            overflow -= 1


_CACHE_FILE = re.compile(r"index\.m3u8|seg_[0-9]+\.ts|ffmpeg\.log")


def _cache_files(path: Path) -> list[Path] | None:
    # Don't follow links or remove a directory containing any unrelated file.
    match = re.fullmatch(r"[0-9]+_([a-z0-9]+)_[0-9]+", path.name)
    if not match or match[1] not in HLS_QUALITIES or not path.is_dir() or path.is_symlink():
        return None
    if path.resolve() != TRANSCODE_DIR.resolve() / path.name:
        return None
    files = list(path.iterdir())
    if all(_CACHE_FILE.fullmatch(f.name) and not f.is_symlink() and f.is_file() for f in files):
        return files
    return None


def _manage_cache(limit: int | None) -> tuple[dict, list[str]]:
    """Inventory only (None), clear all idle sessions (0), or enforce a byte quota."""
    active = idle = failed = 0
    candidates = []
    removed = []
    for path in TRANSCODE_DIR.glob("*"):
        try:
            files = _cache_files(path)
            if files is None:
                continue
            size = sum(f.stat().st_size for f in files)
            with _hls_lock:
                in_use = path.name in _hls_processes
            if in_use:
                active += size
            else:
                if limit is not None:
                    candidates.append((path.stat().st_mtime, path, size))
                idle += size
        except FileNotFoundError:
            continue  # Another session finished while we were counting.
        except OSError:
            failed += 1

    for _, path, size in sorted(candidates):
        if limit and idle + active <= limit:
            break
        try:
            with _hls_lock:
                # A viewer may have reopened a cached session since the scan.
                if path.name in _hls_processes:
                    active += size
                else:
                    files = _cache_files(path)
                    if files is None:
                        continue
                    for file in files:
                        file.unlink(missing_ok=True)
                    path.rmdir()
                    removed.append(path.name)
                idle -= size
        except OSError:
            failed += 1
    return {"idle_bytes": idle, "active_bytes": active, "failed": failed}, removed


def transcode_cache(clear: bool = False) -> dict:
    return _manage_cache(0 if clear else None)[0]


def enforce_cache_quota(max_gb: float = TRANSCODE_CACHE_MAX_GB) -> list[str]:
    if max_gb <= 0:
        return []
    return _manage_cache(max(1, int(max_gb * 1024 ** 3)))[1]


def start_maintenance_thread() -> None:
    global _sweeper_started
    with _sweeper_lock:
        if _sweeper_started:
            return
        _sweeper_started = True

    def _loop() -> None:
        while True:
            time.sleep(300)
            try:
                sweep_idle_sessions()
                enforce_cache_quota()
            except Exception:
                pass

    threading.Thread(target=_loop, daemon=True, name="hls-sweeper").start()


def _build_hls_cmd(
    video_path: str,
    quality: str,
    video_codec: str,
    session_dir: Path,
    playlist_path: Path,
    backend: str,
    start: float,
) -> list[str]:
    """
    backend: qsv | vaapi | cpu.

    QSV/VAAPI are used for encoding only (software decode + scale), which works for any
    input FFmpeg can decode and matches what the one-frame probe tests. Decoding with
    `-hwaccel qsv` and `scale_qsv` was fragile: static FFmpeg builds often ship the QSV
    encoder but not the QSV filters, so the process died and silently fell back to x264.
    """
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "warning", "-nostdin"]
    if start > 0.05:
        # Input seeking: the produced playlist starts at 0 and the client adds `start`
        # back when computing the timeline position.
        cmd += ["-ss", f"{float(start):.3f}"]
    if quality == "remux" and (video_codec or "").lower() in {"h264", "avc1"}:
        cmd += ["-i", video_path, "-c:v", "copy", "-c:a", "aac", "-ac", "2", "-b:a", "192k"]
    else:
        # Match the players' short-side quality labels for portrait and landscape.
        target = HLS_SHORT_SIDES.get(quality)
        scale = (
            f"scale='if(gt(ih,iw),min({target},iw),-2)':"
            f"'if(gt(ih,iw),-2,min({target},ih))'"
        ) if target else None

        if backend == "qsv":
            cmd += _qsv_device_args()
            cmd += ["-i", video_path]
            if scale:
                cmd += ["-vf", scale]
            cmd += ["-c:v", "h264_qsv", "-global_quality", "23"]
        elif backend == "vaapi":
            cmd += ["-vaapi_device", _vaapi_device(), "-i", video_path]
            vf = f"{scale}," if scale else ""
            cmd += ["-vf", f"{vf}format=nv12,hwupload"]
            cmd += ["-c:v", "h264_vaapi", "-qp", "23"]
        else:
            cmd += ["-i", video_path]
            if scale:
                cmd += ["-vf", scale]
            cmd += ["-c:v", "libx264", "-preset", "veryfast", "-crf", "23"]

        # Force a keyframe every 4 s so HLS segments stay short (fast start, fine seeking).
        cmd += ["-force_key_frames", "expr:gte(t,n_forced*4)", "-sc_threshold", "0"]
        cmd += ["-c:a", "aac", "-ac", "2", "-b:a", "160k"]

    cmd += [
        "-f",
        "hls",
        "-hls_time",
        "4",
        "-hls_list_size",
        "0",
        "-hls_playlist_type",
        "event",
        "-hls_flags",
        "independent_segments",
        "-hls_segment_filename",
        str(session_dir / "seg_%05d.ts"),
        str(playlist_path),
    ]
    return cmd


def _spawn_and_wait_playlist(
    key: str,
    entry: dict,
    session_dir: Path,
    playlist_path: Path,
    cmd: list[str],
) -> bool:
    log_path = session_dir / "ffmpeg.log"
    with _hls_lock:
        if _hls_processes.get(key) is not entry:
            raise RuntimeError("HLS 转码会话已停止或切换")
        if session_dir.exists():
            shutil.rmtree(session_dir, ignore_errors=True)
        session_dir.mkdir(parents=True, exist_ok=True)

        # Keep FFmpeg's stderr: when a hardware encoder fails we need the real reason
        # (MFX session, VAAPI device, missing filter) instead of a blind fallback.
        with open(log_path, "wb") as log_file:
            proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=log_file)
        entry["process"] = proc
        entry["last_access"] = time.time()

    deadline = time.time() + HLS_START_TIMEOUT
    while True:
        with _hls_lock:
            # 会话被替换后，旧请求不能继续回退编码器或清理新会话的目录。
            if _hls_processes.get(key) is not entry:
                raise RuntimeError("HLS 转码会话已停止或切换")
            timed_out = time.time() >= deadline
            if not timed_out and playlist_path.exists() and playlist_path.stat().st_size > 0:
                return True
            if timed_out or proc.poll() is not None:
                if timed_out:
                    _stop_process(proc)
                entry["process"] = None
                _log_ffmpeg_failure(cmd, log_path, timed_out=timed_out)
                if timed_out:
                    shutil.rmtree(session_dir, ignore_errors=True)
                return False
        time.sleep(0.2)


def _log_ffmpeg_failure(cmd: list[str], log_path: Path, timed_out: bool = False) -> None:
    try:
        tail = log_path.read_text(encoding="utf-8", errors="replace")[-1500:].strip()
    except OSError:
        tail = ""
    encoder = "unknown"
    if "-c:v" in cmd:
        try:
            encoder = cmd[cmd.index("-c:v") + 1]
        except (ValueError, IndexError):
            pass
    reason = "timed out" if timed_out else "exited before producing a playlist"
    logger.warning(
        "FFmpeg HLS start failed (encoder=%s, %s): %s", encoder, reason, tail or "<no stderr>"
    )


def _encoder_candidates(quality: str) -> list[str]:
    """Ordered hardware/software encoders to try for this session."""
    if quality == "remux":
        return ["cpu"]
    forced = os.environ.get("HLS_ENCODER", "auto").strip().lower()
    if forced in {"qsv", "vaapi", "cpu"}:
        return [forced]
    candidates: list[str] = []
    if has_qsv_support():
        candidates.append("qsv")
    if has_vaapi_support():
        candidates.append("vaapi")
    candidates.append("cpu")
    return candidates


def _disable_hardware_backend(backend: str) -> None:
    global _qsv_available, _qsv_checked_at, _vaapi_available, _vaapi_checked_at
    now = time.time()
    if backend == "qsv":
        with _qsv_lock:
            _qsv_available = False
            _qsv_checked_at = now
    elif backend == "vaapi":
        with _vaapi_lock:
            _vaapi_available = False
            _vaapi_checked_at = now


def _complete_playlist(path: Path, expected_duration: float) -> bool:
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
        segments = [line for line in lines if line and not line.startswith("#")]
        durations = [float(line[8:].split(",", 1)[0]) for line in lines if line.startswith("#EXTINF:")]
        return (bool(segments) and lines[-1] == "#EXT-X-ENDLIST"
                and len(segments) == len(durations) and sum(durations) + 4 >= expected_duration
                and all(re.fullmatch(r"seg_[0-9]+\.ts", name)
                        and (path.parent / name).stat().st_size > 0 for name in segments))
    except (OSError, ValueError):
        return False


def start_hls_stream(
    video_id: int,
    video_path: str,
    quality: str,
    video_codec: str = "",
    start: float = 0.0,
    lease: str = "",
    duration: float = 0.0,
) -> Path:
    """
    Start or reuse an FFmpeg HLS session for (video, quality, start offset).
    Tries QSV, then VAAPI, then libx264; a failed hardware attempt disables that backend
    for the next 60 s so a broken driver does not cost a timeout on every request.
    """
    if not ffmpeg_exists():
        raise RuntimeError("FFmpeg is not installed on this system")

    start = max(0.0, float(start))
    key = session_key(video_id, quality, start)
    session_dir = TRANSCODE_DIR / key
    playlist_path = session_dir / "index.m3u8"
    expected_duration = max(0.0, duration - start)

    with _hls_lock:
        existing = _hls_processes.get(key)
        viewers = {}
        pending = None
        if existing:
            _touch_viewer(existing, lease)
            viewers = existing["viewers"]
            pending = existing.get("ready")
            if pending is None:
                proc = existing.get("process")
                if proc is not None and proc.poll() is None:
                    if playlist_path.is_file():
                        return playlist_path
                    raise TranscodeBusy("转码正在生成播放列表，请稍后再试")
                if proc is None and playlist_path.is_file():
                    return playlist_path
                if proc is not None and proc.poll() == 0 and _complete_playlist(playlist_path, expected_duration):
                    existing["process"] = None
                    return playlist_path
                _stop_process(proc)
                _hls_processes.pop(key)
        elif _complete_playlist(playlist_path, expected_duration):
            entry = {"process": None, "dir": str(session_dir)}
            _touch_viewer(entry, lease)
            _hls_processes[key] = entry
            return playlist_path

        if pending is None:
            if _active_transcode_count() >= MAX_CONCURRENT_TRANSCODES:
                raise TranscodeBusy(
                    f"同时转码数已达上限（{MAX_CONCURRENT_TRANSCODES}），请稍后再试或改用原画"
                )
            _cleanup_old_hls_sessions(MAX_SESSIONS - 1)
            enforce_cache_quota()

            # 启动前先占位，让并发的同 key 请求等待同一次转码。
            ready: Future[Path] = Future()
            entry = {
                "process": None,
                "dir": str(session_dir),
                "last_access": time.time(),
                "ready": ready,
                "viewers": viewers,
            }
            _touch_viewer(entry, lease)
            _hls_processes[key] = entry

    if pending is not None:
        return pending.result()

    try:
        failures: list[str] = []
        for backend in _encoder_candidates(quality):
            cmd = _build_hls_cmd(
                video_path, quality, video_codec, session_dir, playlist_path, backend, start
            )
            if _spawn_and_wait_playlist(key, entry, session_dir, playlist_path, cmd):
                if backend != "cpu":
                    logger.info("HLS session %s uses hardware encoder %s", key, backend)
                with _hls_lock:
                    if _hls_processes.get(key) is not entry:
                        raise RuntimeError("HLS 转码会话已停止或切换")
                    ready.set_result(playlist_path)
                    entry.pop("ready")
                return playlist_path
            failures.append(backend)
            if backend != "cpu":
                _disable_hardware_backend(backend)

        raise RuntimeError(
            "Failed to start FFmpeg HLS transcoding; tried " + ", ".join(failures or ["cpu"])
        )
    except BaseException as exc:
        with _hls_lock:
            if _hls_processes.get(key) is entry:
                _stop_process(entry.get("process"))
                _hls_processes.pop(key)
        ready.set_exception(exc)
        raise
