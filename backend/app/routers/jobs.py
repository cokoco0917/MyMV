from fastapi import APIRouter, Depends, HTTPException, Query

from ..auth import require_auth
from ..services.tasks import get_task, latest_task, list_tasks

router = APIRouter(prefix="/api/jobs", tags=["jobs"])


@router.get("")
def jobs_overview(
    limit: int = Query(default=20, ge=1, le=100),
    kind: str | None = Query(default=None),
    _user: str = Depends(require_auth),
):
    return {
        "items": list_tasks(limit=limit, kind=kind),
        "latest": {
            "scan": latest_task("scan"),
            "thumbnails": latest_task("thumbnails"),
        },
    }


@router.get("/{task_id}")
def job_detail(task_id: int, _user: str = Depends(require_auth)):
    task = get_task(task_id)
    if task is None:
        raise HTTPException(status_code=404, detail="Job not found")
    return task
