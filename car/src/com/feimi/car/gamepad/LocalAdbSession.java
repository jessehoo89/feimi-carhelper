package com.feimi.car.gamepad;

import com.feimi.common.adb.AdbClient;
import com.feimi.common.adb.AdbStream;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 本机 adbd 会话：控制通道 + 每条长流独立 AdbClient/独立 socket。
 *
 * <p>不把长流塞进手机端那个独占 AdbClient，也不做共享多路复用器（架构 §6）。
 * 授权先由 CONTROL 串行完成，之后各通道用同一持久密钥各自连接。
 */
public final class LocalAdbSession implements SessionPort,
        PadChannels.ReaderFactory, PadChannels.WriterFactory {

    private final AdbClient.KeyProvider keys;
    private final String host;
    private final int[] ports;
    private final GamepadLog log;
    private final Object lock = new Object();
    private final List<Rec> records = new ArrayList<Rec>();

    private AdbClient control;
    private int activePort = -1;
    private SessionPort.AuthInfo lastAuth;

    public LocalAdbSession(AdbClient.KeyProvider keys, GamepadLog log) {
        this(keys, "127.0.0.1", new int[]{5555, 5556}, log);
    }

    public LocalAdbSession(AdbClient.KeyProvider keys, String host, int[] ports, GamepadLog log) {
        this.keys = keys;
        this.host = host;
        this.ports = ports == null || ports.length == 0 ? new int[]{5555, 5556} : ports;
        this.log = log;
    }

    private static final class Rec {
        String id, kind, service;
        AdbClient client;
        AdbStream stream;

        Rec(String id, String kind, String service, AdbClient client, AdbStream stream) {
            this.id = id;
            this.kind = kind;
            this.service = service;
            this.client = client;
            this.stream = stream;
        }
    }

    public synchronized SessionPort.AuthInfo ensureAuthorized() {
        if (control != null && control.isConnected()) {
            if (lastAuth != null) return lastAuth;
        }
        if (control != null) {
            control.close();
            control = null;
        }
        StringBuilder errors = new StringBuilder();
        for (int port : ports) {
            AdbClient c = new AdbClient(keys);
            try {
                boolean pub = c.connect(host, port, 3000, 8000);
                control = c;
                activePort = port;
                String msg = pub ? "已提交公钥，请在车机屏点“允许/始终允许”" : "已授权（凭已存密钥直连）";
                lastAuth = new SessionPort.AuthInfo(true, port, pub, msg, c.keyFingerprint());
                synchronized (lock) {
                    records.add(0, new Rec("CONTROL", "CONTROL",
                            "host:" + host + ":" + port, c, null));
                }
                if (log != null) log.add("本机 ADB 已连接 " + host + ":" + port + "，" + msg
                        + " key=" + c.keyFingerprint());
                return lastAuth;
            } catch (Throwable t) {
                try { c.close(); } catch (Throwable ignored) { }
                errors.append(port).append(": ").append(oneLine(t.getMessage())).append("; ");
                if (log != null) log.add("本机 ADB 端口 " + port + " 连接失败: " + oneLine(t.getMessage()));
            }
        }
        lastAuth = new SessionPort.AuthInfo(false, -1, false,
                "本机 adbd 连接失败（5555/5556 均不可用）：" + errors, "");
        if (log != null) log.add(lastAuth.message);
        return lastAuth;
    }

    public synchronized boolean hasControl() {
        return control != null && control.isConnected();
    }

    public synchronized int activePort() {
        return activePort;
    }

    public synchronized String controlShell(String cmd) throws IOException {
        if (control == null || !control.isConnected()) throw new IOException("CONTROL 通道未连接");
        return control.shell(cmd);
    }

    public synchronized long controlPush(byte[] data, String path) throws IOException {
        if (control == null || !control.isConnected()) throw new IOException("CONTROL 通道未连接");
        return control.pushViaShell(new java.io.ByteArrayInputStream(data), path, null);
    }

    // ------------------------------------------------------------------ 长流通道

    public PadChannels.StreamReader openReader(String eventPath) throws IOException {
        String service = "shell:cat " + eventPath;
        return openChannel("READER:" + eventPath, "READER", service, AdbStream.Kind.READER, true, false);
    }

    public PadChannels.StreamWriter openWriter(int slot, String helperPath, String token) throws IOException {
        String service = "shell:" + helperPath
                + " --slot " + slot
                + " --vid 0xFE1A --pid 0x" + (slot == 1 ? "1001" : "1002")
                + " --name \"FeiMi Pad P" + slot + "\""
                + " --token " + token;
        return openChannel("WRITER:P" + slot, "WRITER", service, AdbStream.Kind.WRITER, true, true);
    }

    private AdbChannel openChannel(String id, String kind, String service, AdbStream.Kind streamKind,
                                   boolean register, boolean writer) throws IOException {
        AdbClient c = new AdbClient(keys);
        IOException last = null;
        for (int port : ports) {
            try {
                c = new AdbClient(keys);
                c.connect(host, port, 3000, 8000);
                last = null;
                break;
            } catch (IOException e) {
                last = e;
                try { c.close(); } catch (Throwable ignored) { }
            }
        }
        if (last != null || !c.isConnected()) {
            throw new IOException("通道 " + id + " 无法连接本机 adbd: "
                    + (last == null ? "未知" : oneLine(last.getMessage())));
        }
        AdbStream stream = new AdbStream(c, service, streamKind);
        AdbChannel ch = new AdbChannel(stream, writer);
        if (register) {
            synchronized (lock) {
                records.add(new Rec(id, kind, service, c, stream));
            }
            if (log != null) log.add("通道已建立 " + id + " port=" + c.localPort());
        }
        return ch;
    }

    public List<SessionPort.ChannelInfo> channels() {
        synchronized (lock) {
            List<SessionPort.ChannelInfo> out = new ArrayList<SessionPort.ChannelInfo>();
            for (Rec r : records) {
                AdbStream s = r.stream;
                out.add(new SessionPort.ChannelInfo(
                        r.id, r.kind, r.service,
                        r.client.identityHash(), r.client.localPort(),
                        s == null ? -1 : s.localId(),
                        s == null ? r.client.isConnected() : s.isOpen(),
                        s == null ? r.client.connectThreadId() : s.workerThreadId(),
                        r.client.lastIoThreadId(),
                        r.client.connectThreadId()));
            }
            return out;
        }
    }

    public synchronized void closeAll() {
        synchronized (lock) {
            for (Rec r : records) {
                if (r.stream != null) {
                    try { r.stream.close(null, "会话关闭"); } catch (Throwable ignored) { }
                }
                if (r.client != null) {
                    try { r.client.close(); } catch (Throwable ignored) { }
                }
            }
            records.clear();
        }
        control = null;
    }

    public static String oneLine(String s) {
        if (s == null) return "";
        String v = s.replace('\n', ' ').replace('\r', ' ').trim();
        return v.length() > 180 ? v.substring(0, 180) + "…" : v;
    }
}
