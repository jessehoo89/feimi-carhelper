package com.feimi.common.adb;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;

/**
 * 一条常驻 ADB 服务流（长流通道）。
 *
 * <p>契约（测试计划 I1/I2）：
 * <ul>
 *   <li>一个实例只绑定一个 {@link AdbClient}（即一个 socket、一个 local-id 空间）；</li>
 *   <li><b>只有一个 I/O worker 线程</b>读写 socket。其它线程只能：
 *       writer 调 {@link #offer(byte[])} 投递"最新状态"、任意线程调 {@link #close(byte[], String)} 发停止信号；</li>
 *   <li>OKAY/WRTE/CLSE 只认本流 local id；异通道报文只计数、绝不路由（B03）；</li>
 *   <li>关闭回调恰好一次（B06），异常只影响本通道（B07）。</li>
 * </ul>
 *
 * writer 信箱容量 2：帧是全量状态，合并旧帧不会丢"按键释放"（最新帧一定携带最终状态），
 * 关闭时还会显式发一帧中性状态。
 */
public final class AdbStream {

    public interface Listener {
        /** OPEN 被服务端接受后回调（worker 线程）。 */
        void onOpen(AdbStream stream);

        /** 收到本流数据（worker 线程）。 */
        void onData(AdbStream stream, byte[] data);

        /** 流关闭，恰好一次（worker 线程）。reason 为可读原因。 */
        void onClosed(AdbStream stream, String reason);
    }

    public enum Kind {READER, WRITER}

    private final AdbClient client;
    private final String service;
    private final Kind kind;
    private final int openTimeoutMs;
    private final int mailboxLimit;
    private final ArrayDeque<byte[]> mailbox = new ArrayDeque<byte[]>();
    private final String name;

    private volatile boolean stopRequested = false;
    private volatile boolean open = false;
    private volatile boolean closedNotified = false;
    private volatile int localId = -1;
    private volatile int remoteId = -1;
    private volatile long workerThreadId = -1;
    private volatile String closeReason = "";
    private volatile byte[] finalFrame = null;

    private volatile int framesSent = 0;
    private volatile int framesCoalesced = 0;
    private volatile int foreignPackets = 0;
    private volatile long bytesIn = 0;
    private volatile long bytesOut = 0;

    private Listener listener;
    private Thread worker;
    private boolean awaitingOkay = false;

    public AdbStream(AdbClient client, String service, Kind kind) {
        this(client, service, kind, 5000, 2);
    }

    public AdbStream(AdbClient client, String service, Kind kind, int openTimeoutMs, int mailboxLimit) {
        this.client = client;
        this.service = service;
        this.kind = kind;
        this.openTimeoutMs = Math.max(500, openTimeoutMs);
        this.mailboxLimit = Math.max(1, mailboxLimit);
        this.name = "feimi-adb-" + kind.name().toLowerCase() + "-" + System.identityHashCode(this);
    }

    public void start(Listener l) {
        if (worker != null) throw new IllegalStateException("已启动");
        this.listener = l;
        worker = new Thread(new Runnable() {
            public void run() {
                AdbStream.this.run();
            }
        }, name);
        worker.setDaemon(true);
        worker.start();
    }

    public int localId() { return localId; }

    public int remoteId() { return remoteId; }

    public long workerThreadId() { return workerThreadId; }

    public long lastIoThreadId() { return client.lastIoThreadId(); }

    public int clientIdentityHash() { return client.identityHash(); }

    public int clientLocalPort() { return client.localPort(); }

    public boolean isOpen() { return open; }

    public Kind kind() { return kind; }

    public String service() { return service; }

    public int framesSent() { return framesSent; }

    public int framesCoalesced() { return framesCoalesced; }

    public int foreignPackets() { return foreignPackets; }

    public long bytesIn() { return bytesIn; }

    public long bytesOut() { return bytesOut; }

    public String closeReason() { return closeReason; }

    /** writer 投递一帧（任意线程）。信箱满时丢最旧帧并计数（最新全量状态仍然保留）。 */
    public boolean offer(byte[] frame) {
        if (frame == null || !open || stopRequested || kind != Kind.WRITER) return false;
        synchronized (mailbox) {
            while (mailbox.size() >= mailboxLimit) {
                mailbox.pollFirst();
                framesCoalesced++;
            }
            mailbox.addLast(frame.clone());
            mailbox.notifyAll();
            return true;
        }
    }

    public int mailboxDepth() {
        synchronized (mailbox) {
            return mailbox.size();
        }
    }

    /** 请求关闭；writer 可带一帧最终状态（中性帧），worker 会先发送它再 CLSE，然后回调 onClosed。 */
    public void close(byte[] lastFrame, String reason) {
        if (closedNotified && worker == null) return;
        closeReason = reason == null ? "本地关闭" : reason;
        if (lastFrame != null) finalFrame = lastFrame.clone();
        stopRequested = true;
        synchronized (mailbox) {
            mailbox.notifyAll();
        }
    }

    // ------------------------------------------------------------------ worker

    private void run() {
        workerThreadId = Thread.currentThread().getId();
        String reason = "已关闭";
        try {
            if (!openService()) {
                reason = "打开服务失败：" + closeReason;
                return;
            }
            open = true;
            if (listener != null) listener.onOpen(this);
            pump();
            reason = stopRequested ? (closeReason.length() == 0 ? "本地关闭" : closeReason) : (closeReason.length() == 0 ? "服务端关闭" : closeReason);
        } catch (SocketTimeoutException te) {
            reason = "打开/读取超时";
            closeReason = reason;
        } catch (IOException e) {
            reason = "通道 IO 错误：" + e.getMessage();
            closeReason = reason;
        } catch (Throwable t) {
            reason = "通道异常：" + t;
            closeReason = reason;
        } finally {
            open = false;
            try {
                if (remoteId >= 0 && localId >= 0) client.sendClosePacket(localId, remoteId, true);
            } catch (Throwable ignored) {
            }
            try {
                client.close();
            } catch (Throwable ignored) {
            }
            if (!closedNotified) {
                closedNotified = true;
                if (listener != null) {
                    try {
                        listener.onClosed(this, reason);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private boolean openService() throws IOException {
        localId = client.allocLocalId();
        client.sendOpenPacket(localId, service);
        long deadline = System.currentTimeMillis() + openTimeoutMs;
        while (System.currentTimeMillis() < deadline) {
            AdbClient.Packet p;
            try {
                p = client.readPacket(500);
            } catch (SocketTimeoutException te) {
                continue;
            }
            if (p.arg1 != localId) {
                foreignPackets++;
                continue;
            }
            if (p.is(AdbClient.CMD_OKAY)) {
                remoteId = p.arg0;
                return true;
            }
            if (p.is(AdbClient.CMD_WRTE)) {
                // 服务端抢跑的输出：先确认再缓存给上层
                client.sendOkayPacket(localId, p.arg0);
                bytesIn += p.data.length;
                if (listener != null && p.data.length > 0) listener.onData(this, p.data);
                continue;
            }
            if (p.is(AdbClient.CMD_CLSE)) {
                closeReason = "服务被拒绝/已关闭";
                return false;
            }
        }
        closeReason = "打开服务超时(" + openTimeoutMs + "ms)";
        return false;
    }

    private void pump() throws IOException {
        while (!stopRequested) {
            if (kind == Kind.WRITER && !awaitingOkay) {
                byte[] f = null;
                synchronized (mailbox) {
                    f = mailbox.pollFirst();
                }
                if (f != null) {
                    client.sendWritePacket(localId, remoteId, f, f.length);
                    awaitingOkay = true;
                    framesSent++;
                    bytesOut += f.length;
                }
            }
            AdbClient.Packet p;
            try {
                p = client.readPacket(kind == Kind.WRITER ? 20 : 200);
            } catch (SocketTimeoutException te) {
                continue;
            }
            if (p.arg1 != localId) {
                foreignPackets++;
                continue;
            }
            if (p.is(AdbClient.CMD_WRTE)) {
                client.sendOkayPacket(localId, p.arg0);
                bytesIn += p.data.length;
                if (p.data.length > 0 && listener != null) listener.onData(this, p.data);
            } else if (p.is(AdbClient.CMD_OKAY)) {
                awaitingOkay = false;
            } else if (p.is(AdbClient.CMD_CLSE)) {
                closeReason = "服务端关闭";
                break;
            }
        }
        if (stopRequested && kind == Kind.WRITER && finalFrame != null) {
            long deadline = System.currentTimeMillis() + 400;
            while (awaitingOkay && System.currentTimeMillis() < deadline) {
                try {
                    AdbClient.Packet p = client.readPacket(50);
                    if (p.arg1 != localId) { foreignPackets++; continue; }
                    if (p.is(AdbClient.CMD_OKAY)) awaitingOkay = false;
                    else if (p.is(AdbClient.CMD_CLSE)) break;
                } catch (SocketTimeoutException te) {
                    // 继续等
                }
            }
            if (!awaitingOkay) {
                client.sendWritePacket(localId, remoteId, finalFrame, finalFrame.length);
                framesSent++;
                bytesOut += finalFrame.length;
            }
        }
    }
}
