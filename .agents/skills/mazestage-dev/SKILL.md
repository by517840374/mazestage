---
name: mazestage-dev
description: "在 MazeStage 的 Kotlin / PICO Spatial 工程中落地玩法、输入、空间界面、存档与迷宫逻辑变更。用于需求拆解、缺陷复现、测试驱动修复、Debug 构建、核对验收场景和续接头显实测。纯美术资产制作使用对应的资产技能。"
---

# MazeStage 功能开发与验收

从工程根目录运行命令，先看 AGENTS.md、git status 和本次入口的调用链。以当前实现、测试和用户决定为准，历史交接里有多个版本的布局和操作说明。只要求评估时给出可行性、约束与最低成本验证办法。要求实现时持续推进到有证据的交付。

## 把玩家行为写成验收场景

文案、参数与单点修复可直接在任务中说明预期和验证。跨模块行为、玩法实验或需佩戴验收的功能，优先沿用 docs/specs 中的规格，新增时参考 [托掌切层](../../../docs/specs/palm-switch.json)。在改行为前写出目标、触发条件、预期结果、取消与失败路径。标明试验阈值与待决定的产品取舍。能从现有代码确认的问题直接查证。

- goal 描述玩家目标、范围和兼容要求。automated 把可观察的行为映射到一个或多个 JUnit 方法，省略 com.example.mazestage. 前缀。device 按稳定 ID 写清起点、操作、预期和需记录的数据。无对应项目时该字段写空对象。至少有一项验收。
- 给每个未覆盖的关键行为先写最小失败用例，确认失败原因，再修改正常入口、复跑专项测试并整理代码。复现已有失败时复用该用例。用固定种子、合成关节帧或旧档快照保持可重复。纯视觉、听感和系统手势用实测场景。

## 按实际影响定位

源码在 app/src/main/java/com/example/mazestage，测试在 app/src/test 的同包目录。

| 改动 | 核对入口和边界 |
| --- | --- |
| 手势与移动 | HomeStage 的 MazeRuntime 接收手部和 HMD 两路帧，MazeHandInput 仲裁输入，MazeSession.onTracking 驱动移动。复现失焦、掉帧、按住不放、HUD 同帧点击和恢复。关内、入口、帮助文案同步。 |
| 切层与机关 | MazeSession.switchLayer 复核 MazeLayerMapping.destination。核对门框、P2 动画、旧布局映射、动态墙和双向切层。暂停 onTracking 的移动也会暂停机关推进。 |
| 生成、存档与奖励 | 从 MazeGenerator、MazeDualLayerValidator、MazeModel 和 MazeProgressStore 追到档案、首次体验、随机挑战。核对既有布局快照、旧 generatorVersion、T0–T4 可达性和重复结算。 |
| 空间反馈 | MazeScene 有即时和分批两条挂载路径。检查两层重建、资源释放、遮挡、失焦恢复。全程回放见 docs/debug-route-replay.md，使用首次体验或指定测试档。 |

## 运行、修复和交付

使用项目 Gradle Wrapper、JDK 21 和 Python 3.11+。以下以托掌为例，替换测试名和规格路径。

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests '*MazePalmGestureTest'
python -X utf8 .agents/skills/mazestage-dev/scripts/verify.py docs/specs/palm-switch.json
```

[verify.py](scripts/verify.py) 无参数时执行全量 Debug 单测和构建。有规格时额外核对 JUnit XML 中每个具名方法，输出 APK 指纹并按需生成佩戴记录模板。

- 退出码 1 表示失败。定位首个失败用例、编译错误或证据问题，修复后重跑。保留原验收意图，遇到外部阻塞时记录复现命令和缺少的输入。
- 退出码 2 表示自动检查通过，设备场景待测。运行 adb devices，按实际连接和任务范围继续。模拟器可测菜单及路线回放，PICO Home、四指遮挡、舒适度和真机帧率需佩戴实测。判定系统菜单时记录目测与系统行为，应用焦点日志只能作为线索。
- 将打印的模板复制到 evidence 下按功能与日期命名。记录 device、os、date 和每项 observation，按实际结果把 status 改为 pass、fail 或保留 pending。用同一命令追加 --evidence 及记录路径复核。核对安装包 SHA256、规格指纹与观测内容，按具体指标人工复判。旧记录留给原版本。
- 退出码 0 表示本次所选检查通过。核对 git diff --check、变更范围和真实入口。交付时说明玩家如何使用、通过项、尚待实测项与下一步。输入实验需说明如何切回。
