# MyMD — 需求与技术规格（实现依据）

Android 本地视频 / 照片管理与加密保险箱 App。**这一份是唯一的实现依据**；与代码冲突时以本文件为准，发现本文件有歧义先在 PR/commit message 里写明假设再实现。

## 1. 产品范围（只做这些）

1. **独立媒体目录**：应用自己管理一个视频目录与一个照片目录，列表展示缩略图/时长/大小，网格浏览。
2. **播放**：播放 / 暂停 / 拖动进度 / 循环播放（关、单曲、列表）。
3. **剪辑**：按时间轴选起止点裁剪，导出为新文件（保留原文件）。
4. **马赛克**：在画面上拖出一个矩形区域，选区块大小，导出打码后的新文件（覆盖整段时间轴）。
5. **提取**：从视频里单独导出音频文件（`.m4a`），或导出无声视频文件（`.mp4/.mkv`），都另存为新文件，原文件不动。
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
<extFiles>/vault/            密文内容：文件名一律随机（32 位 hex 或随机字母数字，无前缀、无扩展名）
<extFiles>/vault/...        索引本身也是密文（`index`），索引里不含明文名字/别名/目录名；
                              无密钥密码时整个目录看起来只是一堆随机命名、大小不一的文件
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
- 导出落点：**不自动写下载目录**。点「导出密钥」弹出选择：`保存到文件…`（SAF `ACTION_CREATE_DOCUMENT`，用户自己选位置与文件名，默认 `MyMD-密钥-<yyyyMMdd-HHmmss>.mymdkey`）或 `分享到其他应用`（`ACTION_SEND`，`text/plain` 文本 + `application/octet-stream` 附件，可发网盘/微信/邮件）。
- 本地保存：主密钥用 AndroidKeyStore 里的 AES-256-GCM 密钥（别名 `mymd-vault-key`）包裹后存 `SharedPreferences("vault")/master_wrapped`，磁盘上不出现明文密钥；App 启动后可自动解包，实现「密钥自动加载」。**密码永不落盘。**
- 解包失败（换机、恢复备份、Keystore 被重置）视为未加载密钥，必须导入 `.mymdkey`。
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

### 4.4 目录索引与文件夹名（全部加密）

- `vault/index`：一个完整的 blob（用 canary 同样的方式封），明文 JSON：
  `{"version":1,"folders":[{"id":"..","name":"..."}],"entries":[{"blob":"..","alias":"..","folder":"..","size":..,"durationMs":..,"isVideo":..,"addedAt":..}]}`
- 文件夹 `name` 在 JSON 里只是普通字符串，但整个 JSON 已被加密，所以盘上看不到。
- 别名（`保险箱视频 01`）也只在密文索引里，磁盘与 UI 之间没有任何明文映射。
- 索引写入原子化（临时文件 + rename）；损坏时回退到「无条目」并提示，不崩溃。

### 4.4b 更换密钥 / 多仓库语义

- 索引文件名与 canary 文件名都由 `derivedName(master, …)` 派生，所以**换密钥只是换了一把"钥匙"**：旧密钥的索引文件名不再被查找，但旧密文与旧索引文件原样留在 `vault/` 里，不会被删除、改名或覆盖。
- 后果：换密钥后看不到旧条目（不是丢失）；重新导入旧密钥 + 旧密码即可恢复可见。
- 同一目录天然支持多个"仓库"（不同密钥各自一套条目），互不可见；恢复扫描只处理能用当前 KEK 解开的 blob，旧密钥的 blob 一律跳过。
- 备份 zip 打包整个 `vault/` 目录，因此所有密钥域的文件都在里面；换机后导入备份 + 对应密钥即可恢复。
- UI 在更换密钥前必须弹确认框，说明上述语义并建议先导出当前密钥。

### 4.5 Canary（解锁校验）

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

### 5.3 提取音频 / 无声视频

**提取音频**（输出 `<原文件名>_音频_<yyyyMMdd-HHmmss>.m4a` 到 `media/audio/`）：
```
# 首选：不重编码，秒级完成
-y -i <in> -map 0:a:0 -vn -c:a copy -movflags +faststart <out.m4a>
# 失败（源音频不是 aac/mp3，容器不兼容）→ 重编码
-y -i <in> -map 0:a:0 -vn -c:a aac -b:a 192k <out.m4a>
```
- 源视频没有音轨：直接报错文案「这个视频没有音轨」，不产生空文件。
- 成功后校验输出有 audio stream 且时长与源差 < 1s，否则删掉重编码重跑一次。

**提取无声视频**（输出 `<原文件名>_无声_<yyyyMMdd-HHmmss>.mp4` 到 `media/videos/`）：
```
-y -i <in> -map 0:v:0 -an -c:v copy -movflags +faststart <out.mp4>
# 失败（源视频容器/编解码器放不进 mp4）→ 重编码
-y -i <in> -map 0:v:0 -an -c:v libx264 -preset veryfast -crf 21 <out.mp4>
```

### 5.4 贴纸 / 表情包

- 素材：内置 12 个 emoji 贴纸（用系统 emoji 字体在设备上渲染成 PNG，导出时用同一张位图），外加 `从相册选择`（任意图片，SAF）。
- 交互：贴纸叠在画面上，**拖动移动、双指/滑杆缩放（0.15×–3×）**，可选 `整段` 或指定时间段显示；一张视频先支持 1 个贴纸。
- 坐标一律归一化（0..1，相对画面宽高的中心点），导出时换算成像素，保持与预览一致的视觉位置（等比适配 letterbox）。
- ffmpeg 导出（与马赛克可同时生效，依次串联）：

```
-i <in> -i <sticker.png>
-filter_complex "[0:v]split=2[base][c];
 [c]crop=w:h:x:y,pixelize=w=B:h=B[m];
 [base][m]overlay=x:y[o];
 [1:v]scale=SW:SH[st];
 [o][st]overlay=SX:SY:enable='between(t,S,E)'[v]"
-map "[v]" -map 0:a? -c:v libx264 -preset veryfast -crf 21 -c:a copy <out>
```
- 只贴纸时省略马赛克段；只马赛克时省略贴纸段。贴纸 PNG 由 App 在 `work/` 临时生成（设备端渲染，不等比缩放），导出后删除。
- 贴纸透明度可选（默认 1.0，范围 0.3–1.0，用 `format=rgba,colorchannelmixer=aa=<alpha>`）。

### 5.7 照片编辑

- 照片编辑器（`PhotoEditorScreen`）：底部两个 tab `马赛克` / `贴纸`。
  - 马赛克：在图上拖矩形选区，导出时把该区域缩小再放大（nearest）绘制成像素块；块大小三档。
  - 贴纸：同 §5.4 的拖动/缩放，支持叠加 1 个贴纸。
  - 导出：全分辨率 Bitmap 上用 Canvas 合成（马赛克用 `BitmapShader` + `Paint(filterBitmap=false)`，贴纸 `drawBitmap`），保存为新图 `<原名>_编辑_<ts>.jpg`（质量 92）到 `media/photos`。
  - 不覆盖原图；大图（> 40 MP）先按 2× 降采样。
- 保险箱里的照片：先解密到 `work/` 临时文件 → 编辑 → 结果加密写回保险箱 → 立即删除临时文件（在 §6.5 的长按菜单里进入同一个编辑器）。

### 5.8 执行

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

### 6.1 首页（创作工作台，剪映式）

整体是「工作台」而不是文件夹列表：

1. 顶栏 `MyMD` + 副标题（本机媒体 · N 个文件）+ 设置玻璃圆钮。
2. **开始创作** 大卡（渐变玻璃、占宽整行）：点击弹出来源选择 `从相册`（系统 Photo Picker，多选图片/视频）/ `从本机文件`（SAF）/ `从最近素材`；选中后按类型进入 `剪辑` / `照片编辑` / `打码贴纸`。
3. **工具区** 4 个玻璃方块（2×2）：`视频剪辑`、`打码贴纸`、`提取音频`、`照片编辑`；没有选中素材时先弹素材选择器。
   最近素材卡片长按 = 快捷操作面板（`播放`、`剪辑`、`打码贴纸`、`提取音频`、`收藏`），不跳转列表直接进编辑器。
4. **最近素材** 2 列网格（最多 6 项，真实缩略图 + 时长/大小），点按直接播放，右上角 ⋮ 进入编辑。
5. **媒体库** 三枚紧凑胶囊：`视频 5 · 3.3 MB`、`照片 2`、`音频 1` → 进入对应文件夹页；这里显示的工作目录就是应用私有目录（路径在设置里可复制）。
6. 右下 `＋ 导入`：弹出 `从相册` / `从本机文件` 两个来源。



- 顶栏：`MyMD` 标题；右侧只有 `设置` 齿轮。**首页不出现任何保险箱入口**。
- 主体是目录概览列表，三行：`视频` / `照片` / `音频`
  每行：左侧 44dp 圆角图标块（图标 + 各自色调）、主标题、副标题（`12 个 · 1.2 GB`）、右侧 chevron。整行可点 → 文件夹页。
- 文件夹页：面包屑 `MyMD / 视频`（`MyMD` 可点返回），右上角切换 `列表` / `网格` 两个图标按钮（当前模式高亮）。
  - 列表：每行 56dp 缩略图（照片/视频帧）+ 文件名（单行省略）+ `大小 · 日期` + 右侧 ⋮ 菜单。
  - 网格：视频 2 列 16:9 缩略图 + 时长角标；照片 3 列正方缩略图；音频不提供网格（始终列表）。
  - ⋮ 菜单项按类型给：视频 `播放`、`剪辑`、`马赛克`、`提取音频`、`提取无声视频`、`删除`；照片 `查看`、`删除`；音频 `播放`、`删除`。删除需确认对话框。
- 空文件夹：居中图标 + 文案（如「这个文件夹还是空的」）+ 提示路径。
- FAB `导入`：两个来源——`从相册`（系统 Photo Picker / `PickMultipleVisualMedia`，图片+视频）与 `从本机文件`（SAF `ACTION_OPEN_DOCUMENT` 多选）；在文件夹页按该文件夹类型过滤，在首页按 MIME 分流到三个目录。
- 照片点击 → 相册查看器：全屏黑底、左右滑动切换同目录照片、顶部返回、底部文件名 + `2 / 12`，双击缩放（可选，不做也行）。

### 6.2 播放页
- 全屏黑底，ExoPlayer 渲染；点画面切换控制条显隐。
- 控制条：返回、播放/暂停（中间大按钮）、`00:12 / 03:45`、进度条、循环按钮（关→单曲→列表，图标 + 短提示）、剪辑、马赛克。
- 右上角更多菜单（⋮）：`提取音频`、`提取无声视频`；选中后弹出进度对话框（复用编辑器的进度/取消），完成后 Snackbar 提示保存路径。
- 循环实现：`Player.REPEAT_MODE_OFF/ONE/ALL`（ALL 在单文件场景等同重播，用 `setRepeatMode` + 播放结束自动重播）。
- 播完停下来（OFF），不要自动退出页面。

### 6.3 剪辑页
- 双滑块选起点/终点（0.5s 步进），显示选择时长；预览播放器只播选区（可选，简单做法：不预览，只给帧缩略图）。
- 底部：`导出` 按钮 → 进度环 + 百分比 + `取消`；成功 → Snackbar "已保存到 media/videos" 并返回首页。

### 6.4 马赛克页
- 播放器上覆盖一个可拖动/可缩放的矩形框（初始居中 40% 区域），底部 `块大小` 滑杆（8–64px，视觉上 3 档：小/中/大）。
- `导出` 同上。整段视频生效（时间段先不做）。

### 6.5 保险箱（隐藏入口）

**入口默认可见**：设置页有 `保险箱` 一行，点它直接进入。保险箱页有 `隐藏入口` 开关，打开后设置页不再显示这一行；此时只能靠**设置页里连续点击「版本号」7 次**（3 秒内，无 toast、无高亮、无任何可见反馈），或在设置页顶部向下拉超过 140dp，才进入保险箱页。首页、文件夹页都不得出现保险箱字样或锁图标。

未解锁页：
- 标题 `保险箱`，副标题 `密钥 + 密码`。
- 密钥状态行：
  - 本机已保存密钥 → `密钥已加载 · 本机保存`，右侧文字按钮 `更换`。
  - 未保存 → `未加载密钥`，主按钮 `选择密钥文件`（SAF，接受 .mymdkey/.txt/任意），次按钮 `粘贴密钥文本`（对话框）。
- 密码输入框（`PasswordVisualTransformation`，可切换显示）＋ `解锁` 胶囊按钮；错误提示 `密码或密钥不正确`，3 次错误后按钮禁用 5 秒。
- 小字说明：`密钥与密码缺一不可 · 密钥丢失文件无法恢复`。
- 还没有保险箱（无 canary）时，显示 `创建保险箱`：设置密码 → 生成密钥 → 弹出一次性提示让你导出密钥（必须导出后才能关闭对话框）。

已解锁页：
- 顶部：`保险箱` + 右侧 `锁定`。
- 网格：条目名 `保险箱视频 01` 等别名（永不显示原始文件名），卡片右上角小锁标记；视频显示时长角标，照片显示缩略图占位（不解密就不加载缩略图，解锁后可用 `VaultReader` 解密小图预览；不做也行）。
- 顶部操作行：`加密导入`、`新建文件夹`、`备份/迁移`、`导出密钥`。
- `加密导入` 提供两个来源：`从手机文件选择`（SAF 多选）与 `从媒体库选择`（列出 `media/videos` + `media/photos`，多选，带缩略图）。两者都带勾选项 `加密后删除原文件`（默认开）：
  - 勾选 → 先加密成功，再删除原始明文文件；原文件从普通库消失，只能进保险箱查看。
  - 不勾选 → 保留明文副本，保险箱另存一份密文。
- 条目长按菜单新增 `移出保险箱`：解密到 `media/videos|photos`，成功后删除密文与索引项；失败则保留密文并提示。
- 文件夹：卡片进入子目录，面包屑可返回；目录名加密存储；长按条目可 `移动到…`。
- 缩略图：只为当前可见条目按需解密生成小图（≤256px），内存 LRU 缓存 24 张，解锁状态下才生成；滚动到才解码，不预加载全部。
- 点击条目 → 用 `VaultDataSource` 直接流式解密播放；离开播放页即关闭 reader。
- 长按菜单：`播放`、`剪辑`、`马赛克`、`提取音频`、`提取无声视频`、`移动到…`、`删除`。
  - 剪辑/马赛克：先把条目解密到 `work/` 临时明文 → 走同一套 EditPlan/FfmpegEditor → 导出结果**重新加密写回保险箱**（新别名，`保险箱视频 02`），然后立即删除明文临时文件（finally 里删）。
  - 提取音频/无声视频：解密到临时文件后导出到 `media/audio` / `media/videos`，临时文件同样立即删除；UI 提示「导出的是明文文件」。

### 6.5c 备份与迁移

- `备份`：把 `vault/` 下所有文件（密文 blob + 密文索引 + canary）打成一个 zip，zip 名 `MyMD-备份-<yyyyMMdd-HHmmss>.zip`，zip 内不带任何明文/原始文件名；完成后弹出 `保存到文件…`（SAF）或 `分享`（`ACTION_SEND` `application/zip`）。
- `导入备份`：SAF 选 zip → 解压到 `vault/import-<ts>/` → 校验结构（canary 能解、索引能解）→ 合并：同名随机文件名冲突时重新生成名字并更新索引；文件夹按名称去重合并；最后删除临时解压目录。
- 迁移流程（UI 文案）：旧机 `导出密钥` + `备份`；新机 `导入密钥` → `导入备份` → 用原密码解锁。
- 离开保险箱页（返回/退到后台）→ `lock()`，内存 kek 清零。

### 6.5b 音频页（首页第三个分段）
- 网格/列表：音频文件名、时长、大小；点击进入极简音频播放页（封面块 + 播放/暂停 + 进度条 + 循环按钮），复用 ExoPlayer。
- 空态：「还没有音频，在视频播放页用 ⋮ → 提取音频」。

### 6.5d 普通库的目录（相册/合集）

- `media/videos/` 与 `media/photos/` 下允许建子目录（最多 2 层），文件夹页显示面包屑 + 目录卡片（`新建文件夹` / `重命名` / `删除（含内容）` / `移动到…`）。
- 导入时可选择目标目录；目录名可以是中文；同名冲突自动加 ` (n)`。
- 收藏、最近素材、工作台统计都跨目录汇总。

### 6.6a 收藏夹

- 存储：`favorites.json`（`filesDir` 根目录）`{"plain":["相对路径"],"vault":["blob 名"]}`，原子写入；不涉及密钥。
- 入口：首页媒体库胶囊行增加 `收藏 · N`，进入收藏页（普通 + 保险箱条目混排，保险箱条目需解锁后才显示内容，锁定时只显示占位）。
- 操作：文件夹网格/列表卡片右上角的心形按钮，长按菜单也能 `收藏/取消收藏`；收藏页可取消收藏。
- 收藏项不复制文件，只记录引用；文件删除时自动清理失效引用。

### 6.6ab 主题

- 支持暗色 / 亮色两套皮肤，默认 `跟随系统`；设置里 `外观：跟随系统 / 亮色 / 暗色` 三选一，存 `SharedPreferences`，即时生效（无需重启）。
- 主色为图标同色系：蓝 `#3A8DFF` → 青 `#22D3C5`，替换原来的薄荷绿；亮色下文字与按钮对比度 ≥ 4.5:1。

### 6.6c 关于页 / 更新 / 分发

- 设置 → `关于`：App 图标、名称、版本、`本机媒体 · 隐私优先` 一句话介绍、GitHub 仓库地址（可点开）、`检查更新`、`给个 Star`、`分享给朋友`、`开源协议 AGPL-3.0`、`隐私说明`。
- `检查更新`：GET `https://api.github.com/repos/<owner>/mymd/releases/latest`，对比 `tag_name` 与 `BuildConfig.VERSION_NAME`；有新版本弹出「发现新版本 vX.Y.Z」+ 更新说明 + `前往下载`（打开 release 页面，交给浏览器/系统下载器）+ `稍后`。请求超时 8s、失败静默（提示「暂时无法检查更新」）。不自动下载安装。
- `分享给朋友`：`ACTION_SEND` 文本：「MyMD — 本机视频/照片管理与轻量编辑，支持加密保险箱与备份迁移。<release 页地址>」，可直接发微信/QQ。
- `给个 Star`：打开仓库页（`https://github.com/<owner>/mymd`）。
- 仓库 owner/repo 写在 `build.gradle.kts` 的 `buildConfigField`，不散落在代码里。

### 6.6d 卸载保留数据

- `AndroidManifest` 的 `<application>` 加 `android:hasFragileUserData="true"`：卸载时系统会询问「保留应用数据」，选保留则 `Android/data/com.mymd.app` 不被删除。
- 保险箱默认开启 `自动备份`：每次写入索引/新增条目后（节流 10 分钟）把密文目录打包到 `Downloads/MyMD/MyMD-备份-<yyyyMMdd-HHmm>.zip`（MediaStore，无需权限），最多保留 3 份。卸载/换机后可通过「导入备份」恢复。
- 卸载页/README 都写明：不选「保留数据」会连密文一起删除，请先导出备份与密钥。

### 6.6b 设置页的干扰项（隐藏入口的掩护）

设置里除「存储位置」「版本号」外，放一排真实可用的常规选项，让保险箱入口不显眼：
- `清理缓存`（统计并清空 `work/` 与缩略图缓存，显示释放了多少 MB）
- `播放`（`自动循环播放` 开关、`默认音量` 说明行）
- `动效`（`粒子与光影动画` 开关，关闭后主页/页面背景只留静态渐变）
- `语言`（`简体中文` 行，仅展示）
- `隐私`（`所有文件仅保存在本机` 行）
- `关于`（版本号行，隐藏入口仍是它：7 连击 / 顶部下拉 140dp）
这些选项都是真的可以用的，不做假按钮。

### 6.6 设置页
- 存储路径（可复制）、密文条目数、App 版本、密钥状态（已加载/未加载，不显示密钥内容）、`导出密钥`、`导入密钥`。**不做更换密码**，写明不支持。
- 「版本号」行本身是隐藏入口（7 连击），点击行为必须无声无息；设置页顶部支持下拉 140dp 进入同一入口。
- 密钥本地保存开关：`本机保存密钥（自动加载）`，默认开；关闭时删除 SharedPreferences 里的密文并只能下次手动导入。
- 存储位置下方有 `媒体回收站（N）`：按类型显示 `视频 N · 照片 N · 音频 N`，进入回收站页可 `恢复` / `彻底删除`；空态为「回收站是空的」。

### 6.6e 删除媒体与回收站
- 入口：工作台最近素材卡片长按 / ⋮，文件夹页 ⋮ → `删除`。确认对话框写明文件名、大小与 `仅从本机媒体库删除，不进保险箱回收站`，并提供两个动作：`移入回收站（7 天可恢复）` 与 `彻底删除`。
- `彻底删除` 需二次确认（文件名 + 大小 + 红色提示），立即删除、不可撤销。
- 回收站：`media/.trash/<uuid>/<原文件名>` + `trash.meta`（删除时间、原目录），打开时清理超过 7 天的条目；恢复写回原目录，重名自动加 ` (1)`，不覆盖现有文件；任何路径必须留在 `media/` 内。
- 工作台顶栏 `选择` 进入多选：卡片出现复选框，顶栏变为 `已选 N 项 / 取消 / 删除`；长按卡片同样进入多选，返回键退出。批量删除整批移入回收站，一次 `撤销` 恢复整批。
- 删除后 Snackbar 显示 `已删除 · 可在 7 天内撤销`，5 秒内可撤销。

## 7. 测试与验收（Hermes 会按此复核）

JVM 单测（`./gradlew testDebugUnitTest` 必须全绿）：
1. `VaultCryptoTest`：2.5 MiB 随机数据加密→解密逐字节相等；随机位置读取（0、1、chunk-1、跨块）正确；篡改任一字节 → `CorruptVaultException`；错误密码 → `WrongCredentialsException`；错误密钥同样失败；blob 字节里搜不到原始文件名与明文片段。
2. `KeyTextTest`：导出→导入 roundtrip；坏字符串返回 null。
3. `EditPlanTest`：裁剪命令含 `-ss/-to/-c copy`；起点>终点抛异常；马赛克命令 rect=0/0/1/1 → crop 全画面；rect 越界被 clamp；奇数尺寸变偶数；时间参数格式 `0.000`；提取音频命令含 `-vn`、输出以 `.m4a` 结尾；提取无声视频命令含 `-an`、输出以 `.mp4` 结尾、无音轨映射。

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
