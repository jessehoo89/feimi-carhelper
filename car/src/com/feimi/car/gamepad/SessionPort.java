package com.feimi.car.gamepad;

import java.util.List;

/** 引擎使用的最小 ADB 会话面：授权、通道快照、总关闭。测试可注入假实现。 */
public interface SessionPort {

    final class AuthInfo {
        public final boolean ok;
        public final int port;
        public final boolean pubkeySubmitted;
        public final String message;
        public final String keyFingerprint;

        public AuthInfo(boolean ok, int port, boolean pubkeySubmitted, String message, String keyFingerprint) {
            this.ok = ok;
            this.port = port;
            this.pubkeySubmitted = pubkeySubmitted;
            this.message = message == null ? "" : message;
            this.keyFingerprint = keyFingerprint == null ? "" : keyFingerprint;
        }
    }

    final class ChannelInfo {
        public final String channelId;
        public final String kind;
        public final String service;
        public final int clientHash;
        public final int localPort;
        public final int firstLocalId;
        public final boolean open;
        public final long workerThreadId;
        public final long lastIoThreadId;
        public final long connectThreadId;

        public ChannelInfo(String channelId, String kind, String service, int clientHash, int localPort,
                           int firstLocalId, boolean open, long workerThreadId, long lastIoThreadId,
                           long connectThreadId) {
            this.channelId = channelId;
            this.kind = kind;
            this.service = service;
            this.clientHash = clientHash;
            this.localPort = localPort;
            this.firstLocalId = firstLocalId;
            this.open = open;
            this.workerThreadId = workerThreadId;
            this.lastIoThreadId = lastIoThreadId;
            this.connectThreadId = connectThreadId;
        }

        public String compact() {
            return channelId + " hash=" + clientHash + " port=" + localPort + " id=" + firstLocalId
                    + " open=" + open + " worker=" + workerThreadId;
        }
    }

    AuthInfo ensureAuthorized();

    List<ChannelInfo> channels();

    void closeAll();
}
