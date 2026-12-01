# 双层视觉与入口前庭

2026-12-01 · Kotlin / PICO Spatial SDK 6.2.8。

![同一测试关入口的 NOW 和 FUTURE](layer-visual-forecourt-20261201.jpg)

## 落地改动

- NOW 使用青绿古墙、入口藤蔓、灰绿石板与炭青天幕。FUTURE 使用灰蓝紫墙面、月灰蓝石板和雾紫天幕。时间层统一决定 HUD 名称、墙地、天空、动态墙和水波用色。
- 修正前庭地板的基色乘暗问题。前庭与迷宫用相同的地砖材质，沿门槛拼接。长墙分段贴图，沿 Z 方向的墙片旋转网格，使正面与侧面的石缝和藤蔓朝向一致。
- 前庭左右和后方增加 0.95 米高、0.22 米厚的低墙，内侧对齐移动边界，前端接入口门柱。门槛内的外伸碰撞区限制在门洞范围内，避免穿进低墙。左、右入口随保存的布局镜像。玩法机关、档案数据和种子规则沿用现有实现。
- 首次进入、同步恢复和水波构建共用表面数据与网格材质缓存。切层保留单层场景并更新天空，低墙与地板随相应波段显形。

## 验证

- `testDebugUnitTest assembleDebug` 全量 44 项通过。完成侧墙朝向和资源复用调整后，最终 APK 重建成功，并复跑前庭边界、波段规则与键盘命令共 5 项。
- 模拟器测试使用 PICO Emulator 6.2.1 的 `MazeStage_62 / emulator-5554` 与单独创建的 `用户 13`。该轮验证覆盖关卡入口和 Debug 键盘切层。真机亮度、头显侧移、手柄跟踪和连续帧时间待复测。
- 两次重装复测在模拟器长时间运行后出现 `Kill self because of LowMemory`。共享首建网格与材质后重启同一 AVD，最终包可进关并完成以下三条命令，景物维持 `resident_layers=1`，crash buffer 无新记录。已知的 `ControllerTrackingProvider` 启动失败仍可复现。

| 命令 | 收到命令至首个显形段 | 收到命令至完成回执 |
| --- | ---: | ---: |
| F7，从 FUTURE 重置到 NOW / T0 | 约 651 ms | 2151 ms |
| F6，从 NOW 切换到 FUTURE | 约 592 ms | 2020 ms |
| F7，再从 FUTURE 重置到 NOW / T0 | 约 650 ms | 2137 ms |

首个显形段由 `layer_ripple_revealed` 时间戳与命令回执反推。该进程 `VmHWM` 为 625096 kB，首次载入及预热附近仍有 32–83 帧的 Choreographer 跳帧提示，首轮 F7 附近另有一次 30 帧提示。该轮切层耗时与历史记录来自不同测试种子和模拟器运行状态。

## 资源与复测

- 条件、源图、重建方法见 [材质说明](../art/materials/README.md)。运行资源在 `app/src/main/assets/textures/`。Debug APK 在 `app/build/outputs/apk/debug/app-debug.apk`。
- `tools/maze-input.ps1 SwitchLayer` 和 `tools/maze-input.ps1 Reset` 分别触发 F6、F7。用 `input_command`、`layer_visual_ready`、`layer_ripple_revealed` 和 `texture_prewarm` 查命令回执、单层驻留、波前与纹理准备。
- 旧版同类命令耗时见 [水波式显形复测](layer-ripple-transition-20261201.md)。
