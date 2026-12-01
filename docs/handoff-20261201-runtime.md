# MazeStage 运行时修复交接

更新于 2026-12-01。工程是 Kotlin / PICO Spatial SDK BOM 6.2.8 的双层 VR 迷宫，应用包名为 `com.example.mazestage`。

## 提交

| Commit | 内容 |
| --- | --- |
| `c870c10` | 初始工程，包含旧版切层、路线回放和资源生命周期验证记录。 |
| `120997297eeeb81fb85788377e985f34d2efa88d` | 双层运行时、存档和路线修复，含回归测试。 |

交接文档所在的后续提交可用 `git log -2 --oneline` 查看。检查本轮实现用 `git show 1209972`。

## 已修问题

| 问题 | 根因和处理 |
| --- | --- |
| FUTURE 按 X 重置后可能卡死 | 原实现从 FUTURE 取入口，随后才切到 NOW 碰撞。种子 1、2、3 的入口异侧。现在 `MazeSession.reset()` 先切回 NOW 几何，再取出生点。 |
| HUD 切层时可能读到错层坐标 | HUD 和手柄 A 共用 `HomeStage` 的切换入口。构建期间记录最新头显姿态并暂停玩法更新，目标层构建完才提交逻辑层与玩家落点。 |
| 开局有隐形墙，线索开路可能被 R1/R2 继续封住 | `MazeCrossLayerPlan.closedPassages()` 统一碰撞、场景墙体与产品图验证。对 NOW 的重叠效果边，线索开放状态优先于动态封路。`generatorVersion < 4` 的旧关仍按原有动态封路规则运行。 |
| 从 FUTURE 切回 NOW 报纹理已关闭 | 实测出现 `You can't setBaseColorTexture with a closed TextureResource`。缓存纹理加载后调用 `toGlobal()`，单层销毁后仍可复用。退出会话时先销毁场景树，再统一关闭缓存纹理。天空球由场景根持有，从任一层恢复后预热另一层贴图。 |
| 从操作说明返回会丢失当前会话 | 说明是 `MazeRuntime` 内的覆盖层，帮助开启时暂停玩法，关闭后继续原会话。 |
| 出口播放期间退出可能缺少通关收据 | EXIT 触发时，把最终检查点、路线和幂等奖励在一次存档提交内写入。约 1.8 秒演出只延迟结算页面。 |
| FUTURE 路线被画到 NOW 地图上 | 新路线键为 `NOW:col,row` 或 `FUTURE:col,row`。结算和图鉴按层读取，新版兼容旧裸坐标并归入 NOW。旧记录缺少原始层信息。FUTURE 的续玩安全点直接在 FUTURE 布局解析。 |
| 档案多时新建入口被挤出可操作区 | 档案列表使用有高度约束的 `LazyColumn`，新建、记忆中枢、帮助保留在列表外。模拟器实测列表可以滚动到第 11 个档案。 |

主要入口见 [HomeStage.kt](../app/src/main/java/com/example/mazestage/content/HomeStage.kt)、[MazeSession.kt](../app/src/main/java/com/example/mazestage/content/MazeSession.kt)、[MazeScene.kt](../app/src/main/java/com/example/mazestage/content/MazeScene.kt) 和 [MazeProgressStore.kt](../app/src/main/java/com/example/mazestage/content/MazeProgressStore.kt)。

## 已完成验证

- 完整单测 39 项通过。纹理生命周期修复后，重新构建 Debug APK，并重跑存档、路线及跨层碰撞的 8 项关键用例，全部通过。实验 API 一致性检查通过。
- PICO Emulator 6.2.1，AVD `MazeStage_62`，设备 `emulator-5554`。新版 APK 安装启动成功，项目和运行时 Accessibility 审计均为零错误。启动及最终回放后的 crash buffer 没有新的记录。
- 用单独创建的模拟器档案 `用户 11` 做验证。从 FUTURE 打开操作说明再返回，HUD 仍显示 `T0 · 未来层`。随后使用最终 APK 从该档案恢复至 FUTURE，连续往返切层四次均成功。
- 最终切层日志中的 `layer_visual_ready build_ms` 依次为 NOW `1946`、FUTURE `2044`、NOW `2051`、FUTURE `1993`，四次均为 `resident_layers=1`。预热完成后切层期间没有重复的 `texture_cache_miss`。四次切层后，应用进程的 RSS 高水位为 `622608 kB`。
- FUTURE 调试回放走完 `P1 → K → P2 → P3 → EXIT`，出现 `exit_reached` 和 `debug_replay_completed`。结算显示未来层探索 `30/43`、路线 `37/37` 和 `记忆碎片 +1`。按上一步后显示未来层 `36/37`。返回档案看见 `用户 11 · 已完成 1 关`，重新打开显示同一张印章 `46207C25`。

历史对照见 [分批切层记录](../evidence/layer-toggle-batched-20261201.md)、[共享纹理缓存初版记录](../evidence/shared-texture-cache-20261201.md) 和 [调试回放说明](debug-route-replay.md)。

## 下一次接手

模拟器可用 Debug 键盘中间层验证场景命令。F6 切层，F7 重置，也可运行 [maze-input.ps1](../tools/maze-input.ps1) 并在 `input_command` 回执确认 `source=keyboard` 和 `applied=true`。PICO Emulator 6.2.1 已通过脚本验证 F6 在 NOW 和 FUTURE 间往返，以及从 FUTURE 按 F7 回到 NOW 的 T0 入口。

键盘复测仍能观察到 Android 帧回调延迟。F6 构建耗时 1841–1908 ms，F7 从 FUTURE 重置为 1835 ms，每次结束附近均有 110–115 帧跳过警告。见 [键盘切层与重置延迟](../evidence/keyboard-switch-latency-20261201.md)。

点云初版实测为 3.25–4.27 秒，见 [点云扫描过渡](../evidence/layer-scan-transition-20261201.md)。当前改为构建与显形同步的 360° 水波，F6 与跨层 F7 实测命令耗时 2.21–2.49 秒，见 [水波式显形复测](../evidence/layer-ripple-transition-20261201.md)。

同日复现重装后的黑色空间视野。档案页的菜单可读取，Stage 持续提交帧。进入测试档案的首关后，同一个进程成功抓到墙体与入口画面。复测时先确认已经从档案页进入关卡。

1. **真机手柄回归。** 模拟器日志仍有 `ControllerTrackingProvider: controller tracking provider start failed`。用真机确认左摇杆、FUTURE 左 X 重置和右 A 切层。优先选择 NOW/FUTURE 入口异侧的存档，在切层时按住摇杆或 X，并检查机关状态及玩家落点。
2. **跨层实走和存档中断。** 至少走一条包含两层的路线，检查结算逐步回放及图鉴切换。再测 FUTURE 安全点恢复，以及触发 EXIT 后立即退出再启动，确认同一收据、完成数和碎片只写一次。现有运行证据覆盖 FUTURE 单层调试回放与回到档案后重开，混合路线标识和奖励幂等已有单测。
3. **性能复测。** 真机采集首次及连续切层的耗时、可见过渡和进程内存。存档仍会在进新格时同步读写档案快照。若有帧时间尖峰，先分开量 `SharedPreferences.commit()` 与场景实体创建耗时，再决定优化范围。

## 复测命令

在工程根目录执行，设备 ID 以 `pico-cli device list` 为准。

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest
pico-cli device list
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device emulator-5554 --replace
pico-cli app launch com.example.mazestage --device emulator-5554
pico-cli app logcat --device emulator-5554 --package com.example.mazestage --tag MazeStage --lines 350
pico-cli app logcat --device emulator-5554 --buffer crash --lines 25
```

切层重点看 `texture_cache_miss`、`texture_prewarm`、`layer_visual_ready` 和 `layer_switched`。通关重点看 `exit_reached`、`debug_replay_completed`、结算收据和档案完成数。
