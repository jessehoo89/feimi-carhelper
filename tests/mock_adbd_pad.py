#!/usr/bin/env python3
"""多连接 adbd mock（L1）：独立连接、交互式 shell（长读/长写）、外来 local id 注入、故障模式。
协议语义与 tests/mock_adbd.py 相同（CNXN/AUTH/OPEN/OKAY/WRTE/CLSE），仅扩展测试所需能力。
用法: mock_adbd_pad.py <port> <keys_file> [logdir]
"""
import base64, json, os, random, socket, struct, sys, threading, time, zlib

CNXN = int.from_bytes(b'CNXN', 'little')
AUTH = int.from_bytes(b'AUTH', 'little')
OPEN = int.from_bytes(b'OPEN', 'little')
OKAY = int.from_bytes(b'OKAY', 'little')
CLSE = int.from_bytes(b'CLSE', 'little')
WRTE = int.from_bytes(b'WRTE', 'little')

MAX_PAYLOAD = 1024 * 1024
lock = threading.Lock()
logdir = None


def log(*a):
    with lock:
        print('  [adbd-pad]', *a, flush=True)


def recvn(c, n):
    buf = b''
    while len(buf) < n:
        d = c.recv(n - len(buf))
        if not d:
            raise EOFError('eof')
        buf += d
    return buf


def send_msg(c, cmd, a0, a1, data=b''):
    if len(data) > MAX_PAYLOAD:
        raise ValueError('oversized')
    crc = zlib.crc32(data) & 0xffffffff
    with lock:
        c.sendall(struct.pack('<6I', cmd, a0, a1, len(data), crc, cmd ^ 0xffffffff) + data)


def read_msg(c):
    hdr = recvn(c, 24)
    cmd, a0, a1, ln, crc, magic = struct.unpack('<6I', hdr)
    if magic != (cmd ^ 0xffffffff):
        raise ValueError('bad magic')
    data = recvn(c, ln) if ln else b''
    return cmd, a0, a1, data


class Stream(object):
    """一条 shell 流：读 WRTE 拆包 + 逐个 OKAY；写输出串行化。"""

    def __init__(self, c, local, slow_ms=0):
        self.c = c
        self.local = local
        self.buf = bytearray()
        self.eof = False
        self.closed = False
        self.slow_ms = slow_ms

    def pump(self):
        cmd, a0, a1, data = read_msg(self.c)
        if cmd == WRTE and a1 == self.local:
            if self.slow_ms:
                time.sleep(self.slow_ms / 1000.0)
            send_msg(self.c, OKAY, self.local, self.local)
            if len(data) == 0:
                self.eof = True
            else:
                self.buf += data
        elif cmd == CLSE:
            self.closed = True

    def read_exact(self, n):
        while len(self.buf) < n:
            self.pump()
            if len(self.buf) < n and (self.eof or self.closed):
                raise EOFError('stream closed')
        out = bytes(self.buf[:n])
        del self.buf[:n]
        return out

    def read_available(self, timeout_ms=100):
        self.c.settimeout(timeout_ms / 1000.0)
        try:
            self.pump()
            out = bytes(self.buf)
            self.buf[:] = b''
            return out
        except socket.timeout:
            return b''
        finally:
            self.c.settimeout(None)

    def write(self, data):
        send_msg(self.c, WRTE, self.local, self.local, data)


class Adbd(object):
    def __init__(self, keys_file):
        self.keys_file = keys_file
        self.conns = 0
        self.auth_loop = os.environ.get('MOCK_AUTH_LOOP') == '1'
        self.reject = os.environ.get('MOCK_REJECT') == '1'
        self.slow_okay = int(os.environ.get('MOCK_SLOW_OKAY_MS', '0') or 0)
        self.reader_hz = int(os.environ.get('MOCK_READER_HZ', '20') or 20)

    def serve(self, port):
        srv = socket.socket()
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(('127.0.0.1', port))
        srv.listen(16)
        print('mock adbd-pad listening on %d' % port, flush=True)
        while True:
            c, addr = srv.accept()
            with lock:
                self.conns += 1
                cid = self.conns
            if logdir:
                with lock:
                    with open(os.path.join(logdir, 'connections.jsonl'), 'a') as f:
                        f.write(json.dumps({'conn': cid, 'port': port}) + '\n')
            threading.Thread(target=self.session, args=(c, cid), daemon=True).start()

    def handshake(self, c, cid):
        cmd, a0, a1, data = read_msg(c)
        if cmd != CNXN:
            raise ValueError('expected CNXN')
        log('conn#%d CNXN maxdata=%d' % (cid, a1))
        if self.auth_loop:
            while True:
                send_msg(c, AUTH, 1, 0, bytes(random.getrandbits(8) for _ in range(20)))
                cmd, a0, a1, data = read_msg(c)
                if cmd != AUTH:
                    raise ValueError('expected AUTH')
        while True:
            send_msg(c, AUTH, 1, 0, bytes(random.getrandbits(8) for _ in range(20)))
            cmd, a0, a1, data = read_msg(c)
            if cmd != AUTH:
                raise ValueError('expected AUTH, got %s' % hex(cmd))
            if a0 == 2:
                send_msg(c, CNXN, 0x01000000, MAX_PAYLOAD, b'mock-pad\0')
                return
            if a0 == 3:
                txt = data.split(b'\0')[0].decode(errors='replace')
                try:
                    raw = base64.b64decode(txt.split(' ')[0])
                    if len(raw) != 524:
                        raise ValueError('bad pubkey len %d' % len(raw))
                except Exception as e:
                    log('公钥格式错误: %r' % (e,))
                with open(self.keys_file, 'a') as f:
                    f.write(txt.split(' ')[0] + '\n')
                send_msg(c, CNXN, 0x01000000, MAX_PAYLOAD, b'mock-pad\0')
                return
            raise ValueError('unexpected AUTH %d' % a0)

    def session(self, c, cid):
        try:
            self.handshake(c, cid)
            while True:
                cmd, a0, a1, data = read_msg(c)
                if cmd == OPEN:
                    name = data.split(b'\0')[0].decode(errors='replace')
                    local = a0
                    log('conn#%d OPEN %r local=%d' % (cid, name, local))
                    foreign = local + 10000
                    send_msg(c, OKAY, 9999, foreign)
                    send_msg(c, CLSE, 9999, foreign)
                    if self.reject and 'reject' in name:
                        send_msg(c, CLSE, local, local)
                        continue
                    if name.startswith('shell:'):
                        self.shell_service(c, local, name[6:], cid)
                    else:
                        send_msg(c, CLSE, local, local)
                elif cmd == CLSE:
                    pass
                elif cmd in (OKAY, WRTE):
                    pass
                else:
                    return
        except EOFError:
            log('conn#%d client closed' % cid)
        except Exception as e:
            log('conn#%d session error: %r' % (cid, e))
        finally:
            try: c.close()
            except Exception: pass

    def shell_service(self, c, local, cmd, cid):
        send_msg(c, OKAY, local, local)
        st = Stream(c, local, self.slow_okay)
        cmdline = cmd.strip()
        if cmdline.startswith('cat /dev/input/event'):
            log('conn#%d reader start: %s' % (cid, cmdline))
            n = 0
            try:
                while not st.closed and not st.eof:
                    # ABS_X 携带递增序号（0..65535），用于测试连续性/零丢帧
                    ev = []
                    ev.append(struct.pack('<QQHHi', 0, 0, 3, 0, n % 65536))
                    ev.append(struct.pack('<QQHHi', 0, 0, 1, 304, 1 if n % 4 == 0 else 0))
                    ev.append(struct.pack('<QQHHi', 0, 0, 0, 0, 0))
                    st.write(ev[0] + ev[1] + ev[2])
                    time.sleep(1.0 / max(1, self.reader_hz))
                    n += 1
                    try:
                        st.read_available(5)
                    except EOFError:
                        break
            except Exception as e:
                log('conn#%d reader end: %r' % (cid, e))
            send_msg(c, CLSE, local, local)
            return
        if '--slot' in cmdline:
            slot = 1
            for tok in cmdline.split():
                if tok.isdigit():
                    slot = int(tok)
                    break
            log('conn#%d helper start slot=%d' % (cid, slot))
            st.write(('READY %d\n' % slot).encode())
            nframes = 0
            try:
                while True:
                    try:
                        f = st.read_exact(18)
                    except EOFError:
                        break
                    nframes += 1
                    if logdir:
                        with lock:
                            with open(os.path.join(logdir, 'frames.jsonl'), 'a') as fj:
                                fj.write(json.dumps({'slot': slot, 'len': len(f),
                                                     'hex': f.hex(), 'n': nframes}) + '\n')
                    if f[0] != 1:
                        log('conn#%d bad frame magic %d' % (cid, f[0]))
            except Exception as e:
                log('conn#%d helper read end: %r' % (cid, e))
            st.write(b'BYE\n')
            send_msg(c, CLSE, local, local)
            log('conn#%d helper BYE frames=%d' % (cid, nframes))
            return
        if cmdline.startswith('echo '):
            st.write((cmdline[5:] + '\n').encode())
            send_msg(c, CLSE, local, local)
            return
        if 'getevent -lp' in cmdline:
            st.write(GETEVENT_LP.encode())
            send_msg(c, CLSE, local, local)
            return
        if 'getevent -i' in cmdline:
            st.write(GETEVENT_INFO.encode())
            send_msg(c, CLSE, local, local)
            return
        st.write(('mock-ok: ' + cmdline[:40] + '\n').encode())
        send_msg(c, CLSE, local, local)


GETEVENT_LP = '''add device 1: /dev/input/event8
  name:     "Mock Pad"
  events:
    KEY (0001): BTN_SOUTH           BTN_EAST              BTN_C                 BTN_NORTH
                BTN_WEST             BTN_Z                 BTN_TL                BTN_TR
                BTN_SELECT           BTN_START             BTN_MODE              BTN_THUMBL
                BTN_THUMBR
    ABS (0003): ABS_X                 : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
                ABS_Y                 : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
                ABS_Z                 : value 0, min 0, max 1023, fuzz 0, flat 0, resolution 0
                ABS_RX                : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
                ABS_RY                : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
                ABS_RZ                : value 0, min 0, max 1023, fuzz 0, flat 0, resolution 0
                ABS_HAT0X             : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0
                ABS_HAT0Y             : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0
'''
GETEVENT_INFO = '''add device 1: /dev/input/event8
  bus:      0003
  vendor    1234
  product   5678
  version   0100
  name:     "Mock Pad"
  location: "usb-1.1/input0"
  id:       "MOCK-1"
'''


if __name__ == '__main__':
    port = int(sys.argv[1])
    keys = sys.argv[2]
    logdir = sys.argv[3] if len(sys.argv) > 3 else None
    if logdir:
        os.makedirs(logdir, exist_ok=True)
    Adbd(keys).serve(port)
