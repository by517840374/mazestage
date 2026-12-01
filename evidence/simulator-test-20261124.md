# 模拟器测试记录（2026-11-24）

## 环境

- PICO CLI `0.7.0`
- PICO Emulator `6.2.1`
- AVD `MazeStage_62`
- 设备 `emulator-5554`
- APK `com.example.mazestage`，版本 `1.0 (1)`

## 已验证

1. 通过 `pico-cli app launch` 启动应用，进程存活，无 Kotlin `FATAL EXCEPTION`。
2. 通过 Accessibility 创建/选择用户并进入首关入口观察区。
3. Accessibility 点击“从入口进入”后，NOW 层空间截图正常显示石门、地板、洁净科技墙和天空背景。
4. Accessibility 点击“切换到未来层”后，HUD 变为“未来层”，空间截图显示青绿色未来墙体和紫色相位门。
5. 点击“保存并返回档案”后返回档案页；重新选择同一用户，入口页仍显示同一关的布局统计（45 格、45 次有效路线判断、最短解 28 步），证明未完成关卡快照可恢复。
6. 模拟器左侧手柄图标可切换为高亮状态，说明手柄交互模式已打开。

## 当前阻塞

在进入游戏后读取 logcat，SDK 输出：

```text
SPC-maze21-ControllerTrackingProvider: controller tracking provider start failed
```

模拟器系统日志同时反复出现 `SPR-ControllerServiceAPI: initialize failed`，并报告 `LeftHandle/RightHandle: Inactive`；这说明当前 AVD 没有给 Spatial SDK 提供可用的虚拟手柄数据，不是迷宫碰撞或路径状态机拒绝移动。

因此本次不能把“左摇杆移动、机关触发、通关结算”宣称为已通过。W/A/S/D 仍然是模拟头显位移，会触发 Spatial 安全透视；它不是游戏内左摇杆输入。

## 截图证据

- `session-entry-spatial.png`：NOW 入口观察区。
- `session-future-spatial.png`：FUTURE 层切换后的空间视图。
- `session-future-controller-mode.png`：手柄模式高亮且 FUTURE 层可见。

## 下一步

优先在真机或确认支持控制器注入的 PICO Emulator 配置上复测 `ControllerTrackingProvider`。如果必须保证模拟器可走通，则增加仅 Debug 构建启用的输入注入适配层；产品运行仍以真实左摇杆数据为准。

## 对照复测（YujianFlight_61）

下班后又使用已安装的 `YujianFlight_61`（PICO Emulator 6.1.0 bundle）做了对照，目标仍为 `emulator-5554`：

1. AVD 正常启动、ADB online、`sys.boot_completed=1`；APK 安装成功并可启动。
2. Accessibility 可完成“开始探索 → 新用户 · 创建独立迷宫 → 从入口进入”。
3. Accessibility 可完成 NOW/FUTURE 切换；切换后 HUD 从“现在层”变为“未来层”，再切回现在层也正常。
4. 通过空间 FOV 捕获了有效 PNG：`simulator-yujian-future-20261124-r1.png`（1920×1080，未来层青绿色墙体、紫色相位门和地面可见）。
5. 切换模拟器手柄模式并尝试前进输入后，系统日志仍持续出现 `SPR-ControllerServiceAPI: initialize failed` / `SPR-KeyboardConnectionManager: ControllerServiceAPI initialize failed`；应用侧没有 `player_moved`、机关提交或出口事件。因此 6.1 对照 AVD 也不能提供可用的虚拟左摇杆。

测试结束后已恢复 `MazeStage_62` 并重新安装、启动当前 APK，作为默认后续目标。

## 天空贴图验证（MazeStage_62）

使用 Rings CLI `gpt-image-2-6-openai` 任务 `tpub_bf90ff6e9a4248ca` 生成古青玉色云层贴图后，重新构建并安装 APK：

1. `testDebugUnitTest assembleDebug` 通过；APK 内确认包含 `assets/textures/celadon_memory_sky.png`。
2. NOW 层空间截图 `sky-celadon-now-20261124.png` 显示古青绿色云层和暖色天光，不再是原来的纯蓝占位背景。
3. FUTURE 层空间截图 `sky-celadon-future-20261124.png` 同样显示该天空贴图；未来层仍通过洁净科技墙和紫色相位门区分。
4. 日志未出现天空纹理加载异常或 `FATAL EXCEPTION`。
