# 决策深度实现自审

## 已检查并通过

- 新生成布局为约 37–50 个单元，核心 G1/W2/G3 和 P1/K/P2/P3/EXIT 语义没有改变。
- `MazeLayout` 现在计算 `decisionBudget`、`visibleJunctions`、`reconfigurationEvents` 和 `minimumSolutionSteps`；生成器拒绝不在 30–50 次判断或最短解少于 28 步的候选。
- 每张新图至少保留 4 个、最多 8 个远程重组闭路；闭路不使用核心门边。
- 生成时对每个闭路计划执行 T0–T4 逐状态 BFS，无法到达当前目标的候选会被丢弃。
- 动态闭路只在玩家离开触发区、距离闭路至少 3 m 且闭路位于视线后方时启用；玩家脚下或当前连接不会直接被切断。
- 动态闭路进入 `MazeCheckpoint`；旧快照缺少该字段时按空集合读取，损坏或未知闭路会被过滤。
- 场景、碰撞和存档共享同一 `closureKey`，不会出现“画面有墙但碰撞能穿过”或相反的分叉。

## 自动验证

- 30 项 JVM 单元测试通过，包括 256 个生成种子、30–50 次决策预算、最短解步数、运行时防困 BFS、双层 checkpoint 字段、布局快照往返、动态闭路碰撞和原有 T0–T4 状态机。
- `testDebugUnitTest assembleDebug` 通过。
- SpatialUI design-style verifier：0 errors / 0 warnings。
- Experimental API checker：PASS。

## 尚未宣称通过

- 代码层面的候选预算和最短解门槛已通过 256 个种子验证；尚未在模拟器手柄或真机上完成长局路线测试，因此玩家实际感知的判断次数仍需运行数据确认。
- 动态墙目前采用安全窗口内的启用/关闭，尚未加入专门的远处升降动画。
- 37–50 单元和多组动态墙的实体数、透明材质排序、帧率与舒适度仍需设备验证。
