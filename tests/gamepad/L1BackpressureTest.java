package gamepadtest;

import com.feimi.car.gamepad.*;
import com.feimi.common.adb.AdbStream;
import java.io.*;
import java.util.*;

/** B04 背压：慢 OKAY(100ms) 下信箱深度≤2、可合并、最终状态/中性收尾正确、其他通道不阻塞。 */
public final class L1BackpressureTest {
    static TestHarness h = new TestHarness("GP-L1-BACKPRESSURE", "L1");
    static volatile long readerBytes = 0;

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String keysFile = args[1];
        String logdir = args[2];
        String artifacts = args.length > 3 ? args[3] : null;
        Fakes.FakeKeys keys = new Fakes.FakeKeys();
        LocalAdbSession s = new LocalAdbSession(keys, "127.0.0.1", new int[]{port}, new GamepadLog());
        h.check("慢 OKAY mock 授权/连接", s.ensureAuthorized().ok);
        AdbChannel rd = (AdbChannel) s.openReader("/dev/input/event8");
        rd.start(new PadChannels.Listener() {
            public void onData(byte[] d) { readerBytes += d.length; }
            public void onClosed(String r) { }
        });
        AdbChannel wr = (AdbChannel) s.openWriter(1, "/data/local/tmp/feimi_test/feimi_uhid_pad",
                "00112233445566778899aabbccddeeff");
        final int[] ready = new int[]{0};
        wr.start(new PadChannels.Listener() {
            public void onData(byte[] d) { if (new String(d).contains("READY")) ready[0]++; }
            public void onClosed(String r) { }
        });
        long t0 = System.currentTimeMillis();
        while (ready[0] < 1 && System.currentTimeMillis() - t0 < 3000) Thread.sleep(30);
        h.check("慢 OKAY writer READY", ready[0] == 1);

        // 30ms 节奏连续投 50 对 A down/up（100 帧），慢 OKAY 下必然合并
        for (int i = 0; i < 50; i++) {
            wr.offer(frameButton(1));
            Thread.sleep(30);
            wr.offer(frameButton(0));
            Thread.sleep(30);
        }
        Thread.sleep(1500);
        int got = countFrames(logdir, 1);
        int coalesced = wr.adbStream().framesCoalesced();
        h.check("B04 慢 OKAY 下信箱深度 ≤2", wr.adbStream().mailboxDepth() <= 2,
                "depth=" + wr.adbStream().mailboxDepth());
        h.check("B04 慢 OKAY 触发合并（并非每帧必达）", coalesced > 0, "coalesced=" + coalesced);
        h.check("B04 慢 OKAY 未卡死 writer（仍收到帧）", got > 0 && got < 100, "got=" + got);

        // 停 300ms 让最后一帧（A up）落地，检查最终状态无粘键
        Thread.sleep(600);
        String last = lastFrameHex(logdir, 1);
        h.check("B04 合并后最终状态=A up（无粘键）", last != null && buttons(last) == 0, "last=" + last);

        // 其他通道不受慢 writer 阻塞：CONTROL 短命令 + reader 持续数据
        long cs = System.currentTimeMillis();
        String pong = s.controlShell("echo bp-ok");
        long cms = System.currentTimeMillis() - cs;
        h.check("B04 慢 writer 运行中 CONTROL 仍可用", pong != null && pong.contains("bp-ok"), "ms=" + cms);
        h.check("B04 CONTROL 延迟 <1000ms", cms < 1000, "ms=" + cms);
        h.check("B04 慢 writer 运行中 reader 不受阻", readerBytes > 0 && rd.isOpen(), "bytes=" + readerBytes);

        wr.close(null, "背压测试关闭");
        long ct = System.currentTimeMillis();
        while (wr.isOpen() && System.currentTimeMillis() - ct < 2000) Thread.sleep(50);
        Thread.sleep(800);
        String finalHex = lastFrameHex(logdir, 1);
        h.check("B04 关闭时中性帧收尾", finalHex != null && isNeutral(finalHex), "final=" + finalHex);
        h.check("B04 writer 关闭回调完成", !wr.isOpen());
        s.closeAll();
        int rc = h.finish(artifacts, "\"frames_received\": " + got + ", \"coalesced\": " + coalesced);
        System.exit(rc);
    }

    static byte[] frameButton(int down) {
        PadState p = new PadState();
        p.apply(new InputEventCodec.Event(0, 0, 1, 304, down));
        return p.frame18();
    }

    static int buttons(String hex) {
        if (hex == null || hex.length() < 36) return -1;
        int lo = Integer.parseInt(hex.substring(30, 32), 16);
        int hi = Integer.parseInt(hex.substring(32, 34), 16);
        return (hi << 8) | lo;
    }

    static boolean isNeutral(String hex) {
        if (hex == null || hex.length() != 36) return false;
        return buttons(hex) == 0
                && hex.substring(2, 10).equals("ff7fff7f")
                && hex.substring(26, 30).equals("0000");
    }

    static String lastFrameHex(String logdir, int slot) {
        File f = new File(logdir, "frames.jsonl");
        if (!f.exists()) return null;
        String last = null;
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("\"slot\": " + slot)) last = line;
            }
            r.close();
        } catch (Exception e) {
            return null;
        }
        if (last == null) return null;
        int i = last.indexOf("\"hex\": \"");
        if (i < 0) return null;
        int j = last.indexOf('"', i + 8);
        return j > 0 ? last.substring(i + 8, j) : null;
    }

    static int countFrames(String logdir, int slot) {
        File f = new File(logdir, "frames.jsonl");
        if (!f.exists()) return 0;
        int n = 0;
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) if (line.contains("\"slot\": " + slot)) n++;
            r.close();
        } catch (Exception e) {
            return -1;
        }
        return n;
    }
}
