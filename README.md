# MyMD

本地视频 / 照片 / 音频管理与加密保险箱 App（Android，Kotlin + Compose）。

## 功能

- **文件管理式首页**：`视频` / `照片` / `音频` 三个目录，列表/网格两种浏览方式，缩略图、时长、大小、日期。
- **播放**：播放 / 暂停 / 拖动 / 单曲循环 / 列表循环，视频与音频共用一套控制条。
- **剪辑**：时间轴选起止点导出新文件（默认流复制，秒级完成；时长不准时自动重转码）。
- **马赛克**：画面上拖拽矩形选区 + 三档块大小，整段打码导出。
- **提取**：从视频单独导出音频（`.m4a`）或无声视频（`.mp4`），另存为新文件。
- **保险箱（隐藏入口）**：设置页「版本号」连续点击 7 次（或在设置页顶部下拉）进入；密文文件名为随机 hex、无扩展名，原始文件名只存在加密元数据里；必须 **密钥 + 密码** 才能解锁。密钥可用 Android Keystore 于本机保存、自动加载，也可导出 `.mymdkey` 文件备份/换机导入。密文播放走流式解密，不落地明文。

## 技术

- Kotlin 1.9.24 / AGP 8.5.2 / Gradle 8.7，Compose Material 3（深色）。
- 播放：Media3 ExoPlayer 1.4.1，自定义 `VaultDataSource` 直接在密文上随机读取解密。
- 编辑：ffmpeg-kit `dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9`（维护中的 FFmpegKit 分支）。
- 加密：AES-256-GCM 分块容器（1 MiB/chunk，AAD 绑定块序号），HKDF-SHA256 派生 KEK，主密钥由 Android Keystore 包裹。
- minSdk 26 / targetSdk 34，ABI：arm64-v8a、x86_64。

容器格式、命令与 UI 规格见 `docs/SPEC.md`。

## 构建

```bash
export JAVA_HOME=$HOME/.local/jdk
export ANDROID_HOME=$HOME/.local/android-sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # 同一个签名，可直接覆盖安装
./gradlew testDebugUnitTest      # 加密容器 / 命令拼装单测
```

图标由 `scripts/make_icon.py` 生成（Pillow）：`python3 scripts/make_icon.py`。

## 数据位置

`/sdcard/Android/data/com.mymd.app/files/`

```
media/videos/   导入与剪辑/打码/无声视频输出
media/photos/   照片
media/audio/    提取出的音频
vault/          密文 blob（blob_<hex>）+ index.json + canary
work/           导出临时文件
```

卸载 App 会连同这些文件一起删除；重要内容请先在保险箱外保留副本或导出密钥并备份密文目录。
