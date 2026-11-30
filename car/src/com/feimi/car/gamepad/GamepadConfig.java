package com.feimi.car.gamepad;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 手柄功能持久化配置。默认关闭；损坏值回退默认并标记 recovered，绝不因坏配置崩溃。
 * 纯 JVM 可测：只依赖注入的 {@link Prefs} 抽象。
 */
public final class GamepadConfig {

    public interface Prefs {
        String getString(String key, String def);

        boolean getBoolean(String key, boolean def);

        int getInt(String key, int def);

        void putString(String key, String value);

        void putBoolean(String key, boolean value);

        void putInt(String key, int value);
    }

    private static final String K_ENABLED = "gp_enabled";
    private static final String K_TARGETS = "gp_targets";
    private static final String K_SLOT1 = "gp_slot1_identity";
    private static final String K_SLOT2 = "gp_slot2_identity";
    private static final String K_PATH1 = "gp_slot1_path";
    private static final String K_PATH2 = "gp_slot2_path";
    private static final String K_VERSION = "gp_config_version";
    private static final int VERSION = 1;

    private final Prefs prefs;
    private volatile boolean enabled;
    private volatile Set<String> targets = new LinkedHashSet<String>();
    private final String[] slotIdentity = new String[]{null, null};
    private final String[] slotPath = new String[]{null, null};
    private boolean recovered = false;

    public GamepadConfig(Prefs prefs) {
        this.prefs = prefs;
        load();
    }

    public synchronized void load() {
        recovered = false;
        try {
            int v = prefs.getInt(K_VERSION, 0);
            if (v != VERSION) {
                // 旧版/空配置：保持默认关闭，并写入版本号
                prefs.putInt(K_VERSION, VERSION);
            }
            enabled = prefs.getBoolean(K_ENABLED, false);
            String csv = prefs.getString(K_TARGETS, "");
            LinkedHashSet<String> t = new LinkedHashSet<String>();
            if (csv != null) {
                for (String s : csv.split(",")) {
                    String p = s.trim();
                    if (p.length() > 0 && p.indexOf('|') < 0 && p.indexOf('\n') < 0) t.add(p);
                }
            }
            targets = t;
            slotIdentity[0] = sane(prefs.getString(K_SLOT1, null));
            slotIdentity[1] = sane(prefs.getString(K_SLOT2, null));
            slotPath[0] = sane(prefs.getString(K_PATH1, null));
            slotPath[1] = sane(prefs.getString(K_PATH2, null));
        } catch (Throwable t) {
            recovered = true;
            enabled = false;
            targets = new LinkedHashSet<String>();
            slotIdentity[0] = null;
            slotIdentity[1] = null;
            slotPath[0] = null;
            slotPath[1] = null;
        }
    }

    private static String sane(String s) {
        if (s == null) return null;
        String v = s.trim();
        if (v.length() == 0 || v.length() > 400) return null;
        return v;
    }

    public boolean recoveredFromCorrupt() { return recovered; }

    public boolean enabled() { return enabled; }

    public synchronized void setEnabled(boolean on) {
        enabled = on;
        prefs.putBoolean(K_ENABLED, on);
    }

    public synchronized Set<String> targets() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(targets));
    }

    public synchronized void setTargets(Set<String> t) {
        LinkedHashSet<String> next = new LinkedHashSet<String>();
        if (t != null) for (String s : t) if (s != null && s.trim().length() > 0) next.add(s.trim());
        targets = next;
        prefs.putString(K_TARGETS, join(next));
    }

    public synchronized String identityForSlot(int slot) {
        return slot == 1 || slot == 2 ? slotIdentity[slot - 1] : null;
    }

    /** 该身份应回哪个槽；0 表示还没有偏好。 */
    public synchronized int slotForIdentity(String identity) {
        if (identity == null) return 0;
        if (identity.equals(slotIdentity[0])) return 1;
        if (identity.equals(slotIdentity[1])) return 2;
        return 0;
    }

    public synchronized void assignIdentity(int slot, String identity) {
        if (slot != 1 && slot != 2) return;
        String v = sane(identity);
        // 同一身份不允许同时占用两个槽
        if (v != null) {
            int other = slot == 1 ? 2 : 1;
            if (v.equals(slotIdentity[other - 1])) {
                slotIdentity[other - 1] = null;
                prefs.putString(other == 1 ? K_SLOT1 : K_SLOT2, "");
            }
        }
        slotIdentity[slot - 1] = v;
        slotPath[slot - 1] = null;
        prefs.putString(slot == 1 ? K_SLOT1 : K_SLOT2, v == null ? "" : v);
        prefs.putString(slot == 1 ? K_PATH1 : K_PATH2, "");
    }

    /** ambiguous 设备的手动路径绑定（同型号无 uniq 时可以精确到 event 节点）。 */
    public synchronized String pathForSlot(int slot) {
        return slot == 1 || slot == 2 ? slotPath[slot - 1] : null;
    }

    public synchronized int slotForPath(String path) {
        if (path == null) return 0;
        if (path.equals(slotPath[0])) return 1;
        if (path.equals(slotPath[1])) return 2;
        return 0;
    }

    public synchronized void assignPath(int slot, String path) {
        if (slot != 1 && slot != 2) return;
        String v = sane(path);
        int other = slot == 1 ? 2 : 1;
        if (v != null && v.equals(slotPath[other - 1])) {
            slotPath[other - 1] = null;
            prefs.putString(other == 1 ? K_PATH1 : K_PATH2, "");
        }
        slotPath[slot - 1] = v;
        prefs.putString(slot == 1 ? K_PATH1 : K_PATH2, v == null ? "" : v);
    }

    public synchronized void clearMapping(int slot) {
        if (slot == 1 || slot == 2) {
            assignIdentity(slot, null);
            assignPath(slot, null);
        }
    }

    public synchronized void swapIdentities() {
        String a = slotIdentity[0];
        slotIdentity[0] = slotIdentity[1];
        slotIdentity[1] = a;
        prefs.putString(K_SLOT1, slotIdentity[0] == null ? "" : slotIdentity[0]);
        prefs.putString(K_SLOT2, slotIdentity[1] == null ? "" : slotIdentity[1]);
        String p = slotPath[0];
        slotPath[0] = slotPath[1];
        slotPath[1] = p;
        prefs.putString(K_PATH1, slotPath[0] == null ? "" : slotPath[0]);
        prefs.putString(K_PATH2, slotPath[1] == null ? "" : slotPath[1]);
    }

    public synchronized void clearAll() {
        enabled = false;
        targets = new LinkedHashSet<String>();
        slotIdentity[0] = null;
        slotIdentity[1] = null;
        slotPath[0] = null;
        slotPath[1] = null;
        prefs.putBoolean(K_ENABLED, false);
        prefs.putString(K_TARGETS, "");
        prefs.putString(K_SLOT1, "");
        prefs.putString(K_SLOT2, "");
        prefs.putString(K_PATH1, "");
        prefs.putString(K_PATH2, "");
    }

    private static String join(Set<String> s) {
        StringBuilder sb = new StringBuilder();
        for (String v : s) {
            if (sb.length() > 0) sb.append(',');
            sb.append(v);
        }
        return sb.toString();
    }
}
