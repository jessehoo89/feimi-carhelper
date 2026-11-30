package com.feimi.car.gamepad;

/**
 * 一把手柄的归一状态 → 18 字节虚拟手柄帧。
 *
 * <p>轴序（帧 [1..12] 六个 uint16 LE）：X, Y, RX, RY, Z, RZ（左摇杆、右摇杆、LT、RT）。
 * 轴中心 32767；摇杆死区 6%；扳机按下 0.35 / 释放 0.30（迟滞防抖）。
 * 键 304–315 → bit0–11（A/B/X/Y/L1/R1/L2/R2/Select/Start/L3/R3，通用档位）。
 * 十字：ABS_HAT0X/Y 与 BTN_DPAD_*（544–547）都归一为 hatX/hatY。
 *
 * <p>线程安全：reader worker 更新、uhid ticker 取帧。纯 JVM 可测（只依赖 java.*）。
 */
public final class PadState {

    public static final int CENTER = 32767;
    public static final int AXIS_COUNT = 6;
    public static final int BUTTON_COUNT = 12;
    public static final double DEADZONE = 0.06;
    public static final double TRIGGER_ON = 0.35;
    public static final double TRIGGER_OFF = 0.30;

    private static final int[] AXIS_CODES = {0, 1, 3, 4, 2, 5}; // code → 帧序号
    private static final int[][] DEFAULT_RANGES = {
            {0, 65535}, {0, 65535}, {0, 65535}, {0, 65535}, {0, 1023}, {0, 1023}
    };

    private final int[] axis = new int[AXIS_COUNT];
    private final int[][] range = new int[AXIS_COUNT][];
    private final boolean[] triggerOn = new boolean[2];
    private int buttons;          // 12 位
    private int dpadMask;         // 1=up 2=down 4=left 8=right
    private int hatX, hatY;
    private long unknownEvents;
    private long ignoredEvents;

    public PadState() {
        for (int i = 0; i < AXIS_COUNT; i++) {
            axis[i] = (i == 4 || i == 5) ? 0 : CENTER;
            range[i] = new int[]{DEFAULT_RANGES[i][0], DEFAULT_RANGES[i][1]};
        }
    }

    /** 从 getevent -lp 的 min/max 设定每轴范围。 */
    public synchronized void setAxisRange(int code, int min, int max) {
        int idx = axisIndex(code);
        if (idx < 0) return;
        int lo = Math.min(min, max);
        int hi = Math.max(min, max);
        if (hi == lo) {
            if (code == 2 || code == 5) hi = lo + 1;
            else { lo = -32768; hi = 32767; }
        }
        range[idx][0] = lo;
        range[idx][1] = hi;
    }

    public synchronized int[] axisRange(int code) {
        int idx = axisIndex(code);
        if (idx < 0) return null;
        return new int[]{range[idx][0], range[idx][1]};
    }

    public synchronized long unknownEvents() { return unknownEvents; }

    public synchronized long ignoredEvents() { return ignoredEvents; }

    public synchronized int buttonBits() { return buttons; }

    public synchronized int hatX() { return hatX; }

    public synchronized int hatY() { return hatY; }

    public synchronized int axisValue(int index) {
        return index >= 0 && index < AXIS_COUNT ? axis[index] : 0;
    }

    /** 应用一个事件；返回状态是否可能变化（仅用于日志节流，不参与门控）。 */
    public synchronized boolean apply(InputEventCodec.Event e) {
        if (e == null) return false;
        switch (e.type) {
            case InputEventCodec.EV_SYN:
                if (e.code == InputEventCodec.SYN_DROPPED) {
                    releaseAllInternal();
                    return true;
                }
                return false;
            case InputEventCodec.EV_KEY:
                if (e.code >= 304 && e.code <= 315) {
                    int bit = 1 << (e.code - 304);
                    if (e.value != 0) buttons |= bit;
                    else buttons &= ~bit;
                    return true;
                }
                if (e.code >= 544 && e.code <= 547) {
                    int mask = 1 << (e.code - 544);
                    if (e.value != 0) dpadMask |= mask;
                    else dpadMask &= ~mask;
                    return true;
                }
                unknownEvents++;
                return false;
            case InputEventCodec.EV_ABS:
                return applyAbs(e.code, e.value);
            default:
                ignoredEvents++;
                return false;
        }
    }

    private boolean applyAbs(int code, int value) {
        if (code == 16 || code == 17) {
            int v = value < 0 ? -1 : (value > 0 ? 1 : 0);
            if (code == 16) hatX = v; else hatY = v;
            return true;
        }
        int idx = axisIndex(code);
        if (idx < 0) {
            unknownEvents++;
            return false;
        }
        int norm = normalize(idx, value);
        if (idx == 4 || idx == 5) {
            int t = idx - 4;
            if (norm >= (int) (TRIGGER_ON * 65535)) triggerOn[t] = true;
            else if (norm <= (int) (TRIGGER_OFF * 65535)) triggerOn[t] = false;
            axis[idx] = triggerOn[t] ? norm : 0;
        } else {
            if (Math.abs(norm - CENTER) <= (int) (DEADZONE * 65535)) norm = CENTER;
            axis[idx] = norm;
        }
        return true;
    }

    private static int axisIndex(int code) {
        for (int i = 0; i < AXIS_CODES.length; i++) if (AXIS_CODES[i] == code) return i;
        return -1;
    }

    private int normalize(int idx, int value) {
        int lo = range[idx][0];
        int hi = range[idx][1];
        if (hi <= lo) return CENTER;
        double f = ((double) value - lo) / ((double) hi - lo);
        if (f < 0) f = 0;
        if (f > 1) f = 1;
        return (int) Math.round(f * 65535.0);
    }

    /** 全部释放：键/hat/扳机清零，摇杆回中。断流/失焦/关闭必须调用。 */
    public synchronized void releaseAll() {
        releaseAllInternal();
    }

    private void releaseAllInternal() {
        buttons = 0;
        dpadMask = 0;
        hatX = 0;
        hatY = 0;
        for (int i = 0; i < AXIS_COUNT; i++) axis[i] = (i == 4 || i == 5) ? 0 : CENTER;
        triggerOn[0] = triggerOn[1] = false;
    }

    private int effectiveHatX() {
        if (hatX != 0) return hatX;
        int l = (dpadMask & 4) != 0 ? -1 : 0;
        int r = (dpadMask & 8) != 0 ? 1 : 0;
        return l + r;
    }

    private int effectiveHatY() {
        if (hatY != 0) return hatY;
        int u = (dpadMask & 1) != 0 ? -1 : 0;
        int d = (dpadMask & 2) != 0 ? 1 : 0;
        return u + d;
    }

    /** 生成 18 字节状态帧：`[0]=1`；`[1..12]` 六轴；`[13/14]` hat；`[15/16]` buttons；`[17]=0`。 */
    public synchronized byte[] frame18() {
        byte[] b = new byte[18];
        b[0] = 1;
        for (int i = 0; i < AXIS_COUNT; i++) putU16(b, 1 + i * 2, axis[i]);
        b[13] = (byte) effectiveHatX();
        b[14] = (byte) effectiveHatY();
        putU16(b, 15, buttons & 0x0FFF);
        b[17] = 0;
        return b;
    }

    public static byte[] neutralFrame() {
        byte[] b = new byte[18];
        b[0] = 1;
        for (int i = 0; i < 4; i++) putU16(b, 1 + i * 2, CENTER);
        putU16(b, 9, 0);
        putU16(b, 11, 0);
        b[13] = 0;
        b[14] = 0;
        putU16(b, 15, 0);
        b[17] = 0;
        return b;
    }

    private static void putU16(byte[] b, int o, int v) {
        b[o] = (byte) (v & 0xFF);
        b[o + 1] = (byte) ((v >>> 8) & 0xFF);
    }
}
