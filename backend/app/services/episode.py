"""Episode number parsing for series grouping.

File names are the most reliable source, but scanner titles ("演示系列 3")
also carry a trailing index, so both are tried.
"""

import re

_PATTERNS: list[tuple[re.Pattern[str], bool]] = [
    (re.compile(r"[Ss](\d{1,2})[\s._-]*[Ee](\d{1,4})"), True),
    (re.compile(r"第\s*(\d{1,4})\s*[集话話期]"), False),
    (re.compile(r"(?:^|[^A-Za-z])[Ee][Pp]?\s*\.?\s*(\d{1,4})(?:\D|$)"), False),
]


def parse_episode(text: str) -> tuple[int | None, int | None]:
    """Return ``(season, episode)``; either part may be ``None``.

    ``S01E02`` carries both. ``第02集`` / ``EP02`` only carry the episode and use
    the default season. A bare trailing number is accepted when it is small
    enough to plausibly be an episode rather than a year.
    """
    if not text:
        return None, None
    for pattern, has_season in _PATTERNS:
        match = pattern.search(text)
        if match:
            if has_season:
                return int(match.group(1)), int(match.group(2))
            return None, int(match.group(1))

    trailing = re.search(r"(?:^|[\s._-])(\d{1,3})$", text.strip())
    if trailing:
        value = int(trailing.group(1))
        if 1 <= value <= 999:
            return None, value
    return None, None
