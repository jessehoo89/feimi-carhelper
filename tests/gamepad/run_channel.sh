#!/bin/bash
# L1 通道测试：多连接 mock + 授权死锁 mock；五路独立连接/单 worker/信箱/故障隔离。
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
OUT="$T/out/gamepad-channel"
GP="$ROOT/car/src/com/feimi/car/gamepad"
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
  "$T/gamepad/TestHarness.java" "$T/gamepad/Fakes.java" "$T/gamepad/L1ChannelTest.java"
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L1-CHANNEL/$STAMP"
mkdir -p "$ART"
PORT="${GP_PORT:-15999}"
AUTH="${GP_AUTH_PORT:-16000}"
KEYS="$ART/keys.txt"
rm -f "$KEYS"
MOCK_REJECT=1 python3 "$T/mock_adbd_pad.py" "$PORT" "$KEYS" "$ART" > "$ART/mock.log" 2>&1 < /dev/null &
M1=$!
MOCK_AUTH_LOOP=1 python3 "$T/mock_adbd_pad.py" "$AUTH" "$ART/keys_auth.txt" "$ART" > "$ART/mock_auth.log" 2>&1 < /dev/null &
M2=$!
sleep 0.8
set +e
GP_B01_MS="${GP_B01_MS:-10000}" GP_B02_MS="${GP_B02_MS:-30000}" \
  java -cp "$OUT" gamepadtest.L1ChannelTest "$PORT" "$KEYS" "$ART" "$ART" "$AUTH" | tee "$ART/stdout.log"
RC=$?
set -e
kill -9 $M1 $M2 2>/dev/null || true
wait $M1 $M2 2>/dev/null || true
echo "L1-CHANNEL rc=$RC artifacts=$ART"
exit $RC
