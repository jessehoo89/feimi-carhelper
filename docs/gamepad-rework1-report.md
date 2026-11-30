# 飞谧多手柄接入 · 独立验收第 1 轮返工报告

| 项 | 值 |
|---|---|
| 角色 | Android / Native 开发（返工） |
| 日期 | 2026-11-26 |
| 正本 | `feimi-carhelper-gpl` |
| 新交付 APK（第 1 轮候选，已被第 2 轮最终候选取代） | `build/out/feimi-phone.apk`，238085 bytes，SHA-256 `35d57f74c09f67f991f263289844438083a7f7bca07b0cf814801ec5dd51e7f6`；最终见 `gamepad-dev-report.md` / `gamepad-rework2-report.md` |
| 车机中间产物（第 1 轮候选） | `build/stage/feimi-car.apk`，189093 bytes，SHA-256 `07e2e6b317b4e643112db64869a24f86271d25be079653aa0e8c676f6b36e391`；最终见第 2 轮报告 |
| 内嵌车机 | 手机 APK `assets/feimi-car.apk` SHA 与 stage 相同 |
| helper | arm64 `3e8512245c7f736939088846fda50875234645eaf7fa75b6a4c857a813e7acad`（8784 bytes）；x86_64 测试件仅 `tests/out/native/x86_64/`，不入交付 assets |
| 版本 | 手机 2.1.0(28) / 车机 2.1.0(15) |
| 构建规则 | 唯一 phone APK；车机仅 `classes.dex`（296148 bytes）；无 classes2/EAS/x86_64；arm64 helper 存在 |

## 结论

QA 提出的 6 类缺陷均已代码修复并有新增测试覆盖；17 断言、L0、L1-ENGINE、背压、L2、L3、L3-hat、L2-ownerlock、强化后完整 L1-CHANNEL（35 断言，B01=60s/B02=600s）全部通过；干净构建、APK 规则校验与 emulator smoke 完成。**本轮可移交独立复验**；实车 F01–F12 仍未执行，不能作为发布验收结论。

## 逐项缺陷关闭

### 1. HID 十字键错位（阻断）

- 修复：`native/gamepad/feimi_uhid_pad.c:132` `hat_value()` 改为标准 HID：Up=0、Up-Right=1、Right=2、Down-Right=3、Down=4、Down-Left=5、Left=6、Up-Left=7；中性走 Null State=8。`neutral_report()`（`:146`，`r[8]=8`）用于创建（`:301`）与 EOF/关闭（`:358`）。描述符保持 Logical 0..7、4-bit、Null State。
- 测试：`tests/gamepad/run_l3_hat.sh` 逐帧（上/右上/右/右下/下/左下/左/左上 + 每方向后中性）真实 UHID + getevent，断言方向+中性交替序列完整、每方向后回到 `(0,0)`、无 8 直出、首个方向 Up、退出 ghost=0。
- 结果：`GP-L3-HAT` **7/7 PASS**，artifact `tests/artifacts/GP-L3-HAT/20261125T232416Z`。旧 L3 A/ABS_X 用例同时复跑 **11/11 PASS**（`GP-L3/20261125T232402Z`）。

### 2. owner lock 路径/时序/续租

- 修复：全局路径 `GamepadService.java:109` `/data/local/tmp/feimi-carhelper/owner.lock`（无 uid）；`GamepadService.java:113` 构造 `OwnerLockGate`（stale 30s、renew 5s）；`OwnerLockGate.java:24` `ensure()`、`:38` `check()`；`GamepadEngine.java:269-283` 在授权后、任何扫描/部署/读取/建虚拟柄前 `ensure/check`，失败 `stopAllRuntime`（中性清理）并进 ERROR；`OwnerLeaseStore.java:22` 先 `mkdir -p` 父目录。
- 边界：锁本身走 adb shell，必须先有 ADB 授权；因此首次获取只能发生在授权之后，但一定早于扫描/部署/建柄。这是不可消除的顺序约束。
- 测试：L0 `GP-L0` owner lock 纯逻辑 + 门控（首 tick 锁失败 → 不扫描/不部署/不建柄；运行期失锁 → 中性关闭）；L2 真实 emulator adbd shell 锁：竞争、5s 续租、释放、stale 回收、全局路径、无父目录先建父目录。
- 结果：`GP-L0` **70/70 PASS**；L2-OWNERLOCK **10/10 PASS**，artifact `GP-L2-OWNERLOCK/20261125T232434Z`。

### 3. 槽位降级恢复

- 修复：`GamepadEngine.java:522` 仅当 `reader.isOpen()` 且 `uhid.isReady()` 同时成立才清 `degraded`；`GamepadEngine.java:476` 降级时保持置位。
- 测试：L1 `断→恢复→再断`、`UHID 失败→恢复`，部分恢复不清。
- 结果：`GP-L1-ENGINE` **88/88 PASS**。

### 4. helper 缓存失配

- 修复：`NativeBinDeployer.java:65` cached 命中仍核远端存在/SHA，缺失或篡改 `:76` 失效重部署；`GamepadEngine.ensureSlotRunning` 启动失败调用 `deployer.clearCache()` 重试。
- 测试：L0 首次部署/缓存命中/远端删除/远端篡改四段。
- 结果：`GP-L0` **70/70 PASS**。

### 5. ambiguous 手动分配

- 修复：`GamepadConfig.java:138` `pathForSlot`、`:149` `assignPath`，`clearMapping` 同时清身份+路径；`GamepadEngine.java:677` `assignDeviceToSlot`，扫描优先手动路径、同 identity 第二把不自动抢槽；`GamepadService.java:38/88/185` `ACTION_ASSIGN_DEVICE`；`GamepadActivity.java:446` 未分配行 “→P1/→P2” 按钮。
- 测试：L1 同型号无 uniq 两把 → 第一把 P1、第二把未分配；手动 event9→P2 成功，两柄 READY；交换 P1/P2；清空 P2；config 持久化。
- 结果：`GP-L1-ENGINE` **88/88 PASS**。UI 按钮在 APK dex 中可见（`→P1`/`同型号需手动分配`）；emulator x86_64 因 ABI 禁用无法生成真实未分配手柄，按钮的实机点击路径未执行，记为环境阻塞而非通过。

### 6. 弱断言强化

- B02：`cmdOk==attempts`（完整跑 600s）。
- B01：字节守恒（listener bytes == frames×24 == AdbStream bytesIn）+ ABS_X 序号 0..N-1 连续零丢帧。
- B04：前 100 帧内容/顺序（偶数 A down、奇数 up），最后一帧 up。
- B10：真实 `AdbStream/AdbChannel` 共享同一 `AdbClient` 的变异夹具被独立性断言判红。
- A07：负范围最小值→0、最大值→65535、0→中点；反向声明两端正确。
- 未选目标：deployer exec/push=0。
- L3：hat 全方向/中性（见第 1 项）。
- 结果：完整 `GP-L1-CHANNEL` **35/35 PASS**（见下）；L0 70/70；L3-HAT 7/7。

## 全量回归结果

| 套件 | 命令 | 结果 / artifact |
|---|---|---|
| 既有 ADB | `./tests/run.sh 17199` | 17 断言两阶段全绿 |
| L0 | `./tests/gamepad/run_unit.sh` | 70/70 PASS，`GP-L0/20261125T232340Z` |
| L1-ENGINE | 同上 | 88/88 PASS，`GP-L1-ENGINE/20261125T232340Z` |
| 背压 | `./tests/gamepad/run_backpressure.sh` | 11/11 PASS，`GP-L1-BACKPRESSURE/20261125T232340Z` |
| L2 | `./tests/gamepad/run_l2.sh` | 16/16 PASS（含 E03 流式安装 Success），`GP-L2/20261125T232354Z` |
| L3 A/ABS_X | `./tests/gamepad/run_l3.sh` | 11/11 PASS，`GP-L3/20261125T232402Z` |
| L3 hat | `./tests/gamepad/run_l3_hat.sh` | 7/7 PASS，`GP-L3-HAT/20261125T232416Z` |
| L2 owner lock | `./tests/gamepad/run_l2_lock.sh` | 10/10 PASS，`GP-L2-OWNERLOCK/20261125T232434Z` |
| L1-CHANNEL 完整 | `GP_B01_MS=60000 GP_B02_MS=600000 ./tests/gamepad/run_channel.sh` | **35/35 PASS**，`duration_ms=607632`，B01=60000/B02=600000；artifact `GP-L1-CHANNEL/20261125T233436Z` |

## 完整 B02 夹具竞态记录

- 首次返工完整跑 `GP-L1-CHANNEL/20261125T232250Z` 在 B02 600s 结束后报 `NoClassDefFoundError: PadState`；根因是 `tests/run.sh` 当时执行 `rm -rf tests/out`，删除了并发 `gamepad-channel` 的 class 文件。已改为 `tests/out/adb`，并确认 `run_unit/run_channel/run_l2/run_l2_lock` 各自独立输出目录。修复后完整跑 `20261125T233436Z` 35/35 通过；该失败是夹具竞态，不是产品缺陷。

## 干净构建与 APK 校验

- `rm -rf build/stage build/work build/out && ./build/build.sh all` 退出 0。
- phone 238085 bytes / `35d57f74…`；car 189093 bytes / `07e2e6b3…`；内嵌 car 与 stage 同 SHA。
- aapt2：phone 2.1.0(28)、car 2.1.0(15)。
- car 仅 `classes.dex`（296148 bytes），无 classes2；assets 仅 arm64 helper（8784 bytes，`3e851224…`）；`grep x86_64`=0、`grep ecarx`=0。

## emulator-5554 smoke（新 APK）

- `adb install -r` phone/car 均 Success；冷启 MainActivity footer 显示 `多手柄 · 关`；`GamepadService` 无记录（默认不启动）。
- 点击 footer pill 进入 GamepadActivity（`exported=false`，shell `am start` 被拒为预期）。
- 开关启用后 `GamepadService` `isForeground=true foregroundId=1001`，通知通道 `feimi_gamepad` 存在；界面显示 `不支持当前 ABI（x86_64）`（安全禁用、可读错误）。
- 强杀后重开 MainActivity：`enabled=true` 持久化，服务自动恢复；UI 关闭后强杀/重开：服务不再启动（`enabled=false` 持久化）。
- 全程 `logcat` 无 `FATAL EXCEPTION`。
- ambiguous 按钮存在性：APK dex 含 `→P1` 与 `同型号需手动分配`；Activity 源码 `GamepadActivity.java:446`。emulator ABI 禁用导致无法生成真实未分配手柄，按钮点击未执行。
- 锁失败 UI：emulator ABI 检查先于 ADB/锁，无法在 UI 复现锁占用；引擎/L2 shell 锁已覆盖，UI 锁错误态未实机执行。

## 未决 / 实车限制

- F01–F12 实车未执行：`/dev/uhid` shell 权限、双实体玩家号、游戏兼容、实体+虚拟双份输入、原车按键/触控冲突、休眠、时延。
- L2 使用宿主 `adb forward`，与 App 内 127.0.0.1 直连协议等价但网络路径不同。
- 慢 OKAY 下信箱容量 2 会合并中间帧，只保证最终状态/释放/中性收尾。
- ambiguous 按钮真实点击、锁失败 UI 在 emulator 上受 ABI/环境限制未执行。
- 未 commit/push/发布。
