# 从源码构建 MyMV

[项目首页](../README.md) · [NAS 部署](install.md) · [Android 使用](../android/README.md)

以下命令针对完整源码，在仓库根目录运行。NAS 部署包只提供服务端、Web 的构建输入和使用文档。

## 在 NAS 运行

按[安装指南](install.md)设置 `.env`，核对媒体目录、容器身份和设备映射。也可以先在开发机生成部署包。

```sh
python tools/package_nas.py MyMV-NAS-2.4.1.zip
```

部署包不含个人配置、片库数据、Android 源码和签名密钥。首次构建通常需要联网。

## 后端测试

建议使用 Python 3.11。先创建虚拟环境，在 Linux 或 macOS 执行 `source .venv/bin/activate`，在 Windows PowerShell 执行 `.\.venv\Scripts\Activate.ps1`。将 FFmpeg 和 ffprobe 加入 PATH，确保覆盖实际抽帧测试。

```sh
python -m venv .venv
# 在此激活上面创建的虚拟环境
python -m pip install -r backend/requirements.txt
python -m pytest backend/tests -q
```

## Web 测试和构建

使用 Node.js 22 和 npm。在仓库根目录打开新的终端。

```sh
cd frontend
npm ci
node --test tests/player.test.js
npm run build
```

## Android 构建

使用 JDK 17、Android SDK 35 和项目内 Gradle Wrapper。在 Android Studio 打开 `android`，或从仓库根目录运行以下命令。

```sh
cd android
bash gradlew :app:assembleDebug :app:assembleRelease
```

Windows PowerShell 下在 `android` 目录运行 `.\gradlew.bat :app:assembleDebug :app:assembleRelease`。产物在 `android/app/build/outputs/apk/`。Release 为未签名包。

如需自行签名，在 Windows 上配置 `JAVA_HOME` 和 `ANDROID_HOME`。完成 Release 构建后，在 `android` 目录运行 `.\sign-release.ps1`。首次运行会生成自己的本地签名材料，口令使用 Windows 用户凭据保护。妥善保管密钥和恢复所需信息，不要提交到仓库。自行生成的签名无法直接覆盖安装其他签名的发行包。
