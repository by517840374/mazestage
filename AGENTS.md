# MazeStage 工程交接

## 功能开发与验收

处理玩法、输入、空间界面、存档、新功能或缺陷时，按项目技能 [mazestage-dev](.agents/skills/mazestage-dev/SKILL.md) 执行。可以直接调用 `$mazestage-dev`。按任务规模选择流程，单点修改可直接复现、修复和验证。需要跨模块或头显验收时，把行为、具名测试和实测步骤保存在 docs/specs，参照 [托掌切层](docs/specs/palm-switch.json)。

从工程根执行 `python -X utf8 .agents/skills/mazestage-dev/scripts/verify.py` 跑全量单测与 Debug 构建。追加规格路径核对该功能。退出码 0 为所选检查通过，1 为失败，2 为自动检查通过且仍需设备记录。头显实测按当前 APK 与规格指纹续接。

## 工程背景

- 最新环境改动见 [两层视觉与入口前庭（2026-12-01）](evidence/layer-visual-forecourt-20261201.md)。运行修复、切层性能历史和真机待验证项见 [双层运行时修复（2026-12-01）](docs/handoff-20261201-runtime.md)。

- 工程根是本文件所在目录；迁移说明见 `docs/porting.md`，当前俯视图见 `docs/maze-layout-v2.svg`。
- 当前应用是 PICO Spatial SDK BOM 6.2.8 的第一人称种子迷宫原型。`MazeLayout.kt`、`MazeGenerator.kt` 定义并校验每关 37–50 格布局、30–50 次有效路线判断和至少 28 步最短解；`MazeWorldGeometry.kt` 用该布局计算碰撞与墙体，`MazeScene.kt` 构建可见场景。`MazeGeometry.kt` 保留旧固定图，`python art/render_maze_map.py` 仅更新固定图图示。
- 双层 Phase A + B 第一切片已接入：`MazeLayer`、NOW/FUTURE 场景块、HUD 切换和 checkpoint 层字段；`MazeLayerVariant.future()` 从同一 seed 派生不同 FUTURE 拓扑，`MazeLogicalCells`/`MazeLayerMapping` 按逻辑房间和安全节点保持映射，两个 `MazeWorldGeometry` 分别负责碰撞与墙体。未来块制作坐标为 Z=-900，运行时只激活一层并对齐到玩家附近；NOW P1/K 会分别激活 FUTURE H/C 提示，发现 H/C 提示会打开 NOW 两条非核心支路，效果状态会保存。`MazeDualLayerValidator` 已进入新关卡生成验证；generatorVersion<4 的旧存档不启用新效果。更复杂跨层组合和动态拓扑仍未实现。
- `MazeModel.kt` 定义 T0–T4 状态，`MazeSession.kt` 驱动移动、机关和路线记录，`MazeProgressStore.kt` 按本地用户保存布局快照、稳定状态与奖励，`HomeStage.kt` 接档案/入口/游戏/结算/图鉴及手柄 HMD。左摇杆移动，左 X 重置同一张图，左 Y 切换 1.35/0.75 m/s。
- 在工程根运行 `.\gradlew.bat testDebugUnitTest assembleDebug`。2026-11-23 新版 26 项单测与 APK 构建成功，已在 PICO Emulator 6.2.1 `emulator-5554` 安装启动。2026-11-24 又通过 Accessibility 验证入口、NOW/FUTURE 切换、保存返回与同用户恢复，并保存了空间截图；完整机关→结算和左摇杆长局仍受 `ControllerTrackingProvider` 启动失败影响。`evidence/procedural-entry*.png` 是新版截图，`evidence/maze-v2-*` 属于此前固定图版本。
- 2026-11-23 的收尾检查中，应用进程存活，未见 Kotlin FATAL EXCEPTION。真实头显的舒适度、贴图接缝和性能尚未测试。已生成 `.pico/accessibility/contract.json`；Accessibility 项目及运行审计零错误，但合同没有 3D 交互实体。
- 模拟器 W/A/S/D 平移的是模拟头显，会在离初始位置约 0.5 米时触发 Spatial 安全透视，露出卧室；应用并未退出。迷宫行走使用左手柄摇杆。天空球已接入 Rings `gpt-image-2-6-openai` 生成的 `app/src/main/assets/textures/celadon_memory_sky.png`，地板按主题接入 `ancient_celadon_floor_tile.png` / `clean_tech_floor_tile.png`；验证截图在 `evidence/sky-celadon-now-20261124.png` 和 `evidence/sky-celadon-future-20261124.png`。详见 README 的“模拟器里出现卧室画面”和“更换墙体主题”。
- 完整产品目标见 `docs/procedural-maze-plan.md` 与 `docs/completion-progression-design.md`。已接入新用户独立首关、老用户续关、入口观察区、初始 HMD 朝向对齐、字符与空间缩小地图路线回顾、关内通关路线回亮、个人图鉴、空间中枢碎片和幂等奖励。新版已通过模拟器 Debug 通关验证，手柄和真机回归待补。
- 双层核心评审稿见 `docs/dual-layer-core-architecture.md`；继续扩展前先确认其中的因果关系、跨层安全回退和 generatorVersion 兼容边界。
- 动态重组现按生成顺序 `R1 → R2 → ...` 推进；产品图把动态闭合集合纳入状态，并在每次封路前检查当前目标可达，避免任意事件排列造成状态爆炸。
- 2026-11-25：`MazeScene.kt` 新增 `MazeHeightProfile` 三档视觉高度：3.2 m（BASELINE）、4.6 m（MONUMENTAL，当前默认）、6.0 m（PERIMETER）。高度只影响墙体/门楣/动态墙/顶部视觉边界，不改变网格碰撞、触发区、路线或双层映射；切换 `MazeHeightProfile.DEFAULT` 后重建即可比较。`assembleDebug` 与单测已通过；模拟器进程可启动，但本轮空间截图仍因模拟器空间层未唤醒而全黑，未把它当成视觉通过证据。
- 2026-12-17：`MazeTriggerProps` 接管关内四个 Tripo 道具。A03 记忆钥匙挂 K 触发格，A04 时空碎片替代三颗程序化紫星，A05 跨时空提示碑立在 FUTURE 跨层提示格，A06 终点传送装置放 EXIT 触发格。`MazeWorldGeometry.wallRunByCell` 按格子索引背后墙段，道具贴墙并让出格子中心；GLB 缺失或挂载失败时回落到程序化占位体。道具与入口模型一样在 `setActiveLayer` 和 `setActiveLayerBatched` 两条路径重新挂载。生成与替换流程见 `.agents/skills/tripo-asset-pipeline/SKILL.md`。
- 2026-12-17：入口前庭接入双时空守护者待机动画、半毁石像和完整相位门，双层墙地材质按 A01–A06 概念稿统一，并加入低底噪双层环境声与独立音量控制。Debug 回放修复了入口反复折返造成的画面闪烁。真机 QA 尚未做，本轮只在模拟器验证。
- 2026-12-17：Tripo API 接入恢复。Key 已按约定放入用户级环境变量 `TRIPO_API_KEY`（`tsk_` secret key；`tcli_` 是 CLI client_id，不能当 API Key）。Base URL 用 v3 的 `https://openapi.tripo3d.ai/v3`，`GET /v3/account/balance` 验证通过，余额 $42.50（4250 credits）。细节见 `docs/next-session-and-tripo-integration.md` 的「Tripo API v3 接入现状」。
- 2026-12-18：全局技能 `.agents/skills/blender-mcp-pipeline/` 收进项目，与 `mazestage-audio`、`tripo-asset-pipeline` 并列。用于 Blender 建模、GLB 导入导出、headless 渲染、Rigify/BVH 重定向和鱼眼转等距柱面，配 `rf52_rig.py`、`vam_import.py` 等脚本。
