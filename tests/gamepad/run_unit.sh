#!/bin/bash
# L0/L1 纯 JVM 测试（不需要 Android 设备；共用生产源）
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
OUT="$T/out/gamepad-unit"
rm -rf "$OUT"; mkdir -p "$OUT"
GP="$ROOT/car/src/com/feimi/car/gamepad"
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
  "$T/gamepad/TestHarness.java" "$T/gamepad/Fakes.java" \
  "$T/gamepad/L0ContractTest.java" "$T/gamepad/L1EngineTest.java"
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
mkdir -p "$T/artifacts/GP-L0/$STAMP" "$T/artifacts/GP-L1-ENGINE/$STAMP"
set +e
java -cp "$OUT" gamepadtest.L0ContractTest "$T/artifacts/GP-L0/$STAMP" | tee "$T/artifacts/GP-L0/$STAMP/stdout.log"
RC0=$?
java -cp "$OUT" gamepadtest.L1EngineTest "$T/artifacts/GP-L1-ENGINE/$STAMP" | tee "$T/artifacts/GP-L1-ENGINE/$STAMP/stdout.log"
RC1=$?
set -e
set -o pipefail
echo "L0 rc=$RC0  L1-ENGINE rc=$RC1  artifacts=$STAMP"
exit $((RC0 + RC1))
