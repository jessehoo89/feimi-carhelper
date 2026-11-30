package com.feimi.car.gamepad;

import com.feimi.common.adb.AdbStream;

/** 把 shared AdbStream 适配成引擎使用的长流通道；一个实例背后仍是一个 AdbClient/一个 socket。 */
public final class AdbChannel implements PadChannels.StreamReader, PadChannels.StreamWriter {
    private final AdbStream stream;
    private final boolean writer;

    public AdbChannel(AdbStream stream, boolean writer) {
        this.stream = stream;
        this.writer = writer;
    }

    public AdbStream stream() {
        return stream;
    }

    public void start(final PadChannels.Listener listener) {
        stream.start(new AdbStream.Listener() {
            public void onOpen(AdbStream s) {
            }

            public void onData(AdbStream s, byte[] data) {
                if (listener != null) listener.onData(data);
            }

            public void onClosed(AdbStream s, String reason) {
                if (listener != null) listener.onClosed(reason);
            }
        });
    }

    public void close(String reason) {
        stream.close(null, reason);
    }

    public boolean offer(byte[] frame) {
        return stream.offer(frame);
    }

    public void close(byte[] finalFrame, String reason) {
        stream.close(finalFrame, reason);
    }

    public boolean isOpen() {
        return stream.isOpen();
    }

    public int framesSent() {
        return stream.framesSent();
    }

    public AdbStream adbStream() {
        return stream;
    }
}
