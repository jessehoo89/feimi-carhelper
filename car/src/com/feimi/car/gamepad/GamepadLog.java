package com.feimi.car.gamepad;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 200 条环形日志，供多手柄配置页诊断。 */
public final class GamepadLog {
    private final int capacity;
    private final ArrayDeque<String> lines = new ArrayDeque<String>();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    public GamepadLog() {
        this(200);
    }

    public GamepadLog(int capacity) {
        this.capacity = Math.max(20, capacity);
    }

    public synchronized void add(String msg) {
        String line = fmt.format(new Date()) + " " + (msg == null ? "" : msg);
        while (lines.size() >= capacity) lines.pollFirst();
        lines.addLast(line);
    }

    public synchronized List<String> tail(int n) {
        List<String> all = new ArrayList<String>(lines);
        int from = Math.max(0, all.size() - Math.max(0, n));
        return new ArrayList<String>(all.subList(from, all.size()));
    }

    public synchronized String tailText(int n) {
        StringBuilder sb = new StringBuilder();
        for (String s : tail(n)) sb.append(s).append('\n');
        return sb.toString();
    }
}
