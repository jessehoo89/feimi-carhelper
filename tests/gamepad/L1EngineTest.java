package gamepadtest;

import com.feimi.car.gamepad.*;
import java.util.*;

/** 引擎级 L1：双柄、槽位、门控、热插拔、交换、异常与清理。全部用假通道，不需要 mock/真机。 */
public final class L1EngineTest {

    static TestHarness h = new TestHarness("GP-L1-ENGINE", "L1");

    static final class Rig {
        Fakes.Clock clock = new Fakes.Clock();
        Fakes.MemPrefs prefs = new Fakes.MemPrefs();
        GamepadConfig config;
        GamepadLog log = new GamepadLog();
        Fakes.Discovery discovery = new Fakes.Discovery();
        Fakes.ReaderFactory readers = new Fakes.ReaderFactory();
        Fakes.WriterFactory writers = new Fakes.WriterFactory();
        Fakes.Session session = new Fakes.Session();
        Fakes.Lock lock = new Fakes.Lock();
        Fakes.MemRemote remote = new Fakes.MemRemote();
        NativeBinDeployer deployer;
        TargetGate gate;
        String[] top = new String[]{"com.game.one"};
        GamepadEngine engine;

        Rig() {
            config = new GamepadConfig(prefs);
            config.setTargets(new LinkedHashSet<String>(Arrays.asList("com.game.one")));
            gate = new TargetGate(new TargetGate.TopPkgSource() {
                public String topPkg() { return top[0]; }
            }, clock, 3000);
            gate.setTargets(config.targets());
            byte[] elf = new byte[64];
            elf[0] = 0x7f; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F';
            deployer = new NativeBinDeployer(new Fakes.HelperProvider(elf), remote, "/tmp/gp-" + System.identityHashCode(this), log);
            GamepadEngine.Deps d = new GamepadEngine.Deps();
            d.config = config;
            d.log = log;
            d.gate = gate;
            d.discovery = discovery;
            d.readers = readers;
            d.writers = writers;
            d.session = session;
            d.deployer = deployer;
            d.clock = clock;
            d.abi = "arm64-v8a";
            d.abiSupported = true;
            d.token = "00112233445566778899aabbccddeeff";
            d.scanIntervalMs = 0;
            d.lockGate = lock;
            engine = new GamepadEngine(d);
        }

        void startEnabled() {
            engine.start();
            engine.setEnabled(true);
        }

        void tick() {
            clock.advance(1);
            engine.tick();
        }

        void tickUhids() {
            engine.tickUhids();
        }
    }

    public static void main(String[] args) {
        String artifacts = args.length > 0 ? args[0] : null;
        int[] rc = new int[]{0};
        boolean ok = true;
        try {
            failClosed();
            singlePad();
            twoPads();
            thirdPad();
            hotplug();
            swap();
            gateGrace();
            authAndAbi();
            uhidAndDeployFailures();
            lifecycle();
            lockGateAndRecovery();
            manualAmbiguous();
        } catch (Throwable t) {
            t.printStackTrace();
            h.check("测试执行未异常 (" + t + ")", false);
            ok = false;
        }
        rc[0] = h.finish(artifacts, "\"pads\": []");
        System.exit(ok ? rc[0] : 1);
    }

    static void failClosed() {
        h.section("D12 无目标/无法判定 → 不注入");
        Rig r = new Rig();
        r.startEnabled();
        r.engine.setTargets(new LinkedHashSet<String>());
        r.tick();
        h.check("未选择目标：状态 TARGET_LOST", "TARGET_LOST".equals(r.engine.state()), r.engine.state());
        h.check("未选择目标：不创建读取流", r.readers.created.isEmpty());
        h.check("未选择目标：不创建虚拟柄", r.writers.created.isEmpty());
        h.check("未选择目标：不部署 helper", r.remote.execCalls == 0 && r.remote.pushes == 0,
                "exec=" + r.remote.execCalls + " push=" + r.remote.pushes);
        r.engine.setTargets(new LinkedHashSet<String>(Arrays.asList("com.game.one")));
        r.top[0] = null;
        r.tick();
        h.check("顶层无法判定 → 按非目标处理", "TARGET_LOST".equals(r.engine.state()));
        h.check("顶层无法判定：仍无虚拟柄", r.writers.created.isEmpty());
    }

    static void singlePad() {
        h.section("C01/C08 单柄全键/六轴");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        h.check("目标前台 → RUNNING", "RUNNING".equals(r.engine.state()), r.engine.state() + " " + r.engine.reason());
        h.check("建立 1 条读取流", r.readers.created.size() == 1);
        h.check("建立 1 个虚拟柄且 READY", r.writers.created.size() == 1
                && r.engine.snapshot().slots.get(0).virtualReady);

        Fakes.FakeReader rd = r.readers.last();
        rd.emitEvent(3, 0, 0);
        rd.emitEvent(3, 1, 65535);
        rd.emitEvent(3, 3, 0);
        rd.emitEvent(3, 4, 65535);
        rd.emitEvent(3, 2, 1023);
        rd.emitEvent(3, 5, 0);
        rd.emitEvent(3, 16, -1);
        rd.emitEvent(3, 17, 1);
        rd.emitEvent(1, 304, 1);
        rd.emitEvent(1, 306, 1);
        rd.emitEvent(0, 0, 0);
        r.tickUhids();
        Fakes.FakeWriter w = r.writers.last();
        byte[] f = lastFrame(w);
        h.check("18 字节状态帧已投递", f != null && f.length == 18);
        h.check("X=0/Y=65535 六轴不串位", f != null && le(f, 1) == 0 && le(f, 3) == 65535
                && le(f, 5) == 0 && le(f, 7) == 65535);
        h.check("hat(-1,+1) 正确", f != null && f[13] == -1 && f[14] == 1);
        h.check("A+X 两键置位", f != null && (le(f, 15) & 0x5) == 0x5);
        h.check("扳机 LT=按下、RT=释放", f != null && le(f, 9) == 65535 && le(f, 11) == 0);

        rd.emitEvent(1, 304, 0);
        rd.emitEvent(1, 306, 0);
        r.tickUhids();
        byte[] f2 = lastFrame(w);
        h.check("释放 A/X 后 buttons=0", f2 != null && le(f2, 15) == 0);

        long unknownBefore = r.engine.slotState(1).unknownEvents();
        rd.emitEvent(4, 999, 42);
        h.check("未知 EV_MSC 只计数不误映射", r.engine.slotState(1).unknownEvents() == unknownBefore
                && r.engine.slotState(1).ignoredEvents() > 0);

        h.section("A11 SYN_DROPPED 经引擎释放");
        rd.emitEvent(1, 304, 1);
        r.tickUhids();
        rd.emitEvent(0, 3, 0);
        r.tickUhids();
        h.check("按住 A 时 SYN_DROPPED → 按键释放 + 中性帧", r.engine.slotState(1).buttonBits() == 0
                && isNeutral(lastFrame(w)));

        h.section("C09 十字键 BTN_DPAD");
        rd.emitEvent(1, 544, 1);
        r.tickUhids();
        h.check("BTN_DPAD_UP → hatY=-1", lastFrame(w)[14] == -1);
        rd.emitEvent(1, 544, 0);
        rd.emitEvent(3, 16, 1);
        r.tickUhids();
        h.check("ABS_HAT0X=1 → hatX=1", lastFrame(w)[13] == 1);
    }

    static void twoPads() {
        h.section("C02/C07 双柄并发独立");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.discovery.pads.add(Fakes.pad("Pad B", "/dev/input/event9", "usb-1.2", "U2", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        h.check("双柄 → 2 读取流 + 2 虚拟柄", r.readers.created.size() == 2 && r.writers.created.size() == 2);
        h.check("状态 RUNNING", "RUNNING".equals(r.engine.state()));
        Fakes.FakeReader r1 = r.readers.created.get(0);
        Fakes.FakeReader r2 = r.readers.created.get(1);
        Fakes.FakeWriter w1 = r.writers.forSlot(1);
        Fakes.FakeWriter w2 = r.writers.forSlot(2);
        r1.emitEvent(1, 304, 1); // P1 长按 A
        for (int i = 0; i < 100; i++) {
            r2.emitEvent(1, 305, 1);
            r2.emitEvent(1, 305, 0);
        }
        r.tickUhids();
        byte[] f1 = lastFrame(w1);
        byte[] f2 = lastFrame(w2);
        h.check("P1 保持 A 按下（无 up）", f1 != null && (le(f1, 15) & 1) == 1);
        h.check("P2 100 次 B 点按后释放", f2 != null && (le(f2, 15) & 2) == 0);
        h.check("两路状态互不串", r.engine.slotState(1).buttonBits() == 1
                && r.engine.slotState(2).buttonBits() == 0);
        h.check("两槽各自最近事件时间戳可区分", r.engine.snapshot().slots.get(0).lastEventAgeMs >= 0
                && r.engine.snapshot().slots.get(1).lastEventAgeMs >= 0);
        h.check("两虚拟柄帧计数独立增长", w1.framesSent() > 0 && w2.framesSent() > 0);
    }

    static void thirdPad() {
        h.section("C12/C18 第 3 柄不建虚拟柄、不抢槽");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.discovery.pads.add(Fakes.pad("Pad B", "/dev/input/event9", "usb-1.2", "U2", 0x1234, 0x5678, true));
        r.discovery.pads.add(Fakes.pad("Pad C", "/dev/input/event10", "usb-1.3", "U3", 0x9999, 0x8888, true));
        r.startEnabled();
        r.tick();
        h.check("只创建 2 个虚拟柄", r.writers.created.size() == 2);
        h.check("第 3 柄显示未分配", r.engine.unassigned().size() == 1);
        h.check("未分配文案含最多 2 名提示", !r.engine.snapshot().unassigned.isEmpty());
        r.discovery.pads.remove(2);
        r.tick();
        h.check("拔出第 3 柄后 P1/P2 映射不变", r.engine.slotDevice(1) != null && r.engine.slotDevice(2) != null
                && r.writers.created.size() == 2);
    }

    static void hotplug() {
        h.section("C11/C04 热插拔 / 路径变化回原槽");
        Rig r = new Rig();
        PadDevice a = Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true);
        PadDevice b = Fakes.pad("Pad B", "/dev/input/event9", "usb-1.2", "U2", 0x1234, 0x5678, true);
        r.discovery.pads.add(a);
        r.discovery.pads.add(b);
        r.startEnabled();
        r.tick();
        Fakes.FakeReader r1 = r.readers.created.get(0);
        Fakes.FakeWriter w1 = r.writers.forSlot(1);
        Fakes.FakeWriter w2 = r.writers.forSlot(2);
        h.check("初始 P2 虚拟柄 READY", w2 != null && w2.isOpen());
        r.discovery.pads.remove(1); // 拔 P2
        r.tick();
        h.check("P2 虚拟柄已关闭", w2 != null && !w2.isOpen());
        h.check("P1 读取流不受影响", r1.isOpen());
        h.check("P1 虚拟柄仍 READY", w1 != null && w1.isOpen());
        PadDevice b2 = Fakes.pad("Pad B", "/dev/input/event12", "usb-1.2", "U2", 0x1234, 0x5678, true);
        r.discovery.pads.add(b2); // 重插到不同 event 节点
        r.clock.advance(2000);
        r.tick();
        h.check("重插后 ≤5s 恢复并回 P2", r.engine.slotDevice(2) != null
                && r.engine.slotDevice(2).path.equals("/dev/input/event12"));
        h.check("恢复后创建新的 P2 虚拟柄", r.writers.forSlot(2) != null && r.writers.forSlot(2).isOpen());
        h.check("P1 未被 P2 拔插拖垮", r.writers.forSlot(1) == w1 && w1.isOpen());
    }

    static void swap() {
        h.section("C17 手动交换 P1/P2（先释放再重建）");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.discovery.pads.add(Fakes.pad("Pad B", "/dev/input/event9", "usb-1.2", "U2", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        Fakes.FakeWriter old1 = r.writers.forSlot(1);
        Fakes.FakeWriter old2 = r.writers.forSlot(2);
        r.engine.swapSlots();
        h.check("交换瞬间两个旧虚拟柄都关闭", !old1.isOpen() && !old2.isOpen());
        h.check("关闭前各发一帧中性状态", isNeutral(lastClosed(old1)) && isNeutral(lastClosed(old2)));
        int before = r.writers.created.size();
        r.tick();
        h.check("按新映射重建两条通道", r.writers.created.size() == before + 2
                && r.writers.forSlot(1).isOpen() && r.writers.forSlot(2).isOpen());
        h.check("配置映射已交换", "Pad B".equals(shortName(r.engine.slotDevice(1)))
                && "Pad A".equals(shortName(r.engine.slotDevice(2))));
    }

    static void gateGrace() {
        h.section("D12 目标失焦 3s 宽限/销毁/恢复");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        Fakes.FakeWriter w = r.writers.forSlot(1);
        Fakes.FakeReader rd = r.readers.last();
        rd.emitEvent(1, 304, 1);
        r.tickUhids();
        long t0 = r.clock.now;
        r.top[0] = "com.system.dialog";
        r.clock.now = t0 + 2900;
        r.tick();
        h.check("2.9s 夺焦 → SUSPENDED", "SUSPENDED".equals(r.engine.state()), r.engine.state());
        h.check("宽限内读取流立即停止", rd != null && !rd.isOpen());
        h.check("宽限内虚拟柄仍存在（未销毁）", w != null && w.isOpen());
        h.check("失焦立即中性帧 + 按键释放", isNeutral(lastFrame(w)) && r.engine.slotState(1).buttonBits() == 0);
        r.clock.now = t0 + 3100;
        r.tick();
        h.check("3.1s → TARGET_LOST 且销毁虚拟柄", "TARGET_LOST".equals(r.engine.state()) && !w.isOpen());
        h.check("销毁前最后一帧仍是中性", isNeutral(lastClosed(w)));
        r.top[0] = "com.game.one";
        r.tick();
        h.check("目标回来 → 同槽重建 RUNNING", "RUNNING".equals(r.engine.state())
                && r.engine.slotDevice(1) != null && r.engine.snapshot().slots.get(0).virtualReady);
    }

    static void authAndAbi() {
        h.section("D01/D06 授权失败/撤销 + 重试");
        Rig r = new Rig();
        r.session.authOk = false;
        r.session.message = "请在车机屏允许调试";
        r.startEnabled();
        r.tick();
        h.check("授权失败 → AUTH_FAILED 可读原因", "AUTH_FAILED".equals(r.engine.state())
                && r.engine.reason().contains("允许"), r.engine.reason());
        h.check("授权失败不创建任何通道", r.readers.created.isEmpty() && r.writers.created.isEmpty());
        r.session.authOk = true;
        r.clock.advance(16000);
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.tick();
        h.check("恢复授权后 15s 重试成功", "RUNNING".equals(r.engine.state()), r.engine.state());

        h.section("D09 ABI 不支持安全禁用");
        Rig r2 = new Rig();
        r2.engine = null;
        GamepadEngine.Deps d = new GamepadEngine.Deps();
        r2.config = new GamepadConfig(r2.prefs);
        r2.config.setTargets(new LinkedHashSet<String>(Arrays.asList("com.game.one")));
        d.config = r2.config;
        d.log = r2.log;
        d.gate = r2.gate;
        d.discovery = r2.discovery;
        d.readers = r2.readers;
        d.writers = r2.writers;
        d.session = r2.session;
        Fakes.MemRemote remote = new Fakes.MemRemote();
        d.deployer = new NativeBinDeployer(new Fakes.HelperProvider(new byte[]{0x7f, 'E', 'L', 'F'}), remote, "/tmp/x", r2.log);
        d.clock = r2.clock;
        d.abi = "x86_64";
        d.abiSupported = false;
        d.scanIntervalMs = 0;
        GamepadEngine e2 = new GamepadEngine(d);
        e2.start();
        e2.setEnabled(true);
        e2.tick();
        h.check("非 arm64 → ERROR 且不部署/不注入", "ERROR".equals(e2.state())
                && e2.reason().contains("ABI") && r2.writers.created.isEmpty());

        h.section("D09 只承诺 24 字节事件结构");
        InputEventCodec c = new InputEventCodec();
        c.feed(new byte[16], 16, null);
        h.check("16 字节输入不当成半帧消费", c.framesParsed() == 0 && c.pendingBytes() == 16);
    }

    static void uhidAndDeployFailures() {
        h.section("D02 /dev/uhid 不可写 → 本槽降级");
        Rig r = new Rig();
        r.writers.failStart = true;
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        h.check("虚拟柄 ERR → PAD_DEGRADED", "PAD_DEGRADED".equals(r.engine.state()), r.engine.state());
        h.check("降级原因可读", r.engine.reason().contains("虚拟柄"), r.engine.reason());
        h.check("降级时关闭本槽读取流", r.readers.created.isEmpty() || !r.readers.last().isOpen());

        h.section("D03 helper 部署失败 → ERROR");
        Rig r2 = new Rig();
        Fakes.MemRemote remote = new Fakes.MemRemote();
        remote.corruptAfterDeploy = true;
        byte[] elf = new byte[64];
        elf[0] = 0x7f; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F';
        GamepadEngine.Deps d = new GamepadEngine.Deps();
        d.config = r2.config;
        d.log = r2.log;
        d.gate = r2.gate;
        d.discovery = r2.discovery;
        d.readers = r2.readers;
        d.writers = r2.writers;
        d.session = r2.session;
        d.deployer = new NativeBinDeployer(new Fakes.HelperProvider(elf), remote, "/tmp/bad", r2.log);
        d.clock = r2.clock;
        d.scanIntervalMs = 0;
        GamepadEngine e = new GamepadEngine(d);
        e.start();
        e.setEnabled(true);
        e.tick();
        h.check("部署 SHA 失败 → ERROR 不建虚拟柄", "ERROR".equals(e.state())
                && e.reason().contains("helper") && r2.writers.created.isEmpty());

        h.section("外部阻断（owner lock 被占用）");
        Rig r3 = new Rig();
        r3.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r3.startEnabled();
        r3.tick();
        Fakes.FakeWriter w = r3.writers.forSlot(1);
        r3.engine.setExternalBlock("被其他用户空间占用");
        r3.tick();
        h.check("外部阻断 → ERROR 且关闭虚拟柄", "ERROR".equals(r3.engine.state()) && w != null && !w.isOpen());
    }

    static void lifecycle() {
        h.section("D07 停止/销毁清理（中性帧 + 无残留）");
        Rig r = new Rig();
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.discovery.pads.add(Fakes.pad("Pad B", "/dev/input/event9", "usb-1.2", "U2", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        r.readers.created.get(0).emitEvent(1, 304, 1);
        r.tickUhids();
        Fakes.FakeWriter w1 = r.writers.forSlot(1);
        Fakes.FakeWriter w2 = r.writers.forSlot(2);
        r.engine.stop();
        h.check("stop 后两个虚拟柄关闭", !w1.isOpen() && !w2.isOpen());
        h.check("stop 前最后帧为中性（无粘键）", isNeutral(lastClosed(w1)) && isNeutral(lastClosed(w2)));
        h.check("stop 关闭全部 ADB 通道", r.session.closeAllCount >= 1);
        h.check("stop 后状态 OFF", "OFF".equals(r.engine.state()));
        h.check("stop 后读取流关闭", r.readers.created.get(0) != null && !r.readers.created.get(0).isOpen());

        h.section("C16 服务重启后配置/槽位保持（引擎层）");
        Rig r4 = new Rig();
        r4.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r4.startEnabled();
        r4.tick();
        String identity = r4.engine.slotDevice(1).identity();
        r4.engine.stop();
        r4.discovery.pads.clear();
        r4.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event12", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r4.engine.start();
        r4.engine.setEnabled(true);
        r4.tick();
        h.check("重启后同身份回 P1 槽", r4.engine.slotDevice(1) != null
                && r4.engine.slotDevice(1).identity().equals(identity)
                && r4.engine.slotDevice(1).path.equals("/dev/input/event12"));
    }

    static void lockGateAndRecovery() {
        h.section("owner lock 门控：首 tick 前阻断，不扫描/不部署/不建柄");
        Rig r = new Rig();
        r.lock.allow = false;
        r.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r.startEnabled();
        r.tick();
        h.check("锁失败 → ERROR", "ERROR".equals(r.engine.state()), r.engine.state());
        h.check("锁失败 → 不扫描", r.discovery.scanCount == 0, "scan=" + r.discovery.scanCount);
        h.check("锁失败 → 不部署 helper", r.remote.execCalls == 0 && r.remote.pushes == 0,
                "exec=" + r.remote.execCalls + " push=" + r.remote.pushes);
        h.check("锁失败 → 不建读取/虚拟柄", r.readers.created.isEmpty() && r.writers.created.isEmpty());

        h.section("owner lock 运行期丢失 → 安全停机");
        Rig r2 = new Rig();
        r2.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r2.startEnabled();
        r2.tick();
        Fakes.FakeWriter w = r2.writers.forSlot(1);
        h.check("正常运行", "RUNNING".equals(r2.engine.state()) && w != null && w.isOpen());
        r2.lock.allow = false;
        r2.tick();
        h.check("续租失败 → ERROR", "ERROR".equals(r2.engine.state()), r2.engine.state());
        h.check("续租失败 → 虚拟柄关闭且中性", w != null && !w.isOpen() && isNeutral(lastClosed(w)));
        h.check("续租失败 → 读取流关闭", r2.readers.last() == null || !r2.readers.last().isOpen());

        h.section("槽位降级恢复：reader 断→恢复→再断");
        Rig r3 = new Rig();
        r3.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r3.startEnabled();
        r3.tick();
        Fakes.FakeReader rd = r3.readers.last();
        rd.drop();
        r3.tick();
        h.check("reader 断流 → PAD_DEGRADED", "PAD_DEGRADED".equals(r3.engine.state()),
                r3.engine.state());
        r3.clock.advance(2000);
        r3.tick();
        h.check("重试后 reader+UHID 均 ready → 清除 degraded",
                "RUNNING".equals(r3.engine.state()) && !r3.engine.snapshot().slots.get(0).degraded,
                r3.engine.state() + "/" + r3.engine.snapshot().slots.get(0).reason);
        Fakes.FakeReader rd2 = r3.readers.last();
        rd2.drop();
        r3.tick();
        h.check("恢复后再次断流 → 再次降级", "PAD_DEGRADED".equals(r3.engine.state()));
        r3.clock.advance(2000);
        r3.tick();
        h.check("第二次恢复仍可清除 degraded", "RUNNING".equals(r3.engine.state()));

        h.section("部分恢复不清 degraded（UHID 启动失败后成功恢复）");
        Rig r4 = new Rig();
        r4.writers.failStart = true;
        r4.discovery.pads.add(Fakes.pad("Pad A", "/dev/input/event8", "usb-1.1", "U1", 0x1234, 0x5678, true));
        r4.startEnabled();
        r4.tick();
        h.check("UHID 失败 → degraded", "PAD_DEGRADED".equals(r4.engine.state()));
        r4.writers.failStart = false;
        r4.clock.advance(2000);
        r4.tick();
        h.check("UHID 恢复成功且 reader ready → degraded 清除",
                "RUNNING".equals(r4.engine.state()) && !r4.engine.snapshot().slots.get(0).degraded);
    }

    static void manualAmbiguous() {
        h.section("C03/C17/C18 ambiguous 手动分配 + 交换/清空/持久化");
        Rig r = new Rig();
        PadDevice a = Fakes.pad("Same Pad", "/dev/input/event8", "", "", 0x1234, 0x5678, true);
        PadDevice b = Fakes.pad("Same Pad", "/dev/input/event9", "", "", 0x1234, 0x5678, true);
        a.ambiguous = true;
        b.ambiguous = true;
        r.discovery.pads.add(a);
        r.discovery.pads.add(b);
        r.startEnabled();
        r.tick();
        h.check("同型号无 uniq：第一把进 P1，第二把未分配", r.engine.slotDevice(1) != null
                && r.engine.slotDevice(2) == null && r.engine.unassignedDevices().size() == 1);
        h.check("只创建 1 个虚拟柄", r.writers.created.size() == 1);
        h.check("未分配项包含 ambiguous 标记", !r.engine.snapshot().unassigned.isEmpty()
                && r.engine.snapshot().unassigned.get(0).contains("同型号"),
                r.engine.snapshot().unassigned.toString());
        r.engine.assignDeviceToSlot(2, "/dev/input/event9");
        r.tick();
        h.check("手动把第二把同型号分配 P2 成功", r.engine.slotDevice(2) != null
                && r.engine.slotDevice(2).path.equals("/dev/input/event9"),
                "p2=" + (r.engine.slotDevice(2) == null ? "null" : r.engine.slotDevice(2).path)
                        + " pathCfg=" + r.config.pathForSlot(2));
        h.check("P1 保持 event8、P2 event9、两柄均 READY",
                (r.engine.slotDevice(1) != null && r.engine.slotDevice(1).path.equals("/dev/input/event8"))
                        && r.writers.forSlot(1).isOpen() && r.writers.forSlot(2).isOpen(),
                "writers=" + r.writers.created.size());
        h.check("手动分配持久化到 config", r.config.pathForSlot(2) != null
                && r.config.pathForSlot(2).equals("/dev/input/event9"));
        r.engine.swapSlots();
        r.tick();
        h.check("交换后 P1←event9 / P2←event8", r.engine.slotDevice(1).path.equals("/dev/input/event9")
                && r.engine.slotDevice(2).path.equals("/dev/input/event8"));
        h.check("交换后手动路径映射随槽交换（P2 由身份映射重建）",
                r.config.pathForSlot(1) != null && r.config.pathForSlot(1).equals("/dev/input/event9")
                        && r.config.pathForSlot(2) == null,
                "p1=" + r.config.pathForSlot(1) + " p2=" + r.config.pathForSlot(2));
        r.engine.clearMapping(2);
        r.tick();
        h.check("清空 P2 后只保留 P1 虚拟柄", r.engine.slotDevice(2) == null && r.writers.created.size() >= 2
                && !r.engine.snapshot().slots.get(1).virtualReady);
        GamepadConfig reloaded = new GamepadConfig(r.prefs);
        h.check("清空映射持久化", reloaded.pathForSlot(2) == null && reloaded.identityForSlot(2) == null);
    }

    // ---- 工具
    static byte[] lastFrame(Fakes.FakeWriter w) {
        if (w == null) return null;
        synchronized (w.frames) {
            return w.frames.isEmpty() ? null : w.frames.get(w.frames.size() - 1);
        }
    }

    static byte[] lastClosed(Fakes.FakeWriter w) {
        if (w == null) return null;
        synchronized (w.closedFinal) {
            return w.closedFinal.isEmpty() ? null : w.closedFinal.get(w.closedFinal.size() - 1);
        }
    }

    static boolean isNeutral(byte[] f) {
        if (f == null || f.length != 18) return false;
        return f[0] == 1 && le(f, 1) == 32767 && le(f, 3) == 32767 && le(f, 5) == 32767
                && le(f, 7) == 32767 && le(f, 9) == 0 && le(f, 11) == 0
                && f[13] == 0 && f[14] == 0 && le(f, 15) == 0 && f[17] == 0;
    }

    static int le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    static String shortName(PadDevice d) {
        return d == null ? "" : d.name;
    }
}
