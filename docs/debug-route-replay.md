# Debug 路线回放

## 用途

Debug APK 的迷宫 HUD 会额外显示“Debug 回放 P1→K→P2→P3→出口”。点击后，回放器按当前布局的实际碰撞图寻找通道中心，并逐帧向目标注入小位移。每一步仍经过：

- `MazeWorldGeometry.move` 的墙体/门/动态封路碰撞；
- `MazeModel.observeTrigger` 与 T0–T4 转换；
- P1、K、P2、P3 的门动画和 P2 安全区提交；
- 双层链接、提示发现和隐藏重组；
- 路线访问记录、checkpoint 持久化和出口结算。

它不是直接修改状态的测试后门，也不会模拟真实控制器按键。

## 使用

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
.\gradlew.bat testDebugUnitTest assembleDebug
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device emulator-5554 --replace
pico-cli app launch com.example.mazestage --device emulator-5554
```

进入任意未完成关卡后点击 Debug 按钮。回放期间真实 HMD 位移会被暂时忽略，仅保持场景锚定；退出或重置关卡会清除回放。Release 构建不显示该按钮，`BuildConfig.DEBUG == false` 时 session API 也拒绝启动。

## 日志标记

可按 `MazeStage` 标签观察：

- `debug_replay_started`
- `debug_replay_target target=P1|K|P2|P3|EXIT`
- `transition_committed trigger=P1|K|P2|P3`
- `hidden_reconfiguration_committed`
- `exit_reached`
- `debug_replay_completed`

## 2026-11-24 模拟器验证

目标为 `MazeStage_62 / emulator-5554`。新生成关卡（47 格、46 次有效路线判断、8 次远程重组）通过 Debug 回放进入结算页；无障碍树显示“迷宫已解开”、通关印章、`记忆碎片 +1`，并显示 `路线回顾 37/37`。第一次运行暴露了“单元中心直连会在拐角被碰撞挡住”的回放路径缺陷，现已改为“单元中心 → 通道中心 → 单元中心”，复测通过。

