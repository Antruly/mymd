# 导出档位、封面与分段续传（#72）验收记录

设备 `emulator-5556`（x86_64 API 34），工程「验证72-20s」1920×1080 @ 30 fps，
源片 20 s 1080p30（testsrc2 + 440 Hz），H.264。全部导出经
`ExportService`（`am start-foreground-service`）执行，导出文件从
`media/导出/` 拉回后用 ffprobe 校验。

## 1. 档位与码率

自动码率 = 像素×帧率×0.12 bit，按 2–50 Mbps 截断，所以 20 s 工程：

| 文件 | 路径 | 实测尺寸 | 视频码率 | 大小 | 时长 |
| --- | --- | --- | --- | --- | --- |
| `tier-720-…mp4` | ffmpeg，8 Mbps | 1280×720 | 8.59 Mbps | 21.9 MB | 20.02 s |
| `tier-1080-…mp4` | ffmpeg，自动 | 1920×1080 | 8.14 Mbps | 20.8 MB | 20.02 s |
| `tier-1440-…mp4` | ffmpeg，自动 | 2560×1440 | 14.12 Mbps | 35.8 MB | 20.02 s |
| `tier-2160-…mp4` | ffmpeg，自动 | 3840×2160 | 31.36 Mbps | 78.9 MB | 20.02 s |
| `gl-seg-…mp4` | GL，8 Mbps | 1280×720 | 7.31 Mbps | 18.8 MB | 20.04 s |
| `gl-4k-…mp4` | GL→ffmpeg 回退，自动 | 3840×2160 | 31.44 Mbps | 79.1 MB | 20.02 s |
| `final-gl-…mp4` | GL，8 Mbps（终版二进制） | 1280×720 | 7.31 Mbps | 18.8 MB | 20.04 s |

复现：

```bash
PKG=com.mymd.app
adb shell am start-foreground-service -n $PKG/.service.ExportService \
  -a $PKG.action.EXPORT_START --es projectId mymd72 \
  --es resolution P2160 --ei fps 0 --es codec H264 --ei bitrateMbps 0 \
  --ei audioKbps 192 --es encoder FFMPEG --es name tier-2160
adb pull "/storage/emulated/0/Android/data/$PKG/files/media/导出/tier-2160-…mp4"
ffprobe -v error -show_entries stream=codec_type,width,height,bit_rate:format=duration,size \
  -of default=nw=1 tier-2160-….mp4
```

`ExportSettings.upscaleWarning` 在弹窗里提示放大（例如 720p 工程选 4K：
「工程画面为 720×1280，导出 2160×3840 会放大画面；清晰度不会提升，文件也会更大。」），
预计大小仍按同一码率公式重算（`estimateBytes`），不再有 20 Mbps 上限。

## 2. 封面

`cover.jpg` 与 MP4 同目录，最长边 1080：

- 播放头来源：`--el coverMs 5000` → `cover.jpg` 1080×608（取自 5 s 处画面）。
- 图库来源：先 `ExportCover.copyFromUri` 复制到 `work/`，导出后删除。
- 嵌入：本机 ffmpeg-kit 支持 MP4 `attached_pic`，导出结果多一条
  `mjpeg` 视频流（`disposition:attached_pic=1`），日志
  `ExportCover: … embedded=true`；不支持时只保留 `cover.jpg` 并在结果页写明。

```text
stream|index=2|codec_name=mjpeg|codec_type=video|width=1080|height=608|disposition:attached_pic=1
```

## 3. 分段与续传

20 s 工程按输出帧网格切成 4×5 s（`ExportSegments.plan`，每段独立编码、以 IDR 开头），
每完成一段写一次 `<project>.export.state`（`segmentDir` / `segmentsDone` / `segmentsTotal`）。

杀掉进程再续传（GL 与 ffmpeg 两条路径都验证）：

```text
# 导出中，第 2 段完成后
adb shell am force-stop com.mymd.app
# 状态文件
{"stage":"ENCODING","segmentsDone":2,"segmentsTotal":4,"segmentDir":"…/work/gl-seg-mymd72-…"}
# 重新拉起
adb shell am start-foreground-service -n com.mymd.app/.service.ExportService \
  -a com.mymd.app.action.EXPORT_START --es projectId mymd72 --ez resume true
# 日志
GlExporter: resume: GL segment 1/4 reused
GlExporter: resume: GL segment 2/4 reused
… segment 3/4 written … segment 4/4 written
ExportService: export finished ok=true … file=gl-resume-….mp4
```

续传结果校验：

```text
ffprobe -count_frames … gl-resume-….mp4
width=1280 height=720 r_frame_rate=30/1 nb_read_frames=600 duration=20.037
ffmpeg -v error -i gl-resume-….mp4 -f null -   # 全片解码无错误
```

- ffmpeg 路径同样：在第 2 段后 kill → 续传复用 1、2 段，补齐 3、4 段，输出 600 帧 / 20.02 s。
- 带封面续传：`resume-cover-….mp4` 2560×1440、600 帧、`attached_pic` 仍在。
- 取消：`EXPORT_CANCEL` 后段目录、`work/` 临时文件、输出文件与状态文件全部清空。
- 终版二进制（含清理与编辑器持久化改动）跑的 `final-gl-….mp4`：600 帧、20.04 s、整片解码无错。
