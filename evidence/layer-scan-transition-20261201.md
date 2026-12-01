# 迷宫点云扫描过渡

2026-12-01，在 PICO Emulator 6.2.1 的 `MazeStage_62 / emulator-5554` 上复测。

切层时，以目标层落点为中心，先显示地面扩散波，再按距离点亮墙面、入口和地板上的粒子。点位直接从该关卡的格子和墙体采样。实体准备好后，按相同的距离分段取代点阵。NOW 使用青绿色，FUTURE 使用蓝青色。F6、HUD 和手柄 A 走同一路径。F7 需要跨层时共用过渡，已经在 NOW 时直接重置。

每层使用最多 8 个距离段绘制点阵。扫描结束时销毁点阵，保留目标层实体。测试中的 `resident_layers` 始终为 1。

| 操作 | 场景构建及材质显现 | 命令收到至回执 | Android 跳帧警告 |
| --- | ---: | ---: | ---: |
| F6，FUTURE → NOW，同时采集空间 FOV | 3916 ms | 3998 ms | 58 |
| F6，NOW → FUTURE | 3202 ms | 3252 ms | 38 |
| F7，FUTURE → NOW / T0 | 4216 ms | 4273 ms | 44 |
| F7，NOW → NOW / T0 | 复用现有层 | 40 ms | 本次未出现 |

空间 FOV 抓拍中可见青绿点阵和蓝青扫描环。F6 往返和 F7 均有应用成功回执，最终 HUD 显示 NOW / T0，crash buffer 为空。点阵几何和键盘共 3 项定向单测通过。

与[键盘延迟记录](keyboard-switch-latency-20261201.md)相比，这版 Android `Choreographer` 单次警告记录的跳帧数更少，切层完成用时更长。真机空间帧率和体感还需采样。

## 复测命令

在工程根目录执行，先进入 Debug 关卡。

```powershell
.\tools\maze-input.ps1 SwitchLayer -Device emulator-5554
.\tools\maze-input.ps1 Reset -Device emulator-5554
pico-cli app logcat --device emulator-5554 --package com.example.mazestage --tag MazeStage --lines 50 --regex 'layer_scan_|layer_visual_ready|input_command'
```
