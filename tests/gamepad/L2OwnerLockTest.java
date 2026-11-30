package gamepadtest;

import com.feimi.car.gamepad.*;
import java.util.*;

/** L2 生产 shell owner lock：emulator 真实 adbd 上验证全局路径/竞争/续租/删除/stale。 */
public final class L2OwnerLockTest {
    static TestHarness h = new TestHarness("GP-L2-OWNERLOCK", "L2");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String artifacts = args.length > 1 ? args[1] : null;
        Fakes.FakeKeys keys = new Fakes.FakeKeys();
        GamepadLog log = new GamepadLog();
        LocalAdbSession s = new LocalAdbSession(keys, "127.0.0.1", new int[]{port}, log);
        h.check("真实 adbd 连接", s.ensureAuthorized().ok);
        String path = "/data/local/tmp/feimi-carhelper/rework-owner.lock";
        s.controlShell("rm -rf '" + path + "'");
        h.check("环境无残留锁", "OK".equals(trim(s.controlShell("[ -d '" + path + "' ] && echo EXISTS || echo OK"))));
        OwnerLeaseStore store = new OwnerLeaseStore(s, log);
        OwnerLock lock = new OwnerLock(store, path, 30000);
        Fakes.Clock clock = new Fakes.Clock();
        clock.now = System.currentTimeMillis();
        OwnerLockGate a = new OwnerLockGate(lock, "TOKEN-A", 5000, clock);
        OwnerLockGate b = new OwnerLockGate(lock, "TOKEN-B", 5000, clock);
        h.check("A 通过真实 shell 抢到全局锁", a.ensure());
        h.check("B 竞争失败且原因可读", !b.ensure() && b.reason().contains("全局 owner lock"));
        clock.advance(5000);
        h.check("A 5s 续租成功", a.check());
        h.check("续租后 B 仍失败", !b.ensure());
        a.release();
        h.check("A 释放后 B 获得", b.ensure());
        b.release();
        h.check("B 释放后锁目录消失", "OK".equals(trim(s.controlShell("[ -d '" + path + "' ] && echo EXISTS || echo OK"))));

        // 手工制造陈旧锁（内容时间 60s 前），新 gate 应回收
        long old = clock.now - 60000;
        s.controlShell("mkdir -p '" + path + "' && printf 'STALE\\n" + old + "' > '" + path + "/owner'");
        OwnerLockGate c = new OwnerLockGate(lock, "TOKEN-C", 5000, clock);
        h.check("陈旧锁可被回收（C 获得）", c.ensure());
        String owner = trim(s.controlShell("head -1 '" + path + "/owner'"));
        h.check("锁内容属主为 C", "TOKEN-C".equals(owner), owner);
        c.release();
        s.controlShell("rm -rf '" + path + "'");
        s.closeAll();
        int rc = h.finish(artifacts, "\"path\": \"" + TestHarness.esc(path) + "\"");
        System.exit(rc);
    }

    static String trim(String s) { return s == null ? "" : s.trim(); }
}
