package com.feimi.car.gamepad;

/** NativeBinDeployer 的生产 shell 后端：全部走 CONTROL 通道。 */
public final class ShellRemote implements NativeBinDeployer.RemoteShell {
    private final LocalAdbSession session;

    public ShellRemote(LocalAdbSession session) {
        this.session = session;
    }

    public String exec(String cmd) throws Exception {
        return session.controlShell(cmd);
    }

    public long push(byte[] data, String remotePath) throws Exception {
        return session.controlPush(data, remotePath);
    }
}
