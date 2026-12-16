import sqlite3
from fastapi import APIRouter, Depends, HTTPException

from ..auth import require_auth
from ..database import db_session
from ..schemas import TagCreateRequest, TagUpdateRequest

router = APIRouter(prefix="/api/tags", tags=["tags"])


@router.get("")
def list_tags(_user: str = Depends(require_auth)):
    with db_session() as conn:
        rows = conn.execute(
            """
            SELECT t.*, COUNT(vt.video_id) AS video_count
            FROM tags t
            LEFT JOIN video_tags vt ON vt.tag_id = t.id
            GROUP BY t.id
            ORDER BY t.sort_order ASC, t.id ASC
            """
        ).fetchall()
    return {"items": [dict(r) for r in rows]}


@router.post("")
def create_tag(req: TagCreateRequest, _user: str = Depends(require_auth)):
    name = req.name.strip()
    try:
        with db_session() as conn:
            cur = conn.execute(
                "INSERT INTO tags (name, color, sort_order) VALUES (?, ?, ?)",
                (name, req.color, req.sort_order),
            )
            tag_id = cur.lastrowid
    except sqlite3.IntegrityError as exc:
        raise HTTPException(status_code=409, detail="Tag name already exists") from exc

    return {"id": tag_id, "name": name, "color": req.color, "sort_order": req.sort_order, "video_count": 0}


@router.put("/{tag_id}")
def update_tag(tag_id: int, req: TagUpdateRequest, _user: str = Depends(require_auth)):
    with db_session() as conn:
        row = conn.execute("SELECT * FROM tags WHERE id = ?", (tag_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Tag not found")
        name = req.name.strip() if req.name is not None else row["name"]
        color = req.color if req.color is not None else row["color"]
        sort_order = req.sort_order if req.sort_order is not None else row["sort_order"]
        try:
            conn.execute(
                "UPDATE tags SET name = ?, color = ?, sort_order = ? WHERE id = ?",
                (name, color, sort_order, tag_id),
            )
        except sqlite3.IntegrityError as exc:
            raise HTTPException(status_code=409, detail="Tag name already exists") from exc
    return {"id": tag_id, "name": name, "color": color, "sort_order": sort_order}


@router.delete("/{tag_id}")
def delete_tag(tag_id: int, _user: str = Depends(require_auth)):
    with db_session() as conn:
        conn.execute("DELETE FROM tags WHERE id = ?", (tag_id,))
    return {"ok": True}
