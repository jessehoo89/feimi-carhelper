package com.feimi.car.gamepad;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 一个实体输入设备的稳定身份与能力（身份不用 eventN，避免拔插后错槽）。 */
public final class PadDevice {
    public final String path;
    public final String name;
    public final int bus, vendor, product, version;
    public final String location;
    public final String uniqueId;
    public final Set<Integer> keyCodes;
    public final Set<Integer> absCodes;
    public final Map<Integer, int[]> axisRanges;
    public boolean ambiguous;

    public PadDevice(String path, String name, int bus, int vendor, int product, int version,
                     String location, String uniqueId, Set<Integer> keyCodes, Set<Integer> absCodes,
                     Map<Integer, int[]> axisRanges) {
        this.path = path == null ? "" : path;
        this.name = name == null ? "" : name;
        this.bus = bus;
        this.vendor = vendor;
        this.product = product;
        this.version = version;
        this.location = location == null ? "" : location.trim();
        this.uniqueId = uniqueId == null ? "" : uniqueId.trim();
        this.keyCodes = new LinkedHashSet<Integer>(keyCodes);
        this.absCodes = new LinkedHashSet<Integer>(absCodes);
        this.axisRanges = new LinkedHashMap<Integer, int[]>(axisRanges);
    }

    public boolean hasUniqueInfo() {
        return location.length() > 0 || uniqueId.length() > 0;
    }

    /** 稳定身份：优先含 location/uniq；两者都缺时同型号会撞，需要 ambiguous 提示。 */
    public String identity() {
        return name + "|" + bus + "|" + vendor + "|" + product + "|" + version + "|" + location + "|" + uniqueId;
    }

    public String shortPath() {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(i + 1) : path;
    }

    public String label() {
        return name.length() == 0 ? shortPath() : name;
    }

    public boolean looksLikeTouch() {
        for (Integer c : absCodes) if (c >= 47 && c <= 61) return true; // ABS_MT_*
        return false;
    }

    public boolean supportsGamepad() {
        if (looksLikeTouch()) return false;
        if (name.startsWith("FeiMi Pad")) return false;
        if (vendor == 0xFE1A) return false;
        boolean button = false;
        for (Integer c : keyCodes) {
            if ((c >= 304 && c <= 315) || (c >= 544 && c <= 547)) { button = true; break; }
        }
        if (!button) return false;
        boolean direction = absCodes.contains(0) || absCodes.contains(1)
                || absCodes.contains(16) || absCodes.contains(17);
        return direction;
    }

    public String capabilitiesText() {
        StringBuilder sb = new StringBuilder();
        sb.append("keys=").append(keyCodes.size()).append(" abs=").append(absCodes.size());
        if (axisRanges.containsKey(0)) {
            int[] r = axisRanges.get(0);
            sb.append(" X[").append(r[0]).append("..").append(r[1]).append(']');
        }
        return sb.toString();
    }

    public Set<Integer> keyCodes() {
        return Collections.unmodifiableSet(keyCodes);
    }
}
