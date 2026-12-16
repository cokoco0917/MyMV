"""Sort keys for the video list.

The Web client and the Android client must agree on ordering, so the key is
computed once on the server and stored: Chinese titles are transliterated to
Latin letters, and digit runs are zero-padded so ``第2集`` sorts before ``第10集``.
"""

import re

from pypinyin import Style, lazy_pinyin

_DIGIT_RUN = re.compile(r"\d+")
_PAD = 6  # supports up to 999999; episode/season numbers stay far below this


def _is_cjk(char: str) -> bool:
    code = ord(char)
    return (
        0x3400 <= code <= 0x4DBF
        or 0x4E00 <= code <= 0x9FFF
        or 0xF900 <= code <= 0xFAFF
        or 0x20000 <= code <= 0x2FA1F
    )


def _naturalize(text: str) -> str:
    """Pad digit runs so plain string comparison yields natural number order."""
    return _DIGIT_RUN.sub(lambda m: m.group(0).rjust(_PAD, "0"), text)


def _transliterate(title: str, style: Style) -> str:
    parts: list[str] = []
    for char in title.strip():
        if _is_cjk(char):
            pieces = lazy_pinyin(char, style=style, errors=lambda item: list(item))
            parts.append("".join(pieces))
        else:
            parts.append(char.lower())
    return _naturalize("".join(parts))


def build_sort_keys(title: str) -> tuple[str, str]:
    """Return ``(initials_key, full_pinyin_key)`` for a display title.

    ``initials_key`` is the default tier ("按首字母"), ``full_pinyin_key`` backs
    the full-pinyin tier. Both keep digits natural-ordered and are lowercased so
    ASCII and Latin titles compare the same way on every client.
    """
    if not title:
        return "", ""
    return _transliterate(title, Style.FIRST_LETTER), _transliterate(title, Style.NORMAL)


def prefix_key(initials_key: str, title: str) -> str:
    """Third tier: first letter followed by the original title ("c测试")."""
    head = (initials_key or "")[:1]
    return _naturalize(head + (title or "").strip().lower())
