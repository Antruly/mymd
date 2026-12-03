# MyMD

[![android](https://github.com/Antruly/mymd/actions/workflows/android.yml/badge.svg)](https://github.com/Antruly/mymd/actions/workflows/android.yml)

本机媒体工作台：视频 / 照片 / 音频的浏览、播放与轻量编辑，外加一个不显眼的加密保险箱。

不联网、不上传、不需要账号。所有文件都在你自己的设备上。

## 功能

**工作台** — 打开即用：「开始创作」选一段视频或照片直接进编辑；2×2 工具区（视频剪辑 / 打码贴纸 / 提取音频 / 照片编辑）；最近素材；媒体库按类型分组。

**播放** — ExoPlayer，播放 / 暂停 / 拖动 / 单曲·列表循环；跟随系统横竖屏，横屏进入沉浸模式。

**剪辑** — 时间轴选起止点导出新文件（默认流复制，秒级完成；时长不准时自动重编码）。

**打码与贴纸** — 拖拽矩形区域做像素化马赛克；叠加表情包/贴纸，可拖动、缩放、调透明度；导出合成好的新视频。

**提取** — 从视频单独导出音频（`.m4a`）或无声视频（`.mp4`），原文件不动。

**文件管理** — 视频 / 照片 / 音频三个目录，支持子目录、收藏夹、网格/列表切换、相册查看器、导入（系统相册 / 本机文件）。

**保险箱** — 给不希望出现在系统相册里的内容：商业资料、合同、私人素材等。

- 加密后原文件从普通库消失，只在保险箱里可见；也能一键「移出保险箱」解密回普通目录。
- 磁盘上只有随机名字、无扩展名的密文，索引与目录名同样是加密的；没有密钥和密码，打开目录只是一堆无法辨认的文件。
- 解锁需要 **密钥 + 密码**，两者缺一不可；密钥可用 Android Keystore 保存在本机自动加载，也可导出 `.mymdkey` 备份。
- 加密条目可直接播放（流式解密，不落明文）、剪辑、打码、提取。
- 支持**多个密钥**（多个保险箱）：每个密钥一套独立条目，可随时切换；备份包含全部密钥的数据。
- 一键备份为 zip（只含密文），换机导入即可恢复；解锁后还会自动把密文备份到 `Downloads/MyMD/`（保留 3 份），卸载后重装只需「导入密钥 + 从备份恢复」。卸载时系统也会询问是否保留应用数据。
- AES-256-GCM 分块容器，支持随机定位；容器格式已冻结，见 [docs/FORMAT.md](docs/FORMAT.md)。

## 画面

| 工作台 | 设置 |
| --- | --- |
| ![工作台](docs/screenshots/01-home.png) | ![设置](docs/screenshots/08-settings.png) |

| 保险箱解锁 | 保险箱条目 |
| --- | --- |
| ![保险箱解锁](docs/screenshots/05-vault-locked.png) | ![保险箱条目](docs/screenshots/06-vault-grid.png) |

| 加密照片查看（竖向可左右滑动） | 关于 |
| --- | --- |
| ![加密照片](docs/screenshots/07-vault-media.png) | ![关于](docs/screenshots/09-about.png) |

截图来自本机模拟器真机运行（1080×2340），不是渲染稿。

## 安装

从 [Releases](https://github.com/Antruly/mymd/releases) 下载 `MyMD-<version>.apk` 安装（arm64-v8a / x86_64，Android 8.0+）。

- 每个版本使用同一签名证书，直接覆盖安装即可升级，不需要卸载。
- 卸载 App 会删除应用目录；重要内容**先导出备份与密钥**，或在系统询问时选择「保留应用数据」。

签名证书 SHA-256：`A5:E5:50:22:64:FB:87:66:9B:27:91:97:A8:C1:3A:33:2C:B3:26:B5:1A:70:4D:31:94:0B:B4:DA:B7:0C:B4:C8`

## 构建

需要 JDK 17 与 Android SDK（compileSdk 34）。

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest    # 加密容器 / 命令拼装 / v1 兼容性基准
```

- Kotlin 1.9.24、AGP 8.5.2、Gradle 8.7；Compose Material 3。
- 播放：Media3 ExoPlayer 1.4.1；编辑：维护版 FFmpegKit（`dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9`）。
- 仓库与依赖默认走国内镜像（Aliyun / 腾讯），海外环境可换回 google() / mavenCentral()。

## 目录

```
app/src/main/kotlin/com/mymd/app/
  crypto/    密钥派生、AES-GCM 分块容器、Keystore 包裹
  data/      媒体库、保险箱存储与索引、备份、收藏
  edit/      ffmpeg 命令拼装与执行
  media/     保险箱流式解密 DataSource
  ui/        工作台、文件夹、播放器、编辑器、保险箱、设置
docs/        规格、加密格式（冻结）、视觉规范、设计稿
scripts/     图标生成、v1 兼容性基准文件生成
```

## 协议

[AGPL-3.0](LICENSE)。修改并在网络上提供服务时，需要以同样协议开放源代码。

第三方组件：FFmpegKit（构建为 GPL 变体）、Media3（Apache-2.0）、Coil（Apache-2.0）、Jetpack Compose（Apache-2.0）。
