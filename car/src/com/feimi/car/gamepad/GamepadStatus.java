package com.feimi.car.gamepad;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 引擎状态快照（UI 只读这个，不碰 Engine 内部字段）。 */
public final class GamepadStatus {

    public static final class SlotStatus {
        public final int slot;
        public final String deviceName;
        public final String eventPath;
        public final String identity;
        public final boolean readerOpen;
        public final boolean virtualReady;
        public final int framesSent;
        public final long lastEventAgeMs;
        public final boolean degraded;
        public final String reason;

        public SlotStatus(int slot, String deviceName, String eventPath, String identity,
                          boolean readerOpen, boolean virtualReady, int framesSent,
                          long lastEventAgeMs, boolean degraded, String reason) {
            this.slot = slot;
            this.deviceName = deviceName == null ? "" : deviceName;
            this.eventPath = eventPath == null ? "" : eventPath;
            this.identity = identity == null ? "" : identity;
            this.readerOpen = readerOpen;
            this.virtualReady = virtualReady;
            this.framesSent = framesSent;
            this.lastEventAgeMs = lastEventAgeMs;
            this.degraded = degraded;
            this.reason = reason == null ? "" : reason;
        }

        public String cardText() {
            if (eventPath.length() == 0) return "P" + slot + "：未分配";
            return "P" + slot + "：" + deviceName + " · " + shortPath(eventPath)
                    + (virtualReady ? " · 虚拟柄就绪" : readerOpen ? " · 读取中" : " · 未运行")
                    + (degraded ? " · 降级: " + reason : "")
                    + " · 最近事件 " + lastEventAgeMs + "ms 前";
        }

        private static String shortPath(String p) {
            int i = p.lastIndexOf('/');
            return i >= 0 ? p.substring(i + 1) : p;
        }
    }

    public final String state;
    public final String reason;
    public final boolean enabled;
    public final boolean abiSupported;
    public final String abi;
    public final String authMessage;
    public final String adbPort;
    public final String helperPath;
    public final String helperSha;
    public final String gateState;
    public final String topPkg;
    public final List<String> targets;
    public final List<SlotStatus> slots;
    public final List<String> unassigned;
    public final List<PadDevice> unassignedDevices;
    public final List<SessionPort.ChannelInfo> channels;
    public final String logTail;
    public final long updatedAtMs;

    public GamepadStatus(String state, String reason, boolean enabled, boolean abiSupported, String abi,
                         String authMessage, String adbPort, String helperPath, String helperSha,
                         String gateState, String topPkg, List<String> targets,
                         List<SlotStatus> slots, List<PadDevice> unassignedDevices,
                         List<SessionPort.ChannelInfo> channels, String logTail, long updatedAtMs) {
        this.state = state == null ? "OFF" : state;
        this.reason = reason == null ? "" : reason;
        this.enabled = enabled;
        this.abiSupported = abiSupported;
        this.abi = abi == null ? "" : abi;
        this.authMessage = authMessage == null ? "" : authMessage;
        this.adbPort = adbPort == null ? "" : adbPort;
        this.helperPath = helperPath == null ? "" : helperPath;
        this.helperSha = helperSha == null ? "" : helperSha;
        this.gateState = gateState == null ? "" : gateState;
        this.topPkg = topPkg == null ? "" : topPkg;
        this.targets = Collections.unmodifiableList(new ArrayList<String>(targets));
        this.slots = Collections.unmodifiableList(new ArrayList<SlotStatus>(slots));
        this.unassignedDevices = Collections.unmodifiableList(new ArrayList<PadDevice>(unassignedDevices));
        List<String> labels = new ArrayList<String>();
        for (PadDevice d : unassignedDevices) {
            labels.add(d.label() + " · " + d.shortPath() + (d.ambiguous ? "（同型号需手动分配）" : ""));
        }
        this.unassigned = Collections.unmodifiableList(labels);
        this.channels = Collections.unmodifiableList(new ArrayList<SessionPort.ChannelInfo>(channels));
        this.logTail = logTail == null ? "" : logTail;
        this.updatedAtMs = updatedAtMs;
    }

    public boolean isRunning() {
        return "RUNNING".equals(state) || "PAD_DEGRADED".equals(state) || "SUSPENDED".equals(state);
    }

    public String bannerText() {
        if (!enabled) return "未启用";
        if (!abiSupported) return "不支持当前 ABI（" + abi + "）";
        if ("AUTH_CHECK".equals(state)) return "等待本机 ADB 授权";
        if ("AUTH_FAILED".equals(state)) return "ADB 授权失败：" + reason;
        if ("ERROR".equals(state)) return "错误：" + reason;
        if ("RUNNING".equals(state)) return "运行中";
        if ("PAD_DEGRADED".equals(state)) return "手柄降级：" + reason;
        if ("SUSPENDED".equals(state)) return "暂停（目标不在前台）";
        if ("TARGET_LOST".equals(state)) return "等待目标 App";
        if ("ARMED".equals(state)) return "等待手柄";
        return "未启用";
    }

    public String diagnosticText() {
        StringBuilder sb = new StringBuilder();
        sb.append("状态: ").append(state).append("  ").append(bannerText()).append('\n');
        if (reason.length() > 0) sb.append("原因: ").append(reason).append('\n');
        sb.append("开关: ").append(enabled ? "开" : "关")
                .append("  ABI: ").append(abi).append(abiSupported ? " (支持)" : " (不支持)").append('\n');
        sb.append("本机 ADB: ").append(adbPort.length() == 0 ? "未连接" : "127.0.0.1:" + adbPort)
                .append("  ").append(authMessage).append('\n');
        sb.append("目标 App: ").append(targets.isEmpty() ? "未选择" : targets.toString())
                .append("  顶层=").append(topPkg.length() == 0 ? "?" : topPkg)
                .append("  门控=").append(gateState).append('\n');
        sb.append("helper: ").append(helperPath.length() == 0 ? "未部署" : helperPath)
                .append(helperSha.length() == 0 ? "" : " sha=" + shortSha(helperSha)).append('\n');
        for (SlotStatus s : slots) sb.append(s.cardText()).append('\n');
        if (!unassigned.isEmpty()) sb.append("未分配: ").append(unassigned).append('\n');
        sb.append("通道: ").append(channels.size()).append(" 条\n");
        for (SessionPort.ChannelInfo c : channels) sb.append("  ").append(c.compact()).append('\n');
        sb.append("-- 日志 --\n").append(logTail);
        return sb.toString();
    }

    private static String shortSha(String s) {
        return s.length() > 12 ? s.substring(0, 12) : s;
    }
}
