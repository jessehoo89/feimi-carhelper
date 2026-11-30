package com.feimi.car.gamepad;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把车机 assets 里的自研 UHID helper 部署到 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`。
 * 规则（I10）：目标路径固定、权限 0700、内容 SHA 校验、失败清理半文件、可复用缓存。
 * 纯逻辑 + 注入的 RemoteShell/HelperProvider，便于 L0/L1 在临时目录测。
 */
public final class NativeBinDeployer {

    public interface HelperProvider {
        byte[] bytes() throws IOException;

        String name();
    }

    public interface RemoteShell {
        String exec(String cmd) throws Exception;

        long push(byte[] data, String remotePath) throws Exception;
    }

    public static final class Deployed {
        public final String path;
        public final String sha256;
        public final long size;
        public final boolean reused;
        public final boolean verifiedByHash;

        Deployed(String path, String sha256, long size, boolean reused, boolean verifiedByHash) {
            this.path = path;
            this.sha256 = sha256;
            this.size = size;
            this.reused = reused;
            this.verifiedByHash = verifiedByHash;
        }
    }

    private static final Pattern SHA = Pattern.compile("([0-9a-fA-F]{64})");

    private final HelperProvider provider;
    private final RemoteShell remote;
    private final String baseDir;
    private final GamepadLog log;
    private Deployed cached;

    public NativeBinDeployer(HelperProvider provider, RemoteShell remote, String baseDir, GamepadLog log) {
        this.provider = provider;
        this.remote = remote;
        this.baseDir = baseDir;
        this.log = log;
    }

    public String baseDir() { return baseDir; }

    public synchronized Deployed ensure() throws IOException {
        if (cached != null) {
            // 缓存命中也要核远端仍存在且 SHA 一致；被删除/篡改必须重部署（D03）
            String probe;
            try {
                probe = remote.exec("[ -f '" + cached.path + "' ] && sha256sum '" + cached.path
                        + "' 2>/dev/null || echo __MISSING__");
            } catch (Throwable t) {
                probe = null;
            }
            if (probe != null) {
                Matcher m = SHA.matcher(probe);
                if (m.find() && m.group(1).equalsIgnoreCase(cached.sha256)) {
                    return new Deployed(cached.path, cached.sha256, cached.size, true, cached.verifiedByHash);
                }
            }
            if (log != null) log.add("helper 缓存失效（远端缺失/被篡改），重新部署: " + cached.path);
            cached = null;
        }
        byte[] bytes;
        try {
            bytes = provider.bytes();
        } catch (IOException e) {
            throw new IOException("读取 helper 资产失败: " + e.getMessage(), e);
        }
        if (bytes == null || bytes.length == 0) throw new IOException("helper 资产为空");
        String sha = sha256(bytes);
        String path = baseDir + "/" + provider.name();

        try {
            String mk = remote.exec("mkdir -p '" + baseDir + "' 2>&1 || echo __MKDIR_FAIL__");
            if (mk != null && mk.contains("__MKDIR_FAIL__")) {
                throw new IOException("无法创建部署目录: " + baseDir + " (" + trim(mk) + ")");
            }
            String probe = remote.exec("[ -f '" + path + "' ] && sha256sum '" + path + "' 2>/dev/null || echo __MISSING__");
            if (probe != null) {
                Matcher m = SHA.matcher(probe);
                if (m.find() && m.group(1).equalsIgnoreCase(sha)) {
                    String perm = remote.exec("chmod 700 '" + path + "' 2>&1 || true");
                    cached = new Deployed(path, sha, bytes.length, true, true);
                    if (log != null) log.add("helper 复用（SHA 一致）: " + path + " " + sha.substring(0, 12));
                    return cached;
                }
            }
            if (log != null) log.add("helper 需要部署: " + path + " (" + bytes.length + " bytes)");
            String tmp = path + ".tmp";
            try {
                remote.exec("rm -f '" + tmp + "' 2>/dev/null || true");
                long pushed = remote.push(bytes, tmp);
                if (pushed <= 0) throw new IOException("helper 推送失败（0 字节）");
            } catch (Exception e) {
                throw new IOException("helper 推送失败: " + e.getMessage(), e);
            }
            String install = remote.exec("mv '" + tmp + "' '" + path + "' && chmod 700 '" + path
                    + "' && (sha256sum '" + path + "' 2>/dev/null || echo __NOHASH__)");
            boolean byHash = false;
            if (install != null) {
                Matcher m = SHA.matcher(install);
                if (m.find()) {
                    if (!m.group(1).equalsIgnoreCase(sha)) {
                        remote.exec("rm -f '" + path + "' 2>/dev/null || true");
                        throw new IOException("helper SHA 校验失败（部署内容与资产不一致）");
                    }
                    byHash = true;
                } else if (install.contains("__NOHASH__")) {
                    String sz = remote.exec("wc -c < '" + path + "' 2>/dev/null || echo -1");
                    long actual = parseLong(sz, -1);
                    if (actual != bytes.length) {
                        remote.exec("rm -f '" + path + "' 2>/dev/null || true");
                        throw new IOException("helper 大小校验失败（" + actual + " != " + bytes.length + "）");
                    }
                } else {
                    throw new IOException("helper 安装失败: " + trim(install));
                }
            }
            if (install != null && (install.contains("No space left") || install.contains("ENOSPC"))) {
                throw new IOException("车机 /data 空间不足，helper 部署失败");
            }
            cached = new Deployed(path, sha, bytes.length, false, byHash);
            if (log != null) log.add("helper 部署完成: " + path + " sha=" + sha.substring(0, 12)
                    + (byHash ? " (SHA 校验)" : " (大小校验)"));
            return cached;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("helper 部署异常: " + e.getMessage(), e);
        }
    }

    public synchronized void clearCache() {
        cached = null;
    }

    public static String sha256(byte[] b) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static long parseLong(String s, long def) {
        if (s == null) return def;
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private static String trim(String s) {
        if (s == null) return "";
        String v = s.trim();
        return v.length() > 160 ? v.substring(0, 160) + "…" : v;
    }
}
