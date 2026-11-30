package com.feimi.car.gamepad;

/**
 * OwnerLock 的引擎门控：staleMs 30s，但每 5s 续租并检查；失败立即让引擎安全停机。
 * 锁路径必须是跨用户空间全局路径（不含 u<uid>）。
 */
public final class OwnerLockGate implements LockGate {

    private final OwnerLock lock;
    private final String token;
    private final long renewMs;
    private final TargetGate.Clock clock;
    private boolean held;
    private long lastRenewAt;
    private String reason = "";

    public OwnerLockGate(OwnerLock lock, String token, long renewMs, TargetGate.Clock clock) {
        this.lock = lock;
        this.token = token;
        this.renewMs = Math.max(500, renewMs);
        this.clock = clock;
    }

    public synchronized boolean ensure() {
        if (held) return true;
        long now = clock.nowMs();
        OwnerLock.Result r = lock.acquire(token, now);
        held = r.acquired;
        if (held) {
            lastRenewAt = now;
            reason = "";
        } else {
            reason = "全局 owner lock 获取失败: " + r.reason + " (owner=" + r.currentOwner + ")";
        }
        return held;
    }

    public synchronized boolean check() {
        if (!held) return ensure();
        long now = clock.nowMs();
        if (now - lastRenewAt < renewMs) return true;
        OwnerLock.Result r = lock.acquire(token, now);
        if (!r.acquired) {
            held = false;
            reason = "全局 owner lock 续租失败: " + r.reason + " (owner=" + r.currentOwner + ")";
            return false;
        }
        lastRenewAt = now;
        return true;
    }

    public synchronized void release() {
        if (held) {
            try { lock.release(token); } catch (Throwable ignored) { }
        }
        held = false;
    }

    public synchronized String reason() { return reason; }

    public synchronized boolean held() { return held; }
}
