package com.feimi.car.gamepad;

import com.feimi.car.Geely;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 目标前台来源：优先 Geely.topPkg(1001/1002/1003)，不可用时用 CONTROL shell 解析
 * `dumpsys window displays` 的 mCurrentFocus/mFocusedApp；仍无法判定返回 null（引擎 fail-closed）。
 */
public final class GeelyTopPkgSource implements TargetGate.TopPkgSource {
    private static final Pattern FOCUS = Pattern.compile("([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+");
    private final LocalAdbSession session;
    private final GamepadLog log;

    public GeelyTopPkgSource(LocalAdbSession session, GamepadLog log) {
        this.session = session;
        this.log = log;
    }

    public String topPkg() {
        for (int area : new int[]{Geely.AREA_CSD, Geely.AREA_PSD, Geely.AREA_FULL}) {
            try {
                String p = Geely.topPkg(area);
                if (p != null && p.length() > 0) return p;
            } catch (Throwable ignored) {
            }
        }
        if (session == null || !session.hasControl()) return null;
        try {
            String out = session.controlShell("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'");
            if (out != null) {
                Matcher m = FOCUS.matcher(out);
                while (m.find()) {
                    String pkg = m.group(1);
                    if (pkg.length() > 0 && !"android".equals(pkg)) return pkg;
                }
            }
        } catch (Throwable t) {
            if (log != null) log.add("dumpsys 顶层兜底失败: " + LocalAdbSession.oneLine(t.getMessage()));
        }
        return null;
    }
}
