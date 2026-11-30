# 飞谧多手柄接入 · 第 2 轮返工（L3 夹具与最终候选） 

| 项 | 值 |
|---|---|
| 角色 | Android / Native 开发（第 2 轮收尾） |
| 日期 | 2026-11-26 |
| 正本 | `feimi-carhelper-gpl` |
| QA 失败输入 | `tests/artifacts/GP-L3/20261126T071440Z`（QA 独立 10/11）；`GP-QA/20261126T071032Z` |
| 最终候选 APK | `build/out/feimi-phone.apk`，238085 bytes，SHA-256 `b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c` |
| 最终候选车机 | `build/stage/feimi-car.apk`，189093 bytes，SHA-256 `b352b8551f6337cdade86892c0e78a0254cf58016bdfce31639d4401a95b1b0d` |
| 内嵌车机 | 手机 APK `assets/feimi-car.apk` SHA 与 stage 相同（`b352b855…`） |
| helper | arm64 8784 bytes，SHA-256 `3e8512245c7f736939088846fda50875234645eaf7fa75b6a4c857a813e7acad`；x86_64 测试件不在交付 assets |
| 版本 | 手机 2.1.0(28) / 车机 2.1.0(15) |
| 生产代码 | **本轮回滚零改动**；只改 `tests/gamepad/run_l3.sh` 与文档 |

## 结论

QA 复验的 L3 10/11 已定位为**测试夹具过计数**，生产无缺陷：`run_l3.sh` 使用 `getevent -c 11`，但 hat 修复后实际只有 10 个有效事件，第 11 个等不到导致 EOF 报 `could not get event`。夹具已改为精确 `-c 10`，并新增“事件行数=10”“轴→MSC→DOWN→SYN→X→MSC→UP→SYN 顺序”断言；连续独立跑 3 次均 13/13 通过，L3-hat 复跑 7/7 通过。生产 C/Java/helper 未改；完整通道 35/35、L0 70、ENGINE 88、背压 11、L2 16、OWNERLOCK 10、17 回归沿用 QA 独立结果。最终干净构建已固定一个候选并完成 APK 规则校验，可移交最终 QA 复验。

## QA 根因与修复

- QA artifact `tests/artifacts/GP-L3/20261126T071440Z`：`getevent_live.txt` 有 10 行有效事件；`getevent_live.err` 为 `could not get event`。
- 事件数推导：
  - frame_a（A down、X=0）：ABS_Y、ABS_RX、ABS_RY、EV_MSC MSC_SCAN、BTN_GAMEPAD DOWN、SYN = **6**；
  - frame_up（A up、X=32767）：ABS_X、EV_MSC MSC_SCAN、BTN_GAMEPAD UP、SYN = **4**；
  - 合计 **10**。
- 修改：`tests/gamepad/run_l3.sh:56` `getevent -c 10 -lt`；`:97` 新增 `len(lines)==10` 精确数量断言；`:98` 新增事件顺序/内容断言。
- 失败可控性：事件少于 10 会等 EOF 并报 `could not get event`；多于 10 会在第 10 个事件截断，丢掉 BTN UP/顺序断言失败。不是删除断言，而是把过计数改成契约计数。
- 生产无改动：`git status` 中 C/Java 生产文件无本轮变化；helper 哈希仍 `3e851224…`。

## L3 连续三次 + hat 复跑

| 运行 | artifact | 结果 |
|---|---|---|
| 第 1 次 | `tests/artifacts/GP-L3/20261126T072454Z` | `[GP-L3] PASS checks=13 failures=0` |
| 第 2 次 | `tests/artifacts/GP-L3/20261126T072509Z` | `[GP-L3] PASS checks=13 failures=0` |
| 第 3 次 | `tests/artifacts/GP-L3/20261126T072520Z` | `[GP-L3] PASS checks=13 failures=0` |
| L3-hat 复跑 | `tests/artifacts/GP-L3-HAT/20261126T072531Z` | `[GP-L3-HAT] PASS checks=7 failures=0` |

每次 L3 均验证：无 `could not get event`、事件精确 10、顺序精确、A DOWN/UP、ABS_X 0x7f、退出 ghost=0。

## 沿用 QA 独立结果（不再重复）

- 完整 L1-CHANNEL **35/35**（`GP-L1-CHANNEL/20261125T233436Z`；B01=60000/B02=600000）。
- L0 **70/70**、L1-ENGINE **88/88**、背压 **11/11**、L2 **16/16**、L2-OWNERLOCK **10/10**、17 断言两阶段全绿。
- QA 两次净构建语义 entries 稳定；APK 容器 SHA 因 ZIP 时间戳/签名变化，本轮重新固定最终候选。

## 最终干净构建与 APK 规则

- 命令：`rm -rf build/stage build/work build/out && ./build/build.sh all`，退出 0；**此后不再清理/重建**。
- phone 238085 bytes / `b7fc61ac4bffac108cbb762a61e4672b8a5b948dbefd7db9a844b80be2d5f51c`。
- car 189093 bytes / `b352b8551f6337cdade86892c0e78a0254cf58016bdfce31639d4401a95b1b0d`；内嵌 car 与 stage 同 SHA。
- aapt2：2.1.0(28)/(15)；car 仅 `classes.dex`（296148 bytes）；arm64 helper 8784 bytes / `3e8512…`；无 x86_64/classes2/EAS。
- QA 旧候选 `1f5ff55f…` 与第 1 轮候选 `35d57f74…` 均被本最终候选取代；最终交付以本次固定文件 SHA 为准。
- 不宣称 ZIP 容器字节级可复现；语义 entries 稳定已由 QA 两次净构建核对。

## 报告状态

- `docs/gamepad-dev-report.md`：L3 已更新为 QA 失败 artifact + 三次修复 artifact + 13 断言；最终 APK/car/helper 哈希、ZIP 说明、82 项映射均为最终状态。
- 本文件为第 2 轮收尾证据。
- 第 1 轮报告中的 35d57f/07e2e6 已标注“第 1 轮候选，被第 2 轮取代”。

## 未决 / 限制

- 实车 F01–F12 未执行；仍为模拟器 L3，不是领克900 实车结论。
- 最终候选已做 emulator 安装（phone/car Success）、冷启 MainActivity footer `多手柄 · 关`、Service 计数 0（默认关闭）、无 FATAL；完整启用/停用/持久化 smoke 沿用第 1 轮同语义 APK。最终 QA 可重复该 smoke。
- L2 仍为宿主 `adb forward`；ambiguous 手动按钮真实点击/锁失败 UI 受 emulator ABI 限制未实机执行。
- 未 commit/push/发布。
