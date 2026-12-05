#!/usr/bin/env bash
# Creates the #22b stress fixtures inside the installed debug app's own store:
#
#   projects/stress-30min/  -- 60 x 30 s 1080p clips on V1 (30 min),
#                              one text clip every 2 min, one sticker every 3 min
#   projects/stress-60s/    -- the first two clips, for export timing
#
# Uses `run-as` (debuggable build) and the exact `projects/<id>/project.json`
# shape `TimelineJson.encode` writes, so the editor opens it like any project.
#
# Requirements: adb, a connected emulator/device, the debug APK installed,
# and ffmpeg on PATH if SOURCE is not supplied.
#
#   scripts/make_stress_project.sh
#   SOURCE=/path/to/30s-1080p.mp4 SERIAL=emulator-5554 scripts/make_stress_project.sh
set -euo pipefail

ADB=${ADB:-adb}
SERIAL=${SERIAL:-emulator-5554}
PACKAGE=${PACKAGE:-com.mymd.app}
PROJECT_ID=stress-30min
EXCERPT_ID=stress-60s
SOURCE_NAME=stress_1080p.mp4
DURATION_MS=${DURATION_MS:-30000}
COPIES=${COPIES:-60}

ADB_CMD=("$ADB" -s "$SERIAL")
WORK=$(mktemp -d "${TMPDIR:-/tmp}/mymd-stress.XXXXXX")
trap 'rm -rf "$WORK"' EXIT

if [[ -z "${SOURCE:-}" ]]; then
    SOURCE="$WORK/$SOURCE_NAME"
    echo "generating 30 s 1080p30 source with ffmpeg..."
    ffmpeg -hide_banner -loglevel error -y \
        -f lavfi -i "testsrc2=size=1920x1080:rate=30:duration=$((DURATION_MS / 1000))" \
        -f lavfi -i "sine=frequency=440:sample_rate=48000:duration=$((DURATION_MS / 1000))" \
        -c:v libx264 -preset veryfast -b:v 4M -pix_fmt yuv420p \
        -c:a aac -b:a 96k -movflags +faststart "$SOURCE"
fi

if [[ ! -f "$SOURCE" ]]; then
    echo "source not found: $SOURCE" >&2
    exit 1
fi

echo "pushing source for the app to copy..."
"${ADB_CMD[@]}" push "$SOURCE" "/data/local/tmp/mymd_$SOURCE_NAME" >/dev/null
"${ADB_CMD[@]}" shell run-as "$PACKAGE" mkdir -p "files/projects/$PROJECT_ID/media"
"${ADB_CMD[@]}" shell run-as "$PACKAGE" cp \
    "/data/local/tmp/mymd_$SOURCE_NAME" "files/projects/$PROJECT_ID/media/$SOURCE_NAME"
"${ADB_CMD[@]}" shell run-as "$PACKAGE" chmod 600 \
    "files/projects/$PROJECT_ID/media/$SOURCE_NAME"
"${ADB_CMD[@]}" shell rm -f "/data/local/tmp/mymd_$SOURCE_NAME"

MEDIA_PATH="/data/user/0/$PACKAGE/files/projects/$PROJECT_ID/media/$SOURCE_NAME"

echo "writing project.json ($COPIES x $((DURATION_MS / 1000))s)..."
python3 -I - "$WORK" "$MEDIA_PATH" "$DURATION_MS" "$COPIES" <<'PY'
import json
import sys
import time

work, media_path, duration_ms, copies = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
PROJECT_ID = "stress-30min"
EXCERPT_ID = "stress-60s"
total_ms = duration_ms * copies


def transform(scale=1.0, x=0.0, y=0.0, rotation=0.0, alpha=1.0):
    return {"scale": scale, "x": x, "y": y, "rotation": rotation, "alpha": alpha}


def clip(cid, path, source_duration_ms, in_ms, out_ms, start_ms, **extra):
    item = {
        "id": cid,
        "sourcePath": path,
        "sourceDurationMs": source_duration_ms,
        "inMs": in_ms,
        "outMs": out_ms,
        "timelineStartMs": start_ms,
        "speed": 1.0,
        "volume": 1.0,
        "muted": False,
        "fadeInMs": 0,
        "fadeOutMs": 0,
        "transform": transform(),
    }
    item.update(extra)
    return item


def video_clips(count):
    return [
        clip(f"vc{i + 1}", media_path, duration_ms, 0, duration_ms, i * duration_ms)
        for i in range(count)
    ]


def text_clips(limit_ms=total_ms):
    out = []
    start = 0
    index = 0
    while start < limit_ms:
        index += 1
        out.append(clip(
            f"tx{index}", "", 0, 0, 4000,
            min(start + 2000, max(0, limit_ms - 4000)),
            text={
                "text": f"压测文字 {index}",
                "sizePx": 56,
                "colorHex": "#FFD400",
                "fontFamily": "sans",
                "bold": True,
                "italic": False,
                "strokePx": 2,
                "strokeColor": "#000000",
                "shadowPx": 0,
                "shadowColor": "#000000",
                "boxPaddingPx": 8,
                "align": "center",
                "lineSpacing": 1.0,
                "maxWidthFrac": 0.9,
                "enterAnim": "FADE",
                "exitAnim": "FADE",
                "loopAnim": "NONE",
                "animMs": 400,
            },
            transform=transform(y=-0.30),
        ))
        start += 120000
    return out


def sticker_clips(limit_ms=total_ms):
    out = []
    start = 0
    index = 0
    while start < limit_ms:
        index += 1
        out.append(clip(
            f"st{index}", "", 0, 0, 3000,
            min(start + 1000, max(0, limit_ms - 3000)),
            stickerAsset="builtin:star",
            transform=transform(scale=0.35, x=0.30, y=-0.30),
        ))
        start += 180000
    return out


def project(pid, name, video, span_ms):
    now = int(time.time() * 1000)
    return {
        "version": 1,
        "id": pid,
        "name": name,
        "createdAt": now,
        "updatedAt": now,
        "width": 1080,
        "height": 1920,
        "fps": 30,
        "playheadMs": 0,
        "zoomPxPerSec": 80.0,
        "snapEnabled": True,
        "rippleDelete": False,
        "previewRatio": 0.45,
        "pauseOnScrub": True,
        "originalAudio": True,
        "showBeats": False,
        "proxyPreview": True,
        "exportSettings": {
            "resolution": "P1080",
            "fps": 30,
            "codec": "H264",
            "bitrateMbps": 8,
            "audioKbps": 192,
            "name": "",
            "encoder": "GL",
        },
        "tracks": [
            {"id": "t1", "kind": "VIDEO", "muted": False, "visible": True,
             "locked": False, "name": "V1", "clips": video},
            {"id": "t2", "kind": "TEXT", "muted": False, "visible": True,
             "locked": False, "name": "文字 1", "clips": text_clips(span_ms)},
            {"id": "t3", "kind": "STICKER", "muted": False, "visible": True,
             "locked": False, "name": "贴纸 1", "clips": sticker_clips(span_ms)},
        ],
    }


with open(f"{work}/{PROJECT_ID}.json", "w", encoding="utf-8") as handle:
    json.dump(project(PROJECT_ID, "长片压测", video_clips(copies), total_ms),
              handle, ensure_ascii=False, separators=(",", ":"))

# 60 s excerpt for the export timing in docs/STRESS-30MIN.md. Its text and
# sticker tracks stop at the excerpt's own length, not at the long timeline's.
with open(f"{work}/{EXCERPT_ID}.json", "w", encoding="utf-8") as handle:
    json.dump(project(EXCERPT_ID, "长片压测 60s 节选", video_clips(2),
                      duration_ms * 2),
              handle, ensure_ascii=False, separators=(",", ":"))

print(f"30min clips={copies + len(text_clips()) + len(sticker_clips())}")
PY

for project in "$PROJECT_ID" "$EXCERPT_ID"; do
    "${ADB_CMD[@]}" push "$WORK/$project.json" "/data/local/tmp/$project.json" >/dev/null
    "${ADB_CMD[@]}" shell run-as "$PACKAGE" mkdir -p "files/projects/$project"
    "${ADB_CMD[@]}" shell run-as "$PACKAGE" cp \
        "/data/local/tmp/$project.json" "files/projects/$project/project.json"
    "${ADB_CMD[@]}" shell rm -f "/data/local/tmp/$project.json"
done

# The excerpt must also resolve the same absolute media path.
"${ADB_CMD[@]}" shell run-as "$PACKAGE" mkdir -p "files/projects/$EXCERPT_ID"

echo "done:"
"${ADB_CMD[@]}" shell run-as "$PACKAGE" ls -l "files/projects/$PROJECT_ID/project.json" \
    "files/projects/$PROJECT_ID/media/$SOURCE_NAME" "files/projects/$EXCERPT_ID/project.json"
