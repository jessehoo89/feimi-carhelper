package com.feimi.car.gamepad;

/** 长流通道抽象：生产实现包 AdbStream，测试用内存假实现；接口本身不依赖 Android。 */
public final class PadChannels {

    public interface Listener {
        void onData(byte[] data);

        void onClosed(String reason);
    }

    public interface StreamReader {
        void start(Listener listener);

        void close(String reason);

        boolean isOpen();
    }

    public interface ReaderFactory {
        StreamReader openReader(String eventPath) throws Exception;
    }

    public interface StreamWriter {
        void start(Listener listener);

        boolean offer(byte[] frame);

        void close(byte[] finalFrame, String reason);

        boolean isOpen();

        int framesSent();
    }

    public interface WriterFactory {
        StreamWriter openWriter(int slot, String helperPath, String token) throws Exception;
    }
}
