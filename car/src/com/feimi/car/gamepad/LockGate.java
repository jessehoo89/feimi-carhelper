package com.feimi.car.gamepad;

/** 引擎在授权后、扫描/部署/创建虚拟柄前必须通过的全局 owner 锁门控。 */
public interface LockGate {
    /** 首次获取（在 ADB 授权完成后调用）。 */
    boolean ensure();

    /** 每次引擎 tick 调用；到期时续租，持锁失败返回 false。 */
    boolean check();

    void release();

    String reason();
}
