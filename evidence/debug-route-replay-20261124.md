# Debug 回放模拟器证据（2026-11-24）

- 目标：`MazeStage_62`，设备：`emulator-5554`
- APK：`app/build/outputs/apk/debug/app-debug.apk`
- 关卡：用户 8，第 1 关，洁净科技主题，47 格
- 入口页指标：46 次有效路线判断，最短解 32 步，22 个静态路口，8 次远程重组
- 操作：进入关卡后通过 Accessibility `perform` 点击 `Debug 回放 P1→K→P2→P3→出口`
- 结果：进入“迷宫已解开”结算页；无障碍树显示通关印章、`记忆碎片 +1`、`已探索 26/47 格` 和 `路线回顾 37/37`
- 状态日志在运行过程中确认了 `transition_committed`（P1、K）与 `hidden_reconfiguration_committed`；结算页是 P2/P3/EXIT 之后的业务完成证据。

模拟器仍报告虚拟 ControllerService 初始化失败；这不影响本次 Debug 注入链路，也不代表正式 `ControllerTrackingProvider` 代码被替换。

