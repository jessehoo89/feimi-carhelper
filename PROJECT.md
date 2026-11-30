# 飞谧车机助手 · 项目说明（正本）

> 唯一生产正本：`feimi-carhelper-gpl`（GPL-3.0）。归档副本 `feimi-carhelper` 仅保留历史资料，不再改生产代码。

## 当前版本

- 手机端 `com.feimi.phone`：2.1.0(28)
- 车机端 `com.feimi.car`：2.1.0(15)

## 构建

- 无 Gradle，纯命令行：`aapt2 → javac → d8 → zipalign → apksigner`
- Android SDK 映射到 `build/sdk/`（build-tools 34.0.0、platform-34），不入库
- `./build/build.sh all` 唯一交付 `build/out/feimi-phone.apk`；车机端 APK 是中间产物 `build/stage/feimi-car.apk`，自动打进手机 assets
- 构建硬门禁：javac 非 0 直接失败；车机 APK 不允许 `classes2.dex`；必须含 `assets/gamepad/arm64-v8a/feimi_uhid_pad`；手机内嵌车机 APK SHA 必须等于本次 stage
- 自研 helper：`./native/build_gamepad.sh`（arm64 交付），`--test` 另出 x86_64 测试件到 `tests/out/native/`（不入交付 assets）

## 多手柄接入（T-A 车机自持）

```text
GamepadService（exported=false）
 └ GamepadEngine（300ms 状态机 / 目标门控 / 2 槽）
    ├ CONTROL       1 条独立 AdbClient
    ├ READER P1/P2  各 1 条独立 AdbClient  → shell:cat /dev/input/eventN
    └ WRITER P1/P2  各 1 条独立 AdbClient  → shell:feimi_uhid_pad --slot N
本机 adbd 127.0.0.1:5555（失败回退 5556）
```

关键约束：

- **一条长流 = 一个 `AdbClient` 实例 = 一个 socket = 一个 local-id 空间**；不改造手机端独占 `AdbClient` 为多路复用器。
- 每条通道内部只有 1 个 I/O worker 读写 socket；30ms ticker 只投“最新状态”信箱（容量 2）。
- 2 实体 → P1/P2；第 3 把只显示未分配，不创建虚拟柄。
- 目标未选/非前台/无法判定 → 停读、释放全部按键、中性帧；3s 宽限后销毁虚拟柄（fail-closed）。
- 关闭/停机/被杀：中性帧 → 关流 → helper 收 EOF → `BYE` → 销毁 UHID；关闭后 10s 内无 ghost。
- 自研 helper 使用自有 VID `0xFE1A`、PID `0x1001/0x1002`，名称 `FeiMi Pad P1/P2`；不冒用厂商身份。
- 仅 arm64-v8a 交付；其他 ABI 安全禁用并显示原因。

## 已知限制（不得对外宣称已实车验证）

- 未在领克 900 + 实体手柄实车验证：`/dev/uhid` shell 权限、真实玩家编号、实体柄+虚拟柄双份输入、原车按键/触控冲突、休眠唤醒、游戏兼容与时延均为**未执行**。
- 同型号且无 `uniq/location` 的手柄标 ambiguous，需手动分配；第 2 把不会自动抢槽。
- 慢 OKAY/背压下信箱会合并中间帧（容量 2）；保证最终状态、按键释放与中性收尾，不保证每个中间帧都送达。
- L2 自动化使用宿主 `adb forward` 到 adbd，与 App 内直连 `127.0.0.1` 协议等价但网络路径不同。

## 测试入口

- `./tests/run.sh [port]`：既有 ADB 客户端 17 断言（现代 + legacy 两阶段）
- `./tests/gamepad/run_unit.sh`：L0 契约 + L1 引擎
- `./tests/gamepad/run_channel.sh`：L1 五通道/单 worker/变异（可设 `GP_B01_MS`/`GP_B02_MS`）
- `./tests/gamepad/run_backpressure.sh`：慢 OKAY 背压
- `./tests/gamepad/run_l2.sh`：`emulator-5554` 真实 adbd 五连接
- `./tests/gamepad/run_l3.sh`：模拟器真实 UHID 创建/输入/getevent/清理
- 证据目录：`tests/artifacts/<ID>/<UTC>/`

## 文档

- `docs/gamepad-integration-plan.md`：架构与安全门控
- `docs/gamepad-test-plan.md`：82 项测试计划
- `docs/gamepad-dev-report.md`：开发自测报告与逐项映射
