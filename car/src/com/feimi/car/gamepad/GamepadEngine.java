package com.feimi.car.gamepad;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 多手柄状态机（2 槽 MVP）。
 *
 * <p>不变量：
 * <ul>
 *   <li>最多 2 个槽、2 个虚拟柄；第 3 把起只显示未分配；</li>
 *   <li>目标未选择/非前台/无法判定 → 停读、立即中性帧；3s 宽限后销毁虚拟柄（fail-closed）；</li>
 *   <li>任一通道故障只影响本槽；断流先 releaseAll，再销毁本槽虚拟柄；</li>
 *   <li>原子交换：先释放两路并关闭两个虚拟柄，再按新映射重建。</li>
 * </ul>
 * 纯 JVM 可测：ADB/发现/时钟/门控全部经 Deps 注入。
 */
public final class GamepadEngine {

    public static final int MAX_SLOTS = 2;
    public static final long RESERVE_AFTER_LOST_MS = 30000;
    public static final long RETRY_DELAY_MS = 2000;

    public static final class Deps {
        public GamepadConfig config;
        public GamepadLog log;
        public TargetGate gate;
        public Discovery discovery;
        public PadChannels.ReaderFactory readers;
        public PadChannels.WriterFactory writers;
        public SessionPort session;
        public NativeBinDeployer deployer;
        public TargetGate.Clock clock;
        public String abi = "arm64-v8a";
        public boolean abiSupported = true;
        public String token = "00000000000000000000000000000000";
        public long scanIntervalMs = 2000;
        public LockGate lockGate;   // null = 不启用锁门控（仅测试/无服务场景）
    }

    private static final class Slot {
        final int index;
        PadDevice device;
        PadState state = new PadState();
        InputEventCodec codec = new InputEventCodec();
        PadChannels.StreamReader reader;
        UhidChannel uhid;
        volatile boolean readerIntentional;
        boolean degraded;
        String degradeReason = "";
        long lastEventAt;
        long nextRetryAt;
        long missingSince;
        long reservedUntil;

        Slot(int index) { this.index = index; }
    }

    private final Deps deps;
    private final Object lock = new Object();
    private final Slot[] slots = new Slot[]{new Slot(1), new Slot(2)};
    private final List<PadDevice> unassigned = new ArrayList<PadDevice>();

    private volatile boolean started;
    private volatile String state = "OFF";
    private volatile String reason = "";
    private boolean authChecked;
    private boolean authOk;
    private SessionPort.AuthInfo authInfo;
    private long nextAuthTryAt;
    private long lastScanAt = Long.MIN_VALUE;
    private boolean forceScan = true;
    private boolean lockEnsured;
    private long lastTickAt;
    private NativeBinDeployer.Deployed helper;
    private String gateState = "NOT_TARGET";
    private String topPkg = "";
    private volatile String externalBlock = null;

    public GamepadEngine(Deps deps) {
        this.deps = deps;
        if (deps.gate != null) deps.gate.setTargets(deps.config.targets());
    }

    public void start() {
        synchronized (lock) {
            started = true;
            authChecked = false;
            authOk = false;
            forceScan = true;
            lastScanAt = Long.MIN_VALUE;
            state = deps.config.enabled() ? "AUTH_CHECK" : "OFF";
            reason = "";
            if (deps.log != null) deps.log.add("引擎启动，开关=" + deps.config.enabled());
        }
    }

    public void stop() {
        synchronized (lock) {
            stopAllRuntime("引擎停止");
            for (Slot s : slots) {
                s.device = null;
                s.missingSince = 0;
                s.reservedUntil = 0;
            }
            unassigned.clear();
            if (deps.lockGate != null) {
                deps.lockGate.release();
                lockEnsured = false;
            }
            if (deps.session != null) deps.session.closeAll();
            started = false;
            state = "OFF";
            reason = "";
            if (deps.log != null) deps.log.add("引擎停止");
        }
    }

    public void setEnabled(boolean on) {
        synchronized (lock) {
            deps.config.setEnabled(on);
            if (on) {
                started = true;
                forceScan = true;
                authChecked = false;
                state = "AUTH_CHECK";
                if (deps.log != null) deps.log.add("用户开启多手柄接入");
            } else {
                stopAllRuntime("用户关闭");
                if (deps.lockGate != null) {
                    deps.lockGate.release();
                    lockEnsured = false;
                }
                state = "OFF";
                reason = "";
                if (deps.log != null) deps.log.add("用户关闭多手柄接入");
            }
        }
    }

    public void setTargets(Set<String> targets) {
        synchronized (lock) {
            deps.config.setTargets(targets);
            deps.gate.setTargets(deps.config.targets());
            if (deps.config.targets().isEmpty()) {
                suspendInput(true);
                state = "TARGET_LOST";
                reason = "未选择目标 App，功能保持关闭";
                if (deps.log != null) deps.log.add("目标清空：注入已停止（fail-closed）");
            } else if (deps.log != null) {
                deps.log.add("目标更新: " + deps.config.targets());
            }
        }
    }

    /** 服务层发现无法获得 owner lock（另一用户空间已在跑）时阻断本引擎，避免重复虚拟柄。 */
    public void setExternalBlock(String why) {
        synchronized (lock) {
            externalBlock = why == null ? "" : why;
            stopAllRuntime("外部阻断: " + externalBlock);
            state = "ERROR";
            reason = externalBlock;
            if (deps.log != null) deps.log.add("外部阻断: " + externalBlock);
        }
    }

    public void clearExternalBlock() {
        synchronized (lock) {
            externalBlock = null;
        }
    }

    public void rescan() {
        synchronized (lock) {
            forceScan = true;
        }
    }

    public void swapSlots() {
        synchronized (lock) {
            stopAllRuntime("交换 P1/P2");
            deps.config.swapIdentities();
            slots[0].device = null;
            slots[1].device = null;
            forceScan = true;
            lastScanAt = Long.MIN_VALUE;
            state = "SUSPENDED";
            reason = "已交换 P1/P2，等待重建";
            if (deps.log != null) deps.log.add("交换 P1/P2：两路已释放并关闭虚拟柄，按新映射重建");
        }
    }

    public void assignIdentity(int slot, String identity) {
        synchronized (lock) {
            if (slot != 1 && slot != 2) return;
            deps.config.assignIdentity(slot, identity);
            Slot s = slots[slot - 1];
            closeSlotRuntime(s, true, "手动重分配");
            s.device = null;
            forceScan = true;
            lastScanAt = Long.MIN_VALUE;
            if (deps.log != null) deps.log.add("手动分配 P" + slot + " ← " + identity);
        }
    }

    public void clearMapping(int slot) {
        synchronized (lock) {
            deps.config.clearMapping(slot);
            if (slot == 1 || slot == 2) {
                Slot s = slots[slot - 1];
                closeSlotRuntime(s, true, "清空映射");
                s.device = null;
            }
            forceScan = true;
        }
    }

    /** 300ms 主状态机 tick。 */
    public void tick() {
        synchronized (lock) {
            if (!started) return;
            long now = deps.clock.nowMs();
            lastTickAt = now;

            if (!deps.config.enabled()) {
                if (!"OFF".equals(state)) {
                    stopAllRuntime("用户关闭");
                    state = "OFF";
                    reason = "";
                }
                return;
            }
            if (externalBlock != null) {
                stopAllRuntime("外部阻断");
                state = "ERROR";
                reason = externalBlock;
                return;
            }
            if (!deps.abiSupported) {
                stopAllRuntime("ABI 不支持");
                state = "ERROR";
                reason = "不支持当前 ABI（" + deps.abi + "），需要 arm64-v8a";
                return;
            }
            if (!authOk) {
                if (!authChecked || now >= nextAuthTryAt) {
                    state = "AUTH_CHECK";
                    authInfo = deps.session.ensureAuthorized();
                    authChecked = true;
                    authOk = authInfo != null && authInfo.ok;
                    if (!authOk) {
                        state = "AUTH_FAILED";
                        reason = authInfo == null ? "授权检查失败" : authInfo.message;
                        nextAuthTryAt = now + 15000;
                        if (deps.log != null) deps.log.add("ADB 授权失败: " + reason + "（15s 后重试一次）");
                    }
                }
                if (!authOk) {
                    state = "AUTH_FAILED";
                    return;
                }
            }

            // 授权完成后、任何扫描/部署/读取/虚拟柄之前，必须持有全局 owner 锁；
            // 之后每个 tick 检查并按续租周期续租，失败立即中性清理并停机。
            if (deps.lockGate != null) {
                if (!lockEnsured) {
                    if (!deps.lockGate.ensure()) {
                        stopAllRuntime("owner lock 获取失败");
                        state = "ERROR";
                        reason = deps.lockGate.reason();
                        return;
                    }
                    lockEnsured = true;
                }
                if (!deps.lockGate.check()) {
                    lockEnsured = false;
                    stopAllRuntime("owner lock 续租失败");
                    state = "ERROR";
                    reason = deps.lockGate.reason();
                    return;
                }
            }

            if (forceScan || now - lastScanAt >= deps.scanIntervalMs) {
                scan(now);
                forceScan = false;
                lastScanAt = now;
            }

            gateState = deps.gate.evaluate().name();
            topPkg = deps.gate.lastTopPkg() == null ? "" : deps.gate.lastTopPkg();
            TargetGate.State gs = deps.gate.state();
            if (gs != TargetGate.State.TARGET) {
                suspendInput(gs != TargetGate.State.GRACE);
                state = gs == TargetGate.State.GRACE ? "SUSPENDED" : "TARGET_LOST";
                reason = gs == TargetGate.State.UNKNOWN ? "无法判定前台，按非目标处理"
                        : gs == TargetGate.State.GRACE ? "目标暂时失焦（宽限中）"
                        : (deps.config.targets().isEmpty() ? "未选择目标 App" : "目标不在前台");
                return;
            }

            if (helper == null) {
                try {
                    helper = deps.deployer.ensure();
                } catch (Throwable t) {
                    state = "ERROR";
                    reason = "helper 部署失败: " + LocalAdbSession.oneLine(t.getMessage());
                    if (deps.log != null) deps.log.add(reason);
                    return;
                }
            }

            boolean anyDegraded = false;
            boolean anyRunning = false;
            for (Slot s : slots) {
                if (s.device == null) continue;
                if (s.degraded && now < s.nextRetryAt) { anyDegraded = true; continue; }
                ensureSlotRunning(s, now);
                if (s.degraded) anyDegraded = true;
                if (s.uhid != null && s.uhid.isReady()) anyRunning = true;
                if (s.uhid != null && s.uhid.status() == UhidChannel.Status.ERROR) {
                    degrade(s, "虚拟柄错误: " + s.uhid.detail());
                    anyDegraded = true;
                }
            }
            if (anyDegraded) {
                state = "PAD_DEGRADED";
                StringBuilder sb = new StringBuilder();
                for (Slot s : slots) if (s.degraded) sb.append("P").append(s.index).append(":").append(s.degradeReason).append(" ");
                reason = sb.toString().trim();
            } else if (anyRunning) {
                state = "RUNNING";
                int n = (slots[0].uhid != null && slots[0].uhid.isReady() ? 1 : 0)
                        + (slots[1].uhid != null && slots[1].uhid.isReady() ? 1 : 0);
                reason = "已注入 " + n + " 个虚拟手柄";
            } else {
                state = "ARMED";
                reason = "等待手柄";
            }
        }
    }

    /** 30ms tick：只投递状态帧，不碰 socket（单 I/O worker 约束见 AdbStream）。 */
    public void tickUhids() {
        Slot[] snap;
        synchronized (lock) {
            snap = new Slot[]{slots[0], slots[1]};
        }
        for (Slot s : snap) {
            UhidChannel u = s.uhid;
            if (u != null) u.tick();
        }
    }

    // ------------------------------------------------------------------ 扫描/槽位

    private void scan(long now) {
        PadDiscovery.Result res;
        try {
            res = deps.discovery.scan();
        } catch (Throwable t) {
            if (deps.log != null) deps.log.add("扫描手柄失败: " + LocalAdbSession.oneLine(t.getMessage()));
            return;
        }
        List<PadDevice> devices = res == null ? new ArrayList<PadDevice>() : res.pads;
        Set<String> present = new LinkedHashSet<String>();
        for (PadDevice d : devices) present.add(d.identity());

        for (Slot s : slots) {
            if (s.device == null) continue;
            if (!present.contains(s.device.identity())) {
                closeSlotRuntime(s, true, "设备断开");
                s.device = null;
                s.missingSince = now;
                s.reservedUntil = deps.config.identityForSlot(s.index) == null ? 0 : now + RESERVE_AFTER_LOST_MS;
                if (deps.log != null) deps.log.add("P" + s.index + " 设备断开，保留槽位偏好 "
                        + (s.reservedUntil > now ? "30s" : "无"));
            }
        }

        // 同一身份换了 event 节点：重启该槽通道，保持槽位
        for (Slot s : slots) {
            if (s.device == null) continue;
            for (PadDevice d : devices) {
                if (s.device.identity().equals(d.identity()) && !s.device.path.equals(d.path)
                        && !s.device.ambiguous && !d.ambiguous) {
                    closeSlotRuntime(s, true, "设备节点变化");
                    assign(s, d);
                    if (deps.log != null) deps.log.add("P" + s.index + " 路径变化 → " + d.shortPath());
                    break;
                }
            }
        }

        unassigned.clear();
        for (PadDevice d : devices) {
            String id = d.identity();

            // 0) 同路径已在槽中：无需处理
            Slot samePath = null;
            for (Slot s : slots) {
                if (s.device != null && s.device.path.equals(d.path)) samePath = s;
            }
            if (samePath != null) continue;

            // 1) 手动路径绑定优先（ambiguous 同型号第二柄必须走这里）
            int manual = deps.config.slotForPath(d.path);
            if (manual > 0) {
                Slot s = slots[manual - 1];
                if (s.device == null) {
                    assign(s, d);
                } else {
                    unassigned.add(d);
                }
                continue;
            }

            // 2) 同身份已在另一槽（典型：同型号无 uniq 的第二把）→ 不自动抢槽
            Slot sameId = null;
            for (Slot s : slots) {
                if (s.device != null && s.device.identity().equals(id)) sameId = s;
            }
            if (sameId != null) {
                unassigned.add(d);
                continue;
            }

            int pref = deps.config.slotForIdentity(id);
            Slot target = null;
            if (pref > 0) {
                Slot s = slots[pref - 1];
                if (s.device == null && deps.config.pathForSlot(pref) == null
                        && (s.reservedUntil <= now
                        || deps.config.identityForSlot(pref) == null
                        || deps.config.identityForSlot(pref).equals(id))) {
                    target = s;
                }
            } else {
                for (Slot s : slots) {
                    if (s.device == null && deps.config.pathForSlot(s.index) == null
                            && s.reservedUntil <= now) { target = s; break; }
                }
            }
            if (target == null) {
                unassigned.add(d);
                continue;
            }
            assign(target, d);
            if (target.index != pref && pref == 0) deps.config.assignIdentity(target.index, id);
        }
        if (deps.log != null) {
            StringBuilder sb = new StringBuilder("扫描: 实体=" + devices.size()
                    + " 去重=" + (res == null ? 0 : res.duplicates.size())
                    + " 排除=" + (res == null ? 0 : res.excluded.size()));
            for (Slot s : slots) sb.append(" P").append(s.index).append("=")
                    .append(s.device == null ? "-" : s.device.shortPath());
            if (!unassigned.isEmpty()) sb.append(" 未分配=").append(unassigned.size());
            deps.log.add(sb.toString());
        }
    }

    private void assign(Slot s, PadDevice d) {
        if (s.device != null && !s.device.identity().equals(d.identity())) {
            closeSlotRuntime(s, true, "换设备");
        }
        s.device = d;
        s.state = new PadState();
        s.codec = new InputEventCodec();
        for (java.util.Map.Entry<Integer, int[]> e : d.axisRanges.entrySet()) {
            s.state.setAxisRange(e.getKey(), e.getValue()[0], e.getValue()[1]);
        }
        s.degraded = false;
        s.degradeReason = "";
        s.nextRetryAt = 0;
        s.reservedUntil = 0;
        s.lastEventAt = 0;
        if (deps.log != null) deps.log.add("P" + s.index + " ← " + d.label() + " " + d.shortPath()
                + " vid=0x" + String.format(java.util.Locale.US, "%04x", d.vendor)
                + " pid=0x" + String.format(java.util.Locale.US, "%04x", d.product)
                + (d.ambiguous ? "（ambiguous）" : ""));
    }

    private void ensureSlotRunning(final Slot s, long now) {
        if (s.device == null) return;
        if (s.reader == null) {
            try {
                s.readerIntentional = false;
                s.reader = deps.readers.openReader(s.device.path);
                s.reader.start(new PadChannels.Listener() {
                    public void onData(byte[] data) {
                        onReaderData(s, data);
                    }

                    public void onClosed(String why) {
                        if (!s.readerIntentional) degradeAsync(s, "读取流断开: " + why);
                    }
                });
                if (deps.log != null) deps.log.add("P" + s.index + " 读取流已建立 " + s.device.shortPath());
            } catch (Throwable t) {
                degrade(s, "打开读取流失败: " + LocalAdbSession.oneLine(t.getMessage()));
                return;
            }
        }
        if (s.uhid == null) {
            if (helper == null) return;
            s.uhid = new UhidChannel(s.index, helper.path, deps.token, deps.writers, s.state, deps.log);
            if (!s.uhid.start()) {
                String why = s.uhid.detail();
                s.uhid.close();
                s.uhid = null;
                deps.deployer.clearCache();   // D03：启动失败使缓存失效，下次重部署
                degrade(s, "虚拟柄启动失败: " + why);
            }
        }
        // 只有 reader 与 UHID 均 ready 才清除降级；部分恢复继续保留 degraded
        if (s.reader != null && s.reader.isOpen() && s.uhid != null && s.uhid.isReady()) {
            if (s.degraded) {
                s.degraded = false;
                s.degradeReason = "";
                if (deps.log != null) deps.log.add("P" + s.index + " 降级恢复：reader+UHID 均 ready");
            }
        }
    }

    private void onReaderData(Slot s, byte[] data) {
        synchronized (lock) {
            if (s.device == null) return;
            final long now = deps.clock.nowMs();
            s.codec.feed(data, data.length, new InputEventCodec.Sink() {
                public void onEvent(InputEventCodec.Event e) {
                    if (e.type == InputEventCodec.EV_SYN && e.code == InputEventCodec.SYN_DROPPED) {
                        s.state.releaseAll();
                        if (s.uhid != null) s.uhid.neutralize();
                        if (deps.log != null) deps.log.add("P" + s.index + " SYN_DROPPED：已释放全部按键并送中性帧");
                        return;
                    }
                    s.state.apply(e);
                    s.lastEventAt = now;
                }
            });
        }
    }

    private void degradeAsync(final Slot s, final String why) {
        synchronized (lock) {
            degrade(s, why);
        }
    }

    private void degrade(Slot s, String why) {
        if (s.device == null) return;
        s.degraded = true;
        s.degradeReason = why;
        s.nextRetryAt = deps.clock.nowMs() + RETRY_DELAY_MS;
        closeSlotRuntime(s, true, why);
        s.state.releaseAll();
        if (deps.log != null) deps.log.add("P" + s.index + " 降级: " + why);
    }

    private void closeSlotRuntime(Slot s, boolean destroyUhid, String why) {
        s.readerIntentional = true;
        PadChannels.StreamReader r = s.reader;
        s.reader = null;
        if (r != null) {
            try { r.close(why); } catch (Throwable ignored) { }
        }
        s.state.releaseAll();
        UhidChannel u = s.uhid;
        if (u != null) {
            try { u.neutralize(); } catch (Throwable ignored) { }
            if (destroyUhid) {
                s.uhid = null;
                try { u.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private void suspendInput(boolean destroy) {
        for (Slot s : slots) {
            if (s.reader != null) {
                s.readerIntentional = true;
                try { s.reader.close("目标门控暂停"); } catch (Throwable ignored) { }
                s.reader = null;
            }
            s.state.releaseAll();
            UhidChannel u = s.uhid;
            if (u != null) {
                u.neutralize();
                if (destroy) {
                    s.uhid = null;
                    u.close();
                }
            }
        }
    }

    private void stopAllRuntime(String why) {
        for (Slot s : slots) {
            closeSlotRuntime(s, true, why);
        }
        unassigned.clear();
    }

    // ------------------------------------------------------------------ 快照

    public String state() { return state; }

    public String reason() { return reason; }

    public synchronized GamepadStatus snapshot() {
        List<GamepadStatus.SlotStatus> ss = new ArrayList<GamepadStatus.SlotStatus>();
        long now = deps.clock.nowMs();
        for (Slot s : slots) {
            ss.add(new GamepadStatus.SlotStatus(
                    s.index,
                    s.device == null ? "" : s.device.label(),
                    s.device == null ? "" : s.device.path,
                    s.device == null ? "" : s.device.identity(),
                    s.reader != null && s.reader.isOpen(),
                    s.uhid != null && s.uhid.isReady(),
                    s.uhid == null ? 0 : s.uhid.framesSent(),
                    s.lastEventAt == 0 ? -1 : Math.max(0, now - s.lastEventAt),
                    s.degraded,
                    s.degradeReason));
        }
        List<SessionPort.ChannelInfo> chs;
        try {
            chs = deps.session.channels();
        } catch (Throwable t) {
            chs = new ArrayList<SessionPort.ChannelInfo>();
        }
        return new GamepadStatus(state, reason, deps.config.enabled(),
                deps.abiSupported, deps.abi,
                authInfo == null ? "未检查" : authInfo.message,
                authInfo == null || authInfo.port < 0 ? "" : String.valueOf(authInfo.port),
                helper == null ? "" : helper.path,
                helper == null ? "" : helper.sha256,
                gateState, topPkg,
                new ArrayList<String>(deps.config.targets()),
                ss, new ArrayList<PadDevice>(unassigned), chs,
                deps.log == null ? "" : deps.log.tailText(60),
                now);
    }

    public long lastTickAt() { return lastTickAt; }

    public PadState slotState(int slot) {
        synchronized (lock) {
            return (slot == 1 || slot == 2) ? slots[slot - 1].state : null;
        }
    }

    public PadDevice slotDevice(int slot) {
        synchronized (lock) {
            return (slot == 1 || slot == 2) ? slots[slot - 1].device : null;
        }
    }

    public List<String> unassigned() {
        synchronized (lock) {
            List<String> out = new ArrayList<String>();
            for (PadDevice d : unassigned) out.add(d.label() + " · " + d.shortPath()
                    + (d.ambiguous ? "（同型号需手动分配）" : ""));
            return out;
        }
    }

    public List<PadDevice> unassignedDevices() {
        synchronized (lock) { return new ArrayList<PadDevice>(unassigned); }
    }

    /** UI 手动把某台未分配设备（按 event 节点）绑定到槽；同型号无 uniq 第二柄用这个。 */
    public void assignDeviceToSlot(int slot, String eventPath) {
        synchronized (lock) {
            if (slot != 1 && slot != 2 || eventPath == null || eventPath.length() == 0) return;
            PadDevice found = null;
            for (PadDevice d : unassigned) if (d.path.equals(eventPath)) found = d;
            if (found == null) {
                if (deps.log != null) deps.log.add("手动分配失败：未分配列表中无 " + eventPath);
                return;
            }
            deps.config.assignPath(slot, eventPath);
            Slot s = slots[slot - 1];
            closeSlotRuntime(s, true, "手动分配 P" + slot);
            s.device = null;
            forceScan = true;
            lastScanAt = Long.MIN_VALUE;
            if (deps.log != null) deps.log.add("手动分配 P" + slot + " ← " + found.shortPath()
                    + (found.ambiguous ? "（ambiguous）" : ""));
        }
    }

    public TargetGate gate() { return deps.gate; }
}
