package com.feimi.car.gamepad;

import java.util.ArrayList;
import java.util.Collections;

/** 生产扫描：CONTROL 通道跑 getevent -lp（能力）+ getevent -i（身份），纯解析在 PadDiscovery。 */
public final class AndroidDiscovery implements Discovery {
    private final LocalAdbSession session;
    private final GamepadLog log;

    public AndroidDiscovery(LocalAdbSession session, GamepadLog log) {
        this.session = session;
        this.log = log;
    }

    public PadDiscovery.Result scan() {
        if (session == null || !session.hasControl()) {
            return new PadDiscovery.Result(new ArrayList<PadDevice>(), new ArrayList<PadDevice>(),
                    new ArrayList<String>(), 0);
        }
        try {
            String lp = session.controlShell("getevent -lp");
            String info = session.controlShell("getevent -i");
            return PadDiscovery.scan(lp, info, Collections.<String>emptySet());
        } catch (Throwable t) {
            if (log != null) log.add("getevent 扫描失败: " + LocalAdbSession.oneLine(t.getMessage()));
            return new PadDiscovery.Result(new ArrayList<PadDevice>(), new ArrayList<PadDevice>(),
                    new ArrayList<String>(), 0);
        }
    }
}
