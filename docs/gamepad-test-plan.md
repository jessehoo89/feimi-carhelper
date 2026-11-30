# 飞谧车机助手 · 多游戏手柄接入测试计划（正本 v0.2）

| 项 | 值 |
|---|---|
| 文档版本 | v0.2（对齐架构方案 v1.0 与 2 柄 MVP） |
| 角色 | 独立测试设计员（`feimi-pad-test-20261126`） |
| 日期 | 2026-11-26 |
| 开发正本 | `feimi-carhelper-gpl` @ `e1872ff`（实测 HEAD），手机 `2.0.3(27)` / 车机 `2.0.3(14)` |
| 拓扑 | **T-A 车机自持**：车机读实体柄 → 车机注入虚拟柄；手机端只装机/配置/自检，不参与运行时 |
| 并发模型 | **CONTROL + READER P1 + WRITER P1 + READER P2 + WRITER P2，五条通道各用独立 `AdbClient` / 独立 socket / 独立 local-id 空间**；不做共享多路复用器 |
| 范围 | 2 名玩家（P1/P2）MVP；第 3/4 把实体柄显示“未分配”，不创建第 3 个虚拟柄 |
| 构建 | 正本无 EAS SDK、无 `classes2.dex`；恢复 `build/build.sh` + 本机 Android SDK 映射即可构建（NDK 仅用于自研 helper，可选） |
| 阶段边界 | 只写本文档。未改生产/测试代码，未恢复 build.sh（由开发角色执行），未连接/操作真实设备，未提交/推送 Git |
| 与旧版关系 | 归档副本 `feimi-carhelper/docs/gamepad-test-plan.md` v0.1 保持原样不修改；本文件为准 |

---

## 0. 结论摘要与修订对照

1. **本计划可直接交给开发作为实施与自测依据**：82 个用例（69 项发布阻塞：55 项含可在 L0–L3 执行的部分，14 项仅实车），按 L0–L3 与 L4 分层，其中 §8 给出“开发完成必须实跑的 L0–L3 清单”（按 WP 划分），每项都要求真实执行证据，不接受口头通过；§4.4 列出实现必须提供的 8 个测试缝，缺失则 L0/L1 无法执行。
2. **并发判据已按架构重写**：不再要求“同一连接多流”，而是验证**五条独立通道**（独立实例/socket/local-id）互不阻塞、单通道故障隔离、控制面不被长流拖死；并新增**变异测试**——故意让两条通道共享一个 `AdbClient` 必须被用例抓住，否则说明测试无效。
3. **MVP 收紧到 2 柄**：超过 2 把不分配、不建第 3 虚拟柄；同型号且无 `uniq/phys/location` 时标 `ambiguous`，**不自动占用第二槽**（与 v0.1 的“自动分槽”预期相反，以架构 §7.2 为准）。
4. **构建门禁已改为正本口径**：不再要求 `ecarx-sdk.jar/.dex`；新增“车机 APK 只有 `classes.dex`、无 `classes2.dex`”的交付断言；SDK 映射与 NDK（`26.1.10909125`，含 `aarch64-linux-android24-clang`、`x86_64-linux-android24-clang`）均为本地、不入库。
5. **实车仍是硬门槛**：`/dev/uhid` shell 可写、真实 `ControllerNum`、实体柄+虚拟柄双份输入、原车键/触控冲突只能 L4；F01 已升级为独立 P0 硬门禁（`--probe`），未过不得进入 L3/L4 资格。
6. **本轮未执行任何用例**；L2 模拟器仅做过只读能力探测（API 33、`/dev/uhid` 对 shell 可见），不代表 L3 已通过。

### 0.1 修订对照（相对归档 v0.1）

| # | 条目 | v0.1 | v0.2（本版） |
|---|---|---|---|
| 1 | 基线 | 归档 `6649b19` / 1.2.4 | 正本 `e1872ff` / 2.0.3 |
| 2 | P01 构建 | 需 EAS SDK | 去 EAS；加 `classes2.dex` 不存在断言；加 `shared/src` 收集检查 |
| 3 | P02 同源 | 编译生产源、删测试副本 | 抽公共 `shared/src` 后**全树仅一份** `AdbClient`；17 断言不删 |
| 4 | B02 | 同一连接开 4 条流 | 5 条独立连接通道并发 + 实例/socket/端口唯一性 |
| 5 | B03 | 同 socket 跨流乱序 | 每通道只认本通道 local id；异通道 OKAY/CLSE 不得串入 |
| 6 | B10 | 同实例 `nextLocalId` 并发唯一 | 跨实例 id 空间独立；**禁止共享实例**；含变异测试 |
| 7 | B11 | 心跳不打断同 socket 长流 | 车机五通道运行时，手机侧安装/列表/心跳不退化（跨进程/socket） |
| 8 | B13（新增） | — | 真实 adbd 接受 5 路并发连接 + 5555/5556 端口回退（L2） |
| 9 | C03 | 同型号自动分两槽 | 有唯一信息才自动；无 `uniq/phys/location` → `ambiguous` + 手动分配 |
| 10 | C12 | 3/4 柄可用，第 5 拒绝 | 仅 P1/P2；第 3 把起“未分配”，不建第 3 虚拟柄 |
| 11 | C17/C18（新增） | — | 手动交换无瞬时串键；新设备不抢占已占槽 |
| 12 | D11/D12（新增） | — | 多用户空间 owner lock；目标门禁 fail-closed + 3s 宽限边界 |
| 13 | A05/A07/A12 | 照研究件映射；0–65535 单一范围 | 按“设备档位”映射（不照抄研究件 310/311 差异）；轴范围支持 0–255/0–65535；helper CLI/READY/ERR/BYE 契约 |
| 14 | E08 | 只查 out 目录 | 加“车机 APK 无 `classes2.dex`”、APK 内嵌 car、版本单调 |
| 15 | E09（新增） | — | 手机端装机/上传链路不回归 |
| 16 | F01 | 环境探测 | 升级为 P0 硬门禁：`--probe`、ABI、`/dev/uhid`、`ControllerNum`、SELinux |
| 17 | F11/F12（新增） | — | 实体+虚拟双份输入观察；强杀后 ghost 清理 ≤10s |
| 18 | §8（新增） | 只有交付门禁 | 增加“开发完成必须实跑的 L0–L3”清单（按 WP，含证据要求） |
| 19 | 共享多路要求 | 要求单 socket 多流 | 全文删除；明确不改造生产 `AdbClient` 为多路器 |
| 20 | 夹具 | mock 单连接 | 新增 `mock_adbd_pad`（多连接）、fake helper（READY/BYE/慢消费）、x86_64 测试 helper |

---

## 1. 基线核实（正本只读证据）

| # | 事实 | 证据 | 对测试的影响 |
|---|---|---|---|
| 1 | 正本 HEAD 与版本 | `git -C feimi-carhelper-gpl log -1` → `e1872ff`；`phone/AndroidManifest.xml:4-5` → 2.0.3(27)；`car/AndroidManifest.xml:4-5` → 2.0.3(14) | 所有证据记录必须带此基线；版本变化以实测为准 |
| 2 | `build/build.sh` 仅存于 HEAD（122 行） | `git status` → ` D build/build.sh`；`git show HEAD:build/build.sh | wc -l` = 122；`find build` 无结果 | P01：由**开发角色**从 HEAD 恢复，测试只验证 |
| 3 | 正本无第三方 SDK | `build.sh` 无 `ecarx/classes2` 引用；`README.md:48-53` 明确“无任何第三方库或预编译二进制依赖”；CI `build-apk.yml:91-92` 拒绝 `classes2.dex` | P01 不再需要 EAS；E08 新增 classes2 断言 |
| 4 | 构建脚本收集源的范围 | `build.sh:55` `find "$dir/src" "$work/gen"` | 抽 `shared/src` 后必须改此行；P01 检查 `shared` 是否参与编译 |
| 5 | SDK 与 NDK 本机可用 | `/vol4/trae-home/home/android-sdk/build-tools/34.0.0/{aapt2,d8}`、`platforms/android-34`；NDK `26.1.10909125` 于 `/vol4/trae-home/home/lxmusic-android-sdk/ndk/`，含 `aarch64-linux-android24-clang` 与 `x86_64-linux-android24-clang` | L0/L1 可跑；helper 可交叉编译（arm64 交付 / x86_64 仅模拟器测试） |
| 6 | 测试与生产 ADB 实现 | 生产 `phone/src/.../AdbClient.java` 845 行；`tests/.../AdbClient.java` 805 行旧副本；`tests/run.sh` javac 显式编译生产源 | 旧副本当前未被编译，但留在树内是误用陷阱；P02 要求删除后仅一份 |
| 7 | 既有断言基线 | `tests/com/feimi/phone/TestMain.java` 17 个断言；`tests/run.sh` 两阶段（现代 + legacy） | E01 基线；任何删断言视为失败 |
| 8 | 旧 mock 为单连接串行 | `tests/mock_adbd.py:225 session()` 内联处理 OPEN、`:363 shell_service()` 先 `read_all()` 到 EOF | 不能模拟 5 路并发；新增 `mock_adbd_pad.py`（协议语义复用） |
| 9 | 生产 `AdbClient` 非线程安全 | 无 `synchronized`；`nextLocalId++` 非原子；单 socket 单读循环 | 这正是采用“独立通道”的原因；测试须证明没有共享实例 |
| 10 | 手机端串行化与心跳 | `phone/src/.../MainActivity.java` `adbLock`、`sh()`、25s 心跳 | 车机手柄不使用该 socket；E02 只验证手机侧不回归 |
| 11 | 本机模拟器为 L2 靶机 | `adb devices` → `emulator-5554`；`getprop ro.build.version.sdk`=33；`id` 含 `3011(uhid)`；`/dev/uhid`、`/dev/uinput` 为 `crw-rw---- uhid uhid`；`dumpsys input` 有 `ControllerNum` | L2 可立即用；L3 需 P06 证明能创建虚拟手柄 |
| 12 | 正本尚无 `docs/` 与 `shared/` | `ls docs` → 无；`find shared` → 无 | 本文件首次建 `docs/`；`shared/src` 由开发在 WP2 新建，测试路径需按实际落点复核 |
| 13 | 归档副本测试资产与正本一致 | `sha256sum tests/mock_adbd.py` 两处相同；`TestMain.java` 两处相同 | 夹具迁移无差异；归档文档不再更新 |

---

## 2. 被测链路与不变量

### 2.1 组件与通道（T-A）

```text
GamepadService（车机，exported=false）
  └─ GamepadEngine（状态机 / 槽位 / 目标门禁）
       ├─ CONTROL        （1 条独立 AdbClient）探测/部署/短命令
       ├─ READER P1      （独立 AdbClient）shell: cat /dev/input/eventN
       ├─ WRITER P1      （独立 AdbClient）shell: feimi_uhid_pad --slot 1 ...
       ├─ READER P2      （独立 AdbClient）
       └─ WRITER P2      （独立 AdbClient）
本机 adbd 127.0.0.1:5555（失败回退 5556）
```

| 组件 | 测试关注点 |
|---|---|
| `LocalAdbSession` | 端口探测、授权串行、**五个实例互不复用**、总关闭、健康状态 |
| `PadDiscovery` | `getevent -lp/-i` 解析、身份、排除自建/触摸/键盘、`ambiguous` |
| `InputEventCodec` | 24 字节分帧、LE、越界、`SYN_DROPPED` |
| `PadState` | 轴范围归一、hat、按键、18 字节包、释放全部 |
| `UhidChannel` | 启动 helper、READY、30ms、信箱、关闭、BYE |
| `NativeBinDeployer` | assets SHA、`u<uid>` 路径、0700、残留清理 |
| `TargetGate` | `Geely.topPkg`/`dumpsys` 兜底、3s 宽限、fail-closed |
| `GamepadConfig` | 开关、目标、槽位偏好、交换、损坏回退 |

### 2.2 不变量（违反即判失败）

- **I1 通道独立**：任一通道不得与另一通道共享 `AdbClient` 实例、socket、读线程或 local-id 空间。
- **I2 单 I/O worker**：每条通道内部只有一个线程读写 socket；其他线程只能投递“最新状态”或停止信号。
- **I3 故障隔离**：任一通道 IO 错误只影响本槽/本链路；CONTROL 与另一玩家通道保持可用。
- **I4 设备身份**：不得用 `/dev/input/eventN`；优先 `name+uniq/phys+vendor+product+version+location`；缺唯一信息标 `ambiguous`。
- **I5 自建排除**：不得把自建虚拟柄（`FeiMi Pad` 前缀 / 自有 VID `0xFE1A` / 会话标记路径）当实体柄。
- **I6 2 柄上限**：最多 2 个槽、2 个虚拟柄；第 3 把起不分配、不注入。
- **I7 目标门禁 fail-closed**：无目标 / 目标非前台 / 无法判定 → 不注入；3s 宽限后必须销毁虚拟柄。
- **I8 释放不丢**：断流、关闭、被杀、失焦都必须释放全部按键；按键 up 不得被“最新帧覆盖”吞掉。
- **I9 无系统级注入**：不调用 `input keyevent`，不伪造 HOME/BACK/POWER/VOLUME，不替换输入服务。
- **I10 部署安全**：仅 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`，0700，SHA 校验，退出清理。
- **I11 玩家号诚实**：API 29+ 并列显示槽位号与系统 `ControllerNum`；API<29 只显示槽位号，不冒充。
- **I12 ABI 安全**：非 `arm64-v8a` 或检测到非 24 字节事件结构时安全禁用并提示，不猜长度。

---

## 3. 平台、权限与 API 约束

| 约束 | 事实/假设 | 测试要求 |
|---|---|---|
| 本机 adbd 端口 | 研究件尝试 5555/5556；正本未实测 | B02/B13：5 路连接、端口回退；失败可读（D06） |
| 首次授权 | 必须由 CONTROL 串行完成并持久化 key | B08：45s 超时；D01：撤销后可读提示；禁并发生成多把 key |
| shell 身份 | 可读 `/dev/input/event*`、运行 helper 的前提取决于车机 | F01 P0 必测；失败走 D02 降级 |
| `/dev/uhid` | 模拟器 shell 可访问；车机未验证 | D02/F01；helper `--probe` 只开不建 |
| ABI | 正本目标 arm64；模拟器 x86_64 | D09：非 arm64 禁用；x86_64 仅测试构建 |
| 事件结构 | 只承诺 64 位 24 字节 | D09：不猜 16 字节 |
| `ControllerNum` | API 29+；模拟器字段名 `ControllerNum:` | C05/D09；解析容错 |
| SELinux | 车机可能 avc deny | D05：采集 `dmesg`/`logcat`，不无限重试 |
| 多用户空间 | 中控 user 12；多空间同机 | D11：`u<uid>` 隔离 + owner lock，避免重复虚拟柄 |
| 权限面 | 不新增危险运行时权限；服务/Activity `exported=false` | F01/F05；静态检查清单 |
| 目标前台 | `Geely.topPkg(1001/1002/1003)`；兜底 `dumpsys window displays` | D12：fail-closed、3s 宽限边界 |
| 部署路径 | `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`，0700 | D03/D04/D11 |

---

## 4. 测试层级与资产

### 4.1 层级

| 层 | 环境 | 覆盖 | 本轮可执行性 |
|---|---|---|---|
| **L0** | 开发机 JVM | 纯函数：分帧、归一、包编码、身份解析、门禁纯逻辑、owner lock | 立即（需 WP3 代码） |
| **L1** | 开发机 JVM + Python mock（多连接） + fake helper | 通道生命周期、并发隔离、故障注入、信箱、EOF/BYE | 立即（需新 mock） |
| **L2** | 开发机 + Android 13 模拟器（真实 adbd） | 5 路并发连接、`getevent` 格式、`dumpsys` 字段、长流稳定 | 立即（已只读验证环境） |
| **L3** | 模拟器 + 自建虚拟柄（x86_64 测试 helper 或 `/system/bin/uinput`） | 发现→读取→注入→系统识别→玩家号 | **需 P06 可行性验证**；未过则 L3 记阻塞，不得用 L1/L2 冒充 |
| **L4** | 领克900 + ≥2 实体柄 | 权限/SELinux、时延、双份输入、原车冲突、休眠 | 只能实车（验收角色） |

### 4.2 资产判定

| 资产 | 判定 |
|---|---|
| `tests/run.sh` + `TestMain`（17 断言） | 作为 E01 基线保留；P02 后编译 `shared/src` 单一源 |
| `tests/mock_adbd.py` | **不改**；协议语义复用，新建 `mock_adbd_pad.py` 支持多连接/多通道/故障注入 |
| `tests/android/util/Base64.java` | 复用 |
| `build/build.sh`（HEAD 122 行） | 由开发恢复；测试只验证交付语义与 `shared` 收集 |
| 模拟器 `emulator-5554` | L2 只读靶机；L3 需先建 fixture |
| NDK 26.1.10909125 | 可编 arm64 交付件与 x86_64 测试件；不作为 `build.sh all` 强制依赖 |

### 4.3 夹具契约（不实现，只定义）

1. `fake_uhid_pad`（L1）：读 stdin 18 字节，输出 JSONL；支持 `--ready`、`--err code`、`--slow-ms`、`--half-packet`、`--eof-exit`、`--sigterm`；退出打印 `BYE`。
2. `event_feed`（L1）：24 字节帧，支持切分 1/7/13、负值、`SYN_DROPPED`、autorepeat、0–255 轴范围。
3. `mock_adbd_pad.py`（L1）：单连接协议语义照旧，**按连接**维护 local id 空间；每连接可独立配置 OKAY 延迟、CLSE 时机、OPEN 拒绝、AUTH 死锁；记录连接数/端口/每连接首流 id。
4. `getevent` 语料 ≥8 类：经典柄、Xbox 兼容、BLE（名字含 `ble`）、双同型号无 `uniq`、触摸屏（`ABS_MT_*`）、键盘、电源键、字段缺失版。
5. `system_snapshot`（L2/L4）：`getprop`、`id`、`ls -lZ /dev/uhid`、`getevent -lp/-i`、`dumpsys input`、`dmesg | grep avc`、`df /data`、`pm list packages`。
6. `helper_probe`（L2/L3）：`feimi_uhid_pad --probe`（只打开 backend 并退出），x86_64 测试构建用于模拟器。

### 4.4 实现必须提供的测试缝（交付契约的一部分）

> 没有下列缝，L0/L1 无法真实执行，§8 的 Dev-DoD 也就不成立。缝只暴露只读诊断或注入点，不改变生产语义。

| # | 缝 | 用途 | 约束 |
|---|---|---|---|
| S1 | `LocalAdbSession.channels()` 返回 `{channelId, clientIdentityHash, localPort, firstLocalId, open}` | B02/B10 证明五通道实例/socket/id 独立 | 只读快照；不暴露 socket 写接口 |
| S2 | 每通道 `ioWorkerThreadId`（或读线程 id 集合） | I2 单 I/O worker | 只读；不得因测试改变线程模型 |
| S3 | `TargetGate(Clock, TopPkgSource)` 可注入 | D12 的 3s 宽限边界与 fail-closed | 生产默认用系统时钟与 `Geely.topPkg` |
| S4 | `UhidChannel` 接受可替换 writer/sink 与 `helper` 路径 | B04 慢消费、B12 EOF/BYE、A12 协议 | 生产默认连真实 shell 流 |
| S5 | `NativeBinDeployer` 接受 base dir + 内容摘要提供者 | D03/D04/D11 在临时目录可测 | 生产默认 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad` |
| S6 | `GamepadConfig` 接受 Prefs 抽象 | C16 损坏配置回退 | 生产默认 `SharedPreferences` |
| S7 | `InputEventCodec` / `PadState` 不依赖 Android 类 | A 组纯 JVM | 允许仅 `java.*` |
| S8 | `GamepadEngine` 状态快照（状态机/槽位/原因码） | D12/C16/UI 断言 | 只读；UI 不读内部字段 |

---

## 5. 测试矩阵

> 层：L0/L1/L2/L3/L4；阻塞：该用例失败是否阻止交付。所有用例初始状态为「未执行」。

### 5.1 P 组：前置门禁

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-P01 | 正本构建可用 | 开发已恢复 `build.sh`、映射 SDK | ①`git show HEAD:build/build.sh` 与新脚本 diff（只允许 shared 源收集行变化）②`./build/build.sh all` ③检查 `build/out` ④`unzip -l` 手机与内置车机 APK ⑤记录 sha256 | 脚本为 HEAD 基础上最小改动；退出 0；`out/` 仅 `feimi-phone.apk`；含 `assets/feimi-car.apk`；**车机 APK 只有 `classes.dex`**；手机/车机版本 2.0.3+；无 EAS 文件 | L0 | 是 |
| GP-P02 | 单一 ADB 源 | WP2 完成 | ①`find . -name AdbClient.java` ②确认 `shared/src` 为唯一实现 ③`tests/run.sh` | 全树恰 1 份 `AdbClient.java`；`TestMain` 引用公共包；17 断言全绿；`javac` 源码列表含 `shared/src` | L0/L1 | 是 |
| GP-P03 | 夹具就绪 | 本文档 §4.3 | 逐个 `--selftest` | 6 类夹具自检通过；语料 8 类齐；mock 能证明“5 连接、5 个独立 id 空间” | L0/L1 | 是 |
| GP-P04 | 基线登记 | — | 记录 APK sha256、`car 2.0.3(14)`、手柄型号/固件/连接方式、模拟器 API、测试时间 | `summary.json` 字段齐全可复现 | L1+ | 是 |
| GP-P05 | 目标设备 ABI/能力 | 模拟器或车机 | `getprop ro.product.cpu.abi`；`getevent -lp`；`ls -lZ /dev/uhid`；`helper --probe` | 得到明确“支持/不支持”结论；不支持时 GPL 功能安全禁用 | L2/L4 | 是 |
| GP-P06 | L3 虚拟柄可行性 | 模拟器 | ①x86_64 测试 helper `--probe` ②实际创建 1 个 `FeiMi Pad P1` ③`getevent -lp`/`dumpsys input` 观察 ④清理 | 能看到 `FeiMi Pad P1`、`ControllerNum` 非 0、退出后消失；失败则 L3 记阻塞并上报 | L3 | 否（但 L3 资格依赖） |

### 5.2 A 组：契约与归一（L0）

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-A01 | 24 字节整帧 | 语料 | `type=3 code=0 value=32767` | 解析为 `EV_ABS/ABS_X/32767`；无偏移 | L0 | 是 |
| GP-A02 | 跨包/粘包 | `event_feed` | 按 1/7/13 字节切分；3 帧粘连 | 与整包一致；顺序不变；零丢帧 | L0 | 是 |
| GP-A03 | 字节序/负值 | — | `-1`、`-32768`、`INT32_MIN`、`0x7fffffff` | 按 s32 解释；无 65535 误读 | L0 | 是 |
| GP-A04 | 只消费 KEY/ABS | — | 混入 `EV_SYN(0)`、`EV_MSC(4)`、`EV_LED(17)` | 后三者不改变状态；`EV_SYN` 仅分段/重同步 | L0 | 是 |
| GP-A05 | 键位档位映射 | 语料（Xbox/经典/BLE） | 逐码 304–315；303/316 越界 | 304–315 按**设备档位**映射到 A/B/X/Y/L1/R1/L2/R2/Select/Start/L3/R3；不照抄研究件 310/311 差异；越界不置位 | L0 | 是 |
| GP-A06 | 18 字节包 | `fake_uhid_pad` | 构造已知状态导出 | `[0]=1`；6 轴 LE；hat；buttons；`[17]=0`；长度 18 | L0 | 是 |
| GP-A07 | 轴范围归一 | 语料含 `min/max` | 0–255 设备、0–65535 设备、反向轴 | 均归一到 0–65535；中心 32767；反向轴符号正确 | L0 | 是 |
| GP-A08 | 扳机阈值/迟滞 | — | 0→0.34→0.35→0.36→1→回落抖动 | 阈值处一次 down；回落才 up；抖动不产生风暴 | L0 | 否 |
| GP-A09 | BLE 档位 | 真实 BLE 语料 | 启用 BLE 档位后逐码 | 仅在显式档位下映射；默认关闭时不误配；未知码丢弃计数 | L0 | 否 |
| GP-A10 | fuzz 鲁棒 | — | 10 万随机帧（非法 type/code/长度） | 不抛异常/不越界；异常计数可查 | L0 | 是 |
| GP-A11 | `SYN_DROPPED` | — | 按住 A 时插入 | 触发重同步/释放，无“永远按着” | L0 | 是 |
| GP-A12 | helper 协议/CLI | 可执行 helper | ①参数 `--slot/--vid/--pid/--name/--token` ②缺失/非法参数 ③正常启动 ④EOF/SIGTERM | 合法参数 `READY <slot>`；非法 `ERR <code>` 非 0；EOF 清理退出并发 `BYE`；不把用户输入拼入其他 shell | L0/L1 | 是 |

### 5.3 B 组：独立通道与并发（核心重写）

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-B01 | 单长流基线 | mock 多连接 | 1 条 reader 通道持续 60s | 字节守恒、回调有序、无截断；本通道独占自己 socket | L1 | 是 |
| GP-B02 | 五通道并发隔离 | mock 多连接 | ①CONTROL + 2 reader + 2 writer 同时运行 10 分钟 ②CONTROL 每 5s 一次短命令 ③每通道采集 `ioWorkerThreadId` 10s ④故意向 CONTROL 灌 200 条命令 | 5 条连接（mock 侧计数=5）；**实例 hash/本地端口/fd 全不同**；每通道仅 1 个 I/O 线程（S2）；CONTROL 成功率 100% 且 P95 ≤100ms（模拟器假设值）；4 条长流零中断；无跨通道串包 | L1 | 是 |
| GP-B03 | local-id 隔离 | mock 可注入 | 向 A 通道注入 B 通道的 local id 的 OKAY/WRTE/CLSE；反向再来一次 | A 只认本通道 id；异通道报文被忽略或报错，**绝不路由**；不误关流 | L1 | 是 |
| GP-B04 | 写通道信箱/背压 | fake helper `--slow-ms 100` | 30ms tick 连续 2 分钟；期间快速按放 A 50 次 | 队列深度有上限（≤2 帧）；轴帧可合并；**50 次 A 的 down/up 全部送达**；最终状态=最后意图；其他通道不受阻 | L1 | 是 |
| GP-B05 | 大写入/分片 | — | writer 单帧 18B × 2000；reader 侧大输出 1MB | 无越界/丢包；magic/CRC 正确；单通道内存有界 | L1 | 否 |
| GP-B06 | 关闭语义 | mock | 单通道中途 CLSE；随后重建 | 本通道 `onClosed` 恰好一次；重建成功；旧回调不再触发；其他通道零影响 | L1 | 是 |
| GP-B07 | 单通道故障隔离 | mock 断 A 通道 socket | 运行中断 A；保持其余 4 条 | 仅 A 关闭并进入该槽降级；其余 4 条 30s 内零错误；CONTROL 仍可执行命令 | L1 | 是 |
| GP-B08 | 授权无响应 | mock 只回 AUTH(TOKEN) | 连接等待 | 45s 内失败；错误含“已提交公钥/等待确认”与轨迹；不无限挂起 | L1 | 是 |
| GP-B09 | 服务被拒 | mock OPEN→CLSE | 开未知/被拒服务 | 立即明确错误；不重试风暴；其他通道不受影响 | L1 | 是 |
| GP-B10 | 实例/ID 空间唯一 + 变异测试 | B02 通过 | ①静态：`LocalAdbSession` 构造 5 个实例，无静态单例 ②动态：记录每通道首流 local id ③**变异：临时让两通道共享同一实例，跑同一断言** | 正常实现 5/5 通过；变异实现**必须失败**；若变异也通过→测试无效，判阻塞 | L1 | 是 |
| GP-B11 | 手机侧不退化 | 模拟器 | 车机侧 5 通道运行 10 分钟；同时手机进程做连接/心跳/`pm list`/安装 | 手机侧功能与基线一致（无死锁/无超时放大）；车机 CONTROL 不受影响 | L2 | 是 |
| GP-B12 | 断链释放/EOF | fake helper | 按住 A 时断 reader；writer EOF | 上层 `releaseAll`；helper 打印 `BYE` 并退出；最终虚拟状态无按键；无粘键 | L1 | 是 |
| GP-B13 | 真实 adbd 五连接 | 模拟器 | 开 5 条独立连接；再测 5555 不可达时回退 5556（模拟器模拟） | 5 路均成功；端口回退生效；连接失败可读；adbd 允许的连接数不足时记录上限并上报 | L2 | 是 |

### 5.4 C 组：两柄语义与槽位

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-C01 | 单柄全键 | 语料/实体 | 全键位+双摇杆+双扳机+十字 | 每个输入可观察且不串位；游戏内全生效（L4） | L1+L4 | 是 |
| GP-C02 | 双柄并发 | 2 柄 | P1 按住 A，P2 摇杆画圈 10s；交换 | 两路状态独立；时间戳/序列可区分 | L1+L4 | 是 |
| GP-C03 | 同型号身份 | 2 只同款 | ①有 `uniq/phys/location`：交替按键 ②无唯一信息：同时连接 | ①稳定分两槽 ②标 `ambiguous`，**不自动占第二槽**，UI 要求手动/按键识别 | L1+L4 | 是 |
| GP-C04 | 路径变化恢复 | 同 C03 | 拔 P2→重插（event8→event9） | 身份匹配回原槽；不新增第 3 槽；≤5s | L1+L4 | 是 |
| GP-C05 | 玩家编号 | 2 柄+游戏 | 对比槽位号、`dumpsys ControllerNum`、游戏内 1/2 | API29+ 三者一致或明示映射；API<29 只显示槽位号；不得错标 | L2+L4 | 是 |
| GP-C06 | 自有身份/排除 | helper 已建虚拟柄 | 与实体柄同时存在，观察发现列表 | 虚拟柄（`FeiMi Pad`/VID `0xFE1A`/会话路径）全部被跳过；实体柄正常绑定 | L1+L3 | 是 |
| GP-C07 | 按键并发 | 2 柄 | P1 长按 A + P2 连点 B 100 次 | P1 无 up；P2 100 对事件完整；无交叉 | L1 | 是 |
| GP-C08 | 六轴并发 | 2 柄 | 六轴同时变化 | 6 轴独立、包内不串位、无覆盖丢失 | L0+L1 | 是 |
| GP-C09 | 十字键两种上报 | 语料 | `ABS_HAT0X/Y` 与 `BTN_DPAD_*` 各一份 | 归一为同一方向语义；不双触发 | L0+L1 | 否 |
| GP-C10 | 未知事件隔离 | 2 柄 | P1 持续厂商自定义 code，P2 正常操作 | P2 不受影响；P1 只计数不误映射 | L1 | 否 |
| GP-C11 | 热插拔 | 2 柄 | 拔 P2，等 10s，再插 | ≤5s 恢复；期间 P1 不断流；P2 槽号不变 | L1+L4 | 是 |
| GP-C12 | 2 柄上限 | 4 柄 | 依次接第 3、4 把 | 不创建第 3 个虚拟柄；UI 显示“最多 2 名/未分配”；不静默合并 | L1+L4 | 是 |
| GP-C13 | 重复发现去重 | 语料（同柄多节点） | 同一物理柄暴露 2 个 event 节点 | 只绑定 1 个；按键不“双发” | L1 | 是 |
| GP-C14 | 漂移/死区 | 实体柄 | 松手静置 5 分钟 | 无持续小幅输出；死区内不产生方向键 | L1+L4 | 否 |
| GP-C15 | 空闲 | 实体柄 | 不操作 10 分钟 | 无积压、无内存单调增长、连接存活 | L1+L4 | 否 |
| GP-C16 | 配置持久化 | 已设槽位/开关/目标 | 杀进程/重启→再开 | 配置保持；损坏配置回退默认且不崩；默认关闭 | L1+L4 | 是 |
| GP-C17 | 手动交换 P1/P2 | 2 柄运行中 | 点“交换” | 先释放双路并关两虚拟柄，再按新映射重建；无瞬时串键；交换后编号稳定 | L1+L4 | 是 |
| GP-C18 | 新设备不抢槽 | 2 柄已占 | 接入第 3 把不同型号 | 不抢占 P1/P2；显示未分配；拔出后两槽不变 | L1 | 是 |

### 5.5 D 组：异常、权限、兼容

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-D01 | 授权撤销 | 车机/模拟器 | 撤销授权→重连 | 明确提示需授权；不静默重试；既有功能不崩 | L2+L4 | 是 |
| GP-D02 | `/dev/uhid` 不可写 | mock/真机 | helper `--probe` 失败后启动链路 | 判为权限问题；安全禁用并提示；不循环重启 | L1+L4 | 是 |
| GP-D03 | helper 缺失/损坏 | 删除/改字节 | 启动 | SHA 校验失败→重部署一次→仍失败明确报错；无半文件 | L1+L4 | 是 |
| GP-D04 | `/data` 不足 | mock `df` | 部署 | 预检失败可读；不写坏文件 | L1+L4 | 否 |
| GP-D05 | SELinux 拒绝 | 车机 | 触发 avc | 采集 `dmesg/logcat` 证据；给建议；不无限重试 | L4 | 是 |
| GP-D06 | adbd 卡死 | mock 不回包 | 连接 | 45s 超时有结论；提示重启车机而非重装 App | L1 | 是 |
| GP-D07 | 进程被杀/服务销毁 | L1/模拟器 | 强杀/`onDestroy` | helper 收 EOF→`BYE` 退出；**≤10s 无 ghost 虚拟柄**；下次启动清残留 | L1+L3 | 是 |
| GP-D08 | 重启/休眠唤醒 | 车机 | 重启；休眠 10 分钟再唤醒 | 按偏好安全重建；槽位不乱；无残留 | L4 | 是 |
| GP-D09 | API/ABI/字段不兼容 | 语料/改属性 | 非 arm64；无 `ControllerNum`；字段改名；32 位结构 | 逐项安全禁用或降级；不猜结构；不崩 | L1+L2 | 是 |
| GP-D10 | helper 错误刷屏 | mock 持续 ERR | 5 分钟 | 退避+限流；CPU 不飙；状态可读 | L1 | 否 |
| GP-D11 | owner lock/多空间 | L0 纯逻辑+模拟器 | 两个 `u<uid>` 同时申请同槽；制造陈旧锁 | 仅一个获得；另一个明确“被占用”；陈旧锁可回收；不重复虚拟柄 | L0+L3 | 是 |
| GP-D12 | 目标门禁 fail-closed | L0 纯逻辑 | ①无目标 ②目标前台 ③弹窗夺焦 2.9s ④夺焦 3.1s ⑤无法判定 ⑥目标返回 | ①③无注入且中性帧 ②运行 ④销毁虚拟柄 ⑤按非目标处理 ⑥销毁后按原槽重建 | L0+L1 | 是 |

### 5.6 E 组：既有功能回归

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-E01 | ADB 基线 | P02 | `./tests/run.sh` | 17 断言全绿；现代+legacy 两阶段 | L1 | 是 |
| GP-E02 | 手机连接/心跳 | 模拟器 | 连接→断网 30s→恢复；重复 10 次 | 自动重连；无假在线；无死锁 | L2 | 是 |
| GP-E03 | 流式安装 | 模拟器/车机 | `cmd package install -S` | 回 Success；升级可覆盖；失败可读 | L2+L4 | 是 |
| GP-E04 | 推送/兜底 | mock | 200KB SEND_V1；150KB shell；静默/无 CLSE | 字节+sha256 一致；不阻塞 | L1 | 是 |
| GP-E05 | 空间与授权 | 车机 | 列表/授权/取消/卸载/launcher | 与基线一致；不被手柄通道阻塞 | L4 | 是 |
| GP-E07 | 全屏/开机自启 | 车机 | 全屏切换；重启 | 与基线一致；手柄默认关闭不改变开机行为 | L4 | 否 |
| GP-E08 | 交付契约 | P01 | 检查 out、两 APK、版本 | 仅 `feimi-phone.apk`；内嵌 car；car 无 `classes2.dex`；版本单调不倒退 | L0 | 是 |
| GP-E09 | 手机装机/上传不回归 | 模拟器 | 手机端一键安装、UploadServer 上传安装 | 与基线一致；无新增权限弹窗 | L2+L4 | 是 |

### 5.7 F 组：实车（验收角色执行）

| 编号 | 用例 | 前置 | 步骤 | 预期（判据） | 层 | 阻塞 |
|---|---|---|---|---|---|---|
| GP-F01 | **P0 硬门禁** | 车机可 ADB | ①`id`/ABI ②`ls -lZ /dev/uhid /dev/uinput` ③`helper --probe` ④`getevent -lp` ⑤`dumpsys ControllerNum` ⑥`df /data` ⑦`getprop ro.build.version.sdk` | 逐项留证；`--probe` 成功才允许后续；任一项失败→功能禁用并上报，不擅自 root | L4 | 是 |
| GP-F02 | 单柄全功能 | 1 柄 | 全键/摇杆/扳机/十字；开游戏 | 全生效不串；系统识别为控制器 | L4 | 是 |
| GP-F03 | 双柄分玩家 | 2 只同款 | 双人游戏或两个游戏 | 玩家 1/2 与槽位一致；无交叉 | L4 | 是 |
| GP-F04 | 原车按键/触控 | — | 未接/接柄未开/接柄开 三段对比方向盘、触控、音量/空调、倒车 | 三段行为一致；无幽灵输入 | L4 | 是 |
| GP-F05 | 无系统级注入/焦点 | — | 观察 HOME/BACK/POWER/VOLUME、焦点、输入法 | 无伪造系统键；非目标时不向系统送方向/返回；焦点不被虚拟柄改变 | L4 | 是 |
| GP-F06 | 时延 | 相机 240fps | 按下→画面响应 20 次 | P95 ≤50ms、最大 ≤120ms（**假设，采样后标定**） | L4 | 是（超标评审） |
| GP-F07 | 30 分钟连续 | 2 柄 | 混合操作 30 分钟 | 无卡死/ANR/掉线/漂移；内存增幅 <10%（假设） | L4 | 否 |
| GP-F08 | 热插拔/休眠/重连 | 2 柄 | 拔插、休眠唤醒、热点断开 | ≤5s 恢复；槽位稳定；无残留 | L4 | 是 |
| GP-F09 | 授权拒绝路径 | 车机 | 拒绝/撤销授权 | 可读提示；不崩；恢复后可继续 | L4 | 是 |
| GP-F10 | 与既有功能共存 | 全部 | 切歌/安装/全屏时手柄输入 | 互不阻塞；无 ANR | L4 | 是 |
| GP-F11 | 实体+虚拟双份输入 | 1–2 柄 | 游戏中观察是否收到两份方向输入 | 有/无都记录；若有，登记为兼容风险并给出决策（不静默） | L4 | 是 |
| GP-F12 | Ghost 清理 | 开关/强杀 | 关闭功能、`am force-stop`、服务销毁 | 10s 内 `getevent -lp` 无 `FeiMi Pad`；无粘键 | L4 | 是 |

---

## 6. 判据与证据

### 6.1 通用规则

1. 本轮所有用例「未执行」；执行阶段由开发角色跑 L0–L3、验收角色跑 L4，**不得用 mock 结果冒充 L2/L3/L4**。
2. 通过必须：断言数≥预期、失败路径真的触发、证据可复现、基线一致（GP-P04）。
3. 关键用例必须带**变异测试**（B10、B03、A06、B02）：故意破坏实现一次，用例必须变红；否则判该用例无效（阻塞）。

### 6.2 量化阈值

| 指标 | 阈值 | 来源 |
|---|---|---|
| 状态帧周期 | 30ms ±10% | 架构 §7.3 / 研究契约 |
| 状态帧长度 | 18 字节 | 同上 |
| 轴中心 | 32767 | 同上 |
| 扳机阈值 | 0.35 | 架构 §7.3 |
| 发现重试 | 2000ms；恢复 ≤5s | 架构 §7.1/§7.6 |
| 授权超时 | 45s | 现有 `PUBKEY_WAIT_MS` |
| CONTROL P95 | ≤100ms（模拟器）/ ≤200ms（车机，假设） | 假设，标定后回写 |
| 单通道故障隔离 | 其余通道 30s 零错误 | 架构 §6.2 |
| 信箱深度 | ≤2 帧；按键 up 必达 | 架构 §6.3 |
| Ghost 清理 | ≤10s | 架构 §7.5/§7.6 |
| 玩家上限 | 2 槽 / 2 虚拟柄 | 架构 §7.2 |
| 时延 | P95 ≤50ms（最大 ≤120ms） | 假设，F06 标定 |
| 内存 | 30 分钟 <10% | 假设，F07 基线 |

### 6.3 证据目录

`tests/artifacts/<ID>/<UTC>/`（实现阶段建立）：

```
summary.json   stdout.log   channels.jsonl   frames.jsonl   raw/   env.txt   screenshot.png
```

`summary.json` 必填：`id, layer, pass, assertions, failed[], seed, apk_sha256, car_version, abi, emulator_api, channels[{id,client_hash,local_port,first_local_id}], pads[{model,uniq,vid,pid,path,slot}], helper_sha, duration_ms`。

### 6.4 失败定义

- 偶发需给 `失败次数/总数` 与 `flaky` 标记；阻塞项 flaky 等同失败。
- “看起来正常但无证据”不通过；人工判断类（时延/冲突）必须留原始录像或采样文件。

---

## 7. 实车 P0 与验收步骤（领克900 + ≥2 手柄）

### 7.1 P0 硬门禁（GP-F01，未过即停）

1. 车机与手机同热点；手机 ADB 已授权；记录 `system_snapshot`。
2. 车机端安装受测 APK（sha256 与 GP-P01 一致），确认内置车机端版本。
3. 执行 `helper --probe`：只打开 backend 并打印，不创建设备。
4. 记录 `id`、`ro.product.cpu.abi`、`ls -lZ /dev/uhid /dev/uinput`、`getevent -lp`、`dumpsys input | grep ControllerNum`、`df /data`、`getprop ro.build.version.sdk`。
5. 判定：ABI 为 arm64、`/dev/uhid` 可写（或 P0 同时证明 `/dev/uinput` 可用）、`getevent -lp` 可解析、adbd 本机端口可达 → 放行；否则停，走 D02/D09 降级，不擅自 root/Shizuku。

### 7.2 步骤

| 步 | 动作 | 观察 | 用例 |
|---|---|---|---|
| S1 | 未接手柄，记录方向盘/触控/音量/空调基线（录像） | 基线 | F04/F05 |
| S2 | 接 1 柄，启用功能，选择目标游戏 | 系统识别、键位、无幽灵 | F02 |
| S3 | 接第 2 只同款 | 玩家号、串输入、UI 稳定 | F03/C03/C05 |
| S4 | 拔插第 2 只 | 恢复时间、槽位 | C04/F08 |
| S5 | 重复 S1 三类原车操作 | 三段对比 | F04/F05 |
| S6 | 延时采样 20 次 | P95/最大 | F06 |
| S7 | 30 分钟混合操作 | 卡死/掉线/漂移 | F07 |
| S8 | 休眠唤醒、热点断开、撤销授权 | 重建/提示 | F08/F09 |
| S9 | 强杀/关闭功能 | ghost 设备、粘键 | F12/D07 |
| S10 | 观察是否双份输入 | 决策记录 | F11 |

### 7.3 安全清单（任一不满足即失败）

- 不改 `/system`、不 remount、不 root；部署仅 `/data/local/tmp/feimi-carhelper/u<uid>/gamepad`（0700）。
- 关闭/退出/被杀 10s 内虚拟柄消失；无粘键。
- 不注入 HOME/BACK/POWER/VOLUME；非目标不注入。
- 不新增危险运行时权限；服务/Activity `exported=false`；私钥不进日志。
- 全程可回滚：关闭后原车行为与 S1 一致。

---

## 8. 开发完成必须实跑的 L0–L3 清单（Dev-DoD）

### 8.1 按 WP 的退出清单

> 开发角色交付前必须逐项真实执行并附证据；未跑=未完成。前置是 §4.4 的测试缝已就位。验收角色只在此基础上做 L4 与抽检。

| WP | 必须实跑 | 层 | 证据要求 |
|---|---|---|---|
| WP0 前置 | GP-P03、GP-P04 | L0/L1 | 夹具自检输出、语料清单、基线 `summary.json` |
| WP1 构建 | GP-P01、P02、E01、E04、E08 | L0/L1 | `build.sh all` 退出码、`unzip -l` 两 APK、17 断言日志、推送 sha256、APK sha256 |
| WP2 通道 | GP-B01–B04、B06–B12、B13、E01（复跑） | L1/L2 | 5 连接计数、5 组 `client_hash/local_port/first_local_id`、变异测试红/绿记录、mock/模拟器日志 |
| WP3 契约 | GP-A01–A07、A10–A12、C03/C04/C07/C08/C13/C17 的纯逻辑部分 | L0 | 每用例断言日志 + golden 文件；fuzz 种子；轴范围语料 |
| WP4 helper/探针 | GP-A12、B04、B05、B12、P05、P06 | L1/L2/L3 | fake helper JSONL、慢消费信箱深度、`--probe` 输出、模拟器 `getevent -lp`/`dumpsys` 截图 |
| WP5 服务/槽位 | GP-C01–C08、C11–C13、C16–C18、D01–D03、D06、D07、D09、D11、D12、E02、E03、E09 | L1/L2/L3 | 双通道运行日志、≤5s 恢复时间戳、ghost 清理前后 `getevent`、门禁状态机轨迹 |
| WP6 UI | GP-C16、C17、D07（模拟器）+ 手工 UI 检查 | L3 | 截图/操作记录；`exported=false` 静态检查 |
| 交付前 | 上述全绿；§5 中所有 L0–L3 的「阻塞=是」用例均已实跑；§8.2 底线抽检通过 | — | 汇总 `summary.json`，失败项为零 |

### 8.2 最小必跑集（交接抽检底线）

> 时间极紧时的底线，不代表其余「阻塞=是」的 L0–L3 用例可豁免；§5 矩阵的阻塞标记是权威。

`P01、P02、P03、P04、A01–A07、A10–A12、B02、B03、B07、B10、B11、B12、C01–C08、C11、C12、C13、C16、C17、D01–D03、D06、D07、D09、D12、E01、E03、E04、E08`

### 8.3 可延期（需登记）

`A08、A09、B05、C09、C10、C14、C15、D04、D10、E07、F07`

0、E07、F07`。

### 8.4 不在开发机完成的

`F01–F12`：只能实车，由独立验收角色执行；开发只负责提供 `--probe`、采集脚本与判据，不得替验收签字。

---

## 9. 执行顺序与门禁

```
P01/P02/P03（构建/同源/夹具）
  → A 组（L0 契约）
    → B 组（L1 通道隔离；B13 L2）
      → C 组（L1 双柄；L3 抽验）
      → D 组（L1 异常/门禁；D05/D08 L4）
        → E 组（L1/L2 回归；E05–E07 L4）
          → F01 P0 → F02–F12 实车
```

**交付阻塞清单**：§5 中“阻塞=是”的全部；其中 L4 项未过不得发布，也不得用“架构已评审”替代。

**发布前额外检查**：`grep -r "classes2.dex" build/stage` 应为空；`unzip -l car.apk` 仅 `classes.dex`；`build/out` 仅 phone APK。

---

## 10. 未决风险与假设

| # | 风险/假设 | 影响 | 处置 |
|---|---|---|---|
| R1 | 车机 adbd 本机端口/授权未实测（A1） | T-A 不成立 | F01 P0；失败不 root，回到用户决策 |
| R2 | shell 对 `/dev/uhid` 无权限（A2） | 无虚拟柄 | F01 `--probe`；D02 安全禁用 |
| R3 | 实体柄与虚拟柄双份输入 | 游戏操作异常 | F11 实测并登记；不用系统级拦截 |
| R4 | 同型号无唯一信息 | 槽位互换 | C03/C18：`ambiguous`+手动，不自动占槽 |
| R5 | 玩家编号系统动态分配 | UI 错标 | C05 三处交叉；API<29 只显示槽位号 |
| R6 | 五通道连接数被 adbd 限制 | 并发失败 | B13 实测；失败则降级为“按槽串行建连”（需架构复核） |
| R7 | 自研 helper 描述符不被游戏识别 | 兼容失败 | F02/F03；只调描述符/档位，不冒用厂商 VID |
| R8 | 非 arm64 车机 | 功能不可用 | D09/P05 安全禁用 |
| R9 | L3 虚拟柄无法在模拟器创建 | 整链只能实车 | P06；失败则 L3 记阻塞，L4 前置更重 |
| R10 | CONTROL P95、输入时延、内存增幅等指标为假设 | 门禁可能过松/过严 | F06/F07 标定后回写 |
| R11 | 多空间 owner lock 设计未落到类 | D11 无法 L0 测 | 要求纯逻辑类（锁租约/回收），否则降为 L3 |
| R12 | 架构行号随开发漂移 | 证据失配 | 以类名/方法名 + HEAD 复核 |
| R13 | `shared/src` 落点与 `build.sh` 收集路径不一致 | 构建漏编 | P01 显式检查 `shared` 参与 javac |

---

## 附录 A：契约

### A.1 `input_event`（24 字节，64 位）

| 偏移 | 长度 | 含义 |
|---|---|---|
| 0 | 8 | `tv_sec` |
| 8 | 8 | `tv_usec` |
| 16 | 2 | type（1=KEY，3=ABS，0=SYN） |
| 18 | 2 | code |
| 20 | 4 | value（s32） |

### A.2 轴/键

| code | 名称 | 语义 |
|---|---|---|
| 0/1 | ABS_X/Y | 左摇杆 |
| 3/4 | ABS_RX/RY | 右摇杆 |
| 2/5 | ABS_Z/RZ | L2/R2 |
| 16/17 | ABS_HAT0X/Y | 十字 |
| 304–315 | BTN_* | → buttons bit0–11 |

> 映射按“设备档位”执行；研究件 `KEY_MAP` 对 310/311、312/313 的定义与常见 Xbox 布局不同，**不得照抄**，需真实语料校正（A05）。

### A.3 状态帧（18 字节，30ms）

`[0]=1`；`[1..12]` 六轴 uint16 LE（中心 32767）；`[13/14]` hat int8；`[15..16]` buttons LE；`[17]=0`。

### A.4 helper CLI/协议

```text
feimi_uhid_pad --slot 1|2 --vid 0xFE1A --pid 0x1001|0x1002 \
  --name "FeiMi Pad P1|P2" --token <32 hex> [--probe]
```

- 成功：stdout `READY <slot>`；失败：`ERR <code> <reason>` 并非 0 退出；EOF/SIGTERM：清理后 `BYE`。
- `--probe` 只打开 backend 并打印，不创建设备。
- 参数固定常量 + 校验后的槽号；不接受任意外部字符串。

### A.5 五通道矩阵

| 通道 | 服务串 | 独占要求 |
|---|---|---|
| CONTROL | `shell:getprop…` / `getevent -lp` / 部署校验 | 独立 socket、短命令、串行授权 |
| READER P1/P2 | `shell:cat /dev/input/eventN` | 独立 socket、单读 worker、24B 分帧 |
| WRITER P1/P2 | `shell:<helper> --slot …` | 独立 socket、单 worker、18B 信箱 |

---

## 附录 B：代码/文档锚点

| 主题 | 位置 |
|---|---|
| 架构方案 | `feimi-carhelper/docs/gamepad-integration-plan.md` §6（通道）、§7（功能）、§8（改动）、§9（WP）、§10（验收） |
| 正本构建 | `feimi-carhelper-gpl/build/build.sh`（HEAD）：`:55` 源码收集、`:80` stage、`:88` 交付校验 |
| 正本 CI | `.github/workflows/build-apk.yml:91-92`（拒绝 `classes2.dex`） |
| 正本清单 | `phone/AndroidManifest.xml:4-7`；`car/AndroidManifest.xml:3-18,38-104` |
| 现有 ADB | `phone/src/com/feimi/phone/AdbClient.java`（845 行）：`shell()` 348、`streamToService()` 484、`send()` 774、`read()` 803 |
| 手机串行 | `phone/src/.../MainActivity.java`：`adbLock`、`sh()`、`startKeepAlive()` |
| 既有测试 | `tests/run.sh`（javac 生产源）、`tests/TestMain.java`（17 断言）、`tests/mock_adbd.py:225,363` |
| 车机区域 | `car/src/com/feimi/car/Geely.java:14-24,100`（`topPkg`） |
| 研究契约 | 归档 v0.1 附录 A；`research/lynxctrl/.../ShellProcessReader.java:469,524`；`UhidVirtualPad.java:466` |

---

## 附录 C：可复现核对命令

```bash
cd /home/jessekool/.qwenpaw/workspaces/default/feimi-carhelper-gpl
git log -1 --oneline                                   # e1872ff
git status --porcelain                                 #  D build/build.sh
git show HEAD:build/build.sh | wc -l                   # 122
find . -name 'AdbClient.java'                          # 目标：仅 shared/src 一份（WP2 后）
wc -l phone/src/com/feimi/phone/AdbClient.java tests/com/feimi/phone/AdbClient.java
grep -c 'check(' tests/com/feimi/phone/TestMain.java   # 18（含定义），断言 17
adb devices -l                                         # emulator-5554（L2）
adb -s emulator-5554 shell 'getprop ro.build.version.sdk; id'   # 33 / uhid 组
ls /vol4/trae-home/home/lxmusic-android-sdk/ndk/26.1.10909125/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang
```

---

## 附录 D：不做什么

- 不写测试代码、不建夹具实现、不改生产/测试源码、不恢复 `build.sh`。
- 不连接/安装/授权/重启真实车机或手机；不提交/推送 Git。
- 不修改归档副本的 v0.1 文档；不把研究件代码/二进制搬进正本。
- 不给出“已通过”结论；所有用例初始为「未执行」。
