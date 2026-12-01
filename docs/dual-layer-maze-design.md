# 记忆迷宫：现在层 / 未来层设计方案

## 1. Frame：空间体验定位

### 用户任务

玩家在第一人称迷宫中完成同一套核心节拍：`P1 → K → P2 → P3 → EXIT`。新增时间层后，玩家需要在“现在”和“未来”之间切换，利用未来层的方向线索解决现在层的问题，再用现在层的机关改变未来层的通路。

### 空间价值

迷宫的价值来自真实的空间关系、遮挡、回望和路径记忆，而不是平面地图阅读，因此仍然使用 Stage / Full Space。现在层和未来层是同一关卡的两个空间状态，不是两个独立应用页面。

### 坐标约定

PICO Spatial SDK 中 `+Y` 是竖直方向，`X/Z` 是水平平面。本方案把“时间层”建模为逻辑维度 `NOW/FUTURE`；制作阶段可以把两个场景块分别放在 `Z=0` 与 `Z=-900`，但不把玩家头显瞬移到 900 米外。

### Frame 决策

```text
内容形态：以 3D Stage 为主，辅以轻量 2D HUD
容器：Stage / Full Space
默认激活：NOW
时间切换：在关卡内的 Anchor 或已解锁切换点触发
运行时策略：只让当前层靠近玩家并参与碰撞；另一层禁用碰撞和大部分渲染
```

## 2. Explore：双层内容与关系

### 两层的职责

| 层 | 视觉语言 | 解谜职责 |
| --- | --- | --- |
| NOW 现在层 | 古青藤蔓或洁净科技的实体墙、金色机关 | 提供当前可走路线、实体机关和主要探索空间 |
| FUTURE 未来层 | 冷蓝/紫色轮廓、较薄雾效、半透明导光线 | 提供方向线索、未来结果预览和反向机关状态 |

两层不要求几何完全相同。推荐共享功能区锚点 `S/H/A/C/E`，但允许墙体、短路、环路和机关位置不同。

### 跨层关系

```text
NOW_GATE_A  --reveals--> FUTURE_HINT_A
FUTURE_HINT_B --points-to--> NOW_SWITCH_B
NOW_SWITCH_C --opens--> FUTURE_ROUTE_C
FUTURE_ANCHOR_D --confirms--> NOW_EXIT_D
```

所有关系使用稳定的逻辑 ID，不使用 `Z=-900` 这类场景坐标作为引用。

### 玩家视角与切换

```text
入口观察区
  ↓
NOW：寻找 P1，进入 H/A，取得 K
  ↓ 时间切换点
FUTURE：观察未来通路与方向线索
  ↓ 回到 NOW
NOW：按未来线索选择支路并触发机关
  ↓
FUTURE：确认被改变的桥、门或出口
```

切换必须经过 250–450 ms 的淡出/淡入或空间溶解；不直接移动真实头显，不在玩家脚下突然生成墙体。

### HUD 结构

现有游戏 HUD 增加一个小型时间层状态，不遮挡第一人称视野：

```text
┌ 第 1 关 · NOW 现在层 ┐
│ 当前目标：寻找 P1    │
│ 时间线索：未同步 2/4 │
│ 左摇杆移动 · X 重置  │
└────────────────────┘
```

切换点附近使用空间标记“现在 / 未来”，不在迷宫中长期显示完整答案。

## 3. Plan：数据、运行时和存档

### 3.1 数据模型

在现有 `MazeLayout` 之上增加一层封装，不破坏旧的单层快照：

```kotlin
enum class MazeLayer { NOW, FUTURE }

data class MazeLayerLayout(
    val layer: MazeLayer,
    val cells: List<MazeCell>,
    val passages: List<MazePassage>,
    val triggerCells: Map<MazeTrigger, MazeCell>,
    val safeCells: Map<MazeNode, MazeCell>,
)

data class MazeLayerLink(
    val id: String,
    val fromLayer: MazeLayer,
    val fromCellId: String,
    val toLayer: MazeLayer,
    val toCellId: String,
    val effect: LayerLinkEffect,
)
```

`MazeLayout` 增加：

- `layers: Map<MazeLayer, MazeLayerLayout>`
- `layerLinks: List<MazeLayerLink>`
- `initialLayer: MazeLayer`
- `layerVersion`

旧快照没有 `layers` 时继续读取当前 37–50 格单层关卡，按 `NOW` 运行，不强制迁移。

### 3.2 运行时空间布局

制作场景可以这样组织：

```text
maze_scene_root
├─ now_chunk_authoring_z0
└─ future_chunk_authoring_z-900
```

运行时不要修改 HMD 或玩家世界坐标。`MazeScene.placeForPlayer()` 改为接受当前层的运行时偏移：

```text
activeLayerRoot = physicalPlayer - rotatedVirtualPlayer + layerRuntimeOffset
```

切换到 FUTURE 时，将未来层根节点重新对齐到玩家附近；NOW 层关闭碰撞、触发器和非必要渲染。`-900` 只用于制作阶段的隔离、调试和资源组织。

### 3.3 双层状态机

保留原有 `T0–T4`，增加：

```text
activeLayer: NOW | FUTURE
pendingLayerSwitch: LayerSwitch?
linkStates: Set<String>
discoveredHints: Set<String>
```

时间切换只允许在稳定状态、非墙体动画期间发生。未来层不能绕过 `P1/K/P2/P3/EXIT`；它只能提供线索或改变同一核心脚本中的受限边。

### 3.4 可达性验证

旧版验证图是 `(state, room)`。双层版升级为：

```text
(layer, cell, MazeState, linkStates, dynamicClosures)
```

生成候选必须验证：

1. NOW 的每个稳定状态都能到当前目标。
2. FUTURE 的每个稳定状态都能到当前目标或可用线索。
3. 每个允许的跨层切换点都能返回原层。
4. 跨层机关不会跳过 K 或提前打开 EXIT。
5. 动态重组后，当前玩家位置和当前目标仍可达。
6. 任意稳定组合最终都能到达 EXIT。

建议先做小规模双层候选：每层 24–36 格、4–6 个跨层链接、2–4 个未来提示，再逐步扩大到当前 37–50 格预算。

### 3.5 存档

在 `MazeCheckpoint` 增加：

```text
activeLayer
linkStates
discoveredHints
layerRevision
```

存档仍保存完整布局快照，而不是只保存种子。老用户重进时恢复同一层、同一链接状态和同一动态版本；新用户/通关下一关的独立地图规则不变。

## 4. Critique：风险与控制

### 风险 1：切换引起眩晕

控制：不移动 HMD，不让玩家真实世界坐标跳到 `Z=-900`；使用短淡入淡出、音效和空间锚点确认。

### 风险 2：两层同时渲染造成实体和透明材质压力

控制：只激活一层碰撞；未来层默认只保留关键轮廓、提示线和少量地标。完整第二层在切换时才启用，必要时使用共享 Mesh/Material。

### 风险 3：玩家记不住当前层

控制：NOW 使用暖金/青绿，FUTURE 使用冷蓝/紫色；HUD 始终显示层名；切换点有固定音色和门楣符号。

### 风险 4：双层组合出现软锁

控制：生成阶段做产品图 BFS；运行时在关闭墙体或提交跨层机关前做玩家到当前目标的 BFS；失败则延迟变化，不强制提交。

### 风险 5：跨层线索变成直接答案

控制：未来层只提供方向、轮廓、颜色、缺口或地标对应关系，不直接显示完整路线；结算页再回放两层之间的因果链。

## 5. 实施顺序与验收

### Phase A：静态双层容器

- 增加 `MazeLayer` 和双层布局快照。
- NOW/FUTURE 都能构建场景。
- 使用同一玩家逻辑坐标切换，暂不加入复杂联动。

验收：切换不移动真实头显；当前层碰撞正常；返回原层位置一致。

### Phase B：一组双向线索

- NOW 机关打开 FUTURE 指引。
- FUTURE 指引反过来决定 NOW 的一个支路。
- HUD 显示层状态和线索进度。

验收：不看调试地图也能理解一组因果关系。

### Phase C：生成与可达性

- 双层候选生成。
- 跨层 BFS、动态重组 BFS、存档恢复测试。
- 保留旧单层存档兼容。

验收：256 个种子中无死锁、无绕过核心机关、无不可返回的切换。

### Phase D：视觉与性能

- NOW/FUTURE 材质、体积雾和导光线。
- 远端 `Z=-900` 编辑布局与运行时近场对齐。
- 真机实体数、透明排序、帧率和舒适度验证。

验收：切换无明显穿帮；长局稳定；PICO 安全模式不被误认为应用跳转。

## 6. 当前结论

这个需求不是推翻现有迷宫，而是在现有“确定性生成 + 动态重组 + 存档恢复”上增加一个时间层维度。最推荐的技术路线是：**双层逻辑布局 + 单层近场激活 + 跨层链接状态 + 产品图 BFS 验证**。

第一版不建议同时让两张完整迷宫都参与碰撞，也不建议把玩家真实坐标瞬移到 `Z=-900`。先完成 Phase A/B，再进入双层随机生成和长局测试。

## 7. 实现状态

Phase A 已落地：`MazeLayer`、NOW/FUTURE 场景块、未来层 `Z=-900` 制作偏移、稳定状态下的 HUD 切换、当前层视觉区分，以及 checkpoint 的层与版本字段。Phase B 第一条切片也已落地：`MazeLayerVariant.future()` 从同一 seed 派生独立 FUTURE 拓扑，`MazeLogicalCells`/`MazeLayerMapping` 按逻辑房间和安全节点提供稳定映射，两个 `MazeWorldGeometry` 分别承担碰撞和墙体计算；切层时只重定位场景根节点，不移动真实 HMD。现在已加入两条跨层链（NOW P1/K → FUTURE H/C），发现 H/C 指引后会分别打开 NOW 两条非核心支路，效果状态进入 checkpoint；核心门状态不受绕过。`MazeDualLayerValidator` 已加入生成阶段的产品图 BFS，旧 generatorVersion 存档不启用新效果。
