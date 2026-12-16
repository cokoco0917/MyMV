import json
import sqlite3
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Generator

from .config import DB_PATH, ensure_config_dirs

SCHEMA_VERSION = 4
MIGRATIONS_DIR = Path(__file__).with_name("migrations")

DEFAULT_SETTINGS = {
    "scan_roots": [],
    "auth_enabled": False,
    "password_hash": None,
    "pin_hash": None,
    "token_version": 1,
    "auto_scan_interval_min": 0,
    "sort_tier": "initials",
    "ui_modules": {
        "show_random_pick": True,
        "show_batch_mode": True,
        "show_boss_key_hint": True,
        "show_backup": True,
    },
}

# Single source of truth for the videos table. Both fresh installs and the
# rebuild-style migration read from this list, so a column can never be present
# in one path and missing in the other (release_date used to be exactly that).
VIDEOS_COLUMNS: list[tuple[str, str]] = [
    ("id", "INTEGER PRIMARY KEY AUTOINCREMENT"),
    ("fingerprint", "TEXT NOT NULL"),
    ("title", "TEXT NOT NULL"),
    ("folder_path", "TEXT NOT NULL"),
    ("video_path", "TEXT NOT NULL"),
    ("cover_path", "TEXT"),
    ("cover_source", "TEXT DEFAULT 'none'"),
    ("file_size", "INTEGER NOT NULL DEFAULT 0"),
    ("video_mtime", "REAL NOT NULL DEFAULT 0"),
    ("duration", "REAL DEFAULT 0"),
    ("width", "INTEGER DEFAULT 0"),
    ("height", "INTEGER DEFAULT 0"),
    ("video_codec", "TEXT DEFAULT ''"),
    ("audio_codec", "TEXT DEFAULT ''"),
    ("watch_progress", "REAL DEFAULT 0"),
    ("last_watched_at", "TEXT"),
    ("is_missing", "INTEGER DEFAULT 0"),
    ("release_date", "TEXT"),
    ("release_date_source", "TEXT DEFAULT 'unverified'"),
    ("release_date_locked", "INTEGER DEFAULT 0"),
    ("sort_initials", "TEXT DEFAULT ''"),
    ("sort_pinyin", "TEXT DEFAULT ''"),
    ("series_id", "INTEGER"),
    ("season_number", "INTEGER"),
    ("episode_number", "INTEGER"),
    ("episode_order", "INTEGER"),
    ("created_at", "TEXT NOT NULL DEFAULT (datetime('now'))"),
    ("updated_at", "TEXT NOT NULL DEFAULT (datetime('now'))"),
]

_VIDEOS_CREATE_SQL = "CREATE TABLE IF NOT EXISTS videos (\n    " + ",\n    ".join(
    f"{name} {ddl}" for name, ddl in VIDEOS_COLUMNS
) + "\n)"

# Columns that may legitimately be absent from an older database file.
_ADDABLE_COLUMNS: dict[str, str] = {
    "release_date": "TEXT",
    "release_date_source": "TEXT DEFAULT 'unverified'",
    "release_date_locked": "INTEGER DEFAULT 0",
    "sort_initials": "TEXT DEFAULT ''",
    "sort_pinyin": "TEXT DEFAULT ''",
    "series_id": "INTEGER",
    "season_number": "INTEGER",
    "episode_number": "INTEGER",
    "episode_order": "INTEGER",
}


def get_connection() -> sqlite3.Connection:
    ensure_config_dirs()
    conn = sqlite3.connect(str(DB_PATH), check_same_thread=False, timeout=30.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn


@contextmanager
def db_session() -> Generator[sqlite3.Connection, None, None]:
    conn = get_connection()
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def table_columns(conn: sqlite3.Connection, table: str) -> set[str]:
    return {r["name"] for r in conn.execute(f"PRAGMA table_info({table})").fetchall()}


def _unique_index_columns(conn: sqlite3.Connection, table: str) -> list[list[str]]:
    result = []
    for idx in conn.execute(f"PRAGMA index_list({table})").fetchall():
        if idx["unique"]:
            cols = [c["name"] for c in conn.execute(f"PRAGMA index_info('{idx['name']}')").fetchall()]
            result.append(cols)
    return result


def _migrate_videos_if_needed(conn: sqlite3.Connection) -> None:
    """Idempotent migration for older media.db schemas (preserves IDs and foreign keys)."""
    cols = table_columns(conn, "videos")
    if not cols:
        return

    unique_cols = _unique_index_columns(conn, "videos")
    has_unique_fp = ["fingerprint"] in unique_cols
    has_unique_folder = ["folder_path"] in unique_cols

    if "video_mtime" in cols and not has_unique_fp and not has_unique_folder:
        return

    # Rebuild with the full schema, copying only the columns the old file had, so
    # the rebuilt table never drops data that the previous schema already stored.
    copy_cols = [name for name, _ in VIDEOS_COLUMNS if name in cols]
    conn.execute("PRAGMA foreign_keys=OFF;")
    try:
        conn.execute("DROP TABLE IF EXISTS videos_new;")
        conn.execute(_VIDEOS_CREATE_SQL.replace("IF NOT EXISTS videos", "videos_new"))
        conn.execute(
            f"INSERT INTO videos_new ({','.join(copy_cols)}) "
            f"SELECT {','.join(copy_cols)} FROM videos"
        )
        conn.execute("DROP TABLE videos;")
        conn.execute("ALTER TABLE videos_new RENAME TO videos")
    finally:
        conn.execute("PRAGMA foreign_keys=ON;")


def _migrate_pending_backups_if_needed(conn: sqlite3.Connection) -> None:
    cols = table_columns(conn, "pending_backups")
    if not cols:
        return
    if "id" in cols:
        return
    conn.executescript(
        """
        CREATE TABLE pending_backups_new (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            fingerprint TEXT NOT NULL,
            folder_path TEXT NOT NULL DEFAULT '',
            title TEXT NOT NULL DEFAULT '',
            payload TEXT NOT NULL,
            updated_at TEXT NOT NULL DEFAULT (datetime('now'))
        );
        INSERT INTO pending_backups_new (fingerprint, payload, updated_at)
        SELECT fingerprint, payload, updated_at FROM pending_backups;
        DROP TABLE pending_backups;
        ALTER TABLE pending_backups_new RENAME TO pending_backups;
        CREATE INDEX IF NOT EXISTS idx_pending_fp ON pending_backups(fingerprint);
        """
    )


def backfill_sort_keys(conn: sqlite3.Connection) -> int:
    """Fill sort keys for rows written before the columns existed."""
    from .services.sortkeys import build_sort_keys

    rows = conn.execute(
        "SELECT id, title FROM videos "
        "WHERE sort_initials IS NULL OR sort_initials = '' "
        "OR sort_pinyin IS NULL OR sort_pinyin = ''"
    ).fetchall()
    for row in rows:
        initials, pinyin = build_sort_keys(row["title"] or "")
        conn.execute(
            "UPDATE videos SET sort_initials = ?, sort_pinyin = ? WHERE id = ?",
            (initials, pinyin, row["id"]),
        )
    return len(rows)


def _ensure_video_columns(conn: sqlite3.Connection) -> None:
    cols = table_columns(conn, "videos")
    for name, ddl in _ADDABLE_COLUMNS.items():
        if name not in cols:
            conn.execute(f"ALTER TABLE videos ADD COLUMN {name} {ddl}")


def _apply_migrations(conn: sqlite3.Connection) -> None:
    """Apply ordered SQL migrations, recording each version once.

    The legacy in-place migrations below form the v3 baseline. Everything from v4
    on lives in ``app/migrations/*.sql`` and is tracked in ``schema_migrations``.
    """
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS schema_migrations (
            version INTEGER PRIMARY KEY,
            name TEXT NOT NULL,
            applied_at TEXT NOT NULL DEFAULT (datetime('now'))
        )
        """
    )
    applied = {r["version"] for r in conn.execute("SELECT version FROM schema_migrations")}
    for path in sorted(MIGRATIONS_DIR.glob("*.sql")):
        try:
            version = int(path.stem.split("_", 1)[0])
        except ValueError:
            continue
        if version in applied or version <= 3:
            continue
        conn.executescript(path.read_text(encoding="utf-8"))
        conn.execute(
            "INSERT INTO schema_migrations (version, name) VALUES (?, ?)",
            (version, path.name),
        )
        applied.add(version)
    conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")


def init_db() -> None:
    with db_session() as conn:
        conn.executescript(
            f"""
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            {_VIDEOS_CREATE_SQL};

            CREATE INDEX IF NOT EXISTS idx_videos_fingerprint ON videos(fingerprint);
            CREATE INDEX IF NOT EXISTS idx_videos_title ON videos(title);
            CREATE INDEX IF NOT EXISTS idx_videos_video_path ON videos(video_path);
            CREATE INDEX IF NOT EXISTS idx_videos_folder ON videos(folder_path);

            CREATE TABLE IF NOT EXISTS series (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                name_key TEXT NOT NULL DEFAULT '',
                sort_name TEXT NOT NULL DEFAULT '',
                cover_path TEXT,
                note TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL DEFAULT (datetime('now')),
                updated_at TEXT NOT NULL DEFAULT (datetime('now'))
            );
            CREATE UNIQUE INDEX IF NOT EXISTS idx_series_name_key ON series(name_key);

            CREATE TABLE IF NOT EXISTS pending_backups (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fingerprint TEXT NOT NULL,
                folder_path TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                payload TEXT NOT NULL,
                updated_at TEXT NOT NULL DEFAULT (datetime('now'))
            );
            CREATE INDEX IF NOT EXISTS idx_pending_fp ON pending_backups(fingerprint);

            CREATE TABLE IF NOT EXISTS tags (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                color TEXT NOT NULL DEFAULT '#3b82f6',
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            );

            CREATE TABLE IF NOT EXISTS video_tags (
                video_id INTEGER NOT NULL,
                tag_id INTEGER NOT NULL,
                PRIMARY KEY (video_id, tag_id),
                FOREIGN KEY (video_id) REFERENCES videos(id) ON DELETE CASCADE,
                FOREIGN KEY (tag_id) REFERENCES tags(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS hotspots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                video_id INTEGER NOT NULL,
                timestamp_sec REAL NOT NULL,
                label TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL DEFAULT (datetime('now')),
                FOREIGN KEY (video_id) REFERENCES videos(id) ON DELETE CASCADE
            );

            CREATE INDEX IF NOT EXISTS idx_hotspots_video ON hotspots(video_id, timestamp_sec);
            """
        )

        _migrate_videos_if_needed(conn)
        _ensure_video_columns(conn)
        conn.execute("CREATE INDEX IF NOT EXISTS idx_videos_release_date ON videos(release_date)")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_videos_series ON videos(series_id, season_number, episode_number)")
        if "sort_name" not in table_columns(conn, "series"):
            conn.execute("ALTER TABLE series ADD COLUMN sort_name TEXT NOT NULL DEFAULT ''")
        _migrate_pending_backups_if_needed(conn)
        backfill_sort_keys(conn)
        _apply_migrations(conn)
        conn.execute("CREATE INDEX IF NOT EXISTS idx_videos_visible_id ON videos(is_missing, id)")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_videos_series_visible ON videos(series_id, is_missing)")


        for key, default_val in DEFAULT_SETTINGS.items():
            row = conn.execute("SELECT 1 FROM settings WHERE key = ?", (key,)).fetchone()
            if not row:
                conn.execute(
                    "INSERT INTO settings (key, value) VALUES (?, ?)",
                    (key, json.dumps(default_val, ensure_ascii=False)),
                )


def get_setting(conn: sqlite3.Connection, key: str, default: Any = None) -> Any:
    row = conn.execute("SELECT value FROM settings WHERE key = ?", (key,)).fetchone()
    if not row:
        return default
    return json.loads(row["value"])


def set_setting(conn: sqlite3.Connection, key: str, value: Any) -> None:
    conn.execute(
        """
        INSERT INTO settings (key, value) VALUES (?, ?)
        ON CONFLICT(key) DO UPDATE SET value = excluded.value
        """,
        (key, json.dumps(value, ensure_ascii=False)),
    )


def get_all_settings(conn: sqlite3.Connection) -> dict[str, Any]:
    rows = conn.execute("SELECT key, value FROM settings").fetchall()
    return {row["key"]: json.loads(row["value"]) for row in rows}
