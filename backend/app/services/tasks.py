"""Persistent background-job records and a small lifecycle runner.

SQLite is the single source of truth so task state survives a restart and can be
shown in the admin UI. Workers should treat these helpers as best-effort: a task
bookkeeping failure must never stop media processing.
"""

from typing import Optional

from ..database import db_session

VALID_STATUSES = {"queued", "running", "done", "failed", "cancelled"}


def _row_to_dict(row) -> dict:
    return dict(row)


def create_task(kind: str, total: int = 0) -> int:
    with db_session() as conn:
        cur = conn.execute(
            "INSERT INTO jobs (kind, status, total) VALUES (?, 'queued', ?)",
            (kind, max(0, int(total))),
        )
        return int(cur.lastrowid)


def start_task(task_id: int, total: Optional[int] = None) -> None:
    with db_session() as conn:
        if total is None:
            conn.execute(
                "UPDATE jobs SET status='running', started_at=datetime('now') WHERE id=?",
                (task_id,),
            )
        else:
            conn.execute(
                "UPDATE jobs SET status='running', total=?, started_at=datetime('now') WHERE id=?",
                (max(0, int(total)), task_id),
            )


def update_task(
    task_id: int,
    *,
    processed: Optional[int] = None,
    succeeded: Optional[int] = None,
    failed: Optional[int] = None,
    total: Optional[int] = None,
    current_item: Optional[str] = None,
) -> None:
    fields = []
    values = []
    for name, value in (
        ("processed", processed),
        ("succeeded", succeeded),
        ("failed", failed),
        ("total", total),
        ("current_item", current_item),
    ):
        if value is not None:
            fields.append(f"{name}=?")
            values.append(value)
    if not fields:
        return
    values.append(task_id)
    with db_session() as conn:
        conn.execute(f"UPDATE jobs SET {', '.join(fields)} WHERE id=?", values)


def finish_task(task_id: int, status: str = "done", error: Optional[str] = None) -> None:
    if status not in VALID_STATUSES:
        status = "done"
    with db_session() as conn:
        conn.execute(
            "UPDATE jobs SET status=?, error=?, current_item=NULL, finished_at=datetime('now') WHERE id=?",
            (status, error, task_id),
        )


def fail_task(task_id: int, error: str) -> None:
    finish_task(task_id, "failed", error[:1000])


def latest_task(kind: str) -> Optional[dict]:
    with db_session() as conn:
        row = conn.execute(
            "SELECT * FROM jobs WHERE kind=? ORDER BY id DESC LIMIT 1", (kind,)
        ).fetchone()
        return _row_to_dict(row) if row else None


def list_tasks(limit: int = 20, kind: Optional[str] = None) -> list[dict]:
    limit = max(1, min(int(limit), 100))
    with db_session() as conn:
        if kind:
            rows = conn.execute(
                "SELECT * FROM jobs WHERE kind=? ORDER BY id DESC LIMIT ?", (kind, limit)
            ).fetchall()
        else:
            rows = conn.execute(
                "SELECT * FROM jobs ORDER BY id DESC LIMIT ?", (limit,)
            ).fetchall()
        return [_row_to_dict(r) for r in rows]


def get_task(task_id: int) -> Optional[dict]:
    with db_session() as conn:
        row = conn.execute("SELECT * FROM jobs WHERE id=?", (task_id,)).fetchone()
        return _row_to_dict(row) if row else None


def mark_interrupted_jobs() -> int:
    """A restart cannot resume an in-process worker; mark stale rows honestly."""
    with db_session() as conn:
        cur = conn.execute(
            "UPDATE jobs SET status='failed', error='interrupted by restart', "
            "current_item=NULL, finished_at=datetime('now') "
            "WHERE status IN ('queued', 'running')"
        )
        return int(cur.rowcount or 0)


def prune_jobs(keep: int = 100, days: int = 30) -> int:
    """Keep recent history bounded without deleting the currently running job."""
    keep = max(1, int(keep))
    days = max(1, int(days))
    with db_session() as conn:
        cur = conn.execute(
            "DELETE FROM jobs WHERE status IN ('done','failed','cancelled') "
            "AND id NOT IN (SELECT id FROM jobs ORDER BY id DESC LIMIT ?) "
            "AND created_at < datetime('now', ?)",
            (keep, f"-{days} days"),
        )
        return int(cur.rowcount or 0)


class TaskRun:
    """Best-effort lifecycle wrapper used by scan/thumbnail workers.

    Bookkeeping errors are swallowed so a locked database can never stop media
    processing. ``id`` is None when the initial insert itself failed.
    """

    def __init__(self, kind: str, total: int = 0):
        self.id: Optional[int] = None
        self._finished = False
        try:
            self.id = create_task(kind, total=total)
            start_task(self.id, total=total)
        except Exception:
            self.id = None

    def update(self, **kwargs) -> None:
        if self.id is None:
            return
        try:
            update_task(self.id, **kwargs)
        except Exception:
            pass

    def done(self) -> None:
        if self.id is None or self._finished:
            return
        self._finished = True
        try:
            finish_task(self.id, "done")
        except Exception:
            pass

    def fail(self, error: str) -> None:
        if self.id is None or self._finished:
            return
        self._finished = True
        try:
            fail_task(self.id, error)
        except Exception:
            pass

    def __enter__(self) -> "TaskRun":
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        if exc is not None:
            self.fail(str(exc))
        else:
            self.done()
        return False
