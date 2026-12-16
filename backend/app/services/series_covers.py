"""Series cover lookup.

The NAS owner can drop an image named after the series into a single folder
(``SERIES_COVER_DIR``, default ``$MEDIA_DIR/series_covers``). This module only
reads that folder; it never creates or modifies anything in the media tree.
Matching is exact first, then whitespace/punctuation-insensitive, so
``测试番.jpg`` and ``测试 番.PNG`` both work.
"""

import re
from pathlib import Path
from typing import Optional

from ..config import IMAGE_EXTENSIONS, SERIES_COVER_DIR

_NORMALIZE = re.compile(r"[\s._\-]+")


def _key(value: str) -> str:
    return _NORMALIZE.sub("", value).casefold()


def find_series_cover(series_name: str) -> Optional[Path]:
    """Return the first image matching ``series_name`` inside the cover folder."""
    if not series_name or not SERIES_COVER_DIR.is_dir():
        return None
    if "/" in series_name or "\\" in series_name:
        return None

    for ext in (".jpg", ".jpeg", ".png", ".webp"):
        exact = SERIES_COVER_DIR / f"{series_name.strip()}{ext}"
        if exact.is_file():
            try:
                if exact.resolve().parent == SERIES_COVER_DIR.resolve():
                    return exact
            except OSError:
                pass

    wanted = _key(series_name)
    if not wanted:
        return None
    try:
        candidates = sorted(
            p
            for p in SERIES_COVER_DIR.iterdir()
            if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS
        )
    except OSError:
        return None
    for candidate in candidates:
        if _key(candidate.stem) == wanted:
            return candidate
    return None
