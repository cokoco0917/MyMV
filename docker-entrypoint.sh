#!/bin/sh
set -e

PUID=${PUID:-1000}
PGID=${PGID:-1000}

mkdir -p /config /config/covers /config/cache /config/cache/transcode

# Create group and user if needed, then run as PUID:PGID
if ! getent group "$PGID" >/dev/null 2>&1; then
  groupadd -g "$PGID" mymv
fi

if ! id -u "$PUID" >/dev/null 2>&1; then
  useradd -u "$PUID" -g "$PGID" -m -s /bin/sh mymv
fi

# Fix ownership without walking the (potentially multi-GB) transcode cache:
# only the top levels are checked, everything the app writes later is already PUID-owned.
chown "$PUID:$PGID" /config 2>/dev/null || true
find /config -maxdepth 3 ! -user "$PUID" -exec chown "$PUID:$PGID" {} + 2>/dev/null || true

# gosu only switches the primary group and drops supplementary groups, so the
# group_add entries from compose (video/render) would be lost and /dev/dri would
# become unreadable after dropping privileges -> VAAPI/QSV silently falls back to CPU.
# setpriv keeps the explicit group list: inherited groups plus the device group ids.
DEVICE_GIDS=$(stat -c %g /dev/dri/renderD128 /dev/dri/card0 2>/dev/null || true)
GIDS=$(
  {
    id -G | tr ' ' '\n'
    printf '%s\n' "$DEVICE_GIDS"
  } | grep -E '^[0-9]+$' | grep -vx 0 | sort -un | paste -sd, -
)

if command -v setpriv >/dev/null 2>&1; then
  if [ -n "$GIDS" ]; then
    exec setpriv --reuid "$PUID" --regid "$PGID" --groups "$GIDS" "$@"
  fi
  exec setpriv --reuid "$PUID" --regid "$PGID" --clear-groups "$@"
fi

exec gosu "$PUID:$PGID" "$@"
