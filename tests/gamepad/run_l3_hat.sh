#!/bin/bash
# L3 hat：真实 UHID + getevent 逐方向/斜向/中性验证（标准 HID 0..7 + Null=8）
set -e
set -o pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$ROOT/tests"
SERIAL=emulator-5554
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
ART="$T/artifacts/GP-L3-HAT/$STAMP"
mkdir -p "$ART"
adb devices | grep -q "$SERIAL" || { echo "未找到 $SERIAL"; exit 2; }

./native/build_gamepad.sh --test > "$ART/native_build.log" 2>&1
python3 - "$T/out/hat_seq.bin" <<'PY'
import sys
# 9 帧：up, up-right, right, down-right, down, down-left, left, up-left, neutral
dirs = [(0,-1), (1,-1), (1,0), (1,1), (0,1), (-1,1), (-1,0), (-1,-1)]
out = bytearray()
for x, y in dirs:
    # 每个方向后立刻回中性，证明中性不输出方向
    for hx, hy in [(x, y), (0, 0)]:
        b = bytearray(18)
        b[0] = 1
        vals = [32767, 32767, 32767, 32767, 0, 0]
        for i, v in enumerate(vals):
            b[1+i*2] = v & 0xff
            b[2+i*2] = (v >> 8) & 0xff
        b[13] = hx & 0xff
        b[14] = hy & 0xff
        b[15] = 0; b[17] = 0
        out += b
open(sys.argv[1], 'wb').write(bytes(out))
PY
adb -s "$SERIAL" shell 'mkdir -p /data/local/tmp/feimi_test'
adb -s "$SERIAL" push "$T/out/native/x86_64/feimi_uhid_pad" /data/local/tmp/feimi_test/feimi_uhid_pad > "$ART/push.log" 2>&1
adb -s "$SERIAL" push "$T/out/hat_seq.bin" /data/local/tmp/feimi_test/hat_seq.bin >> "$ART/push.log" 2>&1
adb -s "$SERIAL" shell 'chmod 700 /data/local/tmp/feimi_test/feimi_uhid_pad'
TOKEN=00112233445566778899aabbccddeeff
HELPER=/data/local/tmp/feimi_test/feimi_uhid_pad
adb -s "$SERIAL" shell "nohup sh -c '(sleep 2; for i in \$(seq 0 15); do dd if=/data/local/tmp/feimi_test/hat_seq.bin bs=18 skip=\$i count=1 2>/dev/null; sleep 0.5; done; sleep 4) | $HELPER --slot 1 --vid 0xFE1A --pid 0x1001 --name \"FeiMi Pad P1\" --token $TOKEN > /data/local/tmp/feimi_test/helper_hat.log 2>&1' >/dev/null 2>&1 &"
sleep 0.8
NODE=$(adb -s "$SERIAL" shell "getevent -lp | awk '/add device/{p=\$NF} /name:.*FeiMi Pad P1/{print p}'" | tr -d '\r' | head -1)
echo "node=$NODE" > "$ART/node.txt"
adb -s "$SERIAL" shell "getevent -lt $NODE > /data/local/tmp/feimi_test/hat_events.txt 2>&1 &"
sleep 0.3
PID=$(adb -s "$SERIAL" shell 'pidof getevent' | tr -d '\r' | awk '{print $1}')
echo "getevent_pid=$PID" >> "$ART/node.txt"
sleep 10
adb -s "$SERIAL" shell "kill -9 $PID 2>/dev/null || true"
adb -s "$SERIAL" pull /data/local/tmp/feimi_test/hat_events.txt "$ART/hat_events.txt" >/dev/null 2>&1 || true
sleep 5
adb -s "$SERIAL" shell 'cat /data/local/tmp/feimi_test/helper_hat.log' > "$ART/helper.log" 2>&1 || true
adb -s "$SERIAL" shell 'getevent -lp' > "$ART/getevent_lp_after.txt" 2>&1 || true

python3 - "$ART" <<'PY'
import json, os, re, sys
art = sys.argv[1]
def rd(n):
    p = os.path.join(art, n)
    return open(p, errors='replace').read() if os.path.exists(p) else ''
ev = rd('hat_events.txt')
hl = rd('helper.log')
checks = []
checks.append(('L3-hat 无 could not get event', 'could not get event' not in ev))
checks.append(('L3-hat READY/BYE', 'READY 1' in hl and 'BYE' in hl))
# 重建 hat 状态：只跟踪 ABS_HAT0X/Y，遇到 SYN 记录状态
state = [0, 0]
states = []
seen_event = False
for line in ev.splitlines():
    if 'could not get event' in line:
        continue
    m = re.search(r'ABS_HAT0X\s+([0-9a-fA-F]+)', line)
    if m:
        v = int(m.group(1), 16); state[0] = v - (1<<32) if v >= (1<<31) else v; seen_event = True
    m = re.search(r'ABS_HAT0Y\s+([0-9a-fA-F]+)', line)
    if m:
        v = int(m.group(1), 16); state[1] = v - (1<<32) if v >= (1<<31) else v; seen_event = True
    if 'EV_SYN' in line and seen_event:
        states.append(tuple(state))
        seen_event = False
if not states:
    states = [tuple(state)]
dirs = [(0,-1),(1,-1),(1,0),(1,1),(0,1),(-1,1),(-1,0),(-1,-1)]
expected = []
for d in dirs:
    expected.append(d)
    expected.append((0,0))
# 去掉连续重复，按出现顺序得到方向/中性交替序列
seq = []
for s in states:
    if not seq or seq[-1] != s:
        seq.append(s)
checks.append(('L3-hat 方向+中性交替序列完整（上/右/下/左/斜向/左上）', seq == expected, str(seq)))
checks.append(('L3-hat 每个方向后中性回到 0,0（中性不输出方向）',
               len(seq) == 16 and all(seq[i] == (0,0) for i in range(1,16,2))))
checks.append(('L3-hat 首个方向为上 (0,-1)，非中性误判', seq and seq[0] == (0,-1), str(seq[:2])))
checks.append(('L3-hat 所有 hat 值在 -1..1 范围（无 8 直出）', all(x in (-1,0,1) and y in (-1,0,1) for x,y in states)))
checks.append(('L3-hat 退出后无 ghost', 'FeiMi Pad' not in rd('getevent_lp_after.txt')))
bad = 0
for name, ok, *detail in checks:
    print(('  ✅ ' if ok else '  ❌ ') + name + ((' [' + str(detail[0]) + ']') if detail and not ok else ''))
    if not ok: bad += 1
summary = {'id': 'GP-L3-HAT', 'layer': 'L3', 'pass': bad == 0,
           'assertions': len(checks), 'failed': [n for n,ok,*_ in checks if not ok],
           'states': seq}
open(os.path.join(art, 'summary.json'), 'w').write(json.dumps(summary, indent=2, ensure_ascii=False))
print('\n[GP-L3-HAT] ' + ('PASS' if bad == 0 else 'FAIL') + ' checks=%d failures=%d' % (len(checks), bad))
sys.exit(0 if bad == 0 else 1)
PY
RC=$?
echo "L3-HAT rc=$RC artifacts=$ART"
exit $RC
