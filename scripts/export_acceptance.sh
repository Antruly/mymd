#!/usr/bin/env bash
# Export acceptance matrix (EDITOR-SPEC §13, issue #7).
#
# For each export preset, runs a real export on the connected device through
# the app's own UI-less path (ExportService), pulls the result and checks it
# with ffprobe. The same presets are run through the GL renderer (the default,
# shared with the preview) and through the `兼容（ffmpeg）` encoder option, so
# a regression in either pipeline is caught.
#
# Usage:
#   scripts/export_acceptance.sh [--serial emulator-5554] [--out docs/EXPORT-MATRIX.md]
#
# Requirements: adb with a debug build of com.mymd.app installed, ffprobe and
# ffmpeg on PATH (ffmpeg only to create the fixture source on first run).
# Exit status is non-zero when any row fails.

set -u

SERIAL=${SERIAL:-emulator-5554}
OUT=${OUT:-docs/EXPORT-MATRIX.md}
PKG=com.mymd.app
PROJECT_ID="acceptance-matrix"
PROJECT_NAME="验证720p-验收"
PROJECT_W=1080
PROJECT_H=1920
PROJECT_FPS=30
SOURCE_SECONDS=5
SOURCE_NAME="验证720p-验收-源.mp4"

# Preset rows: resolution fps codec bitrateMbps ("0" = 自动).
PRESETS=(
  "P1080 30 H264 8"
  "P720 30 H264 8"
  "P1080 30 HEVC 0"
  "P480 24 H264 0"
)
# Both encoder options from the export sheet, in the order they are reported.
ENCODERS=(GL FFMPEG)

BITRATE_TOLERANCE=0.15
DURATION_TOLERANCE_S=0.30
EXPORT_TIMEOUT_S=${EXPORT_TIMEOUT_S:-300}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial) SERIAL=$2; shift 2 ;;
    --out) OUT=$2; shift 2 ;;
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

ADB=(adb -s "$SERIAL")
EXTERNAL=/storage/emulated/0/Android/data/$PKG/files
REMOTE_VIDEO_DIR="$EXTERNAL/media/videos"
REMOTE_EXPORT_DIR="$EXTERNAL/media/导出"
SRC_PATH="$REMOTE_VIDEO_DIR/$SOURCE_NAME"

WORK=$(mktemp -d "${TMPDIR:-/tmp}/mymd-export-matrix.XXXXXX")
trap 'rm -rf "$WORK"' EXIT

FAILURES=0
ROWS=()
EVIDENCE=()

say() { printf '%s\n' "$*" >&2; }
fail() { say "FATAL: $*"; exit 2; }

command -v adb >/dev/null || fail "adb not found"
command -v ffprobe >/dev/null || fail "ffprobe not found"
command -v awk >/dev/null || fail "awk not found"

"${ADB[@]}" get-state >/dev/null 2>&1 || fail "device $SERIAL not connected"
"${ADB[@]}" shell pm path "$PKG" >/dev/null 2>&1 ||
  fail "$PKG is not installed (./gradlew assembleDebug && adb install -r ...)"

# ---- fixture ---------------------------------------------------------------

# One 5 s portrait clip with sound: a real encode, so bitrate decisions see
# the same kind of content a camera produces instead of a static frame.
ensure_source() {
  local remote_duration
  remote_duration=$("${ADB[@]}" shell \
    "ffprobe -v error -show_entries format=duration -of csv=p=0 '$SRC_PATH' 2>/dev/null" |
    tr -d '\r' | head -1)
  if [[ -n "$remote_duration" ]]; then
    return 0
  fi
  command -v ffmpeg >/dev/null || fail "source video missing on device and ffmpeg not found"
  say "creating fixture source ($SOURCE_SECONDS s, ${PROJECT_W}x${PROJECT_H})"
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i "testsrc2=size=${PROJECT_W}x${PROJECT_H}:rate=${PROJECT_FPS}:duration=${SOURCE_SECONDS}" \
    -f lavfi -i "sine=frequency=440:sample_rate=48000:duration=${SOURCE_SECONDS}" \
    -c:v libx264 -preset veryfast -crf 18 -pix_fmt yuv420p \
    -c:a aac -b:a 128k -shortest "$WORK/source.mp4" ||
    fail "could not encode the fixture source"
  "${ADB[@]}" shell mkdir -p "$REMOTE_VIDEO_DIR" >/dev/null
  "${ADB[@]}" push "$WORK/source.mp4" "$SRC_PATH" >/dev/null ||
    fail "could not push the fixture source"
}

# The project is written in the app's own on-disk format (EDITOR-SPEC §17).
# The debug build is debuggable, so `run-as` can place it in app storage.
ensure_project() {
  local out_ms=$((SOURCE_SECONDS * 1000))
  local now_ms
  now_ms=$(( $(date +%s) * 1000 ))
  cat >"$WORK/project.json" <<JSON
{"version":1,"id":"$PROJECT_ID","name":"$PROJECT_NAME","createdAt":$now_ms,"updatedAt":$now_ms,"width":$PROJECT_W,"height":$PROJECT_H,"fps":$PROJECT_FPS,"playheadMs":0,"zoomPxPerSec":80,"snapEnabled":true,"rippleDelete":false,"previewRatio":0.45,"pauseOnScrub":true,"originalAudio":true,"showBeats":false,"proxyPreview":false,"exportSettings":{"resolution":"P1080","fps":0,"codec":"H264","bitrateMbps":8,"audioKbps":192,"name":"","encoder":"GL"},"tracks":[{"id":"track-video","kind":"VIDEO","muted":false,"visible":true,"locked":false,"clips":[{"id":"clip-1","sourcePath":"$SRC_PATH","sourceDurationMs":$out_ms,"inMs":0,"outMs":$out_ms,"timelineStartMs":0,"speed":1,"volume":1,"muted":false,"fadeInMs":0,"fadeOutMs":0,"transform":{"scale":1,"x":0,"y":0,"rotation":0,"alpha":1}}]},{"id":"track-text","kind":"TEXT","muted":false,"visible":true,"locked":false,"clips":[]},{"id":"track-sticker","kind":"STICKER","muted":false,"visible":true,"locked":false,"clips":[]}]}
JSON
  "${ADB[@]}" shell "run-as $PKG mkdir -p files/projects/$PROJECT_ID" >/dev/null ||
    fail "could not create the project directory (is the build debuggable?)"
  # Pipe the JSON through `cat` so run-as keeps the file's app ownership.
  "${ADB[@]}" shell "run-as $PKG sh -c 'cat > files/projects/$PROJECT_ID/project.json'" \
    <"$WORK/project.json" ||
    fail "could not write project.json"
}

# ---- expected values -------------------------------------------------------

# Mirrors ExportSettings.targetSize: the preset sets the short side and the
# long side follows the project aspect; values round to even pixels.
expected_size() {
  local preset=$1
  awk -v w="$PROJECT_W" -v h="$PROJECT_H" -v p="$preset" 'BEGIN{
    short = (w < h) ? w : h;
    target = (p == "P1080") ? 1080 : (p == "P720") ? 720 : (p == "P480") ? 480 : 0;
    if (target == 0 || target >= short) { printf "%d %d\n", w, h; exit }
    s = target / short;
    ew = int(w * s / 2 + 0.5) * 2; eh = int(h * s / 2 + 0.5) * 2;
    printf "%d %d\n", ew, eh
  }'
}

# Mirrors ExportSettings.videoBitrateKbps: explicit Mbps wins, 自动 is
# pixels x fps x 0.12 bits clamped to 2-20 Mbps, HEVC takes 70 %.
expected_kbps() {
  local preset=$1 fps=$2 codec=$3 mbps=$4
  if [[ "$mbps" -gt 0 ]]; then
    echo $((mbps * 1000))
    return
  fi
  read -r ew eh <<<"$(expected_size "$preset")"
  awk -v w="$ew" -v h="$eh" -v f="$fps" -v hevc="$([[ $codec == HEVC ]] && echo 1 || echo 0)" 'BEGIN{
    mb = w * h * f * 0.12 / 1000000;
    if (mb < 2) mb = 2; if (mb > 20) mb = 20;
    if (hevc) mb *= 0.70;
    printf "%d\n", int(mb * 1000 + 0.5)
  }'
}

preset_label() { # P1080 30 H264 8 -> "1080p / 30 fps / H.264 / 8 Mbps"
  local preset=$1 fps=$2 codec=$3 mbps=$4 res
  case "$preset" in
    P1080) res="1080p" ;;
    P720) res="720p" ;;
    P480) res="480p" ;;
    *) res="原始" ;;
  esac
  local codec_label="H.264"
  [[ "$codec" == HEVC ]] && codec_label="HEVC"
  local rate_label="自动"
  [[ "$mbps" -gt 0 ]] && rate_label="$mbps Mbps"
  printf '%s / %s fps / %s / %s' "$res" "$fps" "$codec_label" "$rate_label"
}

# ---- device export ---------------------------------------------------------

start_export() { # preset fps codec mbps encoder name
  local preset=$1 fps=$2 codec=$3 mbps=$4 encoder=$5 name=$6
  "${ADB[@]}" logcat -c >/dev/null 2>&1 || true
  "${ADB[@]}" shell am start-foreground-service -n "$PKG/.service.ExportService" \
    -a "$PKG.action.EXPORT_START" \
    --es projectId "$PROJECT_ID" \
    --es resolution "$preset" \
    --ei fps "$fps" \
    --es codec "$codec" \
    --ei bitrateMbps "$mbps" \
    --ei audioKbps 192 \
    --es encoder "$encoder" \
    --es name "$name" >/dev/null 2>&1
}

# Waits for the service's completion line and echoes "ok|file|error".
wait_for_export() {
  local deadline=$((SECONDS + EXPORT_TIMEOUT_S)) logs line
  while (( SECONDS < deadline )); do
    logs=$("${ADB[@]}" logcat -d -s ExportService:I GlExporter:I 2>/dev/null)
    line=$(printf '%s\n' "$logs" | grep 'export finished' | tail -1)
    if [[ -n "$line" ]]; then
      local ok file error
      ok=$(printf '%s\n' "$line" | sed -n 's/.*export finished ok=\([^ ]*\).*/\1/p')
      file=$(printf '%s\n' "$line" | sed -n 's/.* file=\([^ ]*\).*/\1/p')
      error=$(printf '%s\n' "$line" | sed -n 's/.* error=\(.*\)$/\1/p')
      printf '%s|%s|%s\n' "${ok:-false}" "$file" "$error"
      return 0
    fi
    sleep 2
  done
  printf 'false||timeout after %ss\n' "$EXPORT_TIMEOUT_S"
}

produced_path() { # echoes GL or ffmpeg-ish label of the last pipeline line
  local logs line
  logs=$("${ADB[@]}" logcat -d -s ExportService:I GlExporter:I 2>/dev/null)
  line=$(printf '%s\n' "$logs" | grep 'export pipeline=' | tail -1)
  case "$line" in
    *"pipeline=GL"*) echo "GL" ;;
    *"pipeline=ffmpeg"*"fallback error"*) echo "ffmpeg（GL 失败回退）" ;;
    *"pipeline=ffmpeg"*"fallback bitrate"*) echo "ffmpeg（码率回退）" ;;
    *"pipeline=ffmpeg"*) echo "ffmpeg（所选）" ;;
    *) echo "未知" ;;
  esac
}

# ---- ffprobe ---------------------------------------------------------------

probe_json() {
  ffprobe -v error \
    -show_entries "stream=codec_name,width,height,r_frame_rate,nb_frames,bit_rate:format=duration,size,bit_rate" \
    -of json "$1"
}

probe_human() {
  ffprobe -v error \
    -show_entries "stream=codec_name,width,height,r_frame_rate,nb_frames,bit_rate:format=duration,size,bit_rate" \
    -of default=nw=1 "$1"
}

json_field() { # json key default -> first value of that key
  printf '%s' "$1" | awk -v target="$2" -v def="$3" '
    BEGIN { RS = "[{},]"; FS = ":"; found = 0 }
    {
      key = $1; val = $2
      gsub(/[[:space:]"\r]/, "", key)
      gsub(/[[:space:]"\r]/, "", val)
      if (!found && key == target && val != "") { print val; found = 1; exit }
    }
    END { if (!found) print def }'
}

# Video-stream average in kbps. Some encoders (MediaCodec HEVC) omit a
# per-stream rate, so fall back to the format average minus the audio stream.
video_bitrate_kbps() {
  local file=$1 v a f
  v=$(ffprobe -v error -select_streams v:0 -show_entries stream=bit_rate \
    -of csv=p=0 "$file" 2>/dev/null | tr -d '\r')
  if [[ "$v" =~ ^[0-9]+$ ]] && (( v > 0 )); then
    echo $(( v / 1000 ))
    return
  fi
  f=$(ffprobe -v error -show_entries format=bit_rate -of csv=p=0 "$file" 2>/dev/null | tr -d '\r')
  a=$(ffprobe -v error -select_streams a:0 -show_entries stream=bit_rate \
    -of csv=p=0 "$file" 2>/dev/null | tr -d '\r')
  [[ "$f" =~ ^[0-9]+$ ]] || { echo 0; return; }
  [[ "$a" =~ ^[0-9]+$ ]] || a=0
  echo $(( (f - a) / 1000 ))
}

fps_ok() {
  awk -v r="$1" -v e="$2" 'BEGIN { split(r, a, "/"); f = (a[2] + 0 > 0) ? a[1] / a[2] : a[1];
    d = f - e; if (d < 0) d = -d; exit !(d <= 0.005) }'
}

number_ok() { # actual expected tolerance
  awk -v a="$1" -v e="$2" -v t="$3" 'BEGIN { d = (a - e) / e; if (d < 0) d = -d; exit !(d <= t) }'
}

# ---- one row ---------------------------------------------------------------

run_row() { # preset fps codec mbps encoder
  local preset=$1 fps=$2 codec=$3 mbps=$4 encoder=$5
  local label name result ok file error produced
  label=$(preset_label "$preset" "$fps" "$codec" "$mbps")
  name="matrix-${encoder}-${preset}-${fps}-${codec}-${mbps}"

  say "→ $label [$encoder]"
  start_export "$preset" "$fps" "$codec" "$mbps" "$encoder" "$name"
  result=$(wait_for_export)
  ok=${result%%|*}
  local rest=${result#*|}
  file=${rest%%|*}
  error=${rest#*|}
  produced=$(produced_path)

  local row_status="PASS"
  local detail=""
  local human=""

  if [[ "$ok" != "true" ]]; then
    row_status="FAIL"
    detail="导出未成功：${error:-未知错误}"
    say "  FAIL ($detail)"
    FAILURES=$((FAILURES + 1))
    ROWS+=("| $label | $encoder | ${produced:-—} | — | — | — | — | — | $row_status（$detail） |")
    EVIDENCE+=("### $label · $encoder

\`\`\`
$detail
\`\`\`
")
    return
  fi

  local local_file="$WORK/$file"
  if ! "${ADB[@]}" pull "$REMOTE_EXPORT_DIR/$file" "$local_file" >/dev/null 2>&1; then
    row_status="FAIL"
    detail="无法拉取输出文件 $file"
    say "  FAIL ($detail)"
    FAILURES=$((FAILURES + 1))
    ROWS+=("| $label | $encoder | $produced | — | — | — | — | — | $row_status（$detail） |")
    EVIDENCE+=("### $label · $encoder

\`\`\`
$detail
\`\`\`
")
    return
  fi

  human=$(probe_human "$local_file")
  local json
  json=$(probe_json "$local_file")

  local got_w got_h got_fps got_frames got_codec got_dur
  got_w=$(json_field "$json" width 0)
  got_h=$(json_field "$json" height 0)
  got_fps=$(json_field "$json" r_frame_rate 0/0)
  got_frames=$(json_field "$json" nb_frames 0)
  got_codec=$(json_field "$json" codec_name "")
  got_dur=$(json_field "$json" duration 0)

  read -r exp_w exp_h <<<"$(expected_size "$preset")"
  local exp_kbps
  exp_kbps=$(expected_kbps "$preset" "$fps" "$codec" "$mbps")
  local video_kbps
  video_kbps=$(video_bitrate_kbps "$local_file")

  local expected_codec="h264"
  [[ "$codec" == HEVC ]] && expected_codec="hevc"

  local problems=()
  [[ "$got_codec" == "$expected_codec" ]] ||
    problems+=("编码 $got_codec ≠ $expected_codec")
  [[ "$got_w" == "$exp_w" && "$got_h" == "$exp_h" ]] ||
    problems+=("分辨率 ${got_w}x${got_h} ≠ ${exp_w}x${exp_h}")
  fps_ok "$got_fps" "$fps" || problems+=("帧率 $got_fps ≠ $fps")
  number_ok "$video_kbps" "$exp_kbps" "$BITRATE_TOLERANCE" ||
    problems+=("码率 ${video_kbps}k 偏离 ${exp_kbps}k 超过 15%")
  number_ok "$got_dur" "$SOURCE_SECONDS" "$(awk -v d="$DURATION_TOLERANCE_S" -v e="$SOURCE_SECONDS" 'BEGIN{print d/e}')" ||
    problems+=("时长 ${got_dur}s 与工程 ${SOURCE_SECONDS}s 相差超过 ${DURATION_TOLERANCE_S}s")
  # A frame-rate bug can add one duplicated frame and still land inside the
  # duration tolerance (5.083 s vs 5.000 s at 24 fps), so pin the frame count.
  awk -v n="$got_frames" -v d="$got_dur" -v f="$fps" 'BEGIN {
    want = d * f; diff = n - want; if (diff < 0) diff = -diff; exit !(diff <= 1.0) }' ||
    problems+=("帧数 $got_frames 与 ${got_dur}s×${fps}fps 不符")

  if (( ${#problems[@]} > 0 )); then
    row_status="FAIL"
    detail=$(IFS='；'; echo "${problems[*]}")
    FAILURES=$((FAILURES + 1))
    say "  FAIL ($detail)"
  else
    say "  PASS ${got_codec} ${got_w}x${got_h}@${got_fps} ${got_frames}f ${video_kbps}k/${exp_kbps}k ${got_dur}s"
  fi

  ROWS+=("| $label | $encoder | ${produced} | ${got_w}x${got_h} | $got_fps | $got_frames | ${video_kbps}k（目标 ${exp_kbps}k） | ${got_dur}s / ${SOURCE_SECONDS}s | $row_status${detail:+（$detail）} |")
  EVIDENCE+=("### $label · $encoder → ${produced}

\`\`\`text
$human
\`\`\`
")
}

# ---- main ------------------------------------------------------------------

say "device $SERIAL · project $PROJECT_NAME ($PROJECT_W x $PROJECT_H @ $PROJECT_FPS, ${SOURCE_SECONDS}s)"
ensure_source
ensure_project

for encoder in "${ENCODERS[@]}"; do
  for preset_row in "${PRESETS[@]}"; do
    read -r preset fps codec mbps <<<"$preset_row"
    run_row "$preset" "$fps" "$codec" "$mbps" "$encoder"
  done
done

SUMMARY=""
if (( FAILURES > 0 )); then
  SUMMARY="**$FAILURES row(s) failed.**"
else
  SUMMARY="**All rows passed.**"
fi

say ""
say "$SUMMARY"

{
  echo "# 导出验收矩阵"
  echo
  echo "由 \`scripts/export_acceptance.sh\` 生成，勿手改。设备 \`$SERIAL\`，"
  echo "工程「$PROJECT_NAME」${PROJECT_W}×${PROJECT_H} @ ${PROJECT_FPS} fps，时长 ${SOURCE_SECONDS}s。"
  echo
  echo "每行先按所选渲染路径导出（GL 与预览同一渲染器；ffmpeg 为兼容路径），"
  echo "再拉回文件用 ffprobe 校验：分辨率、帧率精确相等；帧数与时长×帧率相差 ≤ 1 帧；"
  echo "视频码率与预设（自动档为应用算出的目标码率）偏差 ≤ 15%；时长与工程偏差 ≤ ${DURATION_TOLERANCE_S}s。"
  echo
  echo "$SUMMARY"
  echo
  echo "| 预设 | 所选路径 | 实际产出 | 实测尺寸 | 实测帧率 | 视频码率 | 时长 | 结果 |"
  echo "| --- | --- | --- | --- | --- | --- | --- | --- |"
  printf '%s\n' "${ROWS[@]}"
  echo
  echo "## ffprobe 输出"
  echo
  echo "命令："
  echo
  echo '```bash'
  echo 'ffprobe -show_entries stream=codec_name,width,height,r_frame_rate,bit_rate format=duration,size,bit_rate -of default=nw=1 <file>'
  echo '```'
  echo
  printf '%s\n' "${EVIDENCE[@]}"
} >"$OUT"

say "wrote $OUT"
exit $(( FAILURES > 0 ? 1 : 0 ))
