# Stage 1: Build Vue 3 + Tailwind CSS static bundle
FROM node:22-alpine AS frontend-builder
WORKDIR /build
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# Stage 2: Python 3.11 + FastAPI + FFmpeg single-container runtime
# Pin the Debian suite: `python:3.11-slim` follows the current stable (trixie), where
# `libmfx1` no longer exists and a single unknown package aborts the whole apt command.
FROM python:3.11-slim-bookworm

# Optional mirror for users behind a slow/blocked pypi.org (override with --build-arg).
ARG PIP_INDEX_URL=https://pypi.org/simple
# Install the Intel media runtime inside the container (QSV/VAAPI need the iHD
# driver .so; FFmpeg alone is not enough). Set to 0 to skip on non-Intel NAS.
ARG INSTALL_QSV_DRIVER=1

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    TZ=Asia/Shanghai \
    MEDIA_DIR=/media \
    CONFIG_DIR=/config \
    PUID=1000 \
    PGID=1000 \
    PORT=8100

RUN apt-get update && \
    apt-get install -y --no-install-recommends gosu tzdata util-linux ffmpeg && \
    ln -snf /usr/share/zoneinfo/$TZ /etc/localtime && echo $TZ > /etc/timezone && \
    rm -rf /var/lib/apt/lists/*

# Intel media stack (iHD VA driver) used by both h264_qsv and h264_vaapi. The driver
# is loaded at runtime from /usr/lib/<arch>/dri/iHD_drv_video.so.
# Only packages that exist in both bookworm and trixie are used (no libmfx1), and the
# step fails loudly instead of silently skipping the driver.
RUN set -eux; \
    if [ "$INSTALL_QSV_DRIVER" = "1" ]; then \
      if [ "$(dpkg --print-architecture)" != "amd64" ]; then \
        echo "NOTE: Intel QSV driver packages are amd64-only, skipping on $(dpkg --print-architecture)"; \
      else \
        if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
          sed -i -E 's/^Components:.*/Components: main contrib non-free non-free-firmware/' /etc/apt/sources.list.d/debian.sources; \
        else \
          sed -i -E 's/ main$/ main contrib non-free non-free-firmware/' /etc/apt/sources.list; \
        fi; \
        apt-get update; \
        apt-get install -y --no-install-recommends \
          intel-media-va-driver-non-free libvpl2 vainfo; \
        test -n "$(find /usr/lib -name 'iHD_drv_video.so' -print -quit)" \
          || { echo "ERROR: iHD VA driver missing after install" >&2; exit 1; }; \
        rm -rf /var/lib/apt/lists/*; \
      fi; \
    fi

# FFmpeg/FFprobe come from Debian (apt) instead of the mwader static build.
# The static build only exposes QSV, and QSV needs an MFX session that some iHD
# driver/kernel combinations still refuse (-9); Debian's ffmpeg ships both
# h264_qsv and h264_vaapi, so the app can fall back to VAAPI on /dev/dri.
# The iHD driver itself is still installed by the block above.

WORKDIR /app

COPY backend/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir --index-url "$PIP_INDEX_URL" -r requirements.txt

COPY backend/app ./app
COPY --from=frontend-builder /build/dist ./static
COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
# COPY keeps the source directory's mode; NAS shares are often 770, which would make
# the app unreadable after the entrypoint drops privileges to PUID:PGID.
RUN chmod +x /usr/local/bin/docker-entrypoint.sh && chmod -R a+rX /app

EXPOSE 8100

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8100/api/health', timeout=3)" || exit 1

VOLUME ["/media", "/config"]

ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8100}"]
