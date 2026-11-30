package com.feimi.car.gamepad;

/** 实体手柄扫描端口；生产用 getevent -lp/-i，测试可注入语料。 */
public interface Discovery {
    PadDiscovery.Result scan();
}
