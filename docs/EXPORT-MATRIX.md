# 导出验收矩阵

由 `scripts/export_acceptance.sh` 生成，勿手改。设备 `emulator-5554`，
工程「验证720p-验收」1080×1920 @ 30 fps，时长 5s。

每行先按所选渲染路径导出（GL 与预览同一渲染器；ffmpeg 为兼容路径），
再拉回文件用 ffprobe 校验：分辨率、帧率精确相等；视频码率与预设（自动档为应用算出的目标码率）
偏差 ≤ 15%；时长与工程偏差 ≤ 0.30s。

**All rows passed.**

| 预设 | 所选路径 | 实际产出 | 实测尺寸 | 实测帧率 | 视频码率 | 时长 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1080p / 30 fps / H.264 / 8 Mbps | GL | GL | 1080x1920 | 30/1 | 7239k（目标 8000k） | 5.000000s / 5s | PASS |
| 720p / 30 fps / H.264 / 8 Mbps | GL | GL | 720x1280 | 30/1 | 7377k（目标 8000k） | 5.000000s / 5s | PASS |
| 1080p / 30 fps / HEVC / 自动 | GL | ffmpeg（GL 失败回退） | 1080x1920 | 30/1 | 5241k（目标 5225k） | 5.000000s / 5s | PASS |
| 480p / 24 fps / H.264 / 自动 | GL | GL | 480x854 | 24/1 | 2032k（目标 2000k） | 5.000000s / 5s | PASS |
| 1080p / 30 fps / H.264 / 8 Mbps | FFMPEG | ffmpeg（所选） | 1080x1920 | 30/1 | 8842k（目标 8000k） | 5.000000s / 5s | PASS |
| 720p / 30 fps / H.264 / 8 Mbps | FFMPEG | ffmpeg（所选） | 720x1280 | 30/1 | 8784k（目标 8000k） | 5.000000s / 5s | PASS |
| 1080p / 30 fps / HEVC / 自动 | FFMPEG | ffmpeg（所选） | 1080x1920 | 30/1 | 5241k（目标 5225k） | 5.000000s / 5s | PASS |
| 480p / 24 fps / H.264 / 自动 | FFMPEG | ffmpeg（所选） | 480x854 | 24/1 | 2179k（目标 2000k） | 5.000000s / 5s | PASS |

## ffprobe 输出

命令：

```bash
ffprobe -show_entries stream=codec_name,width,height,r_frame_rate,bit_rate format=duration,size,bit_rate -of default=nw=1 <file>
```

### 1080p / 30 fps / H.264 / 8 Mbps · GL → GL

```text
codec_name=h264
width=1080
height=1920
r_frame_rate=30/1
bit_rate=7239328
codec_name=aac
r_frame_rate=0/0
bit_rate=192000
duration=5.000000
size=4647620
bit_rate=7436192
```

### 720p / 30 fps / H.264 / 8 Mbps · GL → GL

```text
codec_name=h264
width=720
height=1280
r_frame_rate=30/1
bit_rate=7377465
codec_name=aac
r_frame_rate=0/0
bit_rate=192000
duration=5.000000
size=4733956
bit_rate=7574329
```

### 1080p / 30 fps / HEVC / 自动 · GL → ffmpeg（GL 失败回退）

```text
codec_name=hevc
width=1080
height=1920
r_frame_rate=30/1
bit_rate=5241028
codec_name=aac
r_frame_rate=0/0
bit_rate=191590
duration=5.000000
size=3405148
bit_rate=5448236
```

### 480p / 24 fps / H.264 / 自动 · GL → GL

```text
codec_name=h264
width=480
height=854
r_frame_rate=24/1
bit_rate=2032496
codec_name=aac
r_frame_rate=0/0
bit_rate=192000
duration=5.000000
size=1393350
bit_rate=2229360
```

### 1080p / 30 fps / H.264 / 8 Mbps · FFMPEG → ffmpeg（所选）

```text
codec_name=h264
width=1080
height=1920
r_frame_rate=30/1
bit_rate=8842203
codec_name=aac
r_frame_rate=0/0
bit_rate=191590
duration=5.000000
size=5653281
bit_rate=9045249
```

### 720p / 30 fps / H.264 / 8 Mbps · FFMPEG → ffmpeg（所选）

```text
codec_name=h264
width=720
height=1280
r_frame_rate=30/1
bit_rate=8784625
codec_name=aac
r_frame_rate=0/0
bit_rate=191590
duration=5.000000
size=5617430
bit_rate=8987888
```

### 1080p / 30 fps / HEVC / 自动 · FFMPEG → ffmpeg（所选）

```text
codec_name=hevc
width=1080
height=1920
r_frame_rate=30/1
bit_rate=5241028
codec_name=aac
r_frame_rate=0/0
bit_rate=191590
duration=5.000000
size=3405148
bit_rate=5448236
```

### 480p / 24 fps / H.264 / 自动 · FFMPEG → ffmpeg（所选）

```text
codec_name=h264
width=480
height=854
r_frame_rate=24/1
bit_rate=2179784
codec_name=aac
r_frame_rate=0/0
bit_rate=191590
duration=5.000000
size=1487354
bit_rate=2379766
```

