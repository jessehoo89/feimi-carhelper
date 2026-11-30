package gamepadtest;

import com.feimi.common.adb.AdbClient;
import com.feimi.car.gamepad.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;

/** 测试替身：时钟/发现/流/会话/远端 FS/配置。全部只基于生产接口。 */
public final class Fakes {

    public static final class Clock implements TargetGate.Clock {
        public long now = 1000;
        public long nowMs() { return now; }
        public void advance(long ms) { now += ms; }
    }

    public static final class Discovery implements com.feimi.car.gamepad.Discovery {
        public List<PadDevice> pads = new ArrayList<PadDevice>();
        public int scanCount;
        public PadDiscovery.Result scan() {
            scanCount++;
            return new PadDiscovery.Result(new ArrayList<PadDevice>(pads), new ArrayList<PadDevice>(),
                    new ArrayList<String>(), pads.size());
        }
    }

    public static PadDevice pad(String name, String path, String location, String uniq,
                                int vid, int pid, boolean withButtons) {
        Set<Integer> keys = new LinkedHashSet<Integer>();
        Set<Integer> abs = new LinkedHashSet<Integer>();
        Map<Integer, int[]> ranges = new LinkedHashMap<Integer, int[]>();
        if (withButtons) {
            for (int c = 304; c <= 315; c++) keys.add(c);
            keys.add(544); keys.add(545); keys.add(546); keys.add(547);
        }
        abs.add(0); abs.add(1); abs.add(3); abs.add(4); abs.add(2); abs.add(5); abs.add(16); abs.add(17);
        ranges.put(0, new int[]{0, 65535});
        ranges.put(1, new int[]{0, 65535});
        ranges.put(3, new int[]{0, 65535});
        ranges.put(4, new int[]{0, 65535});
        ranges.put(2, new int[]{0, 1023});
        ranges.put(5, new int[]{0, 1023});
        ranges.put(16, new int[]{-1, 1});
        ranges.put(17, new int[]{-1, 1});
        return new PadDevice(path, name, 3, vid, pid, 0x0100, location, uniq, keys, abs, ranges);
    }

    public static final class FakeReader implements PadChannels.StreamReader {
        public PadChannels.Listener listener;
        public volatile boolean open;
        public volatile boolean closed;
        public int bytes;
        public FakeReader() { }
        public void start(PadChannels.Listener l) { listener = l; open = true; }
        public void close(String reason) {
            if (!open) return;
            open = false;
            if (!closed) { closed = true; if (listener != null) listener.onClosed(reason); }
        }
        public boolean isOpen() { return open; }
        public void emitEvent(int type, int code, int value) {
            byte[] f = InputEventCodec.frame(type, code, value);
            bytes += f.length;
            if (listener != null) listener.onData(f);
        }
        public void emitRaw(byte[] data) {
            bytes += data.length;
            if (listener != null) listener.onData(data);
        }
        public void drop() {
            if (!open) return;
            open = false;
            closed = true;
            if (listener != null) listener.onClosed("模拟断流");
        }
    }

    public static final class ReaderFactory implements PadChannels.ReaderFactory {
        public final List<FakeReader> created = new ArrayList<FakeReader>();
        public boolean fail;
        public PadChannels.StreamReader openReader(String path) throws Exception {
            if (fail) throw new IOException("模拟打开读取流失败");
            FakeReader r = new FakeReader();
            created.add(r);
            return r;
        }
        public FakeReader last() {
            return created.isEmpty() ? null : created.get(created.size() - 1);
        }
    }

    public static final class FakeWriter implements PadChannels.StreamWriter {
        public final int slot;
        public final List<byte[]> frames = new ArrayList<byte[]>();
        public final List<byte[]> closedFinal = new ArrayList<byte[]>();
        public PadChannels.Listener listener;
        public volatile boolean open;
        public volatile boolean closed;
        public volatile boolean failStart;
        public volatile boolean closedByPeer;
        public FakeWriter(int slot) { this.slot = slot; }
        public void start(PadChannels.Listener l) {
            listener = l;
            if (failStart) {
                if (l != null) l.onData((("ERR 11 模拟 /dev/uhid 不可写\n")).getBytes());
                return;
            }
            open = true;
            if (l != null) l.onData(("READY " + slot + "\n").getBytes());
        }
        public boolean offer(byte[] frame) {
            if (!open || frame == null) return false;
            synchronized (frames) { frames.add(frame.clone()); }
            return true;
        }
        public void close(byte[] finalFrame, String reason) {
            if (finalFrame != null) synchronized (closedFinal) { closedFinal.add(finalFrame.clone()); }
            open = false;
            if (!closed) {
                closed = true;
                if (listener != null) listener.onClosed(reason);
            }
        }
        public boolean isOpen() { return open; }
        public int framesSent() { synchronized (frames) { return frames.size(); } }
        public void peerClose(String why) {
            open = false;
            closed = true;
            closedByPeer = true;
            if (listener != null) listener.onClosed(why);
        }
    }

    public static final class WriterFactory implements PadChannels.WriterFactory {
        public final List<FakeWriter> created = new ArrayList<FakeWriter>();
        public boolean failStart;
        public PadChannels.StreamWriter openWriter(int slot, String helperPath, String token) throws Exception {
            FakeWriter w = new FakeWriter(slot);
            w.failStart = failStart;
            created.add(w);
            return w;
        }
        public FakeWriter forSlot(int slot) {
            for (int i = created.size() - 1; i >= 0; i--) if (created.get(i).slot == slot) return created.get(i);
            return null;
        }
        public FakeWriter last() { return created.isEmpty() ? null : created.get(created.size() - 1); }
    }

    public static final class Session implements SessionPort {
        public boolean authOk = true;
        public String message = "已授权";
        public int port = 5555;
        public int closeAllCount;
        public List<ChannelInfo> channels = new ArrayList<ChannelInfo>();
        public AuthInfo ensureAuthorized() {
            return new AuthInfo(authOk, authOk ? port : -1, false, message, "testkeyfingerprint");
        }
        public List<ChannelInfo> channels() { return channels; }
        public void closeAll() { closeAllCount++; }
    }

    /** 内存 shell/FS：只为 NativeBinDeployer D03/D04 与引擎 helper 部署。 */
    public static final class MemRemote implements NativeBinDeployer.RemoteShell {
        public final Map<String, byte[]> files = new HashMap<String, byte[]>();
        public final Set<String> dirs = new HashSet<String>();
        public int execCalls;
        public boolean noSpace;
        public boolean noSha;
        public boolean corruptAfterDeploy;
        public int pushes;

        public String exec(String cmd) {
            execCalls++;
            try {
                if (cmd.contains("mkdir -p")) {
                    int a = cmd.indexOf('\'');
                    int b = cmd.indexOf('\'', a + 1);
                    if (a >= 0 && b > a) dirs.add(cmd.substring(a + 1, b));
                    return "";
                }
                if (cmd.contains("[ -f") && cmd.contains("sha256sum")) {
                    String p = between(cmd);
                    byte[] f = files.get(p);
                    if (f == null) return "__MISSING__";
                    return sha(f) + "  " + p;
                }
                if (cmd.contains("rm -f")) {
                    String p = between(cmd);
                    files.remove(p);
                    return "";
                }
                if (cmd.contains("mv ") && cmd.contains("chmod")) {
                    String tmp = between(cmd);
                    int idx = cmd.indexOf("'" + tmp + "'");
                    int close = idx + tmp.length() + 1;
                    int open2 = cmd.indexOf('\'', close + 1);
                    int close2 = cmd.indexOf('\'', open2 + 1);
                    String dst = open2 > 0 && close2 > open2 ? cmd.substring(open2 + 1, close2) : "";
                    byte[] f = files.remove(tmp);
                    if (f != null) files.put(dst, f);
                    if (corruptAfterDeploy && f != null) {
                        byte[] bad = Arrays.copyOf(f, f.length);
                        if (bad.length > 0) bad[0] = 0;
                        files.put(dst, bad);
                    }
                    if (noSha) return "__NOHASH__";
                    byte[] now = files.get(dst);
                    return now == null ? "__NOHASH__" : sha(now) + "  " + dst;
                }
                if (cmd.contains("wc -c")) {
                    String p = between(cmd);
                    byte[] f = files.get(p);
                    return String.valueOf(f == null ? -1 : f.length);
                }
                if (cmd.contains("chmod")) return "";
                return "";
            } catch (Throwable t) {
                return "__ERR__ " + t;
            }
        }

        public long push(byte[] data, String remotePath) throws Exception {
            if (noSpace) throw new IOException("No space left on device");
            pushes++;
            files.put(remotePath, data.clone());
            return data.length;
        }

        private static String between(String cmd) {
            int a = cmd.indexOf('\'');
            int b = cmd.indexOf('\'', a + 1);
            return a >= 0 && b > a ? cmd.substring(a + 1, b) : "";
        }
    }

    public static final class HelperProvider implements NativeBinDeployer.HelperProvider {
        public final byte[] data;
        public HelperProvider(byte[] d) { data = d; }
        public byte[] bytes() { return data.clone(); }
        public String name() { return "feimi_uhid_pad"; }
    }

    public static final class Lock implements LockGate {
        public boolean allow = true;
        public int ensureCount, checkCount, releaseCount;
        public String why = "模拟锁被占用";
        public boolean ensure() { ensureCount++; return allow; }
        public boolean check() { checkCount++; return allow; }
        public void release() { releaseCount++; }
        public String reason() { return why; }
    }

    public static final class MemPrefs implements GamepadConfig.Prefs {
        public final Map<String, Object> map = new HashMap<String, Object>();
        public boolean throwOnLoad;
        public String getString(String k, String d) { if (throwOnLoad) throw new RuntimeException("corrupt"); Object o = map.get(k); return o instanceof String ? (String) o : d; }
        public boolean getBoolean(String k, boolean d) { if (throwOnLoad) throw new RuntimeException("corrupt"); Object o = map.get(k); return o instanceof Boolean ? (Boolean) o : d; }
        public int getInt(String k, int d) { if (throwOnLoad) throw new RuntimeException("corrupt"); Object o = map.get(k); return o instanceof Integer ? (Integer) o : d; }
        public void putString(String k, String v) { map.put(k, v); }
        public void putBoolean(String k, boolean v) { map.put(k, v); }
        public void putInt(String k, int v) { map.put(k, v); }
    }

    public static final class FakeKeys implements AdbClient.KeyProvider {
        public byte[] priv, pub;
        public int authAsked;
        public byte[] loadPrivate() { return priv; }
        public byte[] loadPublic() { return pub; }
        public void save(byte[] a, byte[] b) { priv = a; pub = b; }
        public void onAuthRequested() { authAsked++; }
    }

    public static String sha(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "?";
        }
    }

    /** 变异体：故意让两条长流共享同一个 AdbClient（测试必须抓住）。 */
    public static final class SharedClientSession implements SessionPort, PadChannels.ReaderFactory, PadChannels.WriterFactory {
        public AdbClient shared;
        public List<com.feimi.common.adb.AdbStream> streams = new ArrayList<com.feimi.common.adb.AdbStream>();
        public List<ChannelInfo> channels = new ArrayList<ChannelInfo>();
        public AuthInfo ensureAuthorized() { return new AuthInfo(true, 5555, false, "mutant", "mut"); }
        public List<ChannelInfo> channels() { return channels; }
        public void closeAll() { }
        public PadChannels.StreamReader openReader(String path) throws Exception {
            com.feimi.common.adb.AdbStream s = new com.feimi.common.adb.AdbStream(shared, "shell:cat " + path,
                    com.feimi.common.adb.AdbStream.Kind.READER);
            streams.add(s);
            return new AdbChannel(s, false);
        }
        public PadChannels.StreamWriter openWriter(int slot, String helperPath, String token) throws Exception {
            com.feimi.common.adb.AdbStream s = new com.feimi.common.adb.AdbStream(shared, "shell:" + helperPath,
                    com.feimi.common.adb.AdbStream.Kind.WRITER);
            streams.add(s);
            return new AdbChannel(s, true);
        }
    }
}
