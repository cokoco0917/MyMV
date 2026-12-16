# 在 NAS 上安装 MyMV

[首页](../README.md) · [Android 连接](../android/README.md) · [常见问题](faq.md)

以下以支持 Docker Compose 的 x86 NAS 为例。`/path/to/videos` 和 `NAS地址` 都是占位符，使用时请替换。

## 首次安装

1. 从 Releases 下载 `MyMV-NAS-2.4.1.zip` 并解压，或直接使用完整源码的根目录。确认目录下有 `docker-compose.yml`、`Dockerfile` 和 `.env.example`。
2. 在 NAS 终端进入该目录，创建配置文件并查看用户和组。

```bash
test -f .env || cp .env.example .env
id
```

3. 编辑 `.env`。以下数值仅作示例，请务必将 `/path/to/videos` 替换为 NAS 上的实际媒体目录。运行用户需要能读取影片并写入部署目录下的 `config/`。

```dotenv
MEDIA_PATH=/path/to/videos
PORT=8100
PUID=1000
PGID=1000
```

4. 检查硬件配置。没有 `/dev/dri` 时，在 `.env` 设置 `INSTALL_QSV_DRIVER=0`，并从 `docker-compose.yml` 移除 `devices` 和 `group_add` 两段。使用 Intel 核显时核对设备权限及 `VIDEO_GID`、`RENDER_GID`。
5. 在部署目录运行以下命令。首次构建通常需要联网下载依赖。

```bash
docker compose up -d --build
docker compose logs --tail=80 mymv
```

浏览器访问 `http://NAS地址:8100/api/health`。看到 `status` 为 `ok`、`version` 为 `2.4.1` 后，打开 `http://NAS地址:8100`。若已修改端口，请使用实际端口。

## 添加第一个目录

网页进入「设置 → 媒体目录与扫描」，选择 `/media` 下的扫描根目录，点击「立即扫描入库」。这里的 `/media` 对应刚才配置的 `MEDIA_PATH`。首次使用时没有预设扫描目录。

建议先添加一个小目录，确认播放、预览图和续播正常，再加入其余目录。

## 升级已有片库

1. 选择无人观看的时段停服，备份 `.env` 和整个 `config/`，保留旧镜像和自定义 Compose 配置。
2. 将新版部署文件解压覆盖到原目录。核对媒体路径、端口、权限和设备映射。
3. 执行 `docker compose up -d --build`，核对健康检查版本，抽查旧影片的标签和续播位置。有效的预览图会复用，不必清空缓存。

网页设置可另外导出片库 JSON，迁移标签、系列归属、进度与精彩点。源视频文件和设备本地的播放偏好需另行保留。
