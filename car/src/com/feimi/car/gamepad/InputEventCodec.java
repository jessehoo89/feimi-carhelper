package com.feimi.car.gamepad;

import java.io.ByteArrayOutputStream;

/**
 * Linux input_event 分帧（64 位 24 字节：tv_sec u64 + tv_usec u64 + type u16 + code u16 + value s32）。
 * 不依赖 Android；支持任意切分、粘包、负数与越界，异常只计数不抛。
 */
public final class InputEventCodec {

    public static final int FRAME_SIZE = 24;
    public static final int EV_SYN = 0;
    public static final int EV_KEY = 1;
    public static final int EV_ABS = 3;
    public static final int SYN_DROPPED = 3;

    public static final class Event {
        public final long tvSec, tvUsec;
        public final int type, code, value;

        public Event(long tvSec, long tvUsec, int type, int code, int value) {
            this.tvSec = tvSec;
            this.tvUsec = tvUsec;
            this.type = type;
            this.code = code;
            this.value = value;
        }

        public String toString() {
            return "Event{type=" + type + ",code=" + code + ",value=" + value + "}";
        }
    }

    public interface Sink {
        void onEvent(Event e);
    }

    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private final int maxBuffer;
    private long framesParsed;
    private long bytesDiscarded;
    private long framesDroppedOnOverflow;

    public InputEventCodec() {
        this(64 * 1024);
    }

    public InputEventCodec(int maxBuffer) {
        this.maxBuffer = Math.max(FRAME_SIZE * 4, maxBuffer);
    }

    public synchronized void feed(byte[] data, int len, Sink sink) {
        if (data == null || len <= 0) return;
        if (len > data.length) len = data.length;
        buf.write(data, 0, len);
        byte[] all = buf.toByteArray();
        int off = 0;
        while (all.length - off >= FRAME_SIZE) {
            long sec = leLong(all, off);
            long us = leLong(all, off + 8);
            int type = leU16(all, off + 16);
            int code = leU16(all, off + 18);
            int value = leS32(all, off + 20);
            off += FRAME_SIZE;
            framesParsed++;
            if (sink != null) sink.onEvent(new Event(sec, us, type, code, value));
        }
        int remain = all.length - off;
        buf.reset();
        if (remain > 0) buf.write(all, off, remain);
        if (buf.size() > maxBuffer) {
            int drop = buf.size() / FRAME_SIZE;
            if (drop > 0) {
                bytesDiscarded += (long) drop * FRAME_SIZE;
                framesDroppedOnOverflow += drop;
                byte[] keep = buf.toByteArray();
                int keepFrom = drop * FRAME_SIZE;
                buf.reset();
                buf.write(keep, keepFrom, keep.length - keepFrom);
            }
        }
    }

    public synchronized int pendingBytes() { return buf.size(); }

    public synchronized long framesParsed() { return framesParsed; }

    public synchronized long bytesDiscarded() { return bytesDiscarded; }

    public synchronized long framesDroppedOnOverflow() { return framesDroppedOnOverflow; }

    public synchronized void reset() {
        buf.reset();
        framesParsed = 0;
        bytesDiscarded = 0;
        framesDroppedOnOverflow = 0;
    }

    private static int leU16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static int leS32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static long leLong(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFFL);
        return v;
    }

    public static byte[] frame(int type, int code, int value) {
        byte[] b = new byte[FRAME_SIZE];
        putU16(b, 16, type);
        putU16(b, 18, code);
        putS32(b, 20, value);
        return b;
    }

    public static void putU16(byte[] b, int o, int v) {
        b[o] = (byte) (v & 0xFF);
        b[o + 1] = (byte) ((v >>> 8) & 0xFF);
    }

    public static void putS32(byte[] b, int o, int v) {
        b[o] = (byte) (v & 0xFF);
        b[o + 1] = (byte) ((v >>> 8) & 0xFF);
        b[o + 2] = (byte) ((v >>> 16) & 0xFF);
        b[o + 3] = (byte) ((v >>> 24) & 0xFF);
    }
}
