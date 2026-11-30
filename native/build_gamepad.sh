#!/bin/bash
# 自研 UHID helper 的 NDK 构建入口（可复现；不依赖 Gradle）。
# 默认只产出交付用的 arm64-v8a；--test 额外产出 x86_64 供模拟器 L3 用（不入交付 assets）。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-/vol4/trae-home/home/lxmusic-android-sdk/ndk/26.1.10909125}"
SRC="$ROOT/native/gamepad/feimi_uhid_pad.c"
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
OUT_ARM="$ROOT/car/assets/gamepad/arm64-v8a/feimi_uhid_pad"

[ -x "$CC" ] || { echo "缺少 NDK clang: $CC"; exit 1; }
mkdir -p "$(dirname "$OUT_ARM")"
"$CC" -O2 -Wall -Wextra -fPIE -pie -o "$OUT_ARM" "$SRC"
"$STRIP" --strip-all "$OUT_ARM" 2>/dev/null || true
chmod 0755 "$OUT_ARM"
echo "[arm64-v8a] $OUT_ARM  $(stat -c%s "$OUT_ARM") bytes  sha256=$(sha256sum "$OUT_ARM" | cut -d' ' -f1)"

if [ "${1:-}" = "--test" ]; then
  CCX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android24-clang"
  OUT_X="$ROOT/tests/out/native/x86_64/feimi_uhid_pad"
  [ -x "$CCX" ] || { echo "缺少 NDK clang: $CCX"; exit 1; }
  mkdir -p "$(dirname "$OUT_X")"
  "$CCX" -O2 -Wall -Wextra -fPIE -pie -o "$OUT_X" "$SRC"
  "$STRIP" --strip-all "$OUT_X" 2>/dev/null || true
  chmod 0755 "$OUT_X"
  echo "[x86_64-test] $OUT_X  $(stat -c%s "$OUT_X") bytes  sha256=$(sha256sum "$OUT_X" | cut -d' ' -f1)"
fi
