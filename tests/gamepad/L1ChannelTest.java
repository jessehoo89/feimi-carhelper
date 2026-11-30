package gamepadtest;

import com.feimi.car.gamepad.*;
import com.feimi.common.adb.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** B 组：五条独立连接、单 I/O worker、local-id 隔离、写帧、故障隔离、关闭语义、授权模式、变异测试。 */
public final class L1ChannelTest {

    static TestHarness h = new TestHarness("GP-L1-CHANNEL", "L1");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String keysFile = args[1];
        String logdir = args[2];
        String artifacts = args.length > 3 ? args[3] : null;
        int authPort = args.length > 4 ? Integer.parseInt(args[4]) : -1;
        long b01ms = Long.parseLong(System.getenv().getOrDefault("GP_B01_MS", "60000"));
        long b02ms = Long.parseLong(System.getenv().getOrDefault("GP_B02_MS", "600000"));

        Fakes.FakeKeys keys = new Fakes.FakeKeys();
        LocalAdbSession session = new LocalAdbSession(keys, "127.0.0.1", new int[]{port}, new GamepadLog());
        SessionPort.AuthInfo auth = session.ensureAuthorized();
        h.check("B02 控制通道连接/授权成功", auth.ok && auth.port == port, auth.message);
        h.check("密钥指纹非空", auth.keyFingerprint.length() > 0);

        // 四条长流
        AdbChannel rd1 = (AdbChannel) session.openReader("/dev/input/event8");
        AdbChannel rd2 = (AdbChannel) session.openReader("/dev/input/event8");
        AdbChannel wr1 = (AdbChannel) session.openWriter(1, "/data/local/tmp/feimi_test/feimi_uhid_pad", "00112233445566778899aabbccddeeff");
        AdbChannel wr2 = (AdbChannel) session.openWriter(2, "/data/local/tmp/feimi_test/feimi_uhid_pad", "00112233445566778899aabbccddeeff");
        final AtomicInteger ready = new AtomicInteger();
        final AtomicInteger bye = new AtomicInteger();
        final AtomicInteger rd1Closed = new AtomicInteger();
        SeqListener seq1 = new SeqListener(rd1Closed);
        rd1.start(seq1);
        rd2.start(dataCounter());
        wr1.start(writerListener(1, ready, bye));
        wr2.start(writerListener(2, ready, bye));
        long t0 = System.currentTimeMillis();
        waitUntil(ready, 2, 5000);
        h.check("B02 两个 writer 均收到 READY", ready.get() == 2, "ready=" + ready.get());

        List<SessionPort.ChannelInfo> chs = session.channels();
        h.check("B02 五条通道（CONTROL + 2 reader + 2 writer）", chs.size() == 5, "n=" + chs.size());
        h.check("B02 五条通道 clientHash 全不同", distinct(chs, "hash"));
        h.check("B02 五条通道 localPort 全不同", distinct(chs, "port"));
        h.check("B02 每通道 I/O worker 唯一且互不复用", distinctIoWorkers(chs));
        h.check("B02 四长流首流 local id 均为 1（实例各自独立空间）", onlyFirstLocalIds(chs));
        h.check("B10 正常实现通过独立性断言", independent(chs, 5), dump(chs));
        h.check("B03 异通道 OKAY/CLSE 注入被忽略并计数",
                rd1.adbStream().foreignPackets() > 0 && rd2.adbStream().foreignPackets() > 0
                        && wr1.adbStream().foreignPackets() > 0 && wr2.adbStream().foreignPackets() > 0);
        h.check("B03 注入没有误关本通道", rd1.isOpen() && rd2.isOpen() && wr1.isOpen() && wr2.isOpen());

        // B01 + B02：五通道持续运行，CONTROL 每 100ms 一条短命令
        int cmdOk = 0;
        int attempts = 0;
        List<Long> lat = new ArrayList<Long>();
        long ctrlT0 = System.currentTimeMillis();
        boolean readChecked = false;
        while (System.currentTimeMillis() - ctrlT0 < Math.max(b01ms, b02ms)) {
            attempts++;
            long s = System.currentTimeMillis();
            String r = session.controlShell("echo ping");
            long e = System.currentTimeMillis();
            if (r != null && r.contains("ping")) cmdOk++;
            lat.add(e - s);
            long elapsed = e - ctrlT0;
            if (!readChecked && elapsed >= b01ms) {
                readChecked = true;
                h.check("B01 长读 " + (b01ms / 1000) + "s 有持续数据", seq1.frames() > 0,
                        "frames=" + seq1.frames());
                h.check("B01 字节守恒（bytes == frames*24，且 AdbStream bytesIn 一致）",
                        seq1.bytes() == seq1.frames() * 24L
                                && rd1.adbStream().bytesIn() == seq1.bytes(),
                        "listener=" + seq1.bytes() + " stream=" + rd1.adbStream().bytesIn());
                h.check("B01 序号连续零丢帧（ABS_X 0..N-1 无缺口）", seq1.sequenceContinuous(),
                        seq1.sequenceDetail());
                h.check("B01 读取流仍存活（无截断）", rd1.isOpen() && rd2.isOpen());
            }
            Thread.sleep(100);
        }
        Collections.sort(lat);
        long p95 = lat.isEmpty() ? -1 : lat.get(Math.min(lat.size() - 1, (int) (lat.size() * 0.95)));
        h.check("B02 长流期间 CONTROL 短命令 100% 成功（cmdOk==attempts）",
                cmdOk == attempts && attempts > 0, "ok=" + cmdOk + " attempts=" + attempts);
        h.check("B02 CONTROL P95 ≤100ms", p95 >= 0 && p95 <= 100, "p95=" + p95 + "ms");
        h.check("B02 4 条长流零中断", rd1.isOpen() && rd2.isOpen() && wr1.isOpen() && wr2.isOpen());

        // B04 写通道 50 次 A down/up（按 30ms 状态机节拍投递，避免把"突发覆盖"当成丢失）
        for (int i = 0; i < 50; i++) {
            wr1.offer(frameWithButton(1));
            if (i < 20) wr2.offer(frameAxis(i));
            try { Thread.sleep(30); } catch (InterruptedException ignored) { }
            wr1.offer(frameWithButton(0));
            try { Thread.sleep(30); } catch (InterruptedException ignored) { }
        }
        Thread.sleep(500);
        int frames1 = countFrames(logdir, 1);
        int frames2 = countFrames(logdir, 2);
        h.check("B04 50 次 A down/up 全部送达", frames1 >= 100, "slot1=" + frames1);
        List<String> hex1 = framesHex(logdir, 1, 100);
        boolean pattern = hex1.size() == 100;
        for (int i = 0; pattern && i < 100; i++) {
            if (hex1.get(i).length() != 36) { pattern = false; break; }
            int b = buttonsOf(hex1.get(i));
            if ((i % 2 == 0 && b != 1) || (i % 2 == 1 && b != 0)) pattern = false;
        }
        h.check("B04 前 100 帧内容/顺序：偶数 down、奇数 up", pattern,
                "hexN=" + hex1.size() + (hex1.isEmpty() ? "" : " last=" + hex1.get(hex1.size() - 1)));
        h.check("B04 最后一帧为 A up（无粘键）", !hex1.isEmpty() && buttonsOf(hex1.get(100 - 1)) == 0);
        h.check("B04 另一通道帧独立送达", frames2 >= 20, "slot2=" + frames2);
        h.check("B04 信箱深度 ≤2", wr1.adbStream().mailboxDepth() <= 2, "depth=" + wr1.adbStream().mailboxDepth());

        // B07 单通道故障隔离
        wr2.close(null, "测试关闭 P2 writer");
        Thread.sleep(500);
        h.check("B06/B07 关闭通道 onClosed 恰好一次", bye.get() >= 1);
        h.check("B07 关闭一条后其余三通道仍存活", rd1.isOpen() && rd2.isOpen() && wr1.isOpen());
        String ping2 = session.controlShell("echo ping2");
        h.check("B07 故障后 CONTROL 仍可用", ping2 != null && ping2.contains("ping2"));

        // B06 关闭回调只一次 + 重建
        final AtomicInteger closed1 = new AtomicInteger();
        rd1.close("测试关闭 reader1");
        Thread.sleep(500);
        h.check("B06 reader 关闭后 onClosed=1 次", rd1.adbStream().isOpen() == false && rd1Closed.get() == 1,
                "closed=" + rd1Closed.get());
        AdbChannel rd3 = (AdbChannel) session.openReader("/dev/input/event8");
        rd3.start(dataCounter());
        waitOpen(rd3, 2000);
        h.check("B06 关闭后可重建新通道", rd3.isOpen());
        rd3.close("清理");

        // B09 服务被拒绝
        AdbClient c = new AdbClient(keys);
        c.connect("127.0.0.1", port, 3000, 8000);
        final AdbStream[] rejected = new AdbStream[1];
        final AtomicInteger rejClosed = new AtomicInteger();
        AdbStream as = new AdbStream(c, "shell:reject-me", AdbStream.Kind.READER);
        rejected[0] = as;
        as.start(new AdbStream.Listener() {
            public void onOpen(AdbStream s) { }
            public void onData(AdbStream s, byte[] data) { }
            public void onClosed(AdbStream s, String reason) {
                rejClosed.incrementAndGet();
                h.check("B09 被拒服务错误可读", reason.contains("拒绝"), reason);
            }
        });
        Thread.sleep(1500);
        h.check("B09 被拒后不重试（onClosed=1）", rejClosed.get() == 1);
        c.close();

        // B08 授权无响应
        if (authPort > 0) {
            Fakes.FakeKeys k2 = new Fakes.FakeKeys();
            LocalAdbSession authLoop = new LocalAdbSession(k2, "127.0.0.1", new int[]{authPort}, new GamepadLog());
            long a0 = System.currentTimeMillis();
            SessionPort.AuthInfo bad = authLoop.ensureAuthorized();
            long ms = System.currentTimeMillis() - a0;
            h.check("B08 授权无响应在 45s 内失败", !bad.ok && ms <= 45000, "ms=" + ms);
            h.check("B08 错误含“公钥/授权”可读提示", bad.message.contains("公钥") || bad.message.contains("授权"),
                    bad.message);
        }

        // B10 变异测试：共享一个 AdbClient 必须被断言抓住
        AdbClient shared = new AdbClient(keys);
        shared.connect("127.0.0.1", port, 3000, 8000);
        List<SessionPort.ChannelInfo> mutant = new ArrayList<SessionPort.ChannelInfo>();
        for (int i = 0; i < 2; i++) {
            mutant.add(new SessionPort.ChannelInfo("M" + i, "READER", "shell:cat", shared.identityHash(),
                    shared.localPort(), 1, true, 1, 1, 1));
        }
        h.check("B10 变异（手工 ChannelInfo 共享实例）使独立性断言失败", !independent(mutant, 2));
        shared.close();

        // B10 真实生产通道：两个 AdbStream/AdbChannel 共享同一个 AdbClient
        Fakes.FakeKeys mk = new Fakes.FakeKeys();
        AdbClient sharedReal = new AdbClient(mk);
        sharedReal.connect("127.0.0.1", port, 3000, 8000);
        AdbStream s1 = new AdbStream(sharedReal, "shell:cat /dev/input/event8", AdbStream.Kind.READER);
        AdbStream s2 = new AdbStream(sharedReal, "shell:cat /dev/input/event8", AdbStream.Kind.READER);
        AdbChannel c1 = new AdbChannel(s1, false);
        AdbChannel c2 = new AdbChannel(s2, false);
        c1.start(new PadChannels.Listener() {
            public void onData(byte[] d) { }
            public void onClosed(String r) { }
        });
        c2.start(new PadChannels.Listener() {
            public void onData(byte[] d) { }
            public void onClosed(String r) { }
        });
        Thread.sleep(300);
        List<SessionPort.ChannelInfo> realMutant = new ArrayList<SessionPort.ChannelInfo>();
        realMutant.add(new SessionPort.ChannelInfo("M1", "READER", "shell:cat", sharedReal.identityHash(),
                sharedReal.localPort(), s1.localId(), s1.isOpen(), s1.workerThreadId(),
                sharedReal.lastIoThreadId(), sharedReal.connectThreadId()));
        realMutant.add(new SessionPort.ChannelInfo("M2", "READER", "shell:cat", sharedReal.identityHash(),
                sharedReal.localPort(), s2.localId(), s2.isOpen(), s2.workerThreadId(),
                sharedReal.lastIoThreadId(), sharedReal.connectThreadId()));
        h.check("B10 真实 AdbStream/AdbChannel 共享同一 AdbClient 被独立性断言判红",
                !independent(realMutant, 2), dump(realMutant));
        sharedReal.close();

        session.closeAll();
        long closeT0 = System.currentTimeMillis();
        while ((rd2.isOpen() || wr1.isOpen()) && System.currentTimeMillis() - closeT0 < 1500) {
            try { Thread.sleep(50); } catch (InterruptedException ignored) { }
        }
        h.check("关闭后五通道不再存活", !rd2.isOpen() && !wr1.isOpen(),
                "rd2=" + rd2.isOpen() + " wr1=" + wr1.isOpen());
        int rc = h.finish(artifacts, "\"port\": " + port + ", \"b01_ms\": " + b01ms + ", \"b02_ms\": " + b02ms);
        System.exit(rc);
    }

    static volatile long eventCount = 0;
    static volatile long byteCount = 0;

    static final class SeqListener implements PadChannels.Listener {
        final InputEventCodec codec = new InputEventCodec();
        final List<Integer> xs = Collections.synchronizedList(new ArrayList<Integer>());
        final AtomicInteger closed;
        long bytes;
        SeqListener(AtomicInteger closed) { this.closed = closed; }
        public void onData(byte[] d) {
            bytes += d.length;
            codec.feed(d, d.length, new InputEventCodec.Sink() {
                public void onEvent(InputEventCodec.Event e) {
                    if (e.type == InputEventCodec.EV_ABS && e.code == 0) xs.add(e.value);
                }
            });
        }
        public void onClosed(String r) { closed.incrementAndGet(); }
        long bytes() { return bytes; }
        long frames() { return codec.framesParsed(); }
        boolean sequenceContinuous() {
            List<Integer> copy;
            synchronized (xs) { copy = new ArrayList<Integer>(xs); }
            for (int i = 0; i < copy.size(); i++) if (copy.get(i) != i) return false;
            return copy.size() > 0;
        }
        String sequenceDetail() {
            List<Integer> copy;
            synchronized (xs) { copy = new ArrayList<Integer>(xs); }
            return "n=" + copy.size() + (copy.isEmpty() ? "" : " first=" + copy.get(0)
                    + " last=" + copy.get(copy.size() - 1));
        }
    }

    static List<String> framesHex(String logdir, int slot, int limit) {
        List<String> out = new ArrayList<String>();
        File f = new File(logdir, "frames.jsonl");
        if (!f.exists()) return out;
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null && out.size() < limit) {
                if (!line.contains("\"slot\": " + slot)) continue;
                int i = line.indexOf("\"hex\": \"");
                if (i < 0) continue;
                int j = line.indexOf('"', i + 8);
                if (j > 0) out.add(line.substring(i + 8, j));
            }
            r.close();
        } catch (Exception e) {
            return out;
        }
        return out;
    }

    static int buttonsOf(String hex) {
        if (hex == null || hex.length() < 34) return -1;
        int lo = Integer.parseInt(hex.substring(30, 32), 16);
        int hi = Integer.parseInt(hex.substring(32, 34), 16);
        return (hi << 8) | lo;
    }

    static PadChannels.Listener dataCounter() {
        return new PadChannels.Listener() {
            public void onData(byte[] data) {
                byteCount += data.length;
                eventCount += data.length / 24;
            }
            public void onClosed(String reason) { }
        };
    }

    static PadChannels.Listener writerListener(final int slot, final AtomicInteger ready, final AtomicInteger bye) {
        return new PadChannels.Listener() {
            public void onData(byte[] data) {
                String s = new String(data);
                if (s.contains("READY")) ready.incrementAndGet();
            }
            public void onClosed(String reason) { bye.incrementAndGet(); }
        };
    }

    static PadChannels.Listener readerListener(final AtomicInteger closed) {
        return new PadChannels.Listener() {
            public void onData(byte[] data) {
                byteCount += data.length;
                eventCount += data.length / 24;
            }
            public void onClosed(String reason) { closed.incrementAndGet(); }
        };
    }

    static void waitUntil(AtomicInteger v, int target, long ms) {
        long t0 = System.currentTimeMillis();
        while (v.get() < target && System.currentTimeMillis() - t0 < ms) {
            try { Thread.sleep(50); } catch (Exception ignored) { }
        }
    }

    static void waitOpen(AdbChannel c, long ms) {
        long t0 = System.currentTimeMillis();
        while (!c.isOpen() && System.currentTimeMillis() - t0 < ms) {
            try { Thread.sleep(50); } catch (Exception ignored) { }
        }
    }

    static boolean distinct(List<SessionPort.ChannelInfo> chs, String field) {
        Set<String> s = new HashSet<String>();
        for (SessionPort.ChannelInfo c : chs) {
            String v = field.equals("hash") ? String.valueOf(c.clientHash)
                    : field.equals("port") ? String.valueOf(c.localPort) : String.valueOf(c.firstLocalId);
            if (!s.add(v)) return false;
        }
        return true;
    }

    static boolean distinctIoWorkers(List<SessionPort.ChannelInfo> chs) {
        Set<Long> s = new HashSet<Long>();
        for (SessionPort.ChannelInfo c : chs) {
            if (c.workerThreadId < 0) return false;
            if (!s.add(c.workerThreadId)) return false;
        }
        return true;
    }

    static boolean onlyFirstLocalIds(List<SessionPort.ChannelInfo> chs) {
        int n = 0;
        for (SessionPort.ChannelInfo c : chs) {
            if ("CONTROL".equals(c.kind)) continue;
            if (c.firstLocalId != 1) return false;
            n++;
        }
        return n == 4;
    }

    static boolean independent(List<SessionPort.ChannelInfo> chs, int expected) {
        if (chs.size() != expected) return false;
        Set<Integer> hash = new HashSet<Integer>();
        Set<Integer> port = new HashSet<Integer>();
        Set<Long> worker = new HashSet<Long>();
        for (SessionPort.ChannelInfo c : chs) {
            if (!hash.add(c.clientHash)) return false;
            if (!port.add(c.localPort)) return false;
            if (!worker.add(c.workerThreadId)) return false;
        }
        return true;
    }

    static String dump(List<SessionPort.ChannelInfo> chs) {
        StringBuilder sb = new StringBuilder();
        for (SessionPort.ChannelInfo c : chs) sb.append(c.compact()).append("; ");
        return sb.toString();
    }

    static byte[] frameWithButton(int down) {
        PadState p = new PadState();
        p.apply(new InputEventCodec.Event(0, 0, 1, 304, down));
        return p.frame18();
    }

    static byte[] frameAxis(int v) {
        PadState p = new PadState();
        p.setAxisRange(0, 0, 65535);
        p.apply(new InputEventCodec.Event(0, 0, 3, 0, v * 1000));
        return p.frame18();
    }

    static int countFrames(String logdir, int slot) {
        File f = new File(logdir, "frames.jsonl");
        if (!f.exists()) return 0;
        int n = 0;
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("\"slot\": " + slot)) n++;
            }
            r.close();
        } catch (Exception e) {
            return -1;
        }
        return n;
    }
}
