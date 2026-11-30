# 飞谧车机助手 · 多手柄接入开发自测报告

| 项 | 值 |
|---|---|
| 版本 | 手机 `2.1.0(28)` / 车机 `2.1.0(15)` |
| 正本 | `feimi-carhelper-gpl`（唯一生产改动） |
| 基线 HEAD | `e1872ff`（开发前） |
| 日期 | 2026-11-26 |
| 环境 | Debian 12 / JDK 17 / Android build-tools 34.0.0 / platform-34 / NDK 26.1.10909125 / `emulator-5554` API33 x86_64（adbd `ro.adb.secure=0`） |
| 交付 APK | `build/out/feimi-phone.apk`，238085 bytes，SHA-256 `b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c` |
| 车机中间产物 | `build/stage/feimi-car.apk`，189093 bytes，SHA-256 `b352b8551f6337cdade86892c0e78a0254cf58016bdfce31639d4401a95b1b0d` |
| 内嵌车机 | 手机 APK `assets/feimi-car.apk` SHA-256 与 stage 相同（`b352b855…`） |
| helper | arm64 `assets/gamepad/arm64-v8a/feimi_uhid_pad` 8784 bytes，SHA-256 `3e8512245c7f736939088846fda50875234645eaf7fa75b6a4c857a813e7acad`；x86_64 测试件仅在 `tests/out/native/`，不在交付 assets |
| 构建校验 | aapt2 版本正确；out 仅 phone APK；car 仅 `classes.dex`（296148 bytes），无 classes2/EAS；无 x86_64/ecarx 资产 |

## 结论

- 返工后开发机可执行门禁：**17 断言、L0 70、L1-ENGINE 88、背压 11、L2 16、L3 13（连续 3 次）、L3-hat 7、L2-ownerlock 10 全部实跑通过**；强化后完整 L1-CHANNEL（35 断言）见下表；干净构建、新 APK 规则校验与 emulator smoke 通过。
- **未完成/不可宣称的部分**：全部 F 组实车用例未执行；B11/E02/E05/E06/E07/E09 因缺少手机+车机热点/车机环境阻塞；C05/C14/C15/D05/D08/D10 等需实体/实车或可延期；A09/B05 未执行。详细见下表。
- 自研 helper 在 `emulator-5554` 真实创建 P1 虚拟柄；A/ABS_X 断言通过，hat 全方向+中性逐帧断言通过；EOF 后 `BYE` 且 ghost=0。这仍是模拟器 L3，不是领克900 实车结论。

## 测试计数与命令

| 套件 | 命令 | 结果 |
|---|---|---|
| 既有 ADB 回归 | `./tests/run.sh 17199` | 17 断言，现代+legacy 两阶段全绿 |
| L0 契约 | `./tests/gamepad/run_unit.sh` | `GP-L0` 70/70 通过（返工后，artifact 20261125T232340Z） |
| L1 引擎 | 同上 | `GP-L1-ENGINE` 88/88 通过（artifact 20261125T232340Z） |
| L1 通道（完整时长，返工后 35 断言） | `GP_B01_MS=60000 GP_B02_MS=600000 ./tests/gamepad/run_channel.sh` | `GP-L1-CHANNEL` **35/35 通过**，`duration_ms=607632`；B01=60000ms、B02=600000ms；artifact `GP-L1-CHANNEL/20261125T233436Z` |
| 背压 | `./tests/gamepad/run_backpressure.sh` | 11/11 通过（慢 OKAY 100ms，artifact 20261125T232340Z） |
| L2 真实 adbd | `./tests/gamepad/run_l2.sh` | 16/16 通过（含 E03，artifact 20261125T232354Z） |
| L3 模拟器 UHID | `./tests/gamepad/run_l3.sh` | **13/13 通过**，连续 3 次：`20261126T072454Z`、`20261126T072509Z`、`20261126T072520Z`；QA 复验失败样本 `GP-L3/20261126T071440Z` 已修复 |
| L3 hat 全方向 | `./tests/gamepad/run_l3_hat.sh` | 7/7 通过（三次 L3 后复跑，artifact `20261126T072531Z`） |
| L2 owner lock | `./tests/gamepad/run_l2_lock.sh` | 10/10 通过（真实 shell，artifact 20261125T232434Z） |

证据目录：`tests/artifacts/GP-L0/<UTC>/`、`GP-L1-ENGINE/<UTC>/`、`GP-L1-CHANNEL/<UTC>/`、`GP-L1-BACKPRESSURE/<UTC>/`、`GP-L2/<UTC>/`、`GP-L3/<UTC>/`。L0/L1/L2/背压目录含 `summary.json` 与 `stdout.log`；L3 A/ABS_X 目录含 `helper.log`、`getevent_live.txt`、`getevent_lp_*`、`cli_*.txt`、`node.txt`（无 summary）；L3-HAT 目录含 `summary.json` 与 `hat_events.txt`。第一次完整 B02 失败尝试的 artifact `GP-L1-CHANNEL/20261125T223445Z` 只有 stdout 日志、无 summary，原因是测试夹具竞态，已作为失败记录保留。

## emulator-5554 APK smoke（非注入成功）

- 第 1 轮同语义 APK 已做过完整 `adb install -r`、UI/服务/持久化 smoke；第 2 轮最终候选 `b7fc61ac…`/`b352b855…` 也已安装 Success，冷启 MainActivity footer `多手柄 · 关`、Service 计数 0（默认关闭）、无 FATAL；完整启用/停用 smoke 沿用第 1 轮同语义包。
- 冷启动 MainActivity：footer 可见 `多手柄 · 关`；无 `GamepadService` ServiceRecord（默认不启动）。
- `GamepadActivity` 为 `exported=false`：shell `am start` 被拒（预期安全行为）；从 footer pill 点击进入成功。
- 点击开关启用：`GamepadService` `isForeground=true foregroundId=1001`，通知通道 `feimi_gamepad` 存在；界面显示 `不支持当前 ABI（x86_64）`（安全禁用、可读错误）。
- 强杀后重开 MainActivity：`enabled=true` 持久化，服务自动恢复；UI 关闭后强杀/重开：服务不再启动（`enabled=false` 持久化）。
- 全程 `logcat` 无 `FATAL EXCEPTION`。
- ambiguous 手动分配按钮：APK dex 含 `→P1` 与 `同型号需手动分配`，源码 `GamepadActivity.java:446`；emulator ABI 禁用无法生成真实未分配手柄，按钮点击未执行。
- 锁失败 UI：emulator ABI 检查先于 ADB/锁，无法在 UI 复现锁占用；引擎门控（L1）与真实 shell 锁（L2-OWNERLOCK 10/10）已覆盖。
- 目标注入/真实目标前台/权限拒绝后的车机侧恢复仍无法在 emulator 模拟（无 `geely_multi` 服务、ABI 非 arm64），记为阻塞，不伪造成功。

## 测试设计修正与边界（必须随结果阅读）

1. **B04 突发 vs 信箱容量**：原“微秒级突发 100 帧全部送达”与“信箱深度≤2”矛盾。拆成两条：正常 OKAY 下按 30ms 节拍 50 对 down/up 全部送达；慢 OKAY 100ms 下允许合并（coalesced=68/100），但断言信箱≤2、最终 A up、无粘键、关闭中性帧、其他通道不阻塞。未删除任何生产断言。
2. **L3 getevent 判定（第 2 轮 QA 发现修复）**：QA 独立跑 `GP-L3/20261126T071440Z` 为 10/11，根因是 `run_l3.sh:52` 仍用 `getevent -c 11`；hat 修复后实际只有 **10** 个有效事件（frame_a：ABS_Y/ABS_RX/ABS_RY/MSC/DOWN/SYN=6；frame_up：ABS_X/MSC/UP/SYN=4），第 11 个等不到导致 EOF 报 `could not get event`。只改夹具为 `-c 10`，并新增“事件行数精确=10”“轴→MSC→DOWN→SYN→X→MSC→UP→SYN 顺序精确”断言；少事件会等 EOF 报错、多事件会截断丢 UP，均会失败。生产 C/Java/helper 未改。
3. **B02 真实性**：完整 10 分钟长跑（实际 607632ms，summary 记录 b01_ms=60000/b02_ms=600000）；CONTROL 每 100ms 短命令 4129 次全成功、P95=48ms，四长流零中断。期间两次完整跑失败均为测试夹具竞态，不是产品缺陷：① artifact `GP-L1-CHANNEL/20261125T223445Z` 报 `NoClassDefFoundError: gamepadtest/L1ChannelTest$1`，因并发 `run_l2.sh` 复用 `tests/out/gamepad` 并删除 class；已让 `run_unit/run_channel/run_l2` 使用 `tests/out/gamepad-unit/gamepad-channel/gamepad-l2`。② artifact `GP-L1-CHANNEL/20261125T232250Z` 在 B02 结束后报 `NoClassDefFoundError: PadState`，因 `tests/run.sh` 仍执行 `rm -rf tests/out` 删除并发运行的 channel class；已把该脚本输出隔离到 `tests/out/adb`。最终完整跑 `20261125T233436Z` 35/35 通过。
4. **L2 路径差异**：L2 用宿主 `adb forward tcp:18888→tcp:5555` 访问真实 adbd，与 App 内 `127.0.0.1:5555` 协议等价但网络路径不同；不能据此声称 App 内直连已实车通过。
5. **慢 OKAY 连接**：`MOCK_SLOW_OKAY_MS=100` 仅用于背压测试 mock，不改变生产默认。
6. **B09**：用 mock `MOCK_REJECT=1` 对命令名含 `reject` 的 OPEN 直接 CLSE，验证不重试。

## 82 项用例映射

| 编号 | 状态 | 证据/说明 |
|---|---|---|
| GP-P01 | 通过 | 干净 `./build/build.sh all` 退出 0；out 仅 feimi-phone.apk；aapt2 版本 2.1.0(28)/(15)；内嵌 car SHA 与 stage 相同；车机仅 classes.dex |
| GP-P02 | 通过 | `find . -name AdbClient.java` 仅 shared/src 一份；tests/run.sh 编译 shared 源；17 断言两阶段全绿（端口 17199） |
| GP-P03 | 通过 | mock_adbd_pad（多连接/慢 OKAY/AUTH 循环/拒绝）、Fakes、8 类 getevent 语料；L0/L1 全绿 |
| GP-P04 | 部分 | APK 大小/SHA/版本/模拟器 API/ABI/时间已记录；实体手柄型号/固件/连接方式在本机不可得，字段缺失 |
| GP-P05 | 通过 | emulator x86_64：`--probe` ok、/dev/uhid 可写；APE 生产逻辑对非 arm64 安全禁用（smoke 显示“不支持当前 ABI（x86_64）”） |
| GP-P06 | 通过 | L3 真实创建 FeiMi Pad P1、getevent 见 A DOWN/UP 与 ABS_X 0x7f、EOF 后 BYE 且 ghost=0 |
| GP-A01 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A02 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A03 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A04 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A05 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A06 | 通过 | L0 60 断言：24B 整帧/任意切分/负值/只消费 KEY·ABS/304–315/18B golden/轴范围归一 |
| GP-A07 | 通过 | L0 70 断言含：0–255/0–65535、负范围 min→0/max→65535/0→中点、反向声明两端正确 |
| GP-A08 | 通过 | 扳机 0.35 阈值 + 0.30 释放迟滞；抖动 200 次 flips≤1 |
| GP-A09 | 阻塞 | 无真实 BLE 手柄语料；默认不启用 BLE 档位（不误配），未执行专项测试 |
| GP-A10 | 通过 | 10 万随机帧零异常、零溢出 |
| GP-A11 | 通过 | SYN_DROPPED 触发 releaseAll + 中性帧（L0 + L1 引擎） |
| GP-A12 | 通过 | L3：--probe / 非法 slot / 缺 token / READY / BYE 全绿 |
| GP-B01 | 通过 | 完整 60s：frames=3585、listener bytes=86040=frames×24=AdbStream bytesIn、ABS_X 0..1194 连续零丢帧、流未截断（artifact 20261125T233436Z） |
| GP-B02 | 通过 | 完整 600s 五通道长跑：`duration_ms=607632`、assertions=35、failures=0；CONTROL 短命令 4129 次全成功（ok==attempts）、P95=48ms、4 长流零中断；B04 100 帧顺序 + 最后一帧 up；B10 真实共享实例判红；artifact `tests/artifacts/GP-L1-CHANNEL/20261125T233436Z`（summary 含 `b01_ms=60000, b02_ms=600000`） |
| GP-B03 | 通过 | mock 向每条流注入异通道 OKAY/CLSE；foreignPackets>0、无误关、无串流 |
| GP-B04 | 通过 | 强化：slot1 前 100 帧偶数 A down/奇数 up、最后一帧 up；慢 OKAY 背压 11/11：信箱≤2、最终 up、中性收尾、CONTROL/reader 不受阻 |
| GP-B05 | 未执行 | 1MB reader / 2000 帧写压力为可延期项（测试计划 8.3），本轮未跑 |
| GP-B06 | 通过 | 关闭 onClosed 恰好一次；同端口重建成功 |
| GP-B07 | 通过 | 断 A 通道后其余通道与 CONTROL 保持可用 |
| GP-B08 | 通过 | AUTH 死锁 mock：180ms 内失败，错误含“公钥/授权” |
| GP-B09 | 通过 | mock 拒绝 OPEN → 立刻 CLSE；onClosed=1，无重试风暴 |
| GP-B10 | 通过 | 正常 5 实例全不同；真实 `AdbStream/AdbChannel` 共享同一 `AdbClient` 的变异夹具被独立性断言判红（M1/M2 同 hash/port） |
| GP-B11 | 阻塞 | 需手机端 App 与车机同热点并发；emulator-5554 无车机热点/跨进程条件，未执行 |
| GP-B12 | 通过 | L1 reader 断流 releaseAll+中性；L3 EOF→BYE；背压关闭中性帧 |
| GP-B13 | 通过 | L2 真实 adbd 五连接（CONTROL+2R+2W），端口 19999→18888 回退成功 |
| GP-C01 | 通过(L1/L3，L4未) | 全键/轴 L1 断言 + L3 真实 A down/up、ABS_X；游戏内效果需实车 |
| GP-C02 | 通过(L1/L4未) | 双柄并发 100 次 B 点按 + P1 长按 A，状态互不串 |
| GP-C03 | 通过(L1/L4未) | 同型号无 uniq 两把：第一把 P1、第二把未分配；`assignDeviceToSlot(2,event9)` 手动进 P2，两柄 READY |
| GP-C04 | 通过(L1/L4未) | P2 从 event9→event12 重插回 P2 槽，≤5s |
| GP-C05 | 阻塞 | 需 API29+ 游戏/双实体；模拟器 ABI 禁用且无游戏，未验证 ControllerNum 与游戏内编号 |
| GP-C06 | 通过(L0/L2，L3部分) | 发现层按 FeiMi Pad/VID 0xFE1A 排除；L2 系统同时枚举两个 FeiMi 未误绑 |
| GP-C07 | 通过(L1/L4未) | P1 按住 A 无 up；P2 100 对 B 完整；无交叉 |
| GP-C08 | 通过(L0/L1/L4未) | 六轴独立、包内不串位 |
| GP-C09 | 通过(L0/L1/L4未) | ABS_HAT 与 BTN_DPAD_* 都归一为 hat，不双触发 |
| GP-C10 | 通过(L1/L4未) | P1 未知 EV_MSC 只计数，P2 正常 |
| GP-C11 | 通过(L1/L4未) | 拔 P2 后 P1 不断流；重插 ≤5s 恢复且槽号不变 |
| GP-C12 | 通过(L1/L4未) | 第 3 把只进未分配，writer 创建数保持 2 |
| GP-C13 | 通过(L0/L4未) | 相同 location/uniq 多 event 节点只保留 1 个 |
| GP-C14 | 未执行 | 5 分钟漂移需实体手柄，L4 未执行 |
| GP-C15 | 未执行 | 10 分钟空闲内存/积压需实体，L4 未执行 |
| GP-C16 | 通过(L0+smoke) | 配置损坏回退默认；开关/目标/映射持久化；emulator 强杀后重开 MainActivity 自动恢复服务，关闭后重开不再启动 |
| GP-C17 | 通过(L1/L4未) | 交换瞬间两旧虚拟柄关闭且各发中性帧；ambiguous 两柄交换后 P1←event9/P2←event8，路径映射随槽交换 |
| GP-C18 | 通过(L1/L4未) | 第 3 把不抢槽；ambiguous 第二把不自动占槽，需 UI 手动；清空 P2 后只保留 P1 |
| GP-D01 | 通过(L1/L4未) | 授权失败→AUTH_FAILED 可读；恢复后 15s 重试成功 |
| GP-D02 | 通过(L1/L4未) | writer ERR → PAD_DEGRADED，关闭本槽读取流，不循环重启 |
| GP-D03 | 通过(L0/L4未) | 缓存命中核远端 SHA；远端删除/篡改→重部署；部署后 SHA 失配失败并清理；启动失败清缓存重试 |
| GP-D04 | 通过(L0/L4未) | /data 不足（No space）错误可读，不写坏文件 |
| GP-D05 | 阻塞 | SELinux avc 需真实车机，L4 未执行 |
| GP-D06 | 通过(L0/L1) | adbd 无响应 45s 上限路径；本次 mock 死锁 180ms 给出可读公钥/授权错误 |
| GP-D07 | 通过(L1/L3+smoke) | stop/EOF：中性帧→BYE→10s 内 ghost=0；服务销毁无残留 |
| GP-D08 | 未执行 | 重启/休眠唤醒需真实车机，L4 未执行 |
| GP-D09 | 通过 | 非 arm64 安全禁用（L1+smoke）；16 字节输入不按 24B 误消费 |
| GP-D10 | 未执行 | helper 持续 ERR 5 分钟限流为非阻塞可延期项 |
| GP-D11 | 通过(L2/L0，跨用户实机未) | 全局路径、双 owner 竞争、5s 续租、释放、stale 回收在 emulator 真实 shell 通过（10/10）；双用户空间切换未执行 |
| GP-D12 | 通过 | 无目标/unknown fail-closed；2.9s 宽限保留虚拟柄；3.1s 销毁；目标返回重建 |
| GP-E01 | 通过 | 17 断言（现代+legacy 两阶段）全绿 |
| GP-E02 | 阻塞 | 手机端自动重连需车机热点，emulator 不具备 |
| GP-E03 | 通过 | L2 真实 adbd `cmd package install -S` 返回 Success |
| GP-E04 | 通过 | sync 200KB / shell 150KB / 静默 / 无 CLSE 全部字节+sha256 一致 |
| GP-E05 | 阻塞 | 空间授权/launcher 需真实车机，L4 未执行 |
| GP-E07 | 阻塞 | 全屏/开机自启需真实车机，L4 未执行 |
| GP-E08 | 通过 | 唯一 phone APK、内嵌 car 同 SHA、car 无 classes2、版本 2.1.0(28)/(15) |
| GP-E09 | 阻塞 | 手机一键安装/UploadServer 需手机+车机联调，未执行 |
| GP-F01 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F02 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F03 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F04 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F05 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F06 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F07 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F08 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F09 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F10 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F11 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |
| GP-F12 | 未执行 | 真实领克900 + ≥2 实体手柄 + 实车权限/游戏/时延/原车冲突；按边界禁止操作，L4 未执行 |

## 改动文件清单

修改：
- `build/build.sh`（javac 硬失败、shared 源收集、车机 classes2/helper 校验、内嵌 car SHA 校验）
- `phone/src/com/feimi/phone/MainActivity.java`（import 公共 AdbClient）
- `tests/run.sh`（编译 shared 源；输出隔离到 `tests/out/adb`，避免并发测试互删）、`tests/com/feimi/phone/TestMain.java`
- `car/src/com/feimi/car/MainActivity.java`（footer 多手柄 pill + 入口 + 状态）
- `car/src/com/feimi/car/BootReceiver.java`（默认关，仅偏好开时启动）
- `car/AndroidManifest.xml`、`phone/AndroidManifest.xml`（2.1.0(15)/(28)、Activity/Service exported=false）
- `README.md`（多手柄实验功能与限制）
- `docs/gamepad-integration-plan.md`（从归档复制 + 三项用户确认）

删除：
- `phone/src/com/feimi/phone/AdbClient.java`
- `tests/com/feimi/phone/AdbClient.java`

新增：
- `shared/src/com/feimi/common/adb/AdbClient.java`、`AdbStream.java`
- `car/src/com/feimi/car/gamepad/`：`GamepadService`、`GamepadEngine`、`GamepadConfig`、`GamepadLog`、`GamepadStatus`、`InputEventCodec`、`PadState`、`PadDevice`、`PadDiscovery`、`TargetGate`、`OwnerLock`、`OwnerLockGate`、`LockGate`、`PadChannels`、`AdbChannel`、`LocalAdbSession`、`LocalAdbKeys`、`UhidChannel`、`NativeBinDeployer`、`AndroidPrefs`、`AndroidDiscovery`、`GeelyTopPkgSource`、`AssetHelperProvider`、`ShellRemote`、`OwnerLeaseStore`、`Discovery`、`SessionPort`
- `car/src/com/feimi/car/GamepadActivity.java`
- `native/gamepad/feimi_uhid_pad.c`、`native/build_gamepad.sh`
- `car/assets/gamepad/arm64-v8a/feimi_uhid_pad`
- `PROJECT.md`
- `tests/mock_adbd_pad.py`、`tests/gamepad/*.java`、`run_unit.sh`、`run_channel.sh`、`run_backpressure.sh`、`run_l2.sh`、`run_l3.sh`、`run_l3_hat.sh`、`run_l2_lock.sh`
- `docs/gamepad-rework1-report.md`

## ZIP 容器哈希说明

- APK 每次构建的 ZIP entry 时间戳与签名容器会导致整体 SHA-256 变化，但 `classes.dex`、`assets/feimi-car.apk`、assets helper 等语义入口稳定。QA 两次净构建已核对语义 entries。
- 本轮以最后固定文件为准：`build/out/feimi-phone.apk` = `b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c`，`build/stage/feimi-car.apk` = `b352b8551f6337cdade86892c0e78a0254cf58016bdfce31639d4401a95b1b0d`；内嵌 car 与 stage 同 SHA。**不宣称构建字节级可复现**；交付签名固定以本文件为准。

## 未决风险

1. 实车 P0/F01–F12 全部未执行：`/dev/uhid` shell 权限、双实体枚举/玩家号、游戏兼容、实体+虚拟双份输入、原车按键/触控冲突、休眠唤醒、时延均为未知。
2. Service/Activity 只在 emulator x86_64 做 UI/生命周期 smoke；arm64 车机上的真实 adbd 授权弹窗、`/dev/uhid`、通知显示未验证。
3. L2 是宿主 forward，不是 App 进程内直连；B11（手机端同时在跑）未执行。
4. 慢 OKAY 下中间帧会合并（容量 2），只保证最终状态/释放/中性收尾；若产品要求逐帧必达需重新设计契约。
5. OwnerLeaseStore 生产 shell 路径只经过代码审查与 L0 纯逻辑，未在双用户空间实测。
6. 未 commit/push/发布；APK 仅本地交付物。
