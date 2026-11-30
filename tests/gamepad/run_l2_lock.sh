#!/bin/bash
# L2 生产 owner lock：真实 emulator adbd 上的 shell 锁路径/竞争/续租/stale
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
OUT="$T/out/gamepad-l2lock"
GP="$ROOT/car/src/com/feimi/car/gamepad"
SERIAL=emulator-5554
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L2-OWNERLOCK/$STAMP"
mkdir -p "$ART"
adb devices | grep -q "$SERIAL" || { echo "未找到 $SERIAL"; exit 2; }
adb -s "$SERIAL" forward --remove tcp:18888 >/dev/null 2>&1 || true
adb -s "$SERIAL" forward tcp:18888 tcp:5555 > "$ART/forward.log" 2>&1
adb -s "$SERIAL" shell 'rm -rf /data/local/tmp/feimi-carhelper' >/dev/null 2>&1 || true
javac -nowarn -d "$OUT" \
  "$T/android/util/Base64.java" \
  "$ROOT/shared/src/com/feimi/common/adb/AdbClient.java" \
  "$ROOT/shared/src/com/feimi/common/adb/AdbStream.java" \
  "$GP/GamepadLog.java" "$GP/TargetGate.java" "$GP/OwnerLock.java" "$GP/OwnerLockGate.java" \
  "$GP/LockGate.java" "$GP/SessionPort.java" "$GP/PadChannels.java" "$GP/AdbChannel.java" \
  "$GP/LocalAdbSession.java" "$GP/GamepadConfig.java" "$GP/InputEventCodec.java" "$GP/PadState.java" \
  "$GP/PadDevice.java" "$GP/PadDiscovery.java" "$GP/UhidChannel.java" "$GP/NativeBinDeployer.java" \
  "$GP/GamepadStatus.java" "$GP/Discovery.java" "$GP/GamepadEngine.java" \
  "$GP/OwnerLeaseStore.java" \
  "$T/gamepad/TestHarness.java" "$T/gamepad/Fakes.java" "$T/gamepad/L2OwnerLockTest.java" 2> "$ART/javac.err" || {
    cat "$ART/javac.err"; exit 1;
}
java -cp "$OUT" gamepadtest.L2OwnerLockTest 18888 "$ART" | tee "$ART/stdout.log"
RC=${PIPESTATUS[0]}
adb -s "$SERIAL" forward --remove tcp:18888 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell 'rm -rf /data/local/tmp/feimi-carhelper/rework-owner.lock' >/dev/null 2>&1 || true
echo "L2-OWNERLOCK rc=$RC artifacts=$ART"
exit $RC
