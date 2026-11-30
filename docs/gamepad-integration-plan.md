# 飞谧车机助手 · 多游戏手柄接入架构与集成方案

| 项 | 值 |
|---|---|
| 文档版本 | v1.0 |
| 角色 | 手柄接入方案架构师（`feimi-pad-arch-20261126`） |
| 日期 | 2026-11-26 |
| 上游输入 | `docs/gamepad-test-plan.md` v0.1；`research/lynxctrl`（LynxCtrl 2.10 / versionCode 307）；两处飞谧工作区只读核对 |
| 本阶段边界 | 只读调研 + 本文档。未改生产代码、构建脚本、测试；未连接/安装/授权/重启真实设备；未发布或付费 |
| 设计坐标 | 生产方案以唯一正本 `feimi-carhelper-gpl` 为目标；任务指定的 `feimi-carhelper` 是归档副本，仅承载本文档 |


---

## 用户确认（2026-11-26，开发前）

1. **唯一生产正本**：`feimi-carhelper-gpl`。归档副本 `feimi-carhelper` 只承载设计与历史资料，不再修改其生产代码。
2. **首版范围**：仅 2 把实体手柄 → P1/P2 两个虚拟手柄；第 3 把起只显示“未分配”，不创建第 3 个虚拟设备。
3. **构建链**：允许从正本 Git HEAD 恢复 `build/build.sh`，并按本机 Android SDK 环境做最小必要适配；不引入 EAS SDK 或第三方预编译件。

> 本文已复制到正本 `docs/gamepad-integration-plan.md`；文中指向归档副本的路径仅作历史证据，生产落点一律以 `feimi-carhelper-gpl` 为准。安全门控与验收标准不变。

---

## 0. 执行结论

1. **唯一开发正本不是任务指定目录。** 任务指定的 `feimi-carhelper` 在 `ARCHIVED.md:1-10` 明确标注为 MIT 1.2.4 归档副本，正式开发正本是 `feimi-carhelper-gpl`（GPL-3.0，远端 `jessehoo89/feimi-carhelper`），当前 `2.0.3(27)/2.0.3(14)`、HEAD `e1872ff`。本阶段遵守“不擅自切换仓库”，**没有修改正本**；后续生产开发应经主管/用户确认后落到正本。
2. **推荐拓扑：T-A 车机自持。** 实体手柄接车机，车机端 App 经本机 adbd（`127.0.0.1:5555/5556`）以 shell 读取 `/dev/input/eventN`，并以 shell 启动**自研** UHID 辅助进程创建虚拟手柄。手机端不承担运行时链路，只承担装机、装后配置和可选能力自检。这样与领控研究的证据方向一致、无手机休眠/热点断链依赖，也把风险集中在可先做 P0 探测的一处。
3. **ADB 并发不改造现有独占 shell 为共享多路分发。** 采用“**一条长流 = 一个独立 `AdbClient` 实例 = 一个独立 socket = 一个本地 id 空间**”的隔离通道；控制/发现命令、P1 读取、P1 注入、P2 读取、P2 注入各用独立连接。已有 `shell()`、`streamToService()`、手机端 `adbLock` 和心跳语义保持不变。新增的只是长流的独立通道 API 与通道协调器。
4. **最小可用范围是 2 名玩家。** 研究件源码有 2 个实体 reader、4 个虚拟 pad 对象，但自动双人路径实际使用 P1=`reader→vpad1`、P2=`reader2→vpad3`；vpad2 是占位柄，vpad4 主要留给手动实验。第一版明确交付 2 实体/2 虚拟，不把占位与 knock 的不透明行为带进 MVP。
5. **原生注入件必须自研，不能复用研究件二进制。** 研究件把二进制放进授权加密包，明文树里没有 `uinput_pad`/`evgrabcat`；同时其分发受付费授权机制约束。复用会同时触发源码不可得与许可风险。方案只复用研究出的**接口事实**（发现命令、24 字节事件、18 字节包、30ms），实现另行用 C 编写并随 GPL-3.0 源码分发。
6. **当前不能直接跑构建或直接宣称方案已在领克900验证。** 两个仓库的 `build/build.sh` 都在工作区显示删除，`build/` 整目录缺失；归档副本缺 `ecarx-sdk.jar/.dex`，必失败。正本 `feimi-carhelper-gpl` 已去除 EAS SDK 依赖，只需恢复构建脚本并准备 Android SDK，故**正本可进入开发**；但 `/dev/uhid` shell 可写、真实玩家编号、双柄枚举与游戏兼容仍是实车 P0 门槛。
7. **开发结论：可分阶段进入开发，但不能按“已实车验证能力”直接量产。** 先完成构建链修复、测试同源、独立 ADB 通道和纯 JVM 契约测试；再在真实车机跑只读能力探针；探针通过后才允许开发/启用默认关闭的 UI 与注入链路。

---

## 1. 目标、边界与假设

### 1.1 目标

在不回归现有“ADB 装机、空间授权管理、万物全屏、手机上传安装”的前提下，为车机端增加可选的多游戏手柄能力：

- 支持 1–2 把实体手柄（USB 或经 Android 系统接入的蓝牙手柄均可，应用不直接管理蓝牙配对）；
- 固定玩家槽位 P1/P2，支持断连恢复、路径变化恢复和手动重排；
- 只在用户显式启用且目标游戏处于前台时创建虚拟手柄并转发输入；
- 关闭、退出目标、服务销毁或进程被杀时释放全部按键、销毁虚拟设备；
- 任何手柄链路异常都不得阻塞既有的安装、列表、心跳、全屏与上传功能；
- 默认关闭、可解释降级、日志可诊断。

### 1.2 关键假设（均显著标注，后续以实车结论替换）

- **A1**：领克900 的 adbd 允许从同机普通 App 发起 `127.0.0.1:5555` 或 `5556` 连接，并在车机屏完成 ADB 授权。研究件代码尝试这两个端口，但研究目录没有真实车辆成功日志；必须实车确认。
- **A2**：车机 adbd 派生出的 shell 身份可读 `/dev/input/event*` 并运行自研 UHID helper；helper 对 `/dev/uhid` 可写。研究件模拟器有 `uhid` 组且 `/dev/uhid` 可用，但那不是领克900。必须 P0 确认。备选 `/dev/uinput` 仅在 P0 同时证明可用时才纳入，不作为默认承诺。
- **A3**：游戏位于车机当前活跃显示/用户空间，且 `Geely.topPkg(1001/1002/1003)` 能反映其前台包名。现有 `Geely.topPkg` 已在飞谧实车路径中使用；若固件区域行为不同，退化为 shell `dumpsys window displays` 解析。
- **A4**：第一版玩家数上限为 2；第 3/4 把实体柄不作自动分配，只显示“暂不支持/未分配”，不静默合并。
- **A5**：正本目标车机为 64 位 ARM（高通 8295 平台量级）。若 `ro.product.cpu.abi` 非 `arm64-v8a`，功能以“不支持当前 ABI”安全降级；不承诺 32 位事件结构。
- **A6**：本阶段不执行任何设备操作，因此文中“可验证/待验证”均不等于通过。

---

## 2. 源项目事实盘点与证据等级

### 2.1 已由反编译 Java 源直接支持的事实

| # | 事实 | 源码锚点 | 对集成的意义 |
|---|---|---|---|
| E1 | 研究件不是走公开 `InputDevice` 回调，而是自带 ADB 客户端连本机 `5555/5556`，再用 `shell:` 服务执行命令和开长流 | `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/adb/AdbClient.java:59,184-233,264-343,437-462,1001-1146`；`AdbManager.java:128-201` | 无 Root 的候选路径存在；但实际 shell 权限/授权未在真实车机证实 |
| E2 | 实体手柄发现依赖 `getevent -lp` 解析 `add device … /dev/input/eventN`、`name:` 和 `BTN_GAMEPAD/BTN_SOUTH/…/ABS_HAT0X/ABS_HAT0Y` 能力；虚拟设备按名称 `wasser`/`Vendor_` 跳过 | `gamepad/ShellProcessReader.java:47-48,145-183,210-260,282-315` | 发现算法可独立重写；必须防自反馈 |
| E3 | 长流读取 `shell:cat /dev/input/eventN`，按 24 字节定长切包；`type ∈ {EV_KEY(1), EV_ABS(3)}` 才消费，LE16/LE32 解析 | `ShellProcessReader.java:317-369,399-496,524-547` | 事件契约明确；只支持 64 位内核 24 字节形式，32 位需另行探测 |
| E4 | 归一状态以六轴 + hat + 12 键集合表示；中心 32767，死区/扳机阈值 0.35；动作键 304–315 映射到 bit0–11 | `gamepad/GamepadState.java:23-33,57-77,111-257,370-395,450-491`；`PadSnapshot.java:10-100` | 测试计划附录 A 的契约成立 |
| E5 | 虚拟注入器由 shell 启动，Java 每 30ms 写 18 字节状态包；停止时关闭 ADB 流 | `gamepad/UhidVirtualPad.java:37-43,138-234,241-263,423-455,466-513`；`GamepadEngine.java:411-438` | 通道必须常驻、低延迟、可独立关闭；不能占用心跳 socket |
| E6 | 双人自动路径使用两路 reader 与 vpad1/vpad3；vpad2 启动时作占位，双实柄稳定后退役；vpad4 主要保留为手动能力 | `GamepadEngine.java:96-120,126-219,283-409,969-1169,1300-1485`；`UhidVirtualPad.java:37-43` | 研究件有 4 个虚拟对象不等于稳定支持 4 名玩家；MVP 取 2 名最可维护 |
| E7 | 虚拟设备名称/PID 伪装为 `wasser-virtual-gamepad`、`Vendor_045e_Product_02e0` 等 | `GamepadEngine.java:139-155`；测试计划附录 A.4 | 必须避免照搬伪装身份；自研件用自有 VID/PID，真实兼容性实测再决定是否需要兼容档 |
| E8 | `controllerNumber` 来自系统快照，且在 API 29+ 才有 `InputDevice.getControllerNumber()` | `GamepadEngine.java:670-803,1718-1955`；测试计划 §1 #15 | UI 玩家号需与实际系统值交叉验证，API 28 只显示槽位号 |
| E9 | BLE 异形布局按设备名含 `ble` 做键位/轴缩放；`PadLayoutTranslator.java:39-102` | 同一硬件族可能报不同 Linux keycode | 第一版可保留映射接口，但只在有真实语料时启用，避免误配 |
| E10 | 目标前台包名只被写入 `currentFocus` 并用于状态字符串；可见的引擎代码没有证据显示它会阻断虚拟柄输入 | `GamepadEngine.java:448-483,615-633`；`ForegroundWatcher.java:18-76` | 不能沿用“非目标自动静默”假设；飞谧必须自己实现硬门控 |
| E11 | 双实体通道的具体 `reconcileChannels` 反编译失败，只保留占位异常 | `GamepadEngine.java:884-889` | 精确分配算法证据不完整，MVP 不复制其复杂占位/knock 逻辑 |
| E12 | 研究件的手柄路径不直接管理蓝牙/USB：自研代码未调用 `BluetoothAdapter`/`UsbManager`，只从 `/dev/input` 读事件；`InputManager` 仅用于系统设备快照 | `ShellProcessReader.java:230-260,292`；`GamepadEngine.java:1989-2007`；全包 grep 无蓝牙/USB 主机 API | 连接方式由 Android 系统完成；飞谧不申请蓝牙/串口等权限，也不直接配对或断开手柄 |

### 2.2 文档结论、推断与不可复用项

- `research/lynxctrl/PROJECT.md:10-21` 记录了“18 字节/30ms、shell 启动 `uinput_pad`、写 `/dev/uhid`、两 reader/四虚拟柄”等研究结论。这属于**研究记录**，与 E5 的 Java 调用侧吻合；具体内核节点和 C 实现没有进入反编译树，不能算源码级证明。
- `GamepadCoreStore.java:17-24`、`CorePack.java:29,81-158` 显示注入件/抓取件来自授权加密 `gamepad_core`，并且有签名校验和付费 tier。明文树只有 `core.enc`、`lc_daemon.dat`，没有可见的 `uinput_pad` 或 `evgrabcat` ELF。**结论：不可从研究件提取、复制或绕过授权复用。**
- 研究目录的脚本 `run_app.sh`、`step1.sh`、`perm_boot.sh` 明确使用 emulator、`adb root`、SELinux permissive、`rootsu` 等研究环境手段；这些是拆壳/取证环境，不是产品代码的权限依赖。产品包声明了 Shizuku provider，但核心手柄路径调用自带 ADB，并不依赖 Shizuku。`su` 也未出现在产品源码调用中。**结论：产品本身看起来不走 root/Shizuku，但真实车机 shell 能力仍未证明。**
- **实车已验证：无。** 研究目录内未找到真实车辆上双实体手柄、玩家编号、原车冲突的成功日志/截图/结论。模拟器/root 环境的结果不能写成“实车已验证”。
- 原生 UHID 的真实节点、描述符、SELinux 许可、实体柄是否也会被游戏原生看到并造成双份输入，全部属于**待实车验证**。

### 2.3 许可与复用边界

1. 不复制研究件的 Java/Kotlin 源码、资源、加密 core、注入器、抓取器、授权/购买/签名逻辑；只使用公开可观察的协议事实和 Linux/Android 平台接口作为互操作用依据。
2. 自研 helper 使用自有设备标识（建议 vendor `0xFE1A`、product `0x1001/0x1002`），不冒用 Microsoft/Sony 等厂商 VID/PID。若真实游戏只接受特定厂商身份，必须单列兼容性决策，不默认伪装。
3. 新原生源码与飞谧 GPL-3.0 代码一起分发；保留版权与许可。若需要引用 Linux UAPI 头文件，按其所附例外处理，不引入 GPL 不兼容库。
4. 不把研究 APK 或其脱壳产物放进飞谧仓库、构建产物、CI 缓存或发布物。

---

## 3. 目标项目真实基线与开发正本

### 3.1 两个候选仓库

| 项 | `feimi-carhelper`（任务指定） | `feimi-carhelper-gpl`（正本） |
|---|---|---|
| 性质 | MIT 1.2.4 本地归档，`ARCHIVED.md:1-10` | 后续开发正本，GPL-3.0，远端 `jessehoo89/feimi-carhelper` |
| HEAD | `12484ed`（仅文档提交；源基线 `6649b19`） | `e1872ff` |
| 版本 | 手机 1.2.4(23) / 车机 1.3.3(10) | 手机 2.0.3(27) / 车机 2.0.3(14) |
| 构建依赖 | `ecarx-sdk.jar` + `ecarx-sdk.dex`（归档版强制） | **无第三方 SDK/预编译组件**；只用 Android SDK |
| 当前构建状态 | `build/build.sh` 被删除、`build/` 不存在、两 SDK 全盘未找到 → 必失败 | `build/build.sh` 同样被删除、`build/` 不存在；正本无 EAS 依赖，恢复脚本 + Android SDK 后可构建 |
| 是否需要改代码 | 不建议继续开发 | **唯一应落地生产修改的仓库** |

**判断：唯一开发正本是 `feimi-carhelper-gpl`。** 任务指定的 `feimi-carhelper` 仅保留本文档与历史资料。由于本阶段被明确限制“不得擅自切换开发仓库”，本文不修改正本；后续开发任务应由主管/用户确认后指向 `feimi-carhelper-gpl`。

### 3.2 构建链阻塞的准确结论

1. 归档副本与正本都不是“缺 `build.sh` 文件内容”：`git show HEAD:build/build.sh` 有完整 139/122 行脚本，只是工作区显示 ` D build/build.sh`。开发前置不是重写脚本，而是从各自 HEAD 恢复后按新需求增量修改；在正本上恢复即可。
2. 归档副本缺 `ecarx-sdk.jar/.dex`，`build.sh` 在车机端阶段会直接退出，不能作为本轮构建基准。
3. 正本 `feimi-carhelper-gpl` HEAD 的 `build.sh` 已移除 EAS SDK 检查与 `classes2.dex`，CI `.github/workflows/build-apk.yml:39-54` 只下载 Android build-tools/platform，`README.md:50-53` 明确无第三方库/预编译组件。故 P01 应针对正本重定义为：
   - 恢复 `build/build.sh`（从正本 HEAD）；
   - 将本机 Android SDK `build-tools/34.0.0` 与 `platforms/android-34` 映射到正本 `build/sdk/`；
   - 首次生成或还原固定 debug keystore；
   - `./build/build.sh all` 成功且 `out/` 仅有 `feimi-phone.apk`。
   - **不需要 EAS SDK secret**。测试计划 P01 中“必须放 ecarx-sdk”仅对归档副本成立。
4. 本机测试计划已记录 `/vol4/trae-home/home/android-sdk/build-tools/34.0.0`、`platforms/android-34`、`javac 17` 可用；可在正本中建立本地 SDK 映射，不进入 Git。
5. 原生 helper 构建可用本机 NDK `26.1.10909125` 的 `aarch64-linux-android24-clang`，但标准 `build.sh all` 不应强制要求 2.1GB NDK：源码和可复现脚本入库，产物按 SHA 纳入车机 assets；CI 可选重建校验。若采用“零自产预编译物”发布纪律，则把 NDK 安装加入 CI，作为独立门禁。

### 3.3 现有测试与 ADB 能力问题（已复核）

- 生产 `phone/src/com/feimi/phone/AdbClient.java`：845 行，SHA-256 `0c160ff5…`；测试副本 805 行，SHA-256 `4502af08…`，差 120 行。两者不是同一实现，现有绿灯不代表发布物。
- `tests/run.sh:12` 编译生产源，但 `tests/com/feimi/phone/TestMain.java` 所在包仍引用测试目录里的同名副本；应由编译顺序/路径清理，不能继续维护第二份。
- 生产 `AdbClient` 没有 `synchronized`，`nextLocalId++` 非原子，一个 socket 只有一条读循环；`shell()` 与 `streamToService()` 都会占用 socket 直到流 CLSE。**任何把长手柄流直接叠到同一对象的做法都会和心跳、安装、列表命令互锁。**
- 测试计划 §1 #8/#9 的判断正确；其 B02/B03/B10 的“同一连接多流并发”描述需按本架构改为“多独立连接通道隔离”，避免要求飞谧改造出一个高风险共享多路器。

### 3.4 正本代码落点（路径与行号）

- 车机清单：`feimi-carhelper-gpl/car/AndroidManifest.xml:7-104`，minSdk 24 / target 30，已有 INTERNET、FOREGROUND_SERVICE、RECEIVE_BOOT_COMPLETED。
- 车机控制台：`car/src/com/feimi/car/MainActivity.java:268-320`（两栏布局）、`:358-390`（标题栏 pill）、`:676-700`（footer）、`:1318-1339`（生命周期）。
- 车机自启：`car/src/com/feimi/car/BootReceiver.java:20-43`。
- 顶层/区域：`car/src/com/feimi/car/Geely.java:20-128`。
- 手机入口与装配：`phone/src/com/feimi/phone/MainActivity.java:192-210,627,781-805,856-880,1085-1100,1300-1338`。
- 构建：`build/build.sh`（正本 HEAD）`:55` 源文件收集、`:66-68` assets 自动打包、`:88-121` 交付把关。加 shared 源时只改 `find` 路径，绝不改交付语义。
- 测试：`tests/run.sh:12`、`tests/mock_adbd.py:225,363`、`tests/com/feimi/phone/TestMain.java:56-181`（17 断言基线）。

---

## 4. 拓扑选择

| 方案 | 读取端/注入端 | 证据贴合 | 无 Root/改系统 | 运行时可靠性 | 可维护性 | 结论 |
|---|---|---|---|---|---|---|
| **A. 车机自持（选定）** | 车机读实体柄 → 车机虚拟柄 | 高，对应领控 T-A | 候选；需 P0 证明 shell 能力 | 高，不依赖手机热点 | 中，需一次 ADB 授权与自研 helper | **采用** |
| B. 手机读取 → 车机注入 | 手机读手柄，ADB 送车机 | 研究未走该路，新增链路 | 高（复用手机已授权 ADB） | 低，手机休眠/断热点即失效 | 中高，两进程协调 | 不采用 |
| C. 手机远程控制车机手柄流 | 手机端编排，车机仅执行 | 非领控原型 | 高 | 低，且车机 UI 需反向通道 | 高 | 不采用 |
| D. Shizuku/root/系统特权 | 任意 | 研究产品未依赖 | **不满足** | 依赖外部权限 | 低 | 排除 |
| E. 直接复用研究 helper | 车机 | 本可高 | 视车机 | 不可分发/可审计性差 | 低 | 排除（许可+源码缺失） |

**选定路线 A**：车机端一次 ADB 授权 + 独立本地通道 + 自研 UHID helper。手机端仍负责装机与配置，不参与手柄运行时。

---

## 5. 总体架构

```text
车机端 com.feimi.car
┌─────────────────────────────────────────────────────────────┐
│ MainActivity（原有控制台）──“多手柄”入口──▶ GamepadActivity │
│                                             │ bind/poll     │
│ GamepadService（前台、exported=false） ◀────┘               │
│   ├─ GamepadEngine（状态机/编排/目标门控）                   │
│   ├─ LocalAdbSession（一次授权，五条独立 socket）            │
│   │    ├─ control channel（探测/部署/短命令）               │
│   │    ├─ reader P1（常驻 getevent 流）                     │
│   │    ├─ writer P1（常驻 helper stdin 流）                 │
│   │    ├─ reader P2                                         │
│   │    └─ writer P2                                         │
│   ├─ PadDiscovery / PadState / VirtualPadChannel             │
│   └─ NativeBinDeployer（assets → /data/local/tmp；校验）     │
│                                                             │
│ 本机 adbd ── shell ── cat /dev/input/eventN                 │
│            └─ shell ── 自研 feimi_uhid_pad P1/P2 ── /dev/uhid│
└─────────────────────────────────────────────────────────────┘
手机端 com.feimi.phone：装机/配置/可选能力自检，不参与实时手柄链路
```

### 5.1 组件职责

| 组件（建议包 `com.feimi.car.gamepad`） | 职责 |
|---|---|
| `GamepadService` | 前台服务、通知、用户开关、持有 Engine、广播/生命周期；不绑定 UI；`exported=false` |
| `GamepadEngine` | 总状态机；调用目标门控、ADB 会话、槽位协调器、日志；处理所有错误与重试预算 |
| `GamepadConfig` | SharedPreferences：`enabled`、`target_packages`、`slot_identity`、`swap`、`auto_start`；独立 200 行环形日志 |
| `LocalAdbKeys` | 车机端独立的 ADB KeyProvider；私钥只存 app 私有 SharedPreferences，不日志 |
| `LocalAdbSession` | 端口探测、首次授权串行化、五个独立 `AdbClient`/通道、总关闭 |
| `PadDiscovery` | 解析 `getevent -lp`，建立稳定设备身份，排除虚拟/非手柄/触摸/键盘 |
| `PadSlot` | 一个玩家槽的 reader+writer+state+lastSeen；单槽断开不拖垮另一槽 |
| `InputEventCodec` | 64 位 24 字节分帧、EV_KEY/EV_ABS、LE、SYN_DROPPED、越界丢弃/计数 |
| `PadState` | 轴/hat/按键归一；释放全部；生成 18 字节状态包 |
| `UhidChannel` | 启动 helper、等待 READY、30ms 写包、异常计数、关闭/回收 |
| `NativeBinDeployer` | 从 car assets 取 ELF，按内容 SHA 部署到 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`，权限 0700 |
| `TargetGate` | `Geely.topPkg` 或 shell 兜底判断目标是否前台；3s 宽限；非目标强制静音/销毁 |
| `GamepadActivity` | 车机端独立配置页：开关、目标选择、槽位状态、交换、诊断日志 |
| `shared/com/feimi/common/adb/AdbClient` | 从手机生产源抽出的单一 ADB 实现；新增独立长流通道 API；原 `shell()/streamToService()` 语义不变 |

### 5.2 两处既有契约注入点

- `MainActivity` 只在标题栏 pill 加一个可点击的“多手柄：关/开/暂停”，点击显式 `Intent` 打开 `GamepadActivity`；不改既有卡片比例和全屏/上传逻辑。
- `BootReceiver` 只在 `GamepadConfig.enabled()==true` 时启动 `GamepadService`；默认值 false，首次安装不改变原开机行为。

---

## 6. ADB 并发/隔离通道设计（关键）

### 6.1 决策

**不把长流叠加到生产 `AdbClient` 的现有 socket，也不将现有类改造成线程安全多路复用器。** 采用独立通道：

| 通道 | 数量 | 生命周期 | 操作 | 是否共享 socket |
|---|---:|---|---|---|
| CONTROL | 1 | 启动探测/部署/短命令时 | `getprop`、`getevent -lp`、部署校验、顶层兜底 | 否 |
| READER P1 | 1 | 有 P1 且目标前台时常驻 | `shell:cat /dev/input/eventN` 读长流 | 否 |
| WRITER P1 | 1 | 有 P1 虚拟柄时常驻 | `shell:/data/local/tmp/.../feimi_uhid_pad P1 …` 写 18B×30ms | 否 |
| READER P2 | 1 | 同上 | 同上 | 否 |
| WRITER P2 | 1 | 同上 | 同上 | 否 |

每条通道使用 **独立的 `AdbClient` 实例和独立 TCP 连接**。每个实例的 `nextLocalId`、读写线程、超时互不影响。这样可达到测试计划 B 组想要的并发效果，同时不必触碰手机端 `adbLock`/心跳。

### 6.2 关键时序

```text
User toggles ON
  → state=AUTH_CHECK
  → LocalAdbSession.ensureAuthorized()  // 仅 CONTROL 通道，串行
      connect 127.0.0.1:5555，失败再 5556
      若需要提交新公钥：提示用户在车机屏“允许+始终允许”
      失败/45s 无响应 → 可读错误，不重试刷屏
  → state=IDLE_ARMED
Target foreground & ≥1 pad
  → create reader channel(s)
  → deploy helper once (content SHA) then create writer channel(s)
  → state=RUNNING
Target 失焦 >3s / 用户关闭（Activity 退出不触发）
  → freeze readers, write neutral frames, close writers
  → close UHID so system sees no lingering controller
  → state=SUSPENDED/IDLE
```

- 首次授权必须由 CONTROL 通道完成并持久化 key，之后才允许并发通道连接，避免多个实例同时生成不同 RSA key。
- 通道 socket 使用 `setTcpNoDelay`、适当的读超时/心跳；长读通道不能使用全局 `socket.setSoTimeout` 来伪造心跳（会破坏常驻）。
- `android.os.Process.myUid()` 参与 `/data/local/tmp/feimi-carhelper/u<uid>/...` 路径，避免用户空间间互相覆盖；另外创建全局 owner lock（token）防止两个已安装空间同时创建同槽虚拟设备。

### 6.3 在共享 ADB 类中的最小增量

在抽出的 `AdbClient` 增加**不改变旧调用语义**的长流 API（示意命名，具体实现阶段定稿）：

- `openLongStream(String service, StreamCallback cb)`：只用于 **本实例独占 socket 且调用方不再同时使用该实例其他方法**；建立 `OPEN`、读循环、按 WRTE 回调、按 local id 校验 CLSE；提供 `writeFrame(byte[])` 与 `close()`。
- 所有回调必须标记什么线程；UI 不得在回调线程直接操作 View。
- `shell()`、`push()`、`streamToService()` 一行语义不改；仍有各自阻塞读循环。
- 以现有 `KeyProvider` 为唯一密钥源；并发连接前由串行认证阶段完成密钥准备。
- **每条通道内部只允许一个 I/O worker 触碰 socket**：
  - reader worker 负责读取 WRTE、回 OKAY、按 24B 分帧回调；
  - writer worker 负责读取服务端 OKAY/stdout，并把“最新状态”单槽信箱写为 WRTE；30ms ticker 只更新信箱，不直接操作 socket，绝不因慢消费堆满 33Hz 的旧帧；
  - 通道关闭/CLSE/异常只由该 worker 发布一次 `onClosed`，其他线程只发停止信号。
- `writeFrame(byte[])` 采用有界“最新帧覆盖”策略：轴/状态可丢旧帧，按键释放必须保证至少一次，不能把按键 up 吞掉；B12 断链释放由上层 `releaseAll` 兜底。
- 任何通道出现 IO 错误，只影响本槽/本链路；CONTROL 和另一玩家的通道保持运行。

**不选择的替代：**在单一 `AdbClient` 内新增“单读线程 + local-id 分发 + 写锁”以让五条流共存。它更省连接，但要重写 `shell/streamToService` 的读循环、改变手机端现有产品代码的风险面，且现有测试没有覆盖；MVP 不采用。

### 6.4 测试计划的对齐调整（供测试设计员升版）

- **B02**：应由“同一连接开 4 条流”改为“4 条/5 条独立连接通道并发 + 各自心跳/命令”；断言**不存在任何共享 socket/共享 `AdbClient` 实例**。
- **B03**：验证“每个通道只接受本通道 local id，异通道的 OKAY/CLSE 不会串入”；无需制造同一 socket 的跨流乱序。
- **B10**：验证每个通道的 local id 独立，不出现跨实例读写；若代码出现将两条通道共用同一 `AdbClient` 的路径，直接判失败。
- **B11**：既有手机心跳与车机本机手柄通道是不同进程/不同 socket；新增“在车机长流运行时，手机远程自动化安装/列表/心跳均不退化”E2E 用例。
- 测试计划 P01 的 EAS SDK 前置只适用于归档副本；对正本删掉该条件，改用 Android SDK 映射。

---

## 7. 功能设计

### 7.1 发现与稳定身份

- 连接方式由 Android 系统完成：蓝牙/USB 只决定设备如何出现在 `/dev/input`，本功能不直接调用蓝牙配对/USB Host 接口、不申请相应权限。使用 shell `getevent -lp` 获取设备块；必须同时具备手柄按钮能力和至少一个方向轴/hat；键盘、触摸屏、电源键、车载硬键排除。
- 排除自建虚拟设备：名称前缀 `FeiMi Pad`、已知自建 VID/PID、`vendor:` 匹配自有 vendor；也排除任何路径被当前 session 标记的虚拟节点。
- 设备身份不得用 `/dev/input/eventN`：
  - 首选 `name + uniq/phys + vendor + product + version + location`（`getevent -i`/sysfs 能拿到什么就用什么）；
  - 缺失唯一字段时退化为 `name + vendor + product`；
  - 两把同型号且没有 `uniq/location` 时标为 **ambiguous**，不静默猜测；UI 提示“请按手柄按键识别/手动分配”，直到用户确认。
- 扫描间隔 2s；设备节点变化后 2 个周期内恢复；`SYN_DROPPED` 或读取断流时先 `releaseAll()`，再接续。

### 7.2 玩家槽位

| 规则 | 设计 |
|---|---|
| 槽数 | P1/P2，第一版最多 2 名 |
| 分配 | 首次出现按扫描顺序进空闲槽；保存身份→槽位偏好 |
| 拔插 | 存活手柄不换槽；重插相同身份回原槽；未知新设备不抢占已占槽 |
| 同型号 | 有唯一 `uniq/phys/location` 时按身份稳定；无唯一信息时拒绝自动第二分配，需 UI 手动 |
| 手动重排 | 交换 P1/P2 时先释放两路、关闭两虚拟柄，再按新映射重建，避免瞬时串键 |
| >2 | 显示“最多 2 名，本设备未分配”，不创建第 3 个虚拟柄 |
| 玩家号 | API29+ 显示系统 `ControllerNum` 作为“系统编号”与槽位号并列；API<29 只显示槽位号，不冒充系统号 |

> 研究件有复杂 vpad2 占位/knock 编排（`GamepadEngine.java:1352-1485`），但其 `reconcileChannels` 未能反编译，且占位意图未在实车验证。MVP 不复制；若实车发现游戏只认旧式编号，再把它作为隔离的兼容实验，不影响基础 2 槽路径。

### 7.3 输入归一与事件契约

- 事件帧：64 位 Android `input_event`，24 字节；按 `tv_sec(8)+tv_usec(8)+type(2 u16)+code(2 u16)+value(4 s32)` 解析。
- 仅 EV_KEY(1)/EV_ABS(3) 消费；EV_SYN 用于分段/重同步，不直接送入状态包；`SYN_DROPPED` 触发重同步/释放。
- 轴：ABS_X(0)、ABS_Y(1)、ABS_RX(3)、ABS_RY(4)、ABS_Z(2)、ABS_RZ(5)、ABS_HAT0X(16)、ABS_HAT0Y(17)。
- 键：304–315 → bit0–11；304/305/306/307/308/309/310/311/312/313/314/315 按设备档位映射为 A/B/X/Y/L1/R1/L2/R2/Select/Start/L3/R3；不同厂商/连接方式的实际码义必须用真实 `getevent` 语料校正。注意研究件的 `KEY_MAP` 对 310/311 与 312/313 的定义与常见 Xbox 布局存在差异；实现必须用“物理模型档位”而非照抄研究映射。
- 轴范围：从 `getevent -lp` 的 `min/max` 读取每轴范围并归一到 0–65535；中心 32767；未知范围按 0–255/0–65535 双候选探测。第一版必须输出测试计划 A05/A07/A11 的契约。
- 扳机阈值 0.35；释放 hysteresis 需避免抖动风暴。未知轴/键只计数，不误映射。
- 生成 18 字节：
  - `[0]=1`；`[1..12]` 六个轴 uint16 LE；`[13]` hatX int8；`[14]` hatY int8；`[15..16]` buttons uint16 LE；`[17]=0`。
  - 30ms tick；无变化也可发送或不发送需在测试中固定，建议保持固定 tick 以便稳定状态机。
- 32 位内核事件结构可能是 16 字节；正本目标 arm64 第一版只承诺 24 字节，检测到 `ro.product.cpu.abi!=arm64-v8a` 时安全禁用并给出提示，不猜长度。
- 已知 BLE 外设的 307/308/310/311 等布局按测试计划 A09 作为可选档位，在实车或真实语料确认前不默认全局启用。

### 7.4 UHID helper 设计

**实现形态**：`native/gamepad/feimi_uhid_pad.c`（自研，GPL-3.0），ARM64 静态/NDK 编译产物作为车机 assets；通过本地 adb shell 执行，不进入普通 App 进程的 JNI 路径。

命令参数固定、不可由目标 App/外部输入拼接：
`--slot 1|2 --vid 0xFE1A --pid 0x1001|0x1002 --name "FeiMi Pad P1|P2" --token <32 hex>`。

启动协议：

1. 打开 `/dev/uhid`；若 P0 证明 `/dev/uinput` 可写，可在 `--backend auto` 下作为备选实现；默认不承诺 uinput。
2. 创建 HID 手柄描述符（标准 Game Pad、六轴、hat、12 键）；发送中性状态。
3. stdout 输出一行 `READY <slot>`；失败输出 `ERR <code> <reason>` 并退出非 0；日志不包含密钥或路径外敏感信息。
4. 从 stdin 读取恰好 18 字节帧，写 UHID input event；遇到 EOF/父进程关闭立即退出并销毁设备；SIGTERM 同样清理。
5. 退出前输出 `BYE`；不写 shell 配置、不改系统文件、不常驻后台。

输出设备身份使用自有 VID/PID；若标准 HID 描述符在领克900游戏中不被识别，优先调整报告描述符/键位档，不直接冒用他人厂商身份。

### 7.5 目标门控与“原车控制不冲突”

这是 MVP 必须强制、不能做成“尽力而为”的规则：

- 用户必须选择至少一个目标 App（从车机已安装可启动应用中选择；或“绑定当前前台 App”）。默认空集合，功能只处于“已启用/等待目标”，不创建虚拟柄。
- 每 300ms 读取 `Geely.topPkg(1001/1002/1003)`；如果 `targetPackages` 不含当前顶层，进入 `SUSPEND`。
- `SUSPEND` 宽限 3s，以容忍系统音量层/通知/权限弹窗短暂夺焦：
  - 立刻停止读实体事件；
  - 立即向每个虚拟柄发中性帧并 `releaseAll`；
  - 宽限到期仍非目标：关闭 writer/reader，销毁虚拟设备；
  - 目标回来：重新创建同槽虚拟柄，恢复身份映射。
- 如果 `Geely.topPkg` 不可用，使用 CONTROL 通道 `dumpsys window displays` 解析 `mCurrentFocus/mFocusedApp`；仍不可判定则“非目标”处理（fail-closed），不允许盲注入。
- 不拦截触摸屏、键盘、方向盘/媒体键，不调用 `input keyevent`、不替换系统输入服务。实体柄默认仍由 Android 原生派发；虚拟柄只是附加设备。**“实体柄仍可能被游戏原生看到”列为实车风险。**
- 关闭开关：停止一切读/写，关虚拟设备，清除 owner lock；10s 内 `getevent -lp` 不应再出现自建设备。

### 7.6 状态机与断连

```text
OFF → AUTH_CHECK → ARMED → RUNNING ⇄ SUSPENDED
             ↓          ↓         ↓
          AUTH_FAILED  PAD_DEGRADED  TARGET_LOST
             ↓          ↓
          OFF/ERROR  重新发现 ≤5s
```

- `AUTH_CHECK`：本地 ADB 连接 + 45s 授权等待；失败给出“车机屏允许调试/重启 adbd”类可读结论，指数退避后停止自动重试。
- `ARMED`：无可用实体柄，不创建虚拟设备。
- `PAD_DEGRADED`：某路 reader 断流；只清该槽，不换另一槽的编号；每 2s 重发现，≥2 次失败则关闭该槽虚拟柄。
- `RUNNING`：任一 writer 失效时，立即对应关闭 reader，避免静默丢键；该槽重新部署。
- 服务 `onDestroy`：先释放状态，再关闭所有通道，再 kill 本进程 token 的 helper；不能只发 CLSE 就假设系统移除设备。
- 进程被杀：所有 socket 关闭 → helper stdin EOF → helper 自退出 → UHID 移除；下次启动先清理同一 token 的残留。
- 不做后台无限复活；`START_NOT_STICKY`/显式 BOOT 自启仅按用户偏好，避免幽灵注入。通知提供“停止”操作。
- 页面退出不停止服务；只有用户关开关或目标长期不在才暂停。Activity 退出只解绑。

### 7.7 UI（车机端最小可用）

新增 `GamepadActivity`（独立页面，不挤三张既有卡片）：

1. `启用多手柄接入` 开关（默认关；首次打开需确认“将申请本机 ADB 调试权限，仅用于手柄读写”）。
2. `目标应用` 选择：已安装可启动 App 列表 + “绑定当前前台”；允许多选，持久化；未选择时提示不能开始注入。
3. 槽位卡片：
   - P1/P2：设备名称、`eventN` 短路径、连接状态、最近事件秒数、虚拟柄 alive；
   - “交换 P1/P2”“重新发现”“清空映射”按钮；
   - 第 3 把起显示“未分配（最多 2 人）”。
4. 状态横幅：`等待授权`、`等待目标`、`等待手柄`、`运行中`、`暂停（目标不在前台）`、`权限/ABI 不支持`、`错误原因`。
5. 诊断：本地 ADB 端口/轨迹、`/dev/uhid` 能力、当前 ABI、helper SHA、日志最近 200 行；车机无剪贴板，因此提供可选择/截图的完整文本，必要时同步到 logcat。
6. 车机控制台入口：`MainActivity` 标题栏/`footer` 增加“多手柄”小 pill，颜色沿用现有 C_SUB/C_ACCENT；不新增大块卡片、不改变原两栏尺寸。

### 7.8 权限、隐私与攻击面

- 不新增 Android 危险运行时权限。必要时只新增 `POST_NOTIFICATIONS`（target 30 下非必需，默认不加）。`INTERNET`/`FOREGROUND_SERVICE`/`RECEIVE_BOOT_COMPLETED` 已在正本清单。
- 车机端 ADB 私钥存 app 私有 `SharedPreferences`，`allowBackup=false` 已存在；不导出、不写日志、不通过文件共享。
- 本地 ADB 授权是用户级 shell 能力，不是 root；UI 必须说明用途，且仅由用户点开关触发，不能后台偷偷连接。
- `GamepadService` 与 `GamepadActivity` 均 `exported=false`；通知使用显式 PendingIntent；不暴露 Binder 给其他应用。
- 所有 shell 命令以固定常量+校验后的槽号/路径拼接，无用户输入进入 shell。
- 部署路径限定 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`，文件权限 0700；退出删除临时文件和二进制（保留缓存可下次复用但需哈希核验）。
- 运行时不发起外部网络；不收集手柄唯一标识到日志之外。

---

## 8. 精确改动清单（针对正本 `feimi-carhelper-gpl`）

> 下表是开发派单依据；本阶段**不改任何一项**。任务指定归档副本仅放本文档；如需在归档副本开发，先停下并确认正本归属，否则会产生双轨。

### 8.1 构建与公共 ADB

| # | 文件 | 改动 |
|---|---|---|
| F1 | `build/build.sh` | 从正本 HEAD 恢复；`build_module` 的 `find "$dir/src" "$work/gen"` 改为同时收集公共源（如 `"$ROOT/shared/src"`）；保留 `assets` 自动打包与唯一交付校验。**不改 EAS/classes2 语义（正本本就无）。** |
| F2 | `shared/src/com/feimi/common/adb/AdbClient.java` | 从 `phone/src/com/feimi/phone/AdbClient.java` 抽出到公共源，改 package；保留 `KeyProvider`、认证双变体、`shell`、`push`、`streamToService` 语义；新增独占长流 API。 |
| F3 | `phone/src/com/feimi/phone/MainActivity.java` | 仅把 `AdbClient` import 改为公共包；不改装配/命令/UI 流程 |
| F4 | 删除 `phone/src/com/feimi/phone/AdbClient.java` | 迁移后不保留第二份 |
| F5 | `tests/run.sh` | 编译 `shared/src/.../AdbClient.java`，不再编译 tests 副本；后续把 `TestMain` import 改公共包 |
| F6 | `tests/com/feimi/phone/AdbClient.java` | 删除旧 805 行副本（实现阶段，不在本阶段） |
| F7 | `tests/mock_adbd_pad.py`（新建） | 单连接协议语义照旧，但增加多连接/多通道驱动与故障注入；不得替换原 mock |
| F8 | `native/gamepad/feimi_uhid_pad.c`、`native/build_gamepad.sh`（新建） | 自研 UHID helper 源码 + NDK 构建脚本；生成 arm64 产物 |
| F9 | `car/assets/gamepad/arm64-v8a/feimi_uhid_pad`（新建） | 车机 assets；构建脚本自动入包，不复制研究件 |
| F10 | `.github/workflows/build-apk.yml` | 可选：若要求源构建，加入 NDK；至少校验 assets 内 helper ELF ABI/SHA 与 `classes2.dex` 不存在 |

### 8.2 车机端

| # | 文件 | 改动 |
|---|---|---|
| F11 | `car/AndroidManifest.xml` | 增加 `GamepadActivity`（exported=false、launcher 不可见）、`GamepadService`（exported=false）；不添加危险权限 |
| F12 | `car/src/com/feimi/car/MainActivity.java` | 新增 `pillPad` 字段/初始化/点击；复用一个显式 Intent 打开 GamepadActivity；`refresh()` 更新“关/开/暂停/不可用”；`onDestroy` 不停止服务 |
| F13 | `car/src/com/feimi/car/BootReceiver.java` | `GamepadConfig.enabled()` 为 true 时启动 GamepadService；默认不启动 |
| F14 | `car/src/com/feimi/car/gamepad/GamepadService.java` | 前台服务、通知、Binder/静态快照、生命周期、owner lock、统一错误 |
| F15 | `car/src/com/feimi/car/gamepad/GamepadEngine.java` | 状态机、协调器；不阻塞主线程 |
| F16 | `car/src/com/feimi/car/gamepad/GamepadConfig.java` | prefs、日志环、版本化配置、损坏回退 |
| F17 | `car/src/com/feimi/car/gamepad/GamepadLog.java` | 200 条环日志 + 可读诊断；独立于其他模块日志 |
| F18 | `car/src/com/feimi/car/gamepad/LocalAdbKeys.java` | 车机端 ADB 私钥 Provider，SharedPreferences |
| F19 | `car/src/com/feimi/car/gamepad/LocalAdbSession.java` | 端口探测、授权串行、每通道独立 AdbClient、总关闭、健康状态 |
| F20 | `car/src/com/feimi/car/gamepad/PadDiscovery.java` | `getevent -lp/-i` 解析、身份/能力/排除规则 |
| F21 | `car/src/com/feimi/car/gamepad/PadSlot.java` | reader/writer 单槽协调、热插拔、释放 |
| F22 | `car/src/com/feimi/car/gamepad/InputEventCodec.java` | 24 字节分帧/LE/边界/计数 |
| F23 | `car/src/com/feimi/car/gamepad/PadState.java` | 轴/hat/键归一、中性、18B 编码 |
| F24 | `car/src/com/feimi/car/gamepad/UhidChannel.java` | helper 启动、READY、30ms 节拍、关闭与回收 |
| F25 | `car/src/com/feimi/car/gamepad/NativeBinDeployer.java` | assets SHA/部署/权限/残留清理 |
| F26 | `car/src/com/feimi/car/gamepad/TargetGate.java` | Geely 三区 + dumpsys fallback；3s 宽限；fail-closed |
| F27 | `car/src/com/feimi/car/gamepad/GamepadStatus.java` | 不可变状态快照，UI 不读 Engine 内部 |
| F28 | `car/src/com/feimi/car/GamepadActivity.java` | 独立页 UI、目标选择、槽位、诊断 |
| F29 | `phone/src/com/feimi/phone/MainActivity.java`（可选） | 装后自检：`getprop ro.product.cpu.abi`、`getevent -lp`、`/dev/uhid` 可读/可写、adbd 端口；**不在安装阶段启用功能** |

### 8.3 版本与文档

| # | 文件 | 改动 |
|---|---|---|
| F30 | `phone/AndroidManifest.xml`、`car/AndroidManifest.xml` | 发版时单调递增：建议 car 2.1.0(15)、phone 2.1.0(28)（最终由主管定；不得倒退） |
| F31 | `README.md`、`DISCLAIMER.md` | 更新多手柄实验范围、权限解释、无 root/无系统改动的边界、ABI/设备限制 |
| F32 | `docs/gamepad-integration-plan.md`（正本副本） | 开发落地时把本文复制到正本 docs 或更新本文件指针；本阶段只写入归档目标路径 |

> 文件行号会随改动漂移；派单时以类名/方法名 + 当前 HEAD 为锚点复核。

---

## 9. 开发步骤（可直接派任务）

### WP0 正本与基线确认（前置，0.5 人日）

- 主管/用户确认生产开发正本为 `feimi-carhelper-gpl` @ `e1872ff`；不擅自动归档仓库。
- 记录基线：版本 2.0.3(27)/2.0.3(14)，两 APK/源码 SHA，测试计划基线更新为 `e1872ff`。
- 产出：正本开工记录（不属于代码改动）。

**通过条件**：唯一 repo、唯一 HEAD、唯一版本号写入派单表；若未确认，后续只做 L0/L1 本地验证，不合入生产。

### WP1 构建链修复（前置，0.5–1 人日）

- 在正本从 `git show HEAD:build/build.sh` 恢复 `build/build.sh`，**不改内容**；创建本地 `build/sdk` 映射到现有 Android build-tools/platform-34；不把 SDK 入库。
- 运行基线 `./build/build.sh all`，记录 `build/out` 内容、APK sha256、内嵌 car APK sha256。
- 跑 `./tests/run.sh` 记录当前 17 断言基线（应通过或记录既有失败，不掩盖）。
- 不在归档副本上补 EAS SDK；不把 `phone/assets/feimi-car.apk` 当作正式构建替代。

**通过条件**：`build.sh all` 退出 0；`build/out/` 仅 `feimi-phone.apk`；`unzip -l` 含 `assets/feimi-car.apk`；车机 APK 仅 `classes.dex`；基线测试结果有证据文件。

### WP2 测试同源 + ADB 独立通道（1–1.5 人日）

- 抽出公共 `AdbClient`（F2–F6）；跑既有 17 断言，确认完全等价。
- 为长流增加独立通道 API；编写测试 `AdbChannelTest`，证明同一 `AdbClient` 不放两条并发流、5 条通道各自 socket/local-id 独立。
- 扩展 `mock_adbd_pad`（F7）支持多连接、授权拒绝、CLSE、NOCLSE、慢消费；原 `mock_adbd.py` 不动。
- 更新 B02/B03/B10/B11 对应测试描述（不改既有测试断言）。

**通过条件**：E01 17 断言全绿；新增 B 组并发用例全绿；源码树中只有一份 ADB 实现；不出现 `tests/.../AdbClient.java`。

### WP3 纯 Java 契约（L0，1 人日）

- 实现 `InputEventCodec`、`PadState`、`PadDiscovery` 的纯 Java 可测核心；不在 Android 依赖中写业务算法。
- 用测试计划 A01–A12 与 C03/C04/C07/C08/C13 的 L0/L1 部分；覆盖 24B、跨包、负值、EV_SYN/EV_SYN_DROPPED、304–315、轴边界、18B golden。
- `getevent` 语料至少 8 类（测试计划 §4.3）。

**通过条件**：A01–A06、A10–A12 阻塞项全绿；C03/C04/C07/C08/C13 的纯逻辑断言通过；无删断言/放宽阈值。

### WP4 自研 UHID helper 与能力探针（1–2 人日）

- 实现 C helper（标准 HID、自有 VID/PID、18B 帧、30ms、EOF 清理）与 NDK 构建脚本。
- 加 `--probe` 模式：只打开 `/dev/uhid`（或经 P0 确认的 `/dev/uinput`）并打印 backend，不创建设备；永远不在本阶段对真车自动运行。
- L1 fake 注入器确认包格式/周期/半包/EOF；L2 模拟器（`emulator-5554`）测试真实 `getevent` 格式与 adbd 多连接。
- **P0 实车探针**（由有权限角色执行，非本架构阶段）：`id`、ABI、`ls -lZ /dev/uhid /dev/uinput`、`getevent -lp`、`dumpsys input` 的 `ControllerNum`、`df /data`；用 `--probe` 确认 shell 可打开。若失败：不进入 UI/合入，先评审是否有无 Root 替代；不默认引入 root/Shizuku。

**通过条件**：L1 A06/B01/B04/B05/B06/B12 全绿；模拟器 L2 无异常；实车 P0 通过后才有 L3/L4 资格。

### WP5 车机服务/门控/槽位（1.5 人日）

- `LocalAdbSession` 五通道、`NativeBinDeployer`、`PadSlot`、`UhidChannel`、`GamepadEngine`、`TargetGate`、`GamepadConfig/Log`。
- 目标未前台 -> fail-closed；任何异常不得触碰 `FullscreenService`、`UploadServer`。
- 完成 C/D 组 L1：单柄、双柄、同型号、路径变化、断连、释放、残留、锁、错误降级。

**通过条件**：C01–C08、C11、C13、C16 过；D01–D03、D06、D07、D09 过；E02 并发回归过。

### WP6 车机 UI 与入口（1 人日）

- `GamepadActivity`、`GamepadService` binder、`MainActivity` 入口、`BootReceiver`（默认关）。
- 所有目标选择、槽位显示、交换、诊断和关闭路径；Activity 退出不停止服务；服务销毁清理。
- 横竖屏/不同分辨率/触控热区；不改变原控制台卡片尺寸。

**通过条件**：UI 手工验收 + C16 配置持久化；页面退出/服务回收/重启路径可重复；`exported=false`。

### WP7 全量回归与实车验收（2–3 人日，依赖车机/手柄）

- 依次跑测试计划 E01–E08、F01–F10；严格使用独立测试角色签署证据。
- 安全清单：不改 `/system`、不 root、不 remount；无幽灵设备；关闭 10s 内消失；原车键/触控与基线一致。

**通过条件**：测试计划 §8 的阻塞清单全绿；F01–F06/F08–F10 过；未通过不得发布；F07/C12 可延后但登记。

### WP8 文档与发版（0.5 人日）

- README/DISCLAIMER/正本 docs 更新；版本号按规则 bump；`./build/build.sh all` 产出唯一 APK；记录 sha256。
- 不发布研究件或未经实车验证的“完整支持”声明。

---

## 10. 验收标准（与测试计划对应）

### 10.1 自动化/构建门槛（必须）

| 类别 | 判据 | 对应 |
|---|---|---|
| 构建 | 正本 `all` 退出 0；out 仅 phone APK；内嵌 car | GP-P01、E08 |
| 同源 | 生产与测试仅一份 `AdbClient`；17 断言不删 | GP-P02、E01 |
| ADB | 独立 socket 通道；无跨流串包；断链唯一关闭；授权超时/拒绝可读 | B01–B04、B06–B12 |
| 事件 | 24B 分帧、neg/clamp、SYN_DROPPED、304–315、18B golden、30ms | A01–A06、A10–A12 |
| 手柄 | 单/双、同型号、交换、断连/路径变化、不粘连、残留清理 | C01–C08、C11、C13、C16 |
| 异常 | 无 `/dev/uhid`、helper 缺失、授权撤销、字段缺失安全降级 | D01–D03、D06、D07、D09 |
| 回归 | 安装、推送、空间、全屏、上传均不变 | E02–E08 |
| 安全 | 无 root/系统修改、无危险新权限、服务不可导出、日志不含密钥 | F01/F09 |

### 10.2 实车/实体手柄门槛（必须，不能由 JVM/mock 替代）

1. **P0 能力**：车机 `adbd` 本机端口可达并完成用户授权；shell 的 ABI/`id`/`/dev/uhid` 权限与 `--probe` 结果通过。
2. **单柄全键**：A/B/X/Y、LB/RB、LT/RT、双摇杆、十字、Start/Select/L3/R3，游戏内全生效。
3. **双柄分玩家**：两把同型号同时连接；UI 槽位、系统 `ControllerNum`、游戏内玩家 1/2 一致或明确映射，无交叉。
4. **原车无冲突**：未接/接柄未开/接柄开功能三段，方向盘键、触控、音量/空调、倒车切换行为一致；虚拟柄不得在非目标时向系统送方向/返回/HOME。
5. **热插拔/休眠**：拔插、路径变更、休眠唤醒、热点断开重连 ≤5s 恢复，原槽不回退/不乱跳，无残留柄。
6. **生命周期**：页面退出服务仍按用户意图运行；强制停止/杀进程/服务销毁后 10s 内无 ghost UHID、无粘连键；重启车机按偏好安全重建。
7. **兼容/时延**：至少一款多人本地游戏；延时 P95 目标 ≤50ms、最大 ≤120ms（实车采样后标定）；30 分钟混合操作不崩不漂移。
8. **授权/隐私**：拒绝授权、撤销授权、首次授权弹框均有可读状态；不暴露私钥、不请求额外危险权限。

### 10.3 明确无法自动化的部分

- 真实固件 SELinux/uhid 权限、真实玩家编号、游戏兼容、实体柄与虚拟柄同时被系统枚举造成的双份输入、物理输入延时、原车硬件/触控冲突、休眠唤醒。
- 本设计阶段没有执行以上任何项，不得把“设计通过”当作验收通过。

---

## 11. 未决风险与决策点

| # | 风险/未决 | 影响 | 处置建议 |
|---|---|---|---|
| R1 | 任务指定归档副本 vs 正本 GPL | 改错仓库、双轨维护 | **开工前确认正本 `feimi-carhelper-gpl`**；本阶段只在归档写本文档 |
| R2 | 正本/归档 build.sh 工作区删除 | 不能构建/E2E | 从正本 HEAD 恢复，不改交付语义；不新增 EAS 依赖 |
| R3 | 真实车机 shell 对 `/dev/uhid` 无权限 | T-A 无法成立 | P0 `--probe`；失败不静默重试，不擅自 root/Shizuku；需用户决策替代 |
| R4 | 实体柄本身仍被游戏输入系统接收，虚拟柄造成双份 | 游戏操作异常 | 实车单/双柄实测；必要时做输入来源去重/目标兼容实验，不能用系统级拦截 |
| R5 | 玩家编号由系统动态分配，虚拟柄与游戏内编号不一致 | UI 错标/分玩家失败 | UI 显示槽位+系统号双列；P1/P2 与游戏验证；不复制未反编译的 vpad2 占位逻辑 |
| R6 | 同型号无 `uniq` 手柄无法区分 | 拔插互换 | UI 手动分配/按键识别；未确认前不自动占第二槽 |
| R7 | 研究件原生节点/描述符无源码证据 | helper 兼容性不确定 | 自研 HAP/HID 描述符 + 自有 VID/PID；实车识别测试；不复制加密 core |
| R8 | 研究件没有真实车辆成功证据 | 不能宣称无 Root 已验证 | 以 P0/L4 为发布门槛；README 标注实验 |
| R9 | 测试计划按归档基线 @6649b19、P01 含 EAS | 验收路径错配 | 测试设计升版到正本 `e1872ff`，P01 去掉 EAS；B02/B03/B10 改为独立通道 |
| R10 | `AdbClient` 公共化影响既有手机 | 装机/心跳回归 | 保持旧方法语义，增量加通道 API；E01/E02 必须全绿；不把长流叠加原对象 |
| R11 | 原生 helper 的 ABI/构建链 | 车机不识别 | 第一版只 arm64-v8a；preflight 降低承诺；CI 校验 SHA/ELF；若要求可重建则加 NDK |
| R12 | 目标 App 未选择/顶层检测异常 | 可能向车机 UI 输入 | fail-closed：无目标/无法判定即不注入；不提供“全局一直注入”开关 |
| R13 | 2 名上限可能不满足用户期望 | 产品范围 | 第一版明确 2；3/4 需重新设计、独立测试与游戏验证 |
| R14 | 本地 ADB 为高权限能力 | 安全/用户信任 | 首次明确提示、服务不导出、无后台自动连接、日志脱敏、仅游戏目标时创建 |
| R15 | 正本无 `PROJECT.md`，历史记录散在 README/提交 | 开发上下文易丢失 | 在正本 docs 落本文与测试计划；从 README/提交补项目约束，不复制归档 PROJECT |
| R16 | 手机端一键安装只装 APK，不准备本地 ADB 授权 | 用户首次困惑 | 车机 Activity 内引导；可选在手机装后自检输出提示；不自动点击授权 |

---

## 12. 证据索引（相对路径）

### 研究件

- `research/lynxctrl/PROJECT.md:10-21`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/adb/AdbClient.java:59,184-233,264-343,437-462,1001-1146`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/gamepad/ShellProcessReader.java:47-48,145-183,210-315,317-369,399-496,524-547`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/gamepad/GamepadState.java:23-33,57-77,111-257,370-395,450-491`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/gamepad/UhidVirtualPad.java:37-43,138-234,241-263,423-455,466-513`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/gamepad/GamepadEngine.java:96-120,126-219,283-409,411-438,448-483,615-633,670-803,884-889,969-1169,1300-1485,1718-1955`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/gamepad/PadLayoutTranslator.java:39-102`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/license/GamepadCoreStore.java:17-24,151-166`
- `research/lynxctrl/jadx_app/sources/com/wasser/gamepad/license/CorePack.java:29,81-158`
- `research/lynxctrl/AndroidManifest_decoded.xml:2-23,53`
- `research/lynxctrl/run_app.sh`、`step1.sh`、`perm_boot.sh`（研究环境 root/emulator 证据）

### 飞谧归档（仅本文档宿主）

- `feimi-carhelper/ARCHIVED.md:1-10`
- `feimi-carhelper/phone/src/com/feimi/phone/AdbClient.java:47-104,348-414,484-564,774-845`
- `feimi-carhelper/tests/run.sh:12`；`tests/com/feimi/phone/TestMain.java:56-181`
- `feimi-carhelper/build/build.sh`（HEAD）`:55,66-68,88-121`

### 飞谧正本（生产设计坐标）

- `feimi-carhelper-gpl/README.md:48-76,86-95`
- `feimi-carhelper-gpl/phone/AndroidManifest.xml:3-7`；`car/AndroidManifest.xml:3-18,38-104`
- `feimi-carhelper-gpl/phone/src/com/feimi/phone/AdbClient.java`（845 行）
- `feimi-carhelper-gpl/phone/src/com/feimi/phone/MainActivity.java:192-210,627,781-805,856-880,1085-1100,1300-1338`
- `feimi-carhelper-gpl/car/src/com/feimi/car/MainActivity.java:268-320,358-390,676-700,1318-1339`
- `feimi-carhelper-gpl/car/src/com/feimi/car/BootReceiver.java:20-43`；`Geely.java:20-128`
- `feimi-carhelper-gpl/build/build.sh`（HEAD）`:55,66-68,88-121`
- `feimi-carhelper-gpl/.github/workflows/build-apk.yml:39-54,69-95`
- `feimi-carhelper-gpl/tests/run.sh:12`、`tests/mock_adbd.py:225,363`
- 基线：正本 HEAD `e1872ff`，版本 `2.0.3(27)/2.0.3(14)`；归档源基线 `6649b19`（归档 HEAD `12484ed`）

### 测试输入

- `feimi-carhelper/docs/gamepad-test-plan.md` v0.1：§1（基线）、§4（层级/夹具）、§5（A–F 用例）、§8（门禁）、附录 A（事件/包契约）。
- 本文只引用测试计划用例编号，不重复其判据细节；测试计划升版后以升版为准。

---

## 13. 最终 Go/No-Go

- **可进入开发：是，按 WP0→WP1→WP2→WP3 的安全顺序。** 先解决正本确认、构建恢复、测试同源与独立通道；这些不触碰真实设备，也不会回归现有功能。
- **可否直接实现完整功能并发布：否。** `/dev/uhid` shell 能力、双实体枚举/玩家号、实体+虚拟双份输入、游戏兼容、原车冲突均未在领克900验证。P0/L4 未过之前，功能保持默认关闭、仅实验标记，不对外宣称支持。
- **若 P0 失败：** 本方案不以 root/Shizuku/系统修改兜底；需主管和用户重新选择范围（例如放弃多柄，或明确接受另一种高权限方案）。本设计不伪造“无 Root 可用”的结论。
