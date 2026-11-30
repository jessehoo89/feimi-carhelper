#!/bin/bash
# L3：模拟器上真实创建 UHID + 喂 18 字节帧，观察 getevent 实际按键/轴 + 清理。
# 事件数契约（当前 2 帧输入）：
#   frame_a(A down,X=0): ABS_Y, ABS_RX, ABS_RY, MSC_SCAN, BTN_GAMEPAD DOWN, SYN = 6
#   frame_up(A up,X=32767): ABS_X, MSC_SCAN, BTN_GAMEPAD UP, SYN = 4
#   合计 10。getevent 用 -c 10 精确退出；多/少事件都会让本测试失败（少则等 EOF 报错，多则截断丢 UP）。
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
SERIAL=emulator-5554
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L3/$STAMP"
mkdir -p "$ART"
adb devices | grep -q "$SERIAL" || { echo "未找到 $SERIAL"; exit 2; }

./native/build_gamepad.sh --test > "$ART/native_build.log" 2>&1
python3 - "$T/out/frame_a.bin" "$T/out/frame_up.bin" <<'PY'
import sys
def frame(path, buttons, x):
    b = bytearray(18)
    b[0] = 1
    vals = [x, 65535, 65535, 65535, 0, 0]
    for i, v in enumerate(vals):
        b[1+i*2] = v & 0xff
        b[2+i*2] = (v >> 8) & 0xff
    b[13] = 0; b[14] = 0
    b[15] = buttons; b[17] = 0
    open(path, 'wb').write(bytes(b))
frame(sys.argv[1], 1, 0)      # A down + X=0
frame(sys.argv[2], 0, 32767)  # A up + X=center
PY
adb -s "$SERIAL" shell 'mkdir -p /data/local/tmp/feimi_test'
adb -s "$SERIAL" push "$T/out/native/x86_64/feimi_uhid_pad" /data/local/tmp/feimi_test/feimi_uhid_pad > "$ART/push.log" 2>&1
adb -s "$SERIAL" push "$T/out/frame_a.bin" /data/local/tmp/feimi_test/frame_a.bin > "$ART/push_frame.log" 2>&1
adb -s "$SERIAL" push "$T/out/frame_up.bin" /data/local/tmp/feimi_test/frame_up.bin >> "$ART/push_frame.log" 2>&1
adb -s "$SERIAL" shell 'chmod 700 /data/local/tmp/feimi_test/feimi_uhid_pad'

TOKEN=00112233445566778899aabbccddeeff
HELPER=/data/local/tmp/feimi_test/feimi_uhid_pad
# A12 CLI 契约
set +e
adb -s "$SERIAL" shell "$HELPER --probe" > "$ART/cli_probe.txt" 2>&1
echo "probe_rc=$?" >> "$ART/cli_probe.txt"
adb -s "$SERIAL" shell "$HELPER --slot 3" > "$ART/cli_bad_slot.txt" 2>&1
echo "bad_slot_rc=$?" >> "$ART/cli_bad_slot.txt"
adb -s "$SERIAL" shell "$HELPER --slot 1 --vid 0xFE1A --pid 0x1001 --name FeiMi" > "$ART/cli_no_token.txt" 2>&1
echo "no_token_rc=$?" >> "$ART/cli_no_token.txt"
set -e

adb -s "$SERIAL" shell "nohup sh -c '(sleep 2; cat /data/local/tmp/feimi_test/frame_a.bin; sleep 2; cat /data/local/tmp/feimi_test/frame_up.bin; sleep 3) | $HELPER --slot 1 --vid 0xFE1A --pid 0x1001 --name \"FeiMi Pad P1\" --token $TOKEN > /data/local/tmp/feimi_test/helper.log 2>&1' >/dev/null 2>&1 &"
sleep 0.8
NODE=$(adb -s "$SERIAL" shell "getevent -lp | awk '/add device/{p=\$NF} /name:.*FeiMi Pad P1/{print p}'" | tr -d '\r' | head -1)
echo "node=$NODE" > "$ART/node.txt"
adb -s "$SERIAL" shell 'getevent -lp' > "$ART/getevent_lp_live.txt" 2>&1 || true
timeout 8 adb -s "$SERIAL" shell "getevent -c 10 -lt $NODE" > "$ART/getevent_live.txt" 2> "$ART/getevent_live.err" || true
sleep 6
adb -s "$SERIAL" shell 'cat /data/local/tmp/feimi_test/helper.log' > "$ART/helper.log" 2>&1 || true
adb -s "$SERIAL" shell 'getevent -lp' > "$ART/getevent_lp_after.txt" 2>&1 || true

python3 - "$ART" <<'PY'
import os, re, sys
art = sys.argv[1]
def rd(n):
    p = os.path.join(art, n)
    return open(p, errors='replace').read() if os.path.exists(p) else ''
probe = 'PROBE uhid ok' in rd('cli_probe.txt')
bad_slot = 'ERR 10' in rd('cli_bad_slot.txt') and 'bad_slot_rc=10' in rd('cli_bad_slot.txt')
no_token = 'ERR 10' in rd('cli_no_token.txt') and 'no_token_rc=10' in rd('cli_no_token.txt')
hl = rd('helper.log')
ready = 'READY 1' in hl
bye = 'BYE' in hl
ev = rd('getevent_live.txt')
absx = re.search(r'ABS_X\s+0000007f', ev)
btn_down = re.search(r'(BTN_GAMEPAD|BTN_SOUTH)\s+DOWN', ev)
btn_up = re.search(r'(BTN_GAMEPAD|BTN_SOUTH)\s+UP', ev)
lines = [l for l in ev.splitlines() if l.strip()]
def ordered(seq):
    pos = -1
    for pat in seq:
        m = re.search(pat, ev[pos + 1:])
        if not m:
            return False
        pos += 1 + m.start()
    return True
seq = [r'ABS_Y\s+000000ff', r'ABS_RX\s+000000ff', r'ABS_RY\s+000000ff', r'MSC_SCAN',
       r'BTN_GAMEPAD\s+DOWN', r'SYN_REPORT', r'ABS_X\s+0000007f', r'MSC_SCAN',
       r'BTN_GAMEPAD\s+UP', r'SYN_REPORT']
gone = 'FeiMi Pad' not in rd('getevent_lp_after.txt')
checks = [
    ('A12 --probe 只开 backend 成功', probe),
    ('A12 非法 slot=3 → ERR 10 非 0 退出', bad_slot),
    ('A12 缺 token → ERR 10 非 0 退出', no_token),
    ('A12 合法启动 → READY 1', ready),
    ('A12 EOF → BYE 清理', bye),
    ('L3 getevent 无 could not get event', 'could not get event' not in ev and 'could not get event' not in rd('getevent_live.err')),
    ('L3 getevent 事件数量精确=10', len(lines) == 10, 'lines=%d' % len(lines)),
    ('L3 getevent 事件顺序/内容精确（轴→MSC→DOWN→SYN→X→MSC→UP→SYN）', ordered(seq)),
    ('L3 getevent 捕获到虚拟柄输入事件（含 EV_KEY/EV_ABS）', 'EV_KEY' in ev and 'EV_ABS' in ev),
    ('L3 A 键 DOWN 被系统看到', btn_down is not None),
    ('L3 A 键 UP 被系统看到', btn_up is not None),
    ('L3 帧 X=32767 产生 ABS_X 0x7f', absx is not None),
    ('L3 退出后无 ghost 虚拟柄', gone),
]
bad = 0
for item in checks:
    name, ok = item[0], item[1]
    detail = item[2] if len(item) > 2 else ''
    print(('  ✅ ' if ok else '  ❌ ') + name + ((' [' + str(detail) + ']') if (not ok and detail) else ''))
    if not ok: bad += 1
print('\n[GP-L3] ' + ('PASS' if bad == 0 else 'FAIL') + ' checks=%d failures=%d' % (len(checks), bad))
sys.exit(0 if bad == 0 else 1)
PY
RC=$?
echo "L3 rc=$RC artifacts=$ART"
exit $RC
