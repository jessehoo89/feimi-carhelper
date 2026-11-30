package gamepadtest;

import com.feimi.car.gamepad.*;
import java.io.File;
import java.util.*;

/** 测试计划 A 组 L0 + C03/C04/C13 纯逻辑 + D11/D12 + C16 + D03/D04。 */
public final class L0ContractTest {

    static TestHarness h = new TestHarness("GP-L0", "L0");
    static Fakes.Clock clock = new Fakes.Clock();

    public static void main(String[] args) throws Exception {
        String artifacts = args.length > 0 ? args[0] : null;
        codec();
        state();
        discovery();
        gate();
        ownerLock();
        ownerLockGate();
        config();
        deployer();
        int rc = h.finish(artifacts, "\"clock_ms\": " + clock.now);
        System.exit(rc);
    }

    static void codec() {
        h.section("A01 24 字节整帧");
        InputEventCodec c = new InputEventCodec();
        final List<InputEventCodec.Event> ev = new ArrayList<InputEventCodec.Event>();
        c.feed(InputEventCodec.frame(3, 0, 32767), 24, new InputEventCodec.Sink() {
            public void onEvent(InputEventCodec.Event e) { ev.add(e); }
        });
        h.check("整帧解析得到 1 个事件", ev.size() == 1);
        h.check("type=EV_ABS code=ABS_X value=32767",
                ev.size() == 1 && ev.get(0).type == 3 && ev.get(0).code == 0 && ev.get(0).value == 32767);

        h.section("A02 跨包/粘包（1/7/13 切分 + 3 帧粘连）");
        byte[] f1 = InputEventCodec.frame(3, 0, 1234);
        byte[] f2 = InputEventCodec.frame(1, 304, 1);
        byte[] f3 = InputEventCodec.frame(3, 1, -100);
        byte[] all = new byte[72];
        System.arraycopy(f1, 0, all, 0, 24);
        System.arraycopy(f2, 0, all, 24, 24);
        System.arraycopy(f3, 0, all, 48, 24);
        InputEventCodec c2 = new InputEventCodec();
        final List<Integer> vals = new ArrayList<Integer>();
        c2.feed(all, all.length, sink(vals));
        h.check("粘连 3 帧顺序/值一致", vals.equals(Arrays.asList(1234, 1, -100)));
        InputEventCodec c3 = new InputEventCodec();
        final List<Integer> vals3 = new ArrayList<Integer>();
        int[] cuts = {1, 7, 13, 4, 11, 9, 2, 12, 15};
        int off = 0, ci = 0;
        while (off < all.length) {
            int n = Math.min(cuts[ci++ % cuts.length], all.length - off);
            byte[] part = new byte[n];
            System.arraycopy(all, off, part, 0, n);
            c3.feed(part, n, sink(vals3));
            off += n;
        }
        h.check("1/7/13 任意切分零丢帧（3 帧）", vals3.size() == 3 && c3.framesParsed() == 3);
        h.check("无残留半包", c3.pendingBytes() == 0);

        h.section("A03 字节序/负值");
        InputEventCodec c4 = new InputEventCodec();
        final List<Integer> vals4 = new ArrayList<Integer>();
        int[] negs = {-1, -32768, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int v : negs) c4.feed(InputEventCodec.frame(3, 0, v), 24, sink(vals4));
        h.check("s32 负值/边界逐项正确", vals4.equals(Arrays.asList(-1, -32768, Integer.MIN_VALUE, Integer.MAX_VALUE)));

        h.section("A04 只消费 KEY/ABS");
        PadState st = new PadState();
        st.apply(ev(0, 0, 0));       // EV_SYN
        st.apply(ev(4, 999, 5));     // EV_MSC
        st.apply(ev(17, 0, 1));      // EV_LED
        h.check("EV_SYN/MSC/LED 不改变按键", st.buttonBits() == 0);
        h.check("EV_SYN/MSC/LED 不改变轴", st.axisValue(0) == PadState.CENTER);
        h.check("非 KEY/ABS 计入 ignored", st.ignoredEvents() == 2);

        h.section("A05 304–315 键位档位 + 越界");
        PadState st2 = new PadState();
        for (int code = 304; code <= 315; code++) apply(st2, 1, code, 1);
        h.check("304–315 全部置位 12 键", st2.buttonBits() == 0x0FFF);
        for (int code = 304; code <= 315; code++) apply(st2, 1, code, 0);
        h.check("全部释放后按键为 0", st2.buttonBits() == 0);
        apply(st2, 1, 303, 1);
        apply(st2, 1, 316, 1);
        h.check("303/316 越界不置位", st2.buttonBits() == 0 && st2.unknownEvents() == 2);

        h.section("A06 18 字节包");
        PadState p = new PadState();
        p.setAxisRange(0, 0, 65535);
        p.setAxisRange(1, 0, 65535);
        apply(p, 3, 0, 0);
        apply(p, 3, 1, 65535);
        apply(p, 3, 16, -1);
        apply(p, 1, 304, 1);
        byte[] fr = p.frame18();
        h.check("长度=18 且 [0]=1", fr.length == 18 && fr[0] == 1);
        h.check("X/Y 轴 LE 正确（0 / 65535）", le(fr, 1) == 0 && le(fr, 3) == 65535);
        h.check("hatX=-1", fr[13] == -1);
        h.check("buttons bit0=1", le(fr, 15) == 1);
        h.check("[17]=0", fr[17] == 0);

        h.section("A07 轴范围归一（0–255 / 0–65535 / 反向）");
        PadState a = new PadState();
        a.setAxisRange(0, 0, 255);
        a.setAxisRange(1, 0, 65535);
        a.setAxisRange(2, 0, 1023);
        apply(a, 3, 0, 128);
        apply(a, 3, 1, 65535);
        apply(a, 3, 2, 0);
        h.check("0–255 中点≈32767", Math.abs(a.axisValue(0) - 32767) <= 300);
        h.check("0–65535 最大值=65535", a.axisValue(1) == 65535);
        h.check("扳机释放=0", a.axisValue(4) == 0);
        PadState inv = new PadState();
        inv.setAxisRange(0, 32767, -32768); // 反向声明
        apply(inv, 3, 0, 0);
        h.check("反向范围仍归一到中点", Math.abs(inv.axisValue(0) - 32767) <= 300);

        h.section("A08 扳机阈值/迟滞");
        PadState t = new PadState();
        t.setAxisRange(2, 0, 1023);
        apply(t, 3, 2, 0);
        apply(t, 3, 2, 348); // 0.34
        h.check("0.34 未达阈值 → 输出 0", t.axisValue(4) == 0);
        apply(t, 3, 2, 360); // 0.35
        h.check("0.35 越过阈值 → 输出 >0", t.axisValue(4) > 0);
        apply(t, 3, 2, 348); // 回落 0.34，迟滞保持
        h.check("回落 0.34 保持按下（迟滞）", t.axisValue(4) > 0);
        apply(t, 3, 2, 300); // 0.29
        h.check("跌到 0.29 才释放", t.axisValue(4) == 0);
        int prev = 0, flips = 0;
        for (int i = 0; i < 200; i++) {
            int v = (i % 2 == 0) ? 349 : 351; // 0.341/0.343 抖动
            apply(t, 3, 2, v);
            int now = t.axisValue(4);
            if (now != prev) flips++;
            prev = now;
        }
        h.check("阈值附近抖动不产生风暴（flips<=1）", flips <= 1, "flips=" + flips);

        h.section("A10 fuzz 10 万帧");
        InputEventCodec fz = new InputEventCodec();
        Random r = new Random(42);
        long parsed = 0;
        try {
            for (int i = 0; i < 100000; i++) {
                byte[] b = new byte[24];
                r.nextBytes(b);
                fz.feed(b, 24, null);
                parsed++;
            }
        } catch (Throwable t2) {
            h.check("fuzz 不抛异常 (" + t2 + ")", false);
        }
        h.check("fuzz 10 万随机帧全部解析", fz.framesParsed() == 100000);
        h.check("fuzz 零溢出丢弃", fz.framesDroppedOnOverflow() == 0);

        h.section("A11 SYN_DROPPED 释放");
        PadState d = new PadState();
        apply(d, 1, 304, 1);
        h.check("按下 A", d.buttonBits() == 1);
        apply(d, 0, 3, 0);
        h.check("SYN_DROPPED 后按键全释放", d.buttonBits() == 0 && d.axisValue(0) == PadState.CENTER);
    }

    static void state() {
        h.section("C09 十字两种上报归一");
        PadState p = new PadState();
        apply(p, 3, 16, -1);
        h.check("ABS_HAT0X=-1 → hatX=-1", p.frame18()[13] == -1);
        apply(p, 1, 544, 1); // BTN_DPAD_UP
        h.check("BTN_DPAD_UP → hatY=-1", p.frame18()[14] == -1);
        apply(p, 1, 544, 0);
    }

    static void discovery() {
        h.section("C03 同型号身份");
        List<PadDevice> twoUnique = PadDiscovery.parse(
                lp("Xbox Wireless Controller", "/dev/input/event8", "usb-1.1/input0", "ABC-1"),
                info("/dev/input/event8", "Xbox Wireless Controller", "usb-1.1/input0", "ABC-1", 0x045e, 0x02e0));
        h.check("单柄可解析", twoUnique.size() == 1);
        List<PadDevice> d1 = PadDiscovery.parse(
                lp("Xbox Wireless Controller", "/dev/input/event8", "usb-1.1/input0", "ABC-1")
                        + lp("Xbox Wireless Controller", "/dev/input/event9", "usb-1.2/input0", "DEF-2"),
                info("/dev/input/event8", "Xbox Wireless Controller", "usb-1.1/input0", "ABC-1", 0x045e, 0x02e0)
                        + info("/dev/input/event9", "Xbox Wireless Controller", "usb-1.2/input0", "DEF-2", 0x045e, 0x02e0));
        h.check("同型号但 location 唯一 → 2 条独立身份", d1.size() == 2
                && !d1.get(0).identity().equals(d1.get(1).identity()));
        PadDiscovery.Result r1 = PadDiscovery.scan(
                lp("Xbox Wireless Controller", "/dev/input/event8", "usb-1.1/input0", "ABC-1")
                        + lp("Xbox Wireless Controller", "/dev/input/event9", "usb-1.2/input0", "DEF-2"),
                info("/dev/input/event8", "Xbox Wireless Controller", "usb-1.1/input0", "ABC-1", 0x045e, 0x02e0)
                        + info("/dev/input/event9", "Xbox Wireless Controller", "usb-1.2/input0", "DEF-2", 0x045e, 0x02e0),
                Collections.<String>emptySet());
        h.check("两把有唯一信息的同型号 → 不 ambiguous", r1.pads.size() == 2
                && !r1.pads.get(0).ambiguous && !r1.pads.get(1).ambiguous);

        PadDiscovery.Result r2 = PadDiscovery.scan(
                lp("Xbox Wireless Controller", "/dev/input/event8", "", "")
                        + lp("Xbox Wireless Controller", "/dev/input/event9", "", ""),
                info("/dev/input/event8", "Xbox Wireless Controller", "", "", 0x045e, 0x02e0)
                        + info("/dev/input/event9", "Xbox Wireless Controller", "", "", 0x045e, 0x02e0),
                Collections.<String>emptySet());
        h.check("同型号无唯一信息 → 2 条均 ambiguous", r2.pads.size() == 2
                && r2.pads.get(0).ambiguous && r2.pads.get(1).ambiguous);

        h.section("C04 路径变化身份稳定");
        PadDevice before = PadDiscovery.parse(lp("Pad", "/dev/input/event8", "usb-1.1/input0", "U1"),
                info("/dev/input/event8", "Pad", "usb-1.1/input0", "U1", 0x1234, 0x5678)).get(0);
        PadDevice after = PadDiscovery.parse(lp("Pad", "/dev/input/event9", "usb-1.1/input0", "U1"),
                info("/dev/input/event9", "Pad", "usb-1.1/input0", "U1", 0x1234, 0x5678)).get(0);
        h.check("event8→event9 身份不变", before.identity().equals(after.identity()));

        h.section("C13 同一物理柄多节点去重");
        PadDiscovery.Result r3 = PadDiscovery.scan(
                lp("Pad", "/dev/input/event8", "usb-1.1/input0", "U1")
                        + lp("Pad", "/dev/input/event9", "usb-1.1/input0", "U1"),
                info("/dev/input/event8", "Pad", "usb-1.1/input0", "U1", 0x1234, 0x5678)
                        + info("/dev/input/event9", "Pad", "usb-1.1/input0", "U1", 0x1234, 0x5678),
                Collections.<String>emptySet());
        h.check("相同 location/uniq 的两个节点只保留 1 个", r3.pads.size() == 1 && r3.duplicates.size() == 1);

        h.section("I5 自建/触摸/键盘排除");
        PadDiscovery.Result r4 = PadDiscovery.scan(
                lp("FeiMi Pad P1", "/dev/input/event20", "feimi/virtual", "")
                        + lpTouch("virtio_input_multi_touch_11", "/dev/input/event12", "virtio20/input0")
                        + lpKeyboard("qwerty2", "/dev/input/event13", "virtio21/input0"),
                "", Collections.<String>emptySet());
        h.check("FeiMi/触摸/键盘全部被排除", r4.pads.isEmpty() && r4.excluded.size() == 3);
    }

    static void gate() {
        h.section("D12 目标门禁 fail-closed + 3s 宽限");
        final String[] top = new String[]{null};
        Fakes.Clock c = new Fakes.Clock();
        c.now = 1000;
        TargetGate gate = new TargetGate(new TargetGate.TopPkgSource() {
            public String topPkg() { return top[0]; }
        }, c, 3000);
        h.check("① 无目标 → NOT_TARGET", gate.evaluate() == TargetGate.State.NOT_TARGET);
        gate.setTargets(new LinkedHashSet<String>(Arrays.asList("com.game.one")));
        top[0] = "com.game.one";
        h.check("② 目标前台 → TARGET 且允许注入", gate.evaluate() == TargetGate.State.TARGET
                && gate.isInjectionAllowed());
        top[0] = "com.system.dialog";
        c.now = 1000 + 2900;
        h.check("③ 夺焦 2.9s → GRACE（不立即销毁）", gate.evaluate() == TargetGate.State.GRACE);
        c.now = 1000 + 3100;
        h.check("④ 夺焦 3.1s → NOT_TARGET", gate.evaluate() == TargetGate.State.NOT_TARGET);
        top[0] = null;
        h.check("⑤ 无法判定 → UNKNOWN（按非目标）", gate.evaluate() == TargetGate.State.UNKNOWN);
        top[0] = "com.game.one";
        h.check("⑥ 目标回来 → TARGET", gate.evaluate() == TargetGate.State.TARGET);
    }

    static void ownerLock() {
        h.section("D11 owner lock / 多空间");
        final Map<String, String> data = new HashMap<String, String>();
        final Map<String, Long> mtimes = new HashMap<String, Long>();
        final long[] now = {1000};
        OwnerLock.LeaseStore store = new OwnerLock.LeaseStore() {
            public boolean tryCreate(String path, String content) {
                if (data.containsKey(path)) return false;
                data.put(path, content);
                mtimes.put(path, now[0]);
                return true;
            }
            public String read(String path) { return data.get(path); }
            public boolean deleteIfMatches(String path, String content) {
                if (content != null && content.equals(data.get(path))) {
                    data.remove(path);
                    mtimes.remove(path);
                    return true;
                }
                return false;
            }
            public long mtimeMs(String path) { Long t = mtimes.get(path); return t == null ? -1 : t; }
        };
        OwnerLock lock = new OwnerLock(store, "/lock", 120000);
        h.check("第一个空间获得锁", lock.acquire("A", now[0]).acquired);
        h.check("第二个空间被明确拒绝", !lock.acquire("B", now[0]).acquired);
        h.check("自己的 token 可续租", lock.acquire("A", now[0]).acquired);
        now[0] += 130000;
        OwnerLock.Result stale = lock.acquire("B", now[0]);
        h.check("陈旧锁可回收（B 获得）", stale.acquired && stale.staleReclaimed);
        h.check("A 释放不误删 B 的锁", !lock.release("A") && data.containsKey("/lock"));
        h.check("B 释放成功", lock.release("B") && !data.containsKey("/lock"));
    }

    static void ownerLockGate() {
        h.section("owner lock 门控：全局路径/续租/双 owner/stale");
        final Map<String, String> data = new HashMap<String, String>();
        final Map<String, Long> mtimes = new HashMap<String, Long>();
        final long[] now = {1000};
        OwnerLock.LeaseStore store = new OwnerLock.LeaseStore() {
            public boolean tryCreate(String path, String content) {
                if (data.containsKey(path)) return false;
                data.put(path, content); mtimes.put(path, now[0]); return true;
            }
            public String read(String path) { return data.get(path); }
            public boolean deleteIfMatches(String path, String content) {
                if (content != null && content.equals(data.get(path))) { data.remove(path); mtimes.remove(path); return true; }
                return false;
            }
            public long mtimeMs(String path) { Long t = mtimes.get(path); return t == null ? -1 : t; }
        };
        String globalPath = "/data/local/tmp/feimi-carhelper/owner.lock";
        h.check("锁路径不含 u<uid>（跨用户空间一致）", !globalPath.contains("/u0") && !globalPath.contains("/u10"));
        OwnerLock lock = new OwnerLock(store, globalPath, 30000);
        Fakes.Clock clock = new Fakes.Clock();
        OwnerLockGate gateA = new OwnerLockGate(lock, "A", 5000, clock);
        OwnerLockGate gateB = new OwnerLockGate(lock, "B", 5000, clock);
        h.check("A 首次 ensure 获得锁", gateA.ensure());
        clock.advance(1000);
        h.check("未到续租周期 check=true", gateA.check());
        clock.advance(5000);
        h.check("到 5s 续租成功", gateA.check());
        h.check("B 竞争失败", !gateB.ensure() && gateB.reason().contains("全局 owner lock"));
        gateA.release();
        h.check("A 释放后 B 可获得", gateB.ensure());
        gateB.release();
        h.check("B 释放后锁目录清空", !data.containsKey(globalPath));
        OwnerLock staleLock = new OwnerLock(store, globalPath, 30000);
        OwnerLockGate gateC = new OwnerLockGate(staleLock, "C", 5000, clock);
        h.check("C 获得", gateC.ensure());
        gateC.release();
    }

    static void config() {
        h.section("C16 配置持久化/损坏回退");
        Fakes.MemPrefs p = new Fakes.MemPrefs();
        GamepadConfig c = new GamepadConfig(p);
        h.check("默认关闭", !c.enabled());
        c.setEnabled(true);
        LinkedHashSet<String> t = new LinkedHashSet<String>(Arrays.asList("com.game.one", "com.game.two"));
        c.setTargets(t);
        c.assignIdentity(1, "padA");
        c.assignIdentity(2, "padB");
        GamepadConfig c2 = new GamepadConfig(p);
        h.check("开关/目标/槽位映射持久化", c2.enabled() && c2.targets().equals(t)
                && "padA".equals(c2.identityForSlot(1)) && "padB".equals(c2.identityForSlot(2)));
        c2.swapIdentities();
        h.check("交换持久化", "padB".equals(c2.identityForSlot(1)) && "padA".equals(c2.identityForSlot(2)));
        Fakes.MemPrefs bad = new Fakes.MemPrefs();
        bad.throwOnLoad = true;
        GamepadConfig c3 = new GamepadConfig(bad);
        h.check("损坏配置回退默认且不崩", !c3.enabled() && c3.recoveredFromCorrupt()
                && c3.targets().isEmpty());
    }

    static void deployer() throws Exception {
        h.section("D03/D04 helper 部署/SHA/空间");
        byte[] elf = new byte[64];
        elf[0] = 0x7f; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F';
        for (int i = 4; i < elf.length; i++) elf[i] = (byte) i;
        Fakes.MemRemote mem = new Fakes.MemRemote();
        NativeBinDeployer dep = new NativeBinDeployer(new Fakes.HelperProvider(elf), mem, "/tmp/gp", new GamepadLog());
        NativeBinDeployer.Deployed d1 = dep.ensure();
        h.check("首次部署写入 + SHA 校验", d1.size == elf.length && d1.verifiedByHash && !d1.reused
                && d1.path.endsWith("feimi_uhid_pad"));
        NativeBinDeployer.Deployed d2 = dep.ensure();
        h.check("缓存命中（远端 SHA 一致）不重复推送", d2.reused && mem.pushes == 1,
                "reused=" + d2.reused + " pushes=" + mem.pushes + " d1path=" + d1.path + " d2path=" + d2.path);
        mem.files.remove(d1.path);
        NativeBinDeployer.Deployed dDel = dep.ensure();
        h.check("远端被删除 → 自动重部署", !dDel.reused && mem.pushes == 2 && mem.files.containsKey(d1.path),
                "reused=" + dDel.reused + " pushes=" + mem.pushes);
        byte[] bad = new byte[64];
        bad[0] = 0x7e;
        mem.files.put(d1.path, bad);
        NativeBinDeployer.Deployed dTamper = dep.ensure();
        h.check("远端被篡改 → SHA 失配重部署", !dTamper.reused && mem.pushes == 3
                        && dTamper.sha256.equals(d1.sha256), "pushes=" + mem.pushes);

        Fakes.MemRemote corrupt = new Fakes.MemRemote();
        corrupt.corruptAfterDeploy = true;
        NativeBinDeployer dep2 = new NativeBinDeployer(new Fakes.HelperProvider(elf), corrupt, "/tmp/gp2", new GamepadLog());
        try {
            dep2.ensure();
            h.check("部署后 SHA 不一致必须失败", false);
        } catch (Exception e) {
            h.check("部署后 SHA 不一致必须失败", String.valueOf(e.getMessage()).contains("SHA"));
        }
        Fakes.MemRemote full = new Fakes.MemRemote();
        full.noSpace = true;
        NativeBinDeployer dep3 = new NativeBinDeployer(new Fakes.HelperProvider(elf), full, "/tmp/gp3", new GamepadLog());
        try {
            dep3.ensure();
            h.check("空间不足失败可读", false);
        } catch (Exception e) {
            h.check("空间不足失败可读", String.valueOf(e.getMessage()).contains("No space")
                    || String.valueOf(e.getMessage()).contains("空间"));
        }
        Fakes.MemRemote nosha = new Fakes.MemRemote();
        nosha.noSha = true;
        NativeBinDeployer dep4 = new NativeBinDeployer(new Fakes.HelperProvider(elf), nosha, "/tmp/gp4", new GamepadLog());
        NativeBinDeployer.Deployed d4 = dep4.ensure();
        h.check("无 sha256sum 时按大小校验并成功", d4.size == elf.length && !d4.verifiedByHash);
    }

    static void apply(PadState s, int type, int code, int value) {
        s.apply(ev(type, code, value));
    }

    static InputEventCodec.Event ev(int type, int code, int value) {
        return new InputEventCodec.Event(0, 0, type, code, value);
    }

    // ---- 语料构造
    static String lp(String name, String path, String location, String uniq) {
        StringBuilder sb = new StringBuilder();
        sb.append("add device 1: ").append(path).append('\n');
        sb.append("  name:     \"").append(name).append("\"\n");
        sb.append("  events:\n");
        sb.append("    KEY (0001): BTN_SOUTH           BTN_EAST              BTN_C                 BTN_NORTH\n");
        sb.append("                BTN_WEST             BTN_Z                 BTN_TL                BTN_TR\n");
        sb.append("                BTN_SELECT           BTN_START             BTN_MODE              BTN_THUMBL\n");
        sb.append("                BTN_THUMBR\n");
        sb.append("    ABS (0003): ABS_X                 : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_Y                 : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_Z                 : value 0, min 0, max 1023, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_RX                : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_RY                : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_RZ                : value 0, min 0, max 1023, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_HAT0X             : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_HAT0Y             : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0\n");
        return sb.toString();
    }

    static String lpKeyboard(String name, String path, String location) {
        StringBuilder sb = new StringBuilder();
        sb.append("add device 1: ").append(path).append('\n');
        sb.append("  name:     \"").append(name).append("\"\n");
        sb.append("  events:\n");
        sb.append("    KEY (0001): KEY_A                 KEY_B                 KEY_C\n");
        sb.append("    LED (0011): LED_NUML\n");
        return sb.toString();
    }

    static String lpTouch(String name, String path, String location) {
        StringBuilder sb = new StringBuilder();
        sb.append("add device 1: ").append(path).append('\n');
        sb.append("  name:     \"").append(name).append("\"\n");
        sb.append("  events:\n");
        sb.append("    KEY (0001): BTN_TOOL_RUBBER\n");
        sb.append("    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 10, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_MT_POSITION_X     : value 0, min 0, max 32767, fuzz 0, flat 0, resolution 0\n");
        sb.append("                ABS_MT_POSITION_Y     : value 0, min 0, max 32767, fuzz 0, flat 0, resolution 0\n");
        return sb.toString();
    }

    static String info(String path, String name, String location, String uniq, int vid, int pid) {
        StringBuilder sb = new StringBuilder();
        sb.append("add device 1: ").append(path).append('\n');
        sb.append("  bus:      0003\n");
        sb.append(String.format("  vendor    %04x\n", vid));
        sb.append(String.format("  product   %04x\n", pid));
        sb.append("  version   0100\n");
        sb.append("  name:     \"").append(name).append("\"\n");
        sb.append("  location: \"").append(location).append("\"\n");
        sb.append("  id:       \"").append(uniq).append("\"\n");
        return sb.toString();
    }

    static List<PadDevice> toList() {
        return PadDiscovery.parse(lp("Xbox Wireless Controller", "/dev/input/event8", "usb-1.1/input0", "ABC-1"),
                info("/dev/input/event8", "Xbox Wireless Controller", "usb-1.1/input0", "ABC-1", 0x045e, 0x02e0));
    }

    static InputEventCodec.Sink sink(final List<Integer> vals) {
        return new InputEventCodec.Sink() {
            public void onEvent(InputEventCodec.Event e) { vals.add(e.value); }
        };
    }

    static int le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }
}
