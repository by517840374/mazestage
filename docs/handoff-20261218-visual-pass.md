# MazeStage 交接文档（2026-12-18 视觉打磨轮）

> 面向下一个会话。本文自包含：仓库状态、本轮改动明细、拍摄 rig 用法、截图位置、环境陷阱。所有路径均为绝对路径。

## 1. 仓库与位置

| 项 | 值 |
| --- | --- |
| 仓库工作区 | `C:\Users\baita\Documents\Codex\2026-12-16\https-github-com-by517840374-mazestage-https\work\mazestage-main\mazestage-main` |
| 会话目录（截图/脚本/blender） | `C:\Users\baita\Documents\Codex\2026-12-17\mazestage-gpt-6-3-docs-handoff` |
| 远程 | `https://github.com/by517840374/mazestage.git` |
| 包名 | `com.example.mazestage`，versionCode=2，versionName=1.0.0 |
| 构建 | `.\gradlew.bat assembleDebug`（增量约 7s），单测 `testDebugUnitTest` |
| 测试基线 | 82/82 全过（13 个 xml，2026-12-18 验证） |

## 2. Git 状态（2026-12-18 已推送）

```
a1526c1 视觉打磨：暖光 PBR 墙体、星尘辉光、门卫改色与拍摄 rig   ← HEAD = origin/main
df8bfcd 技能：收录 Blender MCP 管线
4c77ad4 发布 MazeShift · 时隙迷宫 1.0.0，配置 Vibe Lab 参赛资料与图标
```

a1526c1 共 9 个文件 +528/-40：MazeScene.kt、HomeStage.kt、MazeEntranceModels.kt、MazeTriggerProps.kt、MazeHandInput.kt（+测试）、C01-now.glb、C02-future.glb（改色）、docs/visual-pass-gesture-plan.md（手势方案，待实现）。

## 3. 本轮改动明细

### 3.1 MazeScene.kt（视觉 pass 主体）

- 斜向暖色主光 `ensureKeyLight()`：DirectionalLight 2.6，方向 (2,7,5.5)→(-0.5,1.2,-1.5)，删除旧 fill 补光与 `FILL_LIGHT_INTENSITY`。
- PBR lift：带贴图的 tile 走 `PhysicallyBasedMaterial`，albedo 乘 2.0 补回亮度（PBR 路径除以光预算导致变暗），roughness 0.92。无贴图 tile 保留 Unlit。
- 时墙 `addTimeWall()`：静态门框（casing+inlay）+ 能量条纹，FUTURE 开在银灰 casing，NOW 开在深青 casing。
- 出口光 `syncExitLight()`：T4 时 EXIT 传送台上方青色 PointLight（2.4/6.5）+ 半透明核心球。
- 星尘 `addStarDust()`：ParticleComponent ADDITIVE，rate 26、size 0.07、box 0.34×0.1×0.34、max 48、生命周期 2.8s、颜色 (0.8,0.5,1,0.95)→(1,0.86,1,0)，随星隐藏。
- 辉光平面：0.78/0.44 加宽，`BlendingMode.ADD`，opacity 0.85。紫水晶 violet (0.58,0.14,1) glint (0.96,0.78,1)。
- 公开 `fun setHeading(rotation: Quat)`（MazeScene 层，拍摄 rig 用）。
- 迷你地图 result_shadow 接触阴影。

### 3.2 门卫与道具阴影

- MazeEntranceModels：两个门卫 + 前场道具 GroundShadowComponent 接触阴影；门卫隐藏时冻结 idle 动画时间（防重新挂载漂移）。
- MazeTriggerProps：KEY/STAR/EXIT 道具加 `shadowRadius` 0.3/0.34/0.9 的 GroundShadow。

### 3.3 门卫 GLB 改色（资产）

- C01 现在层武士：Tripo 贴图逐像素重染 ramp (1.0,0.92,0.66)，emissiveFactor 同值，青绿→暖金。
- C02 未来层机甲：ramp (0.88,0.91,1.0)，白金色。
- 脚本 `work\tint_guardians.py`，原始 GLB 备份 `work\C01-now-orig.glb`、`work\C02-future-orig.glb`，改色输出 `work\glm-src\C0*-tinted.glb`。
- **关键陷阱**：BIN chunk 重组必须保持原始字节。`zlib.compress` 产生 raw deflate 流，SDK 加载器（ECSAsyncTaskManager）不认，两个门卫直接 `entrance_asset_failed` 不加载。修复后 BIN 保持原样拼接，JSON 只改 byteOffset/byteLength。

### 3.4 MazeHandInput

捏合前进从第一帧满速 1.0，删除 400ms 爬坡（轻捏漂移的根因），配套测试改名 `forwardWalksAtFullSpeedFromTheFirstFrameAndStopOnRelease`。

### 3.5 HomeStage 拍摄 rig（DEBUG 门控）

- `camera → pitch → rig → scene.root` 挂载链，`BuildConfig.DEBUG` 才启用。
- 轮询 `/sdcard/Android/data/com.example.mazestage/files/pose.txt`（150ms），格式 `3 LAYER X Z HEIGHT YAW PITCH T0-T4`，8 段。层/状态/门/朝向/机位全部由 pose 驱动，`hmd.dataFlow` 驱动 camera + `tickGlow(0.016f)`。
- 推送路径注意：`pico-cli files push <本地> /sdcard/Android/data/com.example.mazestage/files/pose.txt --device emulator-5554`。
- 已知坑：若 `files` 目录被 shell 重建（owner 变 shell），app 的 FUSE 视图看不到 shell 写入的文件。恢复办法是 `rm -rf` 该 files 目录后重启 app，由 app 重建（owner u0_a90），之后 push 恢复可见。
- 拍摄循环现在按 `lastModified` 变化读取，再按行内容去重（FUSE 的 mtime 每秒都在动，行去重防止重复处理）。
- 已知坑：dump/scene 分支依赖 FUSE 刷新。普通 pose 行每次都刷新，dump 行可能因 FUSE 缓存不刷新而整行丢失（`shot_ready` 都不打，`shot_probe` 曾证明 app 能读到行）。布局已用 `MazeGeometry.cells` 硬表推导，不依赖 dump。

## 4. 关卡布局（随机挑战 4A85AD 推导）

- 格子中心 `((col-4)*2, row*-2)`，cell 半宽 1m，墙高 4.6m。
- 入口 spawn(-2.5,5.5)，门(0,1)；触发器 P1(-2,-4)、K(-8,-14)、P2(0,-6)、P3(10,-10)、EXIT(10,-18)。
- 门：S_H(-2,-4)-(-2,-6) 左、H_A(-2,-6)-(-4,-6) 右、H_C(2,-6)-(4,-6) 右、C_E(10,-10)-(10,-12) 出口。
- 星：(8,-4)、(-2,-10)、(2,-12)。**星区 (8,-4) 四周全是墙**（col4-8 全行、row0-2、(7,3) 都无 passage），四个方向都拍不到，别浪费时间。
- 好机位：前场 `3 NOW 0 4.5 1.5 0 6 T1`（yaw0 看向门），FUTURE 同机位同样好。

## 5. 截图（outputs\MazeShift 游戏截图\，16:9 2560×1440）

| 文件 | 内容 |
| --- | --- |
| 01 遗迹之门.png | 前场全景（旧图） |
| 01 遗迹守护者·现在层.png | 前场 + 暖金门卫（本轮新拍） |
| 02 相位门·未来层.png | FUTURE 前场 + 白金机甲（本轮新拍） |
| 04 紫晶线索碑.png | 线索碑（旧图） |
| 05 出口传送台.png | 出口（旧图） |

原始 PNG 在 `work\y1-c01-tinted.png`、`work\y2-c02-tinted.png`。转 JPEG 用 `D:\ffmpeg\bin\ffmpeg.exe -y -i <png> -vf 'scale=1280:-1' -q:v 3 <jpg>`。

## 6. 工具与陷阱清单

- 每次 exec 设 `$env:JAVA_HOME='C:\Users\baita\.pico\primer-cli\jdk\jdk-21.0.13.1+2'`、`$env:Path += ';E:\Program Files\nodejs\node_global'`。
- pico-cli：`app install <绝对路径> --device emulator-5554 --replace`、`app launch com.example.mazestage`、`app stop`、`files push`、`log -t MazeStage -n N`、`log --pid <pid> -e <regex>`、`capture screenshot --device emulator-5554 --spatial --size 2560x1440 --out <png> --replace`、`interact query/perform`、`shell`。
- interact 陷阱：节点 ID 每次启动变（先 query 再取"随机挑战"/"从入口进入"）；query 偶尔 TARGET_ROOT_TIMEOUT 等 20-40s 重试；app 退后台 → `app stop` 再 `launch`。
- 进游戏流程：PROFILES → interact"随机挑战"→ interact"从入口进入"→ 等 screen=PLAYING → 推 pose.txt。
- pose.txt 每次必须改内容才会重读（prev 机制），推后等 7-9s。
- 截图偶发全黑 → `pico-cli emulator start` 唤醒。
- PowerShell：here-string 易炸，多行文本用 apply_patch 写文件；`Remove-Item` 会被沙箱拒，用 `cmd /c del`。
- GLB 检查：`work\glb_cmp.py`、`work\glb_check2.py`。

## 7. 待办与未验证项

- 真机 PICO Space Pro：PBR lift 2.0 的实际亮度、DirectionalLight 阴影、GroundShadow、星尘粒子表现、tinted GLB 在真机加载器上的表现（模拟器已验证加载+动画）。
- 手势反馈方案在 `docs/visual-pass-gesture-plan.md`，未实现。
- Blender 5.3.1 已装 `work\blender\blender-5.3.1-windows-x64\blender.exe`，MCP 管线 skill 在 `.agents/skills/blender-mcp-pipeline/SKILL.md`，模型创建→Tripo 尚未开始。
- Vibe Lab 1.0.0 审核中（7720259989067300864），本轮不重推。
- 提交比赛截止 2026-12-19 09:00 北京时间。
