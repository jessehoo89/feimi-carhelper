package com.feimi.car.gamepad;

/**
 * 多用户空间 owner lock：同机两个 `u<uid>` 空间不能同时创建同槽虚拟手柄。
 * 纯逻辑，存储由 {@link LeaseStore} 注入（生产用 shell mkdir 原子创建）。
 */
public final class OwnerLock {

    public interface LeaseStore {
        /** 原子创建；已存在返回 false。 */
        boolean tryCreate(String path, String content);

        String read(String path);

        /** 仅当内容匹配时删除（避免误删别人刚抢到的锁）。 */
        boolean deleteIfMatches(String path, String content);

        /** 文件/目录 mtime；不存在返回 -1。 */
        long mtimeMs(String path);
    }

    public static final class Result {
        public final boolean acquired;
        public final boolean staleReclaimed;
        public final String currentOwner;
        public final String reason;

        Result(boolean acquired, boolean staleReclaimed, String currentOwner, String reason) {
            this.acquired = acquired;
            this.staleReclaimed = staleReclaimed;
            this.currentOwner = currentOwner;
            this.reason = reason;
        }
    }

    private final LeaseStore store;
    private final String path;
    private final long staleMs;

    public OwnerLock(LeaseStore store, String path, long staleMs) {
        this.store = store;
        this.path = path;
        this.staleMs = Math.max(1000, staleMs);
    }

    public synchronized Result acquire(String token, long nowMs) {
        String content = token + "\n" + nowMs;
        if (store.tryCreate(path, content)) {
            return new Result(true, false, token, "已获得");
        }
        String cur = store.read(path);
        if (cur == null) {
            // 竞争后被释放：再试一次
            if (store.tryCreate(path, content)) return new Result(true, false, token, "已获得(重试)");
            return new Result(false, false, "?", "读取锁失败");
        }
        String owner = firstLine(cur);
        if (owner.equals(token)) {
            // 自己已持有：续租（删除后重建，保持内容时间戳新鲜）
            if (store.deleteIfMatches(path, cur) && store.tryCreate(path, content)) {
                return new Result(true, false, token, "续租");
            }
            return new Result(true, false, token, "仍持有");
        }
        long t = parseTime(cur);
        long mtime = store.mtimeMs(path);
        long age = t > 0 ? nowMs - t : (mtime > 0 ? nowMs - mtime : Long.MAX_VALUE);
        if (age > staleMs) {
            if (store.deleteIfMatches(path, cur) && store.tryCreate(path, content)) {
                return new Result(true, true, token, "回收陈旧锁(" + owner + ")");
            }
        }
        return new Result(false, false, owner, "被占用");
    }

    public synchronized boolean release(String token) {
        String cur = store.read(path);
        if (cur == null) return true;
        if (firstLine(cur).equals(token)) return store.deleteIfMatches(path, cur);
        return false;
    }

    public String path() { return path; }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i >= 0 ? s.substring(0, i) : s.trim();
    }

    private static long parseTime(String s) {
        try {
            int i = s.indexOf('\n');
            if (i < 0) return -1;
            return Long.parseLong(s.substring(i + 1).trim());
        } catch (Throwable t) {
            return -1;
        }
    }
}
