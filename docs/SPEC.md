# MyMD — 需求与技术规格（实现依据）

Android 本地视频 / 照片管理与加密保险箱 App。**这一份是唯一的实现依据**；与代码冲突时以本文件为准，发现本文件有歧义先在 PR/commit message 里写明假设再实现。

## 1. 产品范围（只做这些）

1. **独立媒体目录**：应用自己管理一个视频目录与一个照片目录，列表展示缩略图/时长/大小，网格浏览。
2. **播放**：播放 / 暂停 / 拖动进度 / 循环播放（关、单曲、列表）。
3. **剪辑**：按时间轴选起止点裁剪，导出为新文件（保留原文件）。
4. **马赛克**：在画面上拖出一个矩形区域，选区块大小，导出打码后的新文件（覆盖整段时间轴）。
5. **加密保险箱**：把视频/照片加密后存入保险箱，磁盘上只留随机文件名、无扩展名的密文；原始文件名只存在于密文元数据里。打开必须同时具备 **密钥文件 + 密码**。密钥可导出、可导入（换机/备份）。
6. **App 名称 MyMD**，图标已生成（`app/src/main/res/mipmap-*`），不要改图标资源。

不做：网络、云同步、账号、社交分享、相册系统级管理、大批量转码队列。

## 2. 技术栈与工程约束

- Kotlin + Jetpack Compose（Material 3，深色主题），单 Activity。
- 播放：`androidx.media3` ExoPlayer 1.4.1。
- 编辑：`dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9`（与 `com.arthenica.ffmpegkit` API 完全一致）。
- 缩略图：coil + coil-video。
- minSdk 26 / target 34 / compileSdk 34，ABI 只打 arm64-v8a + x86_64。
- 不新增依赖（除 JUnit），不引入 Room / Hilt / 任何需要 kapt/ksp 的东西。状态与持久化用文件 + SharedPreferences + StateFlow。
- 所有文件操作走 `Dispatchers.IO`；UI 不阻塞；导出/加密要有进度与取消。
- 每个公开类/函数写一行 KDoc 说明契约；中文 UI 文案，代码注释英文。

## 3. 目录与数据模型

应用私有外部目录（`getExternalFilesDir(null)`），无需存储权限：

```
<extFiles>/media/videos/     明文视频（导入后复制进来，文件名保留）
<extFiles>/media/photos/     明文照片
<extFiles>/vault/            密文 blob：blob_<32位小写hex>，无扩展名
<extFiles>/vault/index.json  保险箱条目索引（不含原始文件名以外的东西；列表只显示别名）
<extFiles>/work/             导出中间产物（剪辑/打码输出），成功后移入 media/videos
```

```kotlin
data class MediaItem(
    val id: String,           // videos/ 下的相对文件名
    val file: File,
    val name: String,         // 原始文件名（明文媒体才有意义）
    val sizeBytes: Long,
    val durationMs: Long,
    val isVideo: Boolean,
    val addedAt: Long,
)

data class VaultEntry(
    val blobName: String,     // 磁盘上的随机名，不透明
    val alias: String,        // 展示名：保险箱视频 01 / 保险箱照片 02（不暴露原名）
    val sizeBytes: Long,
    val durationMs: Long,
    val isVideo: Boolean,
    val addedAt: Long,
)
```

`index.json` 只存 `VaultEntry` 字段（别名不是原始文件名）。原始文件名只存在于密文尾部元数据里，任何列表/日志/文件名都不得出现。

## 4. 加密格式（必须逐字节按此实现，测试依赖它）

### 4.1 密钥

- 主密钥 `master`：32 字节随机（`SecureRandom`），文本形式 `MYMD-KEY-1:` + Base64(master)，末尾换行；导出为 `.mymdkey` 文件。
- 存储：`SharedPreferences("vault", MODE_PRIVATE)` 的 `master_b64`。**密码永不落盘。**
- 解锁密钥 `kek = HKDF-SHA256(ikm = master, salt = "MyMD|vault|v1", info = "wrap|" + passwordUTF8, L = 32)`。自己实现 HKDF（HMAC-SHA256），不引入库。
- 主密钥缺失时：首次进入保险箱 → "创建保险箱"（生成主密钥 + 设置密码 + 立即提示导出密钥）。主密钥存在但用户清空 App 数据 → 只能靠导入密钥恢复，UI 必须写清"密钥丢失=文件永久无法打开"。

### 4.2 Blob 布局（小端）

| 偏移 | 长度 | 内容 |
|---|---|---|
| 0 | 4 | 魔数 `MYMD` |
| 4 | 1 | 版本 `0x01` |
| 5 | 1 | flags（保留，0） |
| 6 | 2 | chunkSize u16（0 表示默认 1 MiB；否则 KiB 数）|
| 8 | 8 | plainSize u64 |
| 16 | 4 | metaLen u32 |
| 20 | 8 | nonceBase（8 字节随机，所有 nonce 的前 8 字节）|
| 28 | 48 | wrappedKey = GCM(nonceBase‖0xFFFFFFFF, key=kek, plain=fileKey32)：密文 32 + tag 16 |
| 76 | 12 | metaNonce（= nonceBase‖0xFFFFFFFE，冗余存放便于校验）|
| 88 | metaLen | metaCipher（含 16 字节 GCM tag）|
| 88+metaLen | ... | 数据块：chunk_i = GCM(nonceBase‖(i+1) as u32 BE), plain=min(chunkSize, remaining)，每块 密文+tag16 |

- 所有 nonce = 8 字节 nonceBase + 4 字节 BE 序号：`0xFFFFFFFF` = wrappedKey，`0xFFFFFFFE` = meta，数据块从 `0` 开始。
- 数据块 AAD = `"MYMD" + version + chunkIndex(u32 BE)`（防止重排/截断）。
- chunkSize 默认 1 MiB（1048576），u16 字段以 KiB 存储，故上限 65535 KiB。固定头 **88 字节**。
- meta 明文 = JSON UTF-8：`{"name":"原始文件名","mime":"video/mp4","addedAt":1733000000}`。meta 必须加密。
- 明文 sha256：可选，不做。整块 GCM 已保证完整性。

### 4.3 随机访问

`VaultReader(blob, kek)`：解析头，逐块解密并缓存最近 4 块；`read(position, buffer, offset, length)` 支持任意 position（ExoPlayer 需要 seek）。块号 = position / chunkSize，块内偏移 = position % chunkSize。

- `open(kek)` 时解 wrappedKey（失败 → `WrongCredentialsException`），解 meta。
- **任何 GCM tag 校验失败都抛 `CorruptVaultException`**，绝不复用明文返回。
- 关闭时清零内存里的 fileKey/kek（`Arrays.fill`）。

### 4.4 Canary（解锁校验）

`vault/canary` 是一个普通 blob（明文 32 字节随机），创建保险箱时写入。输入密码+密钥时先解 canary；失败即"密码或密钥不正确"，不触碰任何文件。

## 5. 编辑器（FFmpegKit）

`FfmpegEditor` 只负责拼命令、执行、上报进度、取消；所有滤镜参数计算放在纯函数 `EditPlan` 里（可 JVM 单测）。

### 5.1 裁剪

```
-y -ss <start> -to <end> -i <in> -map 0:v:0 -map 0:a? -c copy <out>
```
- 默认复制流（秒级完成）。若执行失败（stderr 含 "copy" 相关错误或返回码非 0），降级重编码：
  `-c:v libx264 -preset veryfast -crf 23 -c:a aac -movflags +faststart`
- 时长必须校验：输出时长与 `end-start` 偏差 > 1.5s 时降级重编码重跑一次。

### 5.2 马赛克

输入：`rect`（归一化 0..1：left, top, width, height）、blockPx（马赛克块尺寸，8..64）、可选时间段（默认整段）。

```
-i <in> -filter_complex
"[0:v]split=2[base][c];
 [c]crop=<w>:<h>:<x>:<y>,pixelize=w=<block>:h=<block>[m];
 [base][m]overlay=<x>:<y>:enable='between(t,<s>,<e>)'[v]"
-map "[v]" -map 0:a? -c:v libx264 -preset veryfast -crf 21 -c:a copy -movflags +faststart <out>
```
- crop/overlay 的 x/y/w/h 取偶数像素，且 clamp 到画面内（用 `MediaMetadataRetriever` 取视频宽高）。
- pixelize 不可用时降级 `crop=..,scale=iw/<n>:ih/<n>,scale=<w>:<h>`（效果等价）。实现上先用 `pixelize`；如果 FFmpegKit 返回非 0 且 stderr 含 "No such filter"，改走降级链重跑。
- 输出画质参数固定 `crf 21`，音频 `-c:a copy`。

### 5.3 执行

`FFmpegKit.executeAsync(command, completeCallback, logCallback, statisticsCallback)`：
- statistics → 进度 = `time / outputDurationMs`，发到 `StateFlow<EditProgress>`。
- 取消：`FFmpegKit.cancel(sessionId)`。
- 失败必须把 stderr 最后 20 行写进 `lastError` 并在 UI 显示中文错误摘要（不要显示整段日志）。

## 6. UI

深色、克制、像成品，不要 Material 默认紫。调色板（与图标一致）：

```kotlin
val Canvas   = Color(0xFF0B1220)
val Surface  = Color(0xFF15223A)
val SurfaceHi= Color(0xFF1C2C49)
val Line     = Color(0xFF2F4260)
val Ink      = Color(0xFFECF4FF)
val Muted    = Color(0xFFA8B6CC)
val Accent   = Color(0xFF3BE8C8)
val OnAccent = Color(0xFF04241F)
val Danger   = Color(0xFFFF8F87)
```
卡片 12dp 圆角 + 1dp Line 描边；主按钮为 Accent 实心胶囊；标题 20sp Medium，正文 14sp。图标用 `material-icons-extended`，不要自绘。

### 6.1 首页（媒体）
- 顶部标题 `MyMD` + 右侧保险箱入口（锁图标，显示条目数）。
- 分段控件：`视频` / `照片`。
- 网格：视频卡片显示缩略图、时长角标、文件名（单行省略）；照片网格 3 列。
- 空态：说明"把视频放进 …/media/videos，或点右下角导入"。
- FAB：`导入` → `ACTION_OPEN_DOCUMENT`（`video/*` + `image/*`，多选）按 MIME 复制到对应目录。

### 6.2 播放页
- 全屏黑底，ExoPlayer 渲染；点画面切换控制条显隐。
- 控制条：返回、播放/暂停（中间大按钮）、`00:12 / 03:45`、进度条、循环按钮（关→单曲→列表，图标 + 短提示）、剪辑、马赛克。
- 循环实现：`Player.REPEAT_MODE_OFF/ONE/ALL`（ALL 在单文件场景等同重播，用 `setRepeatMode` + 播放结束自动重播）。
- 播完停下来（OFF），不要自动退出页面。

### 6.3 剪辑页
- 双滑块选起点/终点（0.5s 步进），显示选择时长；预览播放器只播选区（可选，简单做法：不预览，只给帧缩略图）。
- 底部：`导出` 按钮 → 进度环 + 百分比 + `取消`；成功 → Snackbar "已保存到 media/videos" 并返回首页。

### 6.4 马赛克页
- 播放器上覆盖一个可拖动/可缩放的矩形框（初始居中 40% 区域），底部 `块大小` 滑杆（8–64px，视觉上 3 档：小/中/大）。
- `导出` 同上。整段视频生效（时间段先不做）。

### 6.5 保险箱页
- 未解锁：锁图标 + 说明 + `密码` 输入框 + `选择密钥文件`（SAF 或粘贴文本）+ `解锁`；下方小字：`还没有密钥？导入 .mymdkey` / `清空数据后文件无法恢复`。
- 已解锁：网格（同首页），条目名为 `保险箱视频 01`，卡片右上角小锁标记；点击 → 用 `VaultDataSource` 播放（ExoPlayer 直接读密文，不落地明文）。
- 顶部操作：`+ 加密导入`（SAF 多选 → 复制进保险箱后删除源文件的"移动"语义？**只在 App 私有副本上加密，原文件不动**，UI 写"从手机导入并加密存储"）、`导出密钥`、`锁定`。
- 加密导入要显示进度（大文件逐块加密）。

### 6.6 设置页
- 存储路径（可复制）、密文条目数、App 版本、密钥状态（已创建/未创建）、`导出密钥`、`导入密钥`、`更换密码`（重新包裹所有文件 key 太重 → 只重新包裹 canary 与 index？**不做更换密码**，写明不支持）。

## 7. 测试与验收（Hermes 会按此复核）

JVM 单测（`./gradlew testDebugUnitTest` 必须全绿）：
1. `VaultCryptoTest`：2.5 MiB 随机数据加密→解密逐字节相等；随机位置读取（0、1、chunk-1、跨块）正确；篡改任一字节 → `CorruptVaultException`；错误密码 → `WrongCredentialsException`；错误密钥同样失败；blob 字节里搜不到原始文件名与明文片段。
2. `KeyTextTest`：导出→导入 roundtrip；坏字符串返回 null。
3. `EditPlanTest`：裁剪命令含 `-ss/-to/-c copy`；起点>终点抛异常；马赛克命令 rect=0/0/1/1 → crop 全画面；rect 越界被 clamp；奇数尺寸变偶数；时间参数格式 `0.000`。

真机/模拟器验收（Hermes 执行）：
- `./gradlew assembleDebug` 通过；
- `adb install -r` 后首页/播放/剪辑/马赛克/保险箱各页截图；
- 用 ffmpeg 造 6s 测试视频推到设备，剪辑 2s–5s 后拉回 PC，用 `ffprobe` 校验时长 3s±0.3s；
- 马赛克导出后抽帧，肉眼确认区域被像素化；
- 保险箱加密一个视频，确认 `vault/` 下的文件名为随机 hex、`strings` 搜不到原文件名；解锁播放成功；错误密码失败。

## 8. 提交纪律

- 每个可编译阶段单独 commit，message 用英文 conventional commits，作者 `zhuweiye <61441059+Antruly@users.noreply.github.com>`，任何文案不得出现 AI/工具名称。
- 不 push、不开 PR。
- 先跑 `./gradlew assembleDebug` 再提交；提交前 `git status` 自查。
