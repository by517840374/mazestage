# NOW/FUTURE 连续切层测试（2026-12-01）

## 环境

- PICO CLI 0.7.0
- PICO Emulator 6.2.1
- AVD：`MazeStage_62`
- 设备：`emulator-5554`
- APK：`app/build/outputs/apk/debug/app-debug.apk`
- 包名：`com.example.mazestage`

## 安装与启动

- `pico-cli app bundle verify`：通过；无 AssetBundle 条目属于当前 APK 的预期状态。
- `pico-cli app install ... --replace`：`Success`。
- `pico-cli app launch com.example.mazestage`：成功。
- `pico-cli app info`：`running=true`，PID `3755`。
- Spatial Stage：`YourStage`、`stageStyle=3`、`immersion=100`，首帧已显示。

## 连续切换结果

通过运行时“切换时间层”语义按钮触发四次切换，查询到的最终层为 NOW：

```text
初始 NOW
NOW → FUTURE  revision=1  build_ms=5168  resident_layers=1
FUTURE → NOW  revision=2  build_ms=7046  resident_layers=1
NOW → FUTURE  revision=3  build_ms=5223  resident_layers=1
FUTURE → NOW  revision=4  build_ms=5552  resident_layers=1
```

每次日志都报告 `resident_layers=1`，说明旧层视觉实体树已经销毁，没有累积两套完整渲染层。

## 稳定性结果

- 连续四次切层后进程仍为 PID `3755`。
- 过滤 `lowmemorykiller`、`ANR`、`FATAL`、`Process ... died` 未发现匹配。
- 最后一次 `dumpsys meminfo`：总 PSS `209774 KB`，总 Swap PSS `108728 KB`；进程未被杀死。
- 模拟器 Accessibility 的 `performAction` 返回过 `ACTION_REJECTED`，但随后查询和日志均确认切层已实际完成；这是语义操作返回值与 Spatial 状态更新的时序问题，不是层切换失败。

## 待优化项

内存生命周期方案已验证有效，但切层视觉树同步构建耗时约 5–7 秒，期间可能出现明显卡顿。下一轮应减少每层实体数量、分批创建墙体/标记，或增加切层遮罩并把目标层构建移出交互关键帧；在此之前不建议把动态重组数量提高到 8–14 次。
