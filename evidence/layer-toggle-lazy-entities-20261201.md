# 懒加载实体后的连续切层复测（2026-12-01）

## 变更

`MazeLayerScene` 不再在每次 NOW/FUTURE 视觉层创建时预先生成以下可选实体：

- 通关路线标记（仅结算/回放需要）
- 动态重组封墙（首次提交远程重组后需要）
- 跨层提示标记（首次激活链接或发现提示后需要）
- 跨层效果封墙（首次激活跨层链接或已有效果存档后需要）

它们改为挂到既有内容根节点，并在 `MazeSession` 的逻辑状态首次要求时创建；地图布局、机关状态、存档和双层映射没有改变。天空球、地面、墙体、入口门框和核心机关仍在首帧层内创建。

## 构建与安装

- JDK：Temurin 21.0.13
- PICO CLI：0.7.0
- PICO Emulator：6.2.1
- AVD：`MazeStage_62`
- 设备：`emulator-5554`
- 包名：`com.example.mazestage`
- `testDebugUnitTest assembleDebug`：`BUILD SUCCESSFUL`
- APK 安装：`Success`
- 启动后 `app info`：`running=true`，PID `6051`

## 连续切层结果

通过公开 Accessibility 控件连续触发四次时间层切换，查询最终状态为 NOW：

```text
初始 NOW
NOW → FUTURE  revision=1  build_ms=4615  resident_layers=1
FUTURE → NOW  revision=2  build_ms=4241  resident_layers=1
NOW → FUTURE  revision=3  build_ms=4392  resident_layers=1
FUTURE → NOW  revision=4  build_ms=4370  resident_layers=1
```

相较 2026-12-01 的上一轮 5–7 秒切层，本轮约为 4.2–4.6 秒；仍是同步重建，尚未达到交互无卡顿目标，但可选实体已经从首轮视觉构建路径移除。每次日志均为 `resident_layers=1`，说明旧层视觉实体树仍会销毁，不会累积两层。

## 稳定性

- 切层后 `app info` 仍为 `running=true`，PID 未变化。
- `dumpsys meminfo`：`TOTAL PSS 225259 KB`；进程未退出。
- `free -m`：约 1798 MB free RAM、2312 MB free swap。
- 当前 logcat 未发现本轮应用对应的 `FATAL EXCEPTION`、`lowmemorykiller`、进程死亡记录；历史安装时的 `ActivityManager force stopping` 不属于本轮运行崩溃。
- Accessibility 的每次切换均返回 `performed=true`；最终 UI 文本为“第 1 关 · 洁净科技 · T0 · 现在层”。

## 懒加载状态烟雾测试

随后触发 Debug 回放 `P1 → K → P2 → P3 → EXIT`。回放结果页显示“迷宫已解开”、通关印章和“记忆碎片 +1”；日志出现：

```text
cross_layer_links_activated links=[now_p1_future_h]
cross_layer_links_activated links=[now_p1_future_h, now_k_future_c]
exit_reached ... state=T4
decision_summary static=15 dynamic=0 weighted=15 layer_switches=4
debug_replay_completed steps=1494 state=T4 layer=NOW
```

这验证了跨层链接激活、通关路线标记和结算页面仍可用；本次回放没有触发动态封墙提交，因此动态封墙的首次创建仍需在下一轮专门的动态重组路线中观察。

## 最终构建冒烟复测

收口条件优化后重新执行 `testDebugUnitTest assembleDebug` 并安装最新 APK（PID `7574`）。新用户首关再次完成 Debug 回放，结算页显示“迷宫已解开”“通关印章 DC68E0CF · 记忆碎片 +1”，并记录：

```text
cross_layer_links_activated links=[now_p1_future_h]
cross_layer_links_activated links=[now_p1_future_h, now_k_future_c]
exit_reached ... state=T4
debug_replay_completed steps=1633 state=T4 layer=NOW
```

说明本次最终源码仍能在真实运行时按需创建跨层视觉实体并完成通关。

最新 APK 的再次快速切层日志为 `4457/4219/7667/4481 ms`，每次仍为 `resident_layers=1`；第三次请求紧贴前一次重建发送，出现一次 `ACTION_REJECTED` 后状态仍完成切换，因此该序列不作为稳定耗时基准。稳定基准以本文件前面的 4.2–4.6 秒序列为准。

## 下一步

切层仍需进一步拆分主线程工作（分批创建墙体、切层遮罩或后台准备可行资源）；在此之前不提高动态重组数量，也不把第二套视觉层长期常驻。
