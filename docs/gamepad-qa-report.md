# 飞谧车机助手 · 多手柄接入 · 独立验收最终报告

| 项 | 值 |
|---|---|
| 角色 | 独立验收员（未参与架构/开发/测试实现） |
| 报告日期 | 2026-11-26 |
| 正本 | `/home/jessekool/.qwenpaw/workspaces/default/feimi-carhelper-gpl` |
| QA 会话 | `feimi-pad-qa-20261126` |
| 总体结论 | **开发机集成验收通过；领克900实车未验证** |
| 最终固定 APK | `build/out/feimi-phone.apk`，238085 bytes，SHA-256 `b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c` |
| 车机中间产物 | `build/stage/feimi-car.apk`，189093 bytes，SHA-256 `b352b8551f6337cdade86892c0e78a0254cf58016bdfce31639d4401a95b1b0d` |

## 1. 总体结论与边界

- 首轮提出的 6 类缺陷均有独立证据关闭；最后一项开发机阻断（`run_l3.sh` 的 `-c 11` 过计数）已在修正后的脚本上独立跑通 **13/13**。
- 固定最终 APK 的静态交付规则、版本、内嵌车机 APK、helper、classes2/x86/EAS 检查通过；固定 APK 与 QA 保存的 build2 在 classes.dex/helper/资源等语义内容一致，容器哈希差异来自 ZIP 时间戳/内嵌 car 容器，不要求字节级相同。
- 本结论仅限**开发机集成验收**；真实领克900、实体手柄、Geely 前台门控、arm64 UHID、SELinux、原车冲突、双份输入、时延/休眠均未执行，不得当作实车通过。
- 本轮未重复 600s 完整通道长跑；引用复验 A 的独立完整 B01/B02 结果。

## 2. 首轮 6 类缺陷逐项关闭

### D1 HID 十字键/中性（高，阻断）：已关闭
- 修复：`native/gamepad/feimi_uhid_pad.c:132-143` 标准 HID 0..7（Up/Up-Right/.../Up-Left）；`:146-149` `neutral_report()` 使用 `r[8]=8`（Null State）；创建 `:300-302`、EOF/关闭 `:358` 均走中性。
- 独立证据：`GP-L3-HAT` **7/7 PASS**，`states` 完整为上/中性/右上/中性/右/中性/右下/中性/下/中性/左下/中性/左/中性/左上/中性，所有中性 `(0,0)`，无 8 直出，READY/BYE、无 ghost。
- artifact：`tests/artifacts/GP-QA/20261126T072952Z/suites/GP-L3-HAT/20261126T073003Z`。

### D2 全局 owner lock/续租/建柄前门控：已关闭
- 全局路径不含 uid：`GamepadService.java:109` `/data/local/tmp/feimi-carhelper/owner.lock`；`OwnerLockGate`（stale 30s、renew 5s）在 `GamepadEngine.tick` 授权后、扫描/部署/建柄前执行 ensure/check（`GamepadEngine.java:269-283`）；失败走 `stopAllRuntime` 并 ERROR。
- 独立证据：`GP-L2-OWNERLOCK` **10/10 PASS**（真实 emulator adbd shell：竞争、5s 续租、释放、stale 回收、锁路径/占主）；L0 owner lock 门控断言 `锁失败 → 不扫描/不部署/不建柄`。
- artifact：`tests/artifacts/GP-QA/20261126T071032Z/suites/GP-L2-OWNERLOCK/20261126T071539Z`。

### D3 槽位降级恢复：已关闭
- `GamepadEngine.ensureSlotRunning` 仅在 `reader.isOpen() && uhid.isReady()` 时清除 `degraded`；部分恢复保持降级。
- 独立证据：`GP-L1-ENGINE` **88/88 PASS**，含断→恢复→再断、UHID 失败→恢复、部分恢复不清。

### D4 helper 缓存远端 SHA：已关闭
- `NativeBinDeployer.ensure` 缓存命中仍执行远端 `[ -f ] && sha256sum`；缺失/篡改清缓存重部署（源码 `NativeBinDeployer.java:60-77`）；启动失败 `clearCache()`。
- 独立证据：`GP-L0` **70/70** 中 `远端被删除 → 自动重部署`、`远端被篡改 → SHA 失配重部署`、缓存命中不重复推送。

### D5 ambiguous 手动分配全链：代码/引擎关闭；UI 点击路径环境阻塞
- `GamepadConfig.slotForPath/assignPath`、`GamepadEngine.assignDeviceToSlot`、扫描优先手动路径、同 identity 第二把不自动抢槽；`GamepadActivity.java:446/450` 提供 `→P1/→P2`，未分配列表显示“同型号需手动分配”。
- 独立证据：`GP-L1-ENGINE` **88/88** 含“第一把 P1、第二把未分配”“手动 event9→P2”“持久化”“交换/清空”；APK dex 含 `→P1`、`→P2`、`同型号需手动分配`、`手动指定到 P1/P2`。
- 未执行：x86_64 emulator 因 ABI 禁用无法生成真实未分配柄，按钮实际点击路径未走；UI 默认安全（未开启不建柄）。

### D6 弱断言强化：已关闭
- 复验 A 的完整 `GP-L1-CHANNEL` **35/35 PASS**，`duration_ms=607644`，`B01=60000`、`B02=600000`；B01 字节守恒/ABS_X 序号连续、B02 `cmdOk==attempts`（4132/4132）、B04 前 100 帧 down/up 内容顺序、B10 真实 `AdbStream/AdbChannel` 共享 `AdbClient` 变异均实际执行。
- 证据：`tests/artifacts/GP-QA/20261126T065536Z/rework1-channel/channel-result.md`。

## 3. L3 测试夹具缺陷（最后一阻断）：已关闭

- 首轮失败原因（复验 B）：旧 `run_l3.sh:52` 使用 `getevent -c 11`，修正后 helper 实际事件为 10，`getevent_live.err` 报 `could not get event`；A/ABS_X 检查本身通过，属于**测试夹具过计数**，不是生产行为。
- 开发第 2 轮只改测试：当前 `run_l3.sh` 使用 `getevent -c 10`，并新增“事件数量精确=10”“事件顺序/内容精确（轴→MSC→DOWN→SYN→X→MSC→UP→SYN）”；未删除 A/ABS_X/无错误/无 ghost 断言。
- 本轮独立运行：`./tests/gamepad/run_l3.sh` → **13/13 PASS**，rc=0；artifact `tests/artifacts/GP-QA/20261126T072952Z/suites/GP-L3/20261126T072952Z`。
- 同轮 `./tests/gamepad/run_l3_hat.sh` → **7/7 PASS**，artifact 同上 `GP-L3-HAT/20261126T073003Z`。

## 4. 独立测试汇总（命令 / 计数 / 结果）

| 套件 | 独立命令 | 结果 | QA artifact |
|---|---|---|---|
| 既有 ADB 回归 | `./tests/run.sh 17199` | **17/17**，rc=0 | `GP-QA/20261126T071032Z/E01_tests_run.log` |
| L0 | `./tests/gamepad/run_unit.sh` | **70/70** | `GP-QA/20261126T071032Z/suites/GP-L0/20261126T071411Z` |
| L1-ENGINE | 同上 | **88/88** | `.../GP-L1-ENGINE/20261126T071411Z` |
| 背压 | `./tests/gamepad/run_backpressure.sh` | **11/11** | `.../GP-L1-BACKPRESSURE/20261126T071411Z` |
| L2 | `./tests/gamepad/run_l2.sh` | **16/16**（E03 Success） | `.../GP-L2/20261126T071426Z` |
| L3（修正后） | `./tests/gamepad/run_l3.sh` | **13/13** | `GP-QA/20261126T072952Z/suites/GP-L3/20261126T072952Z` |
| L3 hat | `./tests/gamepad/run_l3_hat.sh` | **7/7** | `.../GP-L3-HAT/20261126T073003Z` |
| L2 owner lock | `./tests/gamepad/run_l2_lock.sh` | **10/10**，2519ms | `GP-QA/20261126T071032Z/suites/GP-L2-OWNERLOCK/20261126T071539Z` |
| 完整通道（复验 A） | `GP_B01_MS=60000 GP_B02_MS=600000 ./tests/gamepad/run_channel.sh` | **35/35**，607644ms | `GP-QA/20261126T065536Z/rework1-channel/` |

上述套件顺序执行，无并发；E01 使用端口 17199，背压 16001，L2/OWNERLOCK 18888，L3 仅 emulator-5554。

## 5. 固定最终 APK 静态验收

- 固定文件：`build/out/feimi-phone.apk` SHA-256 **`b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c`**，238085 bytes；`build/stage/feimi-car.apk` SHA `b352b855…`，189093 bytes。本轮**未清理/未重建**固定 APK。
- aapt2：phone `2.1.0(28)`、car `2.1.0(15)`。
- `build/out` 仅 `feimi-phone.apk`；phone 内嵌 `assets/feimi-car.apk` 与 stage 同 SHA `b352b855…`。
- car APK 仅 `classes.dex`（296148 bytes，SHA `27177df3…`）；`classes2.dex` 0；无 x86_64/ecarx/EAS 条目。
- helper：8784 bytes，SHA `3e8512245c7f736939088846fda50875234645eaf7fa75b6a4c857a813e7acad`，AArch64。
- 固定 APK 生产 classes.dex SHA `ab3ea475…`，与 QA build2 相同；资源/manifest/helper/car classes.dex 亦相同。固定 phone 的 META-INF/`assets/feimi-car.apk` 与 build2 不同，原因是内嵌 car 的 ZIP 容器/时间戳；固定 car 全部 entry 与 build2 相同。语义内容一致。

### ZIP 非可复现说明
- QA 已独立完成两次净构建：build1 phone `af1acb60…` / car `5dfba993…`；build2 phone `1f5ff55f…` / car `dd084932…`。
- 两次构建 entry-level 对比：car 的 classes.dex/helper/manifest/resources/签名相同；phone 的 classes.dex/manifest/resources相同，只有内嵌 car 容器及由此级联的 META-INF 不同。
- 因此 APK 外层 SHA 会随 ZIP 时间戳/内嵌容器变化；不把字节级可复现作为验收门槛。固定候选 `b7fc61…` 与 QA build2 `1f5ff5…` 的差异按此解释；候选文件在净构建前已核对，但清理后未保留，不能做逐条候选 diff。

## 6. emulator-5554 smoke（固定最终 APK）

- 仅 `emulator-5554`（API33 x86_64）；`adb install -r` phone/car 均 Success。
- 默认：`pm clear` 后 MainActivity footer 显示 `多手柄 · 关`，`dumpsys activity services com.feimi.car` GamepadService 计数 0。
- 进入 UI：点击 footer pill 打开 `GamepadActivity`；首次启用弹确认框“将连接本机 adbd…”，按钮 `取消/允许并启用`；确认后服务 `isForeground=true foregroundId=1001`，通知通道 `feimi_gamepad` 存在。
- ABI：UI 显示 `不支持当前 ABI（x86_64）`；未创建 FeiMi 虚拟柄；无崩溃。
- 显式停止：点击开关后服务计数 0；无崩溃。
- 持久化开：force-stop 后重开 MainActivity，服务自动恢复存在，pill `多手柄 · 异常`（ABI 预期）。
- 持久化关：显式停止已使服务 0；随后 `pm clear`/force-stop/reopen 安全默认态服务 0、pill `多手柄 · 关`。**说明**：fixed APK 的“toggle-off→force-stop”单一序列未重复成功，原因是 Activity 启用后 ScrollView 停在底部、toggle 不在可见区；改用显式停止 + 清理后默认态验证。build2 与 fixed 的 classes.dex 字节相同，build2 已通过该序列。
- 通知/前台：见上；无 FeiMi 泄漏；`logcat -b crash` 无 FATAL。
- 手动分配：APK dex 含 `→P1`/`→P2`/`同型号需手动分配`/`手动指定到 P1/P2`，源码 `GamepadActivity.java:446/450`；x86 无未分配实体柄，按钮点击路径标阻塞。

## 7. 未执行与阻塞（实车/环境）

- F01–F12 全部未执行：真实领克900、实体手柄、`/dev/uhid` shell 权限、Geely 前台、arm64 UHID、双实体玩家号、实体+虚拟双份输入、原车按键/触控冲突、休眠/唤醒、时延。
- emulator 以 `-selinux permissive` 启动，SELinux/avc 结论无效。
- L2 使用宿主 `adb forward`，不等于 App 内 127.0.0.1 直连。
- 锁失败 UI、manual assignment 实际点击、arm64 ABI 成功路径未执行。
- 固定 APK 的 toggle-off→force-stop 单一序列未重复；等价 build2 字节码已通过。
- 候选 APK 未保留，不能逐条 diff；容器哈希差异已说明，非字节级可复现。

## 8. 缺陷清单

- **无新增生产阻断**；首轮 6 类与 L3 夹具阻断均已关闭/修正。
- QA 证据缺口（非生产缺陷）：固定 APK 持久化关单序列未重复；候选文件未保留；报告首轮/复验B 曾因会话上限未落盘（本报告已补齐）。

## 9. QA 产物索引

- 复验 A：`tests/artifacts/GP-QA/20261126T065536Z/rework1-channel/`（`channel-result.md`、`run/summary.json`、`stdout.log`）。
- 复验 B/全量：`tests/artifacts/GP-QA/20261126T071032Z/`（E01/L0/ENGINE/BP/L2/L3旧失败/hat/ownerlock 日志、`build1/`、`build2/`、smoke XMLs）。
- 最终 L3/hat：`tests/artifacts/GP-QA/20261126T072952Z/`（`L3.log`、`L3_hat.log`、`suites/GP-L3/20261126T072952Z`、`suites/GP-L3-HAT/20261126T073003Z`、smoke XMLs）。
- 首轮 QA：`tests/artifacts/GP-QA/20261125T230130Z/`。
