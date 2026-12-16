from datetime import date
from typing import Annotated, Any, Literal, Optional
from pydantic import AfterValidator, BaseModel, Field, field_validator


def valid_calendar_date(value: str) -> str:
    return date.fromisoformat(value).isoformat()


ReleaseDate = Annotated[str, Field(pattern=r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$"), AfterValidator(valid_calendar_date)]


class ReleaseDateUpdate(BaseModel):
    release_date: ReleaseDate | None
    expected_release_date: ReleaseDate | None
    # "manual" is a human decision and locks the value against later AI runs.
    # "ai" may only fill a still-empty, unlocked row.
    source: Literal["manual", "ai"] = "manual"
    # Explicit lock override; when omitted, manual edits lock and AI writes do not.
    locked: bool | None = None


class SeriesCreateRequest(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    note: str = Field(default="", max_length=500)


class SeriesUpdateRequest(BaseModel):
    name: Optional[str] = Field(default=None, min_length=1, max_length=100)
    note: Optional[str] = Field(default=None, max_length=500)


class SeriesAssignRequest(BaseModel):
    video_ids: list[int]
    series_id: Optional[int] = None
    # Only meaningful when series_id is null: creates the series by name.
    name: Optional[str] = Field(default=None, min_length=1, max_length=100)
    # "detach" removes the videos from any series and leaves their files alone.
    action: Literal["add", "detach"] = "add"

    @field_validator("video_ids")
    @classmethod
    def _non_empty(cls, value: list[int]) -> list[int]:
        if not value:
            raise ValueError("video_ids 不能为空")
        return value


class EpisodeOrderItem(BaseModel):
    video_id: int
    season_number: Optional[int] = Field(default=None, ge=0, le=9999)
    episode_number: Optional[int] = Field(default=None, ge=0, le=99999)
    episode_order: Optional[int] = Field(default=None, ge=0)


class EpisodeOrderRequest(BaseModel):
    items: list[EpisodeOrderItem]



class AuthLoginRequest(BaseModel):
    password: Optional[str] = None
    pin: Optional[str] = None


class AuthSetupRequest(BaseModel):
    auth_enabled: bool
    password: Optional[str] = None
    pin: Optional[str] = None


class SettingsUpdateRequest(BaseModel):
    scan_roots: Optional[list[str]] = None
    auto_scan_interval_min: Optional[int] = Field(default=None, ge=0, le=1440)
    ui_modules: Optional[dict[str, bool]] = None


class TagCreateRequest(BaseModel):
    name: str = Field(min_length=1, max_length=50)
    color: str = Field(default="#3b82f6", max_length=20)
    sort_order: int = 0


class TagUpdateRequest(BaseModel):
    name: Optional[str] = Field(default=None, min_length=1, max_length=50)
    color: Optional[str] = Field(default=None, max_length=20)
    sort_order: Optional[int] = None


class BatchTagRequest(BaseModel):
    video_ids: list[int]
    tag_ids: list[int]
    action: str = Field(pattern="^(add|remove|set)$")


class VideoProgressRequest(BaseModel):
    watch_progress: float = Field(ge=0)


class HotspotCreateRequest(BaseModel):
    timestamp_sec: float = Field(ge=0)
    label: str = Field(default="", max_length=100)


class HotspotUpdateRequest(BaseModel):
    label: Optional[str] = Field(default=None, max_length=100)
    timestamp_sec: Optional[float] = Field(default=None, ge=0)


class SetFrameCoverRequest(BaseModel):
    timestamp_sec: float = Field(ge=0)


class BackupImportRequest(BaseModel):
    data: dict[str, Any]
