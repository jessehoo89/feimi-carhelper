#!/bin/bash
# L2：真实 emulator-5554 adbd（adb forward）+ 真实 x86_64 helper；不触碰任何真实车机/手机。
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
OUT="$T/out/gamepad-l2"
GP="$ROOT/car/src/com/feimi/car/gamepad"
SERIAL=emulator-5554
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L2/$STAMP"
mkdir -p "$ART"

command -v adb >/dev/null || { echo "缺少 adb"; exit 1; }
adb devices | grep -q "$SERIAL" || { echo "未找到 $SERIAL，L2 阻塞"; exit 2; }
if ! adb devices | grep -q "^$SERIAL"; then echo "禁止操作其他 serial"; exit 2; fi

./native/build_gamepad.sh --test > "$ART/native_build.log" 2>&1
HELPER_LOCAL="$T/out/native/x86_64/feimi_uhid_pad"
HELPER_REMOTE=/data/local/tmp/feimi_test/feimi_uhid_pad
adb -s "$SERIAL" shell 'mkdir -p /data/local/tmp/feimi_test'
adb -s "$SERIAL" push "$HELPER_LOCAL" "$HELPER_REMOTE" > "$ART/push.log" 2>&1
adb -s "$SERIAL" shell "chmod 700 $HELPER_REMOTE"
adb -s "$SERIAL" forward --remove tcp:18888 >/dev/null 2>&1 || true
adb -s "$SERIAL" forward tcp:18888 tcp:5555 > "$ART/forward.log" 2>&1

javac -nowarn -d "$OUT" \
  "$T/android/util/Base64.java" \
  "$ROOT/shared/src/com/feimi/common/adb/AdbClient.java" \
  "$ROOT/shared/src/com/feimi/common/adb/AdbStream.java" \
  "$GP/GamepadLog.java" "$GP/GamepadConfig.java" "$GP/InputEventCodec.java" "$GP/PadState.java" \
  "$GP/PadDevice.java" "$GP/PadDiscovery.java" "$GP/TargetGate.java" "$GP/OwnerLock.java" \
  "$GP/PadChannels.java" "$GP/GamepadStatus.java" "$GP/Discovery.java" "$GP/SessionPort.java" \
  "$GP/LockGate.java" "$GP/OwnerLockGate.java" \
  "$GP/UhidChannel.java" "$GP/NativeBinDeployer.java" "$GP/GamepadEngine.java" \
  "$GP/AdbChannel.java" "$GP/LocalAdbSession.java" \
  "$T/gamepad/TestHarness.java" "$T/gamepad/Fakes.java" "$T/gamepad/L2RealAdbdTest.java"

adb -s "$SERIAL" shell 'getprop ro.build.version.sdk; getprop ro.product.cpu.abi; id; ls -lZ /dev/uhid' > "$ART/env.txt" 2>&1 || true
adb -s "$SERIAL" shell 'getevent -lp' > "$ART/getevent_lp_before.txt" 2>&1 || true
adb -s "$SERIAL" shell 'dumpsys input | grep -c ControllerNum' > "$ART/controller_num_count.txt" 2>&1 || true
set +e
java -cp "$OUT" gamepadtest.L2RealAdbdTest 18888 "$HELPER_REMOTE" "$ART" "$ROOT/build/stage/feimi-car.apk" | tee "$ART/stdout.log"
RC=$?
set -e
adb -s "$SERIAL" shell 'getevent -lp' > "$ART/getevent_lp_after.txt" 2>&1 || true
adb -s "$SERIAL" shell 'dumpsys input | grep -A4 "FeiMi Pad"' > "$ART/dumpsys_after.txt" 2>&1 || true
adb -s "$SERIAL" forward --remove tcp:18888 >/dev/null 2>&1 || true
echo "L2 rc=$RC artifacts=$ART"
exit $RC
