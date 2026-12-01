# MazeStage 键盘切层与重置延迟

2026-12-01 在 PICO Emulator 6.2.1 的 `MazeStage_62`（`emulator-5554`）复测。使用含 F6/F7 调试键盘输入的 APK，应用进程 PID 为 `7815`。在同一测试关卡的 T0 入口、纹理已预热的状态下，以 Android 键事件依次完成 `NOW → FUTURE → NOW → FUTURE → NOW / T0`。最后一次由 F7 重置触发。

| 键与操作 | 应用场景构建 | Android `Choreographer` 跳过帧数 | PC 发键命令到读到成功回执 |
| --- | ---: | ---: | ---: |
| F6，NOW → FUTURE | 1908 ms | 115 | 3479 ms |
| F6，FUTURE → NOW | 1841 ms | 110 | 3548 ms |
| F6，NOW → FUTURE | 1873 ms | 112 | 3588 ms |
| F7，FUTURE → NOW / T0 | 1835 ms | 113 | 3458 ms |

场景构建取 `layer_visual_ready build_ms`。PC 耗时从调用 `pico-cli shell input keyevent` 前开始，到轮询 `logcat` 读到新 `applied=true` 为止，其中包含 CLI、ADB 传输和日志轮询。场景就绪日志到应用成功回执间隔为 8–13 ms。四次操作均成功，`resident_layers=1`，应用进程存活，复测结束时 crash buffer 为空。

三个 F6 样本各产生 34–35 条分批日志，相邻批次日志最大间隔为 118–134 ms。`Choreographer` 仍在每次操作结束附近报告 110–115 帧跳过，当前分批对 Android 帧回调的改善需要继续验证。F7 当前同步重建 NOW，本次没有分批记录。

`Choreographer` 数据来自应用进程的 Android 帧回调。此次 `dumpsys gfxinfo` 返回 `Total frames rendered: 0`，PICO 空间画面的呈现帧率和真机体感仍待采样。

## 关键日志摘录

```text
17:14:33.738 layer_visual_ready layer=FUTURE build_ms=1908 resident_layers=1
17:14:33.751 input_command source=keyboard command=SWITCH_LAYER applied=true layer=FUTURE state=T0
17:14:33.752 Choreographer: Skipped 115 frames!
17:14:37.236 layer_visual_ready layer=NOW build_ms=1841 resident_layers=1
17:14:37.249 input_command source=keyboard command=SWITCH_LAYER applied=true layer=NOW state=T0
17:14:37.251 Choreographer: Skipped 110 frames!
17:14:40.706 layer_visual_ready layer=FUTURE build_ms=1873 resident_layers=1
17:14:40.714 input_command source=keyboard command=SWITCH_LAYER applied=true layer=FUTURE state=T0
17:14:40.714 Choreographer: Skipped 112 frames!
17:14:44.265 layer_visual_ready layer=NOW build_ms=1835 resident_layers=1
17:14:44.274 input_command source=keyboard command=RESET applied=true layer=NOW state=T0
17:14:44.288 Choreographer: Skipped 113 frames!
```

## 复测

进入 Debug 关卡且 HUD 显示 NOW 后，在工程根目录执行。

```powershell
.\tools\maze-input.ps1 SwitchLayer
.\tools\maze-input.ps1 SwitchLayer
.\tools\maze-input.ps1 SwitchLayer
.\tools\maze-input.ps1 Reset
pico-cli app logcat --device emulator-5554 --package com.example.mazestage --tag MazeStage --lines 350 --regex 'layer_visual_ready|layer_visual_batch|input_command source=keyboard'
pico-cli app logcat --device emulator-5554 --package com.example.mazestage --lines 35 --regex 'Skipped [0-9]+ frames'
```
