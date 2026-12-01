# 双层迷宫：逻辑梳理与对接预演

本文件是双层“现在 / 未来”方案进入代码实现前的纸面集成测试。它不替代模拟器或真机测试，目标是先证明状态机、层切换、跨层机关、动态重组和存档之间没有概念冲突。

当前状态：Phase A 已实现静态 NOW/FUTURE 场景块、HUD 切换和 checkpoint 层字段；Phase B 第一条切片已实现不同 FUTURE 拓扑、按逻辑房间/安全节点的切层落点、两条提示链和两条真实因果效果（发现 FUTURE H/C 指引后分别打开 NOW 非核心支路）。`MazeDualLayerValidator` 已在生成阶段验证产品图可达性；更复杂的多效果组合和动态拓扑仍是后续门槛。

## 1. 核心不变量

1. 核心节拍仍是 P1 → K → P2 ↔ P2 → P3 → EXIT。
2. FUTURE 不能单独绕过 K、P2 或 P3 直接到 EXIT。
3. NOW/FUTURE 切换只发生在稳定状态，不发生在墙体动画中间。
4. 切换前后玩家逻辑单元必须可映射，不能落在墙内、门内或无效连接器中。
5. 关闭动态连接前，当前玩家到当前阶段目标必须仍然可达。
6. 重启恢复同一层、同一布局、同一跨层链接状态和同一动态版本。
7. 新用户生成独立布局；老用户继续原布局；通关确认后才生成下一关。
8. 任何失败都应延迟变化或回退到上一个稳定状态，不能静默改变核心脚本。

## 2. 统一状态模型

MazeRuntimeState = {
  mazeFingerprint,
  layer: NOW | FUTURE,
  puzzleState: T0 | T1 | T2 | T3 | T4,
  playerCell,
  linkStates,
  discoveredHints,
  dynamicClosures,
  pendingTransition: none | gate | layerSwitch | reconfiguration
}

当前代码对接关系：

| 双层概念 | 当前代码入口 | 对接要求 |
| --- | --- | --- |
| puzzleState | MazeModel.state | 保留 T0–T4，不复制另一套核心状态机 |
| playerCell | MazeSession.player / 当前层 MazeWorldGeometry.cellAt | 切层使用 `MazeLayerMapping`，通过逻辑单元 ID 映射到另一层 |
| dynamicClosures | MazeCheckpoint.dynamicClosures | 现在保存稳定重组事件 ID；几何层兼容旧 passage key，并按自身布局解析本地 closure key |
| pendingTransition | MazeModel.pendingTransition / MazeSession.phase | 层切换与墙体切换不能并发 |
| mazeFingerprint | MazeLayout.fingerprint | 双层布局与链接一起计算哈希 |
| 档案/续关 | MazeProgressStore | 旧单层快照默认 NOW |

## 3. 核心路径预演

### 场景 A：新用户首次进入

无档案 → 创建 userSeed → 生成 NOW + FUTURE 双层布局 → 通过 LayoutValidator → 保存 layer=NOW、state=T0、revision=0 → 入口观察区 → 进入 S。

结果：通过。现有档案流程可复用，但 MazeSavedLevel 需要携带双层快照和初始层。

### 场景 B：NOW 层完成 P1

NOW/T0 → 进入 P1 → G1 打开 → NOW/T1。

未来层不应被自动切换。P1 若产生跨层效果，只记录 linkState，不改变玩家当前层。

结果：通过。现有 MazeModel.observeTrigger(P1) 可保留。

### 场景 C：切换到 FUTURE 查看线索

前置：无墙体动画，玩家位于合法 LayerAnchor，pendingTransition=none。

NOW/T1 → 触发 LayerAnchor → 淡出 → 关闭 NOW 碰撞/触发 → 激活 FUTURE 根节点并对齐玩家逻辑单元 → layer=FUTURE → 淡入。

必须满足：

- 玩家真实头显位置不移动。
- FUTURE 层当前单元与切换前的对应单元一致，或有明确映射落点。
- 如果目标单元在未来层是墙体，必须落到预先定义的安全 Anchor。

结果：第一阶段通过。当前映射以同拓扑镜像布局的逻辑单元为安全落点，并保留单元内相对偏移；不同拓扑的安全 Anchor 仍需后续实现。

### 场景 D：FUTURE 层给出 NOW 方向线索

FUTURE/T1 → 发现 FUTURE_HINT_A → discoveredHints 加入 HINT_A → 显示左/右方向地标 → 不直接打开 EXIT。

结果：通过。线索状态和机关状态必须分离：discoveredHints 不等于 linkStates。

### 场景 E：NOW 使用未来线索

FUTURE/T1 → 返回 NOW/T1 → 按 HINT_A 找到 NOW_SWITCH_A → linkStates 加入 LINK_A → FUTURE 的一条支路打开。

NOW 的机关可以改变 FUTURE 的通路，但不能跳过 K 或提前允许 EXIT。

结果：通过，前提是生成器对每个 linkStates 组合运行 BFS。

### 场景 F：动态重组与层切换并发

禁止组合：pendingTransition=reconfiguration 时切换 layer；pendingTransition=layerSwitch 时关闭动态墙。

预期：拒绝或延迟第二个动作，直到第一个动作回到稳定状态。MazeSession 需要成为唯一的 transition owner，不能让两个协程分别操作场景根节点。

结果：当前设计必须补充并发保护。

### 场景 G：重启恢复

保存前：layer=FUTURE、state=T2、playerCell=F-3,5、linkStates=[LINK_A]、dynamicClosures=[F-EDGE-7]、revision=3。

重启后必须：

1. 解码双层布局并校验 fingerprint。
2. 恢复 state 和 linkStates。
3. 恢复 dynamicClosures，并过滤未知 key。
4. 激活 FUTURE 层。
5. 将玩家放到 F-3,5 或同层安全回退点。
6. 不重新生成随机图，不重新抽取链接状态。

结果：需要扩展 MazeProgressStore；旧快照没有双层字段时默认 NOW 和原稳定状态。

### 场景 H：通关与下一关

FUTURE/T4 → 返回合法 EXIT 映射点 → 完成当前关 → 展示双层因果路线回顾 → 用户确认下一关 → 保存 receipt → 生成该用户下一张双层图。

预期：重复 EXIT 不重复发奖励；结算期间退出后仍回到同一个 receipt；没有确认下一关就不释放旧关存档。

结果：通过，现有 MazeProgressState.completeCurrent() 的幂等设计可复用。

## 4. 关键反例预演

| 反例 | 原因 | 保护 |
| --- | --- | --- |
| FUTURE 直接看到出口 | 双层生成只检查单层可达 | 对组合状态做 BFS，禁止跨层链接跳过核心节拍 |
| 切换后玩家落在墙里 | 两层 col/row 几何不一致 | LayerCellMapping + 安全 Anchor + 落点校验 |
| 切换后动态墙状态丢失 | 只保存 state | checkpoint 增加 layer、linkStates、revision |
| 下一帧覆盖层切换位置 | placeForPlayer 重写 root transform | 将 activeLayerOffset 纳入唯一变换函数 |
| 玩家看不到线索 | FUTURE 只改变墙体 | 线索实体与 discoveredHints 分离，并提供稳定地标 |
| 未来层变成答案地图 | 显示完整路线 | 只显示方向、缺口、颜色和地标对应关系 |
| 实体数量翻倍 | 两层同时完整渲染 | 当前层全量，非当前层轻量或禁用，材质/网格共享 |

## 5. 实现前接口门槛

1. LayerCellMapping：当前已由 `MazeLogicalCells` + `MazeLayerMapping` 提供同拓扑映射；不同拓扑的安全 Anchor 仍需定义。
2. LayerAnchor：哪些位置允许切换，切换后的安全落点是什么。
3. LayerLinkEffect：线索、开门、换路和状态确认分别是什么效果。
4. MazeCheckpoint 版本号和旧快照默认值。
5. 非当前层的渲染等级：完整、幽灵轮廓或完全禁用。
6. 层切换和动态重组的唯一状态拥有者。

## 6. 预演结论

- 核心脚本可保留，T0–T4 不需要复制成两套。
- Z=-900 可以作为制作隔离坐标，但运行时必须使用层根节点重定位。
- 最大风险不是坐标，而是映射和可达性。
- 当前方案可以进入 Phase A：静态双层容器、单层近场激活、切换动画和存档字段。
- 在 A/B 阶段通过前，不应开始完全随机的双层机关生成。

本预演通过条件：上述场景 A–H 的状态转移和反例保护在单元测试中落地后，才进入模拟器手柄或真机对接测试。
