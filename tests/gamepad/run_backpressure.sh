#!/bin/bash
# B04 背压：慢 OKAY(100ms) 的独立 mock 连接；不修改生产信箱断言。
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
OUT="$T/out/gamepad-bp"
GP="$ROOT/car/src/com/feimi/car/gamepad"
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L1-BACKPRESSURE/$STAMP"
mkdir -p "$ART"
rm -rf "$OUT"; mkdir -p "$OUT"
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
  "$T/gamepad/TestHarness.java" "$T/gamepad/Fakes.java" "$T/gamepad/L1BackpressureTest.java"
PORT="${GP_BP_PORT:-16001}"
MOCK_SLOW_OKAY_MS=100 python3 "$T/mock_adbd_pad.py" "$PORT" "$ART/keys.txt" "$ART" > "$ART/mock.log" 2>&1 < /dev/null &
M=$!
sleep 0.8
set +e
java -cp "$OUT" gamepadtest.L1BackpressureTest "$PORT" "$ART/keys.txt" "$ART" "$ART" | tee "$ART/stdout.log"
RC=$?
set -e
kill -9 $M 2>/dev/null || true
wait $M 2>/dev/null || true
echo "L1-BACKPRESSURE rc=$RC artifacts=$ART"
exit $RC
