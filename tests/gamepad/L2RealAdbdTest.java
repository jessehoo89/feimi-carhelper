package gamepadtest;

import com.feimi.car.gamepad.*;
import com.feimi.common.adb.AdbStream;
import java.util.*;

/** L2：真实 Android adbd（emulator-5554 经 adb forward）五连接、端口回退、真实 helper 创建/销毁。 */
public final class L2RealAdbdTest {
    static TestHarness h = new TestHarness("GP-L2", "L2");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String helper = args[1];
        String artifacts = args.length > 2 ? args[2] : null;
        String apkPath = args.length > 3 ? args[3] : null;
        Fakes.FakeKeys keys = new Fakes.FakeKeys();
        GamepadLog log = new GamepadLog();
        LocalAdbSession s = new LocalAdbSession(keys, "127.0.0.1", new int[]{19999, port}, log);
        long t0 = System.currentTimeMillis();
        SessionPort.AuthInfo a = s.ensureAuthorized();
        h.check("L2 端口回退（19999 失败 → " + port + " 成功）", a.ok && a.port == port, a.message);
        h.check("L2 真实 adbd 握手完成 < 10s", System.currentTimeMillis() - t0 < 10000);

        AdbChannel rd1 = (AdbChannel) s.openReader("/dev/input/event13");
        AdbChannel rd2 = (AdbChannel) s.openReader("/dev/input/event13");
        rd1.start(noop());
        rd2.start(noop());
        UhidChannel u1 = new UhidChannel(1, helper, "00112233445566778899aabbccddeeff", s, new PadState(), log);
        UhidChannel u2 = new UhidChannel(2, helper, "00112233445566778899aabbccddeeff", s, new PadState(), log);
        boolean ok1 = u1.start();
        boolean ok2 = u2.start();
        h.check("L2 两个真实 helper 通过生产 UhidChannel READY 校验", ok1 && ok2,
                "p1=" + u1.status() + "/" + u1.detail() + " p2=" + u2.status() + "/" + u2.detail());

        List<SessionPort.ChannelInfo> ch = s.channels();
        h.check("L2 五条真实连接（CONTROL + 4 长流）", ch.size() == 5, "n=" + ch.size());
        Set<Integer> ports = new HashSet<Integer>();
        Set<Integer> hashes = new HashSet<Integer>();
        Set<Long> workers = new HashSet<Long>();
        for (SessionPort.ChannelInfo c : ch) {
            ports.add(c.localPort);
            hashes.add(c.clientHash);
            workers.add(c.workerThreadId);
        }
        h.check("L2 五个 socket/localPort 各不相同", ports.size() == 5 && hashes.size() == 5);
        h.check("L2 五条通道单 I/O worker 且互不复用", workers.size() == 5);
        h.check("L2 长流期间 CONTROL 短命令可用", s.controlShell("echo l2-ok").contains("l2-ok"));

        String ge = s.controlShell("getevent -lp");
        h.check("L2 系统枚举到 FeiMi Pad P1", ge != null && ge.contains("FeiMi Pad P1"), firstLines(ge, 3));
        h.check("L2 系统枚举到 FeiMi Pad P2", ge != null && ge.contains("FeiMi Pad P2"));
        String du = s.controlShell("dumpsys input | grep -A2 'FeiMi Pad'");
        h.check("L2 dumpsys 识别为外部手柄设备", du != null && du.contains("FeiMi Pad"), firstLines(du, 3));

        // 每条虚拟柄送 30 个 30ms 状态帧（含中性）
        for (int i = 0; i < 30; i++) {
            u1.tick();
            u2.tick();
            Thread.sleep(30);
        }
        Thread.sleep(500);
        h.check("L2 两个虚拟柄仍 READY（30 帧后）", u1.isReady() && u2.isReady());
        h.check("L2 写通道实际发帧 >0", u1.framesSent() > 0 && u2.framesSent() > 0);

        u1.close();
        u2.close();
        rd1.close("L2 关闭 reader1");
        rd2.close("L2 关闭 reader2");
        long ct = System.currentTimeMillis();
        while ((u1.isReady() || u2.isReady()) && System.currentTimeMillis() - ct < 3000) Thread.sleep(50);
        h.check("L2 两个虚拟柄关闭", !u1.isReady() && !u2.isReady());
        long ghost = System.currentTimeMillis();
        boolean gone = false;
        while (System.currentTimeMillis() - ghost < 10000) {
            String g2 = s.controlShell("getevent -lp");
            if (g2 == null || !g2.contains("FeiMi Pad")) { gone = true; break; }
            Thread.sleep(500);
        }
        h.check("L2 关闭后 ≤10s 无 ghost 虚拟柄", gone);
        String g3 = s.controlShell("getevent -lp");
        h.check("L2 最终 getevent 无 FeiMi", g3 == null || !g3.contains("FeiMi Pad"));

        if (apkPath != null) {
            java.io.File f = new java.io.File(apkPath);
            if (!f.exists()) {
                h.check("E03 流式安装靶 APK 存在", false, apkPath);
            } else {
                byte[] apk = java.nio.file.Files.readAllBytes(f.toPath());
                com.feimi.common.adb.AdbClient c = new com.feimi.common.adb.AdbClient(keys);
                c.connect("127.0.0.1", port, 3000, 8000);
                String inst = c.streamToService("exec:cmd package install -S " + apk.length + " -r --user 0",
                        new java.io.ByteArrayInputStream(apk), null, 20000);
                c.close();
                h.check("E03 真实 adbd 流式安装成功", inst != null && inst.contains("Success"),
                        firstLines(inst, 2));
            }
        }
        s.closeAll();
        int rc = h.finish(artifacts, "\"port\": " + port + ", \"helper\": \"" + TestHarness.esc(helper) + "\""
                + (apkPath == null ? "" : ", \"apk\": \"" + TestHarness.esc(apkPath) + "\""));
        System.exit(rc);
    }

    static PadChannels.Listener noop() {
        return new PadChannels.Listener() {
            public void onData(byte[] d) { }
            public void onClosed(String r) { }
        };
    }

    static String firstLines(String s, int n) {
        if (s == null) return "";
        String[] a = s.split("\\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, a.length); i++) sb.append(a[i]).append(" / ");
        return sb.toString();
    }
}
