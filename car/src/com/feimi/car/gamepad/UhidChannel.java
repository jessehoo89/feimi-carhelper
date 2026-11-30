package com.feimi.car.gamepad;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 一个玩家槽的虚拟手柄通道：启动自研 helper → 等 READY → 每 30ms 投递 18 字节状态帧。
 *
 * <p>关闭路径必须"先中性帧、再关流"：helper 收到 EOF 会销毁 UHID，系统不会留下幽灵设备。
 * 错误路径（ERR/无 READY/通道断开）只影响本槽。
 */
public final class UhidChannel {

    public enum Status {NEW, STARTING, READY, ERROR, CLOSED}

    private final int slot;
    private final String helperPath;
    private final String token;
    private final PadChannels.WriterFactory factory;
    private final PadState state;
    private final GamepadLog log;
    private final long readyTimeoutMs;

    private volatile Status status = Status.NEW;
    private volatile String detail = "";
    private PadChannels.StreamWriter writer;
    private final StringBuilder banner = new StringBuilder();
    private final Object bannerLock = new Object();
    private CountDownLatch readyLatch = new CountDownLatch(1);
    private volatile boolean closing = false;

    public UhidChannel(int slot, String helperPath, String token,
                       PadChannels.WriterFactory factory, PadState state, GamepadLog log) {
        this(slot, helperPath, token, factory, state, log, 3000);
    }

    public UhidChannel(int slot, String helperPath, String token,
                       PadChannels.WriterFactory factory, PadState state, GamepadLog log,
                       long readyTimeoutMs) {
        this.slot = slot;
        this.helperPath = helperPath;
        this.token = token;
        this.factory = factory;
        this.state = state;
        this.log = log;
        this.readyTimeoutMs = Math.max(500, readyTimeoutMs);
    }

    public int slot() { return slot; }

    public Status status() { return status; }

    public String detail() { return detail; }

    public boolean isReady() { return status == Status.READY; }

    public int framesSent() {
        PadChannels.StreamWriter w = writer;
        return w == null ? 0 : w.framesSent();
    }

    /** 启动并等待 helper 的 READY/ERR；返回是否就绪。 */
    public synchronized boolean start() {
        if (status != Status.NEW) return status == Status.READY;
        status = Status.STARTING;
        readyLatch = new CountDownLatch(1);
        try {
            writer = factory.openWriter(slot, helperPath, token);
            if (writer == null) {
                fail("WriterFactory 返回 null");
                return false;
            }
            writer.start(new PadChannels.Listener() {
                public void onData(byte[] data) {
                    onBanner(data);
                }

                public void onClosed(String reason) {
                    if (closing) return;
                    fail("helper 通道关闭: " + reason);
                }
            });
        } catch (Throwable t) {
            fail("启动 helper 失败: " + t);
            return false;
        }
        try {
            if (!readyLatch.await(readyTimeoutMs, TimeUnit.MILLISECONDS)) {
                fail("等待 READY 超时(" + readyTimeoutMs + "ms)");
                return false;
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            fail("等待 READY 被中断");
            return false;
        }
        if (status == Status.READY) {
            // 创建成功后先送一帧中性状态，避免系统枚举出"上次残留的按住状态"
            writer.offer(PadState.neutralFrame());
            if (log != null) log.add("P" + slot + " UHID 就绪，已发中性帧");
            return true;
        }
        return false;
    }

    private void fail(String why) {
        if (status == Status.CLOSED) return;
        status = Status.ERROR;
        detail = why;
        if (log != null) log.add("P" + slot + " UHID 错误: " + why);
        readyLatch.countDown();
    }

    private void onBanner(byte[] data) {
        String s;
        try {
            s = new String(data, "UTF-8");
        } catch (Throwable t) {
            return;
        }
        synchronized (bannerLock) {
            banner.append(s);
            String all = banner.toString();
            int nl;
            while ((nl = all.indexOf('\n')) >= 0) {
                String line = all.substring(0, nl).trim();
                all = all.substring(nl + 1);
                handleBannerLine(line);
            }
            if (all.length() > 4096) all = all.substring(all.length() - 1024);
            banner.setLength(0);
            banner.append(all);
        }
    }

    private void handleBannerLine(String line) {
        if (line.isEmpty()) return;
        if (line.startsWith("READY")) {
            if (status == Status.STARTING) {
                status = Status.READY;
                detail = line;
                readyLatch.countDown();
            }
        } else if (line.startsWith("ERR")) {
            fail(line);
        } else if (line.startsWith("BYE")) {
            if (status == Status.READY && !closing) {
                fail("helper 已退出(BYE)");
            }
        } else if (log != null) {
            log.add("P" + slot + " helper: " + line);
        }
    }

    /** 引擎 30ms tick：仅在 READY 时投递最新全量状态；信箱由 AdbStream 限深。 */
    public void tick() {
        PadChannels.StreamWriter w = writer;
        if (status != Status.READY || w == null) return;
        w.offer(state.frame18());
    }

    /** 立刻释放全部按键并送中性帧（目标失焦/关闭的第一步）。 */
    public void neutralize() {
        state.releaseAll();
        PadChannels.StreamWriter w = writer;
        if (w != null) w.offer(PadState.neutralFrame());
    }

    /** 关闭：中性帧 + 关闭流（helper 收 EOF → BYE → 销毁 UHID）。 */
    public synchronized void close() {
        if (status == Status.CLOSED) return;
        closing = true;
        neutralize();
        PadChannels.StreamWriter w = writer;
        if (w != null) {
            w.close(PadState.neutralFrame(), "引擎关闭 P" + slot);
        }
        status = Status.CLOSED;
        if (log != null) log.add("P" + slot + " UHID 已关闭");
        readyLatch.countDown();
    }
}
