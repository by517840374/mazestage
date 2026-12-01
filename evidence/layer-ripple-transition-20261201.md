# 迷宫水波式显形

目标层以玩家落点为圆心，在水平面扩散 360° 波纹。主波峰后有一条较暗的尾波。墙、地板、天花板和入口按距圆心由近到远构建。波前扫过的面片显出实体，已经扫过的部分保持可见。较长地面和墙体使用现有贴图分段逐块显形。每块表面等波前越过最远角才出现，减少几何抢在波前出现。

场景构建与波纹并行推进。波前最多到达已完成的半径，目标层准备过程中保持单层常驻。显形使用 1.4 米距离段。F6 切层和 FUTURE 的 F7 重置复用该过渡。

## 模拟器复测（2026-12-01）

PICO Emulator 6.2.1 的 `MazeStage_62 / emulator-5554`。Debug 构建和 4 项定向单测通过。

| 操作 | 应用收到命令至成功回执 |
| --- | ---: |
| F6，NOW → FUTURE | 2210 ms |
| F7，FUTURE → NOW / T0 | 2423、2487 ms |
| F7，NOW → NOW / T0 | 37 ms |

日志中可见近到远的实体显形，且多数距离段在远处几何仍在构建时就已显出。以下是一轮 FUTURE 切层的摘录。

```text
17:51:00.041 layer_ripple_revealed layer=FUTURE band=1 radius_m=3.0
17:51:00.694 layer_ripple_revealed layer=FUTURE band=8 radius_m=12.492002
17:51:01.486 layer_ripple_revealed layer=FUTURE band=17 radius_m=24.699999
17:51:01.511 layer_scan_geometry_ready layer=FUTURE elapsed_ms=2271
17:51:01.622 layer_ripple_revealed layer=FUTURE band=18 radius_m=27.18
```

按 F7 重置后 HUD 回到 NOW / T0，crash buffer 为空。空间 FOV 单帧抓拍只覆盖眼前局部，完整扩散及真机体感仍待头显验收。上一版采用先出点阵、再显实体的两段过渡，记录见 [点云扫描过渡](layer-scan-transition-20261201.md)。
