package com.feimi.car.gamepad;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 `getevent -lp`（能力）+ `getevent -i`（总线/身份）为候选实体手柄。
 *
 * <p>规则（测试计划 I4/I5）：
 * 必须同时有手柄按钮（304–315 或十字 544–547）和至少一个方向轴/hat；触摸屏（ABS_MT_*）、
 * 键盘、电源键排除；自建虚拟柄（`FeiMi Pad` 名 / vendor 0xFE1A / 会话标记路径）排除。
 * 身份优先 name+bus/vendor/product/version+location/uniq；缺唯一信息时标 ambiguous，
 * 同型号第二把不自动抢槽。同一物理柄暴露多个 event 节点时按相同 location/uniq 去重。
 */
public final class PadDiscovery {

    private static final Pattern ADD_DEVICE = Pattern.compile("^add device\\s+\\d+:\\s+(/dev/input/event\\d+)\\s*$");
    private static final Pattern NAME = Pattern.compile("^name:\\s*\"(.*)\"?\\s*$");
    private static final Pattern LOCATION = Pattern.compile("^location:\\s*\"(.*)\"?\\s*$");
    private static final Pattern ID = Pattern.compile("^id:\\s*\"(.*)\"?\\s*$");
    private static final Pattern HEX_ID = Pattern.compile("^(bus|vendor|product|version)\\s*:?\\s+([0-9a-fA-F]{4})\\s*$");
    private static final Pattern ABS_LINE = Pattern.compile(
            "(ABS_[A-Z0-9_]+)\\s*:\\s*value\\s*(-?\\d+),\\s*min\\s*(-?\\d+),\\s*max\\s*(-?\\d+)(?:,\\s*fuzz\\s*(-?\\d+))?(?:,\\s*flat\\s*(-?\\d+))?");
    private static final Pattern HEX_TOKEN = Pattern.compile("\\b([0-9a-fA-F]{4})\\b");

    private static final Map<String, Integer> ABS_CODES = new HashMap<String, Integer>();
    private static final Map<String, Integer> KEY_CODES = new HashMap<String, Integer>();

    static {
        ABS_CODES.put("ABS_X", 0);
        ABS_CODES.put("ABS_Y", 1);
        ABS_CODES.put("ABS_Z", 2);
        ABS_CODES.put("ABS_RX", 3);
        ABS_CODES.put("ABS_RY", 4);
        ABS_CODES.put("ABS_RZ", 5);
        ABS_CODES.put("ABS_HAT0X", 16);
        ABS_CODES.put("ABS_HAT0Y", 17);
        ABS_CODES.put("ABS_MT_SLOT", 47);
        ABS_CODES.put("ABS_MT_TOUCH_MAJOR", 48);
        ABS_CODES.put("ABS_MT_TOUCH_MINOR", 49);
        ABS_CODES.put("ABS_MT_WIDTH_MAJOR", 50);
        ABS_CODES.put("ABS_MT_WIDTH_MINOR", 51);
        ABS_CODES.put("ABS_MT_ORIENTATION", 52);
        ABS_CODES.put("ABS_MT_POSITION_X", 53);
        ABS_CODES.put("ABS_MT_POSITION_Y", 54);
        ABS_CODES.put("ABS_MT_TOOL_TYPE", 55);
        ABS_CODES.put("ABS_MT_BLOB_ID", 56);
        ABS_CODES.put("ABS_MT_TRACKING_ID", 57);
        ABS_CODES.put("ABS_MT_PRESSURE", 58);
        ABS_CODES.put("ABS_MT_DISTANCE", 59);
        ABS_CODES.put("ABS_MT_TOOL_X", 60);
        ABS_CODES.put("ABS_MT_TOOL_Y", 61);
        String[] kn = {"BTN_SOUTH", "BTN_EAST", "BTN_CIRCLE", "BTN_WEST", "BTN_L1", "BTN_R1",
                "BTN_L2", "BTN_R2", "BTN_SELECT", "BTN_START", "BTN_L3", "BTN_R3"};
        for (int i = 0; i < kn.length; i++) KEY_CODES.put(kn[i], 304 + i);
        KEY_CODES.put("BTN_GAMEPAD", 304);
        KEY_CODES.put("BTN_A", 304);
        KEY_CODES.put("BTN_B", 305);
        KEY_CODES.put("BTN_X", 306);
        KEY_CODES.put("BTN_Y", 307);
        KEY_CODES.put("BTN_DPAD_UP", 544);
        KEY_CODES.put("BTN_DPAD_DOWN", 545);
        KEY_CODES.put("BTN_DPAD_LEFT", 546);
        KEY_CODES.put("BTN_DPAD_RIGHT", 547);
    }

    public static final class Result {
        public final List<PadDevice> pads;
        public final List<PadDevice> duplicates;
        public final List<String> excluded;
        public final int rawDevices;

        public Result(List<PadDevice> pads, List<PadDevice> duplicates, List<String> excluded, int rawDevices) {
            this.pads = pads;
            this.duplicates = duplicates;
            this.excluded = excluded;
            this.rawDevices = rawDevices;
        }
    }

    public static Result scan(String geteventLp, String geteventInfo, Set<String> sessionVirtualPaths) {
        List<PadDevice> raw = parse(geteventLp, geteventInfo);
        Set<String> virtualPaths = sessionVirtualPaths == null
                ? Collections.<String>emptySet() : sessionVirtualPaths;
        List<PadDevice> candidates = new ArrayList<PadDevice>();
        List<String> excluded = new ArrayList<String>();
        for (PadDevice d : raw) {
            if (virtualPaths.contains(d.path)) {
                excluded.add(d.path + " (会话标记虚拟节点)");
            } else if (d.looksLikeTouch()) {
                excluded.add(d.path + " (触摸屏)");
            } else if (!d.supportsGamepad()) {
                excluded.add(d.path + " (非手柄: " + d.name + ")");
            } else {
                candidates.add(d);
            }
        }
        // 同一物理设备多节点去重（仅当有唯一信息且相同）
        List<PadDevice> kept = new ArrayList<PadDevice>();
        List<PadDevice> duplicates = new ArrayList<PadDevice>();
        for (PadDevice d : candidates) {
            boolean dup = false;
            if (d.hasUniqueInfo()) {
                for (PadDevice k : kept) {
                    if (k.identity().equals(d.identity())) {
                        dup = true;
                        duplicates.add(d);
                        break;
                    }
                }
            }
            if (!dup) kept.add(d);
        }
        // 同型号且无唯一信息 → ambiguous
        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (PadDevice d : kept) {
            Integer c = counts.get(d.identity());
            counts.put(d.identity(), c == null ? 1 : c + 1);
        }
        for (PadDevice d : kept) {
            Integer c = counts.get(d.identity());
            d.ambiguous = !d.hasUniqueInfo() && c != null && c > 1;
        }
        Collections.sort(kept, new java.util.Comparator<PadDevice>() {
            public int compare(PadDevice a, PadDevice b) { return a.path.compareTo(b.path); }
        });
        return new Result(kept, duplicates, excluded, raw.size());
    }

    /** 只做解析与合并，不套用手柄过滤（测试 A/C 语料可直接看原始结果）。 */
    public static List<PadDevice> parse(String geteventLp, String geteventInfo) {
        Map<String, Block> blocks = new LinkedHashMap<String, Block>();
        parseCapabilities(geteventLp, blocks);
        parseInfo(geteventInfo, blocks);
        List<PadDevice> out = new ArrayList<PadDevice>();
        for (Block b : blocks.values()) {
            if (b.path == null) continue;
            out.add(new PadDevice(b.path, b.name, b.bus, b.vendor, b.product, b.version,
                    b.location, b.uniqueId, b.keyCodes, b.absCodes, b.axisRanges));
        }
        return out;
    }

    /** `name: "xxx"` / `location: "xxx"` / `id: "xxx"` 的取值：去掉前缀与包裹引号（空串保持空串）。 */
    private static String quotedValue(String line) {
        int i = line.indexOf(':');
        if (i < 0) return "";
        String v = line.substring(i + 1).trim();
        if (v.startsWith("\"")) v = v.substring(1);
        if (v.endsWith("\"")) v = v.substring(0, v.length() - 1);
        return v.trim();
    }

    private static final class Block {
        String path, name = "", location = "", uniqueId = "";
        int bus, vendor, product, version;
        final Set<Integer> keyCodes = new LinkedHashSet<Integer>();
        final Set<Integer> absCodes = new LinkedHashSet<Integer>();
        final Map<Integer, int[]> axisRanges = new LinkedHashMap<Integer, int[]>();
    }

    private static void parseCapabilities(String text, Map<String, Block> blocks) {
        if (text == null) return;
        Block cur = null;
        String section = "";
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            Matcher add = ADD_DEVICE.matcher(line);
            if (add.matches()) {
                cur = new Block();
                cur.path = add.group(1);
                blocks.put(cur.path, cur);
                section = "";
                continue;
            }
            if (cur == null) continue;
            if (line.startsWith("name:")) {
                cur.name = quotedValue(line);
                continue;
            }
            if (line.startsWith("location:")) {
                cur.location = quotedValue(line);
                continue;
            }
            if (line.startsWith("KEY (")) { section = "KEY"; }
            else if (line.startsWith("ABS (")) { section = "ABS"; }
            else if (line.startsWith("LED (") || line.startsWith("MSC (")
                    || line.startsWith("SW (") || line.startsWith("input props:")
                    || line.startsWith("events:")) {
                section = "";
                continue;
            }
            if (section.equals("ABS")) {
                Matcher am = ABS_LINE.matcher(line);
                if (am.find()) {
                    Integer code = ABS_CODES.get(am.group(1));
                    if (code != null) {
                        cur.absCodes.add(code);
                        int min = Integer.parseInt(am.group(3));
                        int max = Integer.parseInt(am.group(4));
                        cur.axisRanges.put(code, new int[]{min, max});
                    }
                }
            } else if (section.equals("KEY")) {
                Matcher hm = HEX_TOKEN.matcher(line);
                while (hm.find()) {
                    String tok = hm.group(1).toLowerCase(Locale.US);
                    // 跳过能力分组头里的 (0001)：line 已在上面截断为 section，不进入这里
                    int code = Integer.parseInt(tok, 16);
                    cur.keyCodes.add(code);
                }
                for (Map.Entry<String, Integer> e : KEY_CODES.entrySet()) {
                    if (line.contains(e.getKey())) cur.keyCodes.add(e.getValue());
                }
            }
        }
    }

    private static void parseInfo(String text, Map<String, Block> blocks) {
        if (text == null) return;
        Block cur = null;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            Matcher add = ADD_DEVICE.matcher(line);
            if (add.matches()) {
                String path = add.group(1);
                cur = blocks.get(path);
                if (cur == null) {
                    cur = new Block();
                    cur.path = path;
                    blocks.put(path, cur);
                }
                continue;
            }
            if (cur == null) continue;
            Matcher hm = HEX_ID.matcher(line);
            if (hm.matches()) {
                int v = Integer.parseInt(hm.group(2), 16);
                String k = hm.group(1);
                if (k.equals("bus")) cur.bus = v;
                else if (k.equals("vendor")) cur.vendor = v;
                else if (k.equals("product")) cur.product = v;
                else if (k.equals("version") && cur.version == 0) cur.version = v;
                continue;
            }
            if (line.startsWith("name:")) {
                cur.name = quotedValue(line);
            } else if (line.startsWith("location:")) {
                cur.location = quotedValue(line);
            } else if (line.startsWith("id:")) {
                cur.uniqueId = quotedValue(line);
            }
        }
    }

    /** 给测试/诊断：把候选转成一行文本。 */
    public static String describe(List<PadDevice> pads) {
        StringBuilder sb = new StringBuilder();
        for (PadDevice d : pads) {
            sb.append(d.path).append(" name=").append(d.name)
                    .append(" vid=0x").append(String.format(Locale.US, "%04x", d.vendor))
                    .append(" pid=0x").append(String.format(Locale.US, "%04x", d.product))
                    .append(" loc=").append(d.location)
                    .append(" uniq=").append(d.uniqueId)
                    .append(" ambiguous=").append(d.ambiguous)
                    .append('\n');
        }
        return sb.toString();
    }
}
