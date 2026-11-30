package com.feimi.car.gamepad;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 目标 App 前台门控（fail-closed）。
 *
 * <p>规则：未选择目标 / 顶层无法判定 → 绝不注入；目标失焦进入 3 秒宽限（容忍通知/音量层短暂夺焦），
 * 宽限内回来继续，超时按非目标处理（停读、中性帧、销毁虚拟柄）。纯 JVM 可测（Clock/TopPkgSource 注入）。
 */
public final class TargetGate {

    public interface Clock {
        long nowMs();
    }

    public interface TopPkgSource {
        /** 当前顶层包名；无法判定返回 null（不是猜一个值）。 */
        String topPkg();
    }

    public enum State {TARGET, GRACE, NOT_TARGET, UNKNOWN}

    private final TopPkgSource source;
    private final Clock clock;
    private final long graceMs;
    private Set<String> targets = new LinkedHashSet<String>();
    private long lastTargetAt = Long.MIN_VALUE;
    private State state = State.NOT_TARGET;
    private String lastTop;

    public TargetGate(TopPkgSource source, Clock clock, long graceMs) {
        this.source = source;
        this.clock = clock;
        this.graceMs = Math.max(0, graceMs);
    }

    public synchronized void setTargets(Set<String> t) {
        LinkedHashSet<String> n = new LinkedHashSet<String>();
        if (t != null) for (String s : t) if (s != null && s.trim().length() > 0) n.add(s.trim());
        targets = n;
        if (targets.isEmpty()) state = State.NOT_TARGET;
    }

    public synchronized Set<String> targets() {
        return Collections.unmodifiableSet(targets);
    }

    public synchronized State evaluate() {
        long now = clock.nowMs();
        if (targets.isEmpty()) {
            state = State.NOT_TARGET;
            lastTop = null;
            return state;
        }
        String top;
        try {
            top = source.topPkg();
        } catch (Throwable t) {
            top = null;
        }
        lastTop = top;
        if (top == null || top.trim().length() == 0) {
            state = State.UNKNOWN;   // 无法判定 → 按非目标处理
            return state;
        }
        if (targets.contains(top)) {
            lastTargetAt = now;
            state = State.TARGET;
            return state;
        }
        if (lastTargetAt != Long.MIN_VALUE && now - lastTargetAt <= graceMs) {
            state = State.GRACE;
            return state;
        }
        state = State.NOT_TARGET;
        return state;
    }

    public synchronized State state() { return state; }

    public synchronized String lastTopPkg() { return lastTop; }

    /** 目标不在前台/未知时，引擎必须按不安全处理。 */
    public synchronized boolean isInjectionAllowed() {
        return state == State.TARGET;
    }

    public synchronized void reset() {
        lastTargetAt = Long.MIN_VALUE;
        state = State.NOT_TARGET;
        lastTop = null;
    }
}
