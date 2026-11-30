package com.feimi.car.gamepad;

import java.security.MessageDigest;

/**
 * OwnerLock 的生产存储：用 `mkdir` 的原子性在多用户空间之间抢锁；
 * 锁目录下 owner 文件保存 token+时间，删除前比对 MD5 防止误删他人锁。
 */
public final class OwnerLeaseStore implements OwnerLock.LeaseStore {
    private final LocalAdbSession session;
    private final GamepadLog log;

    public OwnerLeaseStore(LocalAdbSession session, GamepadLog log) {
        this.session = session;
        this.log = log;
    }

    public boolean tryCreate(String path, String content) {
        try {
            int slash = path.lastIndexOf('/');
            if (slash > 0) {
                session.controlShell("mkdir -p '" + path.substring(0, slash) + "' 2>/dev/null || true");
            }
            String out = session.controlShell("mkdir '" + path + "' 2>/dev/null && printf '%s' '" + esc(content)
                    + "' > '" + path + "/owner' && echo __OK__ || echo __BUSY__");
            return out != null && out.contains("__OK__");
        } catch (Throwable t) {
            if (log != null) log.add("owner lock 创建失败: " + LocalAdbSession.oneLine(t.getMessage()));
            return false;
        }
    }

    public String read(String path) {
        try {
            return session.controlShell("cat '" + path + "/owner' 2>/dev/null");
        } catch (Throwable t) {
            return null;
        }
    }

    public boolean deleteIfMatches(String path, String content) {
        try {
            String want = md5(content);
            String out = session.controlShell("H=$(md5sum '" + path + "/owner' 2>/dev/null | cut -d' ' -f1); "
                    + "[ \"$H\" = '" + want + "' ] && rm -rf '" + path + "' && echo __DEL__ || echo __KEEP__");
            return out != null && out.contains("__DEL__");
        } catch (Throwable t) {
            return false;
        }
    }

    public long mtimeMs(String path) {
        try {
            String out = session.controlShell("stat -c %Y '" + path + "' 2>/dev/null || echo -1");
            if (out == null) return -1;
            long sec = Long.parseLong(out.trim());
            return sec < 0 ? -1 : sec * 1000L;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("'", "'\\''");
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
