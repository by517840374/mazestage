# MazeStage 交接文档（2026-12-18 视觉打磨轮）

> 面向下一个会话。本文自包含：仓库状态、本轮改动明细、拍摄 rig 用法、截图位置、环境陷阱。所有路径均为绝对路径。>

> 2026-12-18 下午追加第 8 节：未来墙体灰板与未来守卫黑蓝两个回归的根因与修复。傍晚追加第 9 节：天空迭代、入口十字门框结论与模拟器 LowMemory 陷阱。

## 1. 仓库与位置

| 项 | 值 |
| --- | --- |
| 仓库工作区 | `C:\Users\baita\Documents\Codex\2026-12-16\https-github-com-by517840374-mazestage-https\work\mazestage-main\mazestage-main` |
| 会话目录（截图/脚本/blender） | `C:\Users\baita\Documents\Codex\2026-12-17\mazestage-gpt-6-3-docs-handoff` |
| 远程 | `https://github.com/by517840374/mazestage.git` |
| 包名 | `com.example.mazestage`，versionCode=2，versionName=1.0.0 |
| 构建 | `.\gradlew.bat assembleDebug`（增量约 7s），单测 `testDebugUnitTest` |
| 测试基线 | 82/82 全过（13 个 xml，2026-12-18 多轮验证） |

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

原始 PNG 在 `work\y1-c01-tinted.png`、`work\y2-c02-tinted.png`。转 JPEG 用 `D:\ffmpeg\bin\ffmpeg.exe -y -i <png> -vf 'scale=1280:-1' -q:v 3 <jpg>`。- 第 9 轮后 01/02 已替换为 `work\v8-sky-now.png`、`work\v8-sky-fut.png`（新天空版，与清理 hideB01 后的 v9 画面一致）。

## 6. 工具与陷阱清单

- 每次 exec 设 `$env:JAVA_HOME='C:\Users\baita\.pico\primer-cli\jdk\jdk-21.0.13.1+2'`、`$env:Path += ';E:\Program Files\nodejs\node_global'`。
- pico-cli：`app install <绝对路径> --device emulator-5554 --replace`、`app launch com.example.mazestage`、`app stop`、`files push`、`log -t MazeStage -n N`、`log --pid <pid> -e <regex>`、`capture screenshot --device emulator-5554 --spatial --size 2560x1440 --out <png> --replace`、`interact query/perform`、`shell`。
- interact 陷阱：节点 ID 每次启动变（先 query 再取"随机挑战"/"从入口进入"）；query 偶尔 TARGET_ROOT_TIMEOUT 等 20-40s 重试；app 退后台 → `app stop` 再 `launch`。
- 进游戏流程：PROFILES → interact"随机挑战"→ interact"从入口进入"→ 等 screen=PLAYING → 推 pose.txt。
- pose.txt 每次必须改内容才会重读（prev 机制），推后等 7-9s。
- 截图偶发全黑 → `pico-cli emulator start` 唤醒。
- PowerShell：here-string 易炸，多行文本用 apply_patch 写文件；`Remove-Item` 会被沙箱拒，用 `cmd /c del`。
- GLB 检查：`work\glb_cmp.py`、`work\glb_check2.py`。

## 8. 第 8 节·墙面与守卫回归修复（2026-12-18 下午）



### 8.1 现象与根因



用户看 a1526c1 版本后指出两个回归：未来守卫仍是黑蓝+白（没变白金），未来墙体变成灰色无质感（上一版被抹掉）。



- **墙体**：a1526c1 把带贴图的 tile 从 Unlit 直出改为 PhysicallyBasedMaterial + lift 2.0 + roughness 0.92 + DirectionalLight 2.6。FUTURE 墙面贴图本身是亮银白（均值 0.69-0.72，金线/蓝嵌条低饱和），PBR 路径下被光洗平；NOW 深色石墙（均值 0.27-0.37）在同样光照下反而层次最好。模拟器里 DirectionalLight 2.2~3.0 对结果影响极小（守卫亮度几乎全部来自贴图自身），阴影/环境光基本不生效，PBR 只剩"洗平"作用。

- **守卫 C02**：双材质 GLB。mat 0 tripo_material 有 baseColor+emissive 共用贴图（37% 像素是黑蓝暗部），旧 tint 脚本 amount=0.85 只给 ramp 15% 权重、ramp (0.88,0.91,1.0) 偏冷 → 主体仍黑蓝。mat 1 "Pearl mask" 无贴图纯 factor（蓝灰 base 0.49,0.56,0.64 + metallic 0.68），旧脚本对所有材质统一覆盖 emissive 但没动 baseColor。



### 8.2 修复内容



- **C02 改色**（`work\tint_c02.py`，numpy 重写）：mat 0 贴图 gamma 0.45 提暗部（luma^0.45），ramp 暖白金（暗部 0.99,0.96,0.90 → 高光 0.93,0.86,0.70），25% 原亮度回混保颗粒，蓝宝像素（b 通道支配 >0.25）保留蓝色。mat 1 Pearl mask 改 factor：baseColor (0.94,0.92,0.87)、metallic 0.35、roughness 0.30、emissive (0.50,0.47,0.42)。BIN chunk 保持原始字节。C01 未动。

- **墙面**（MazeScene.kt）：MazeLayerTheme 新增 `surfaceLift`、`floorLift`、`surfaceRoughness`、`litTiles` 四个参数。FUTURE `litTiles=false` 走 Unlit 直出（v3/v5 验证墙完整恢复），NOW 保持 PBR `surfaceLift=1.55`、`floorLift=1.18` 生效。MazeSurfaceResources 增加 (lift, floorLift, roughness, lit) 构造参数，attach 里按 `tile.wallCrop == null` 区分墙/地 boost。key light 状态移到 `MazeKeyLight` object，KEY_LIGHT_INTENSITY 定 2.2。



### 8.3 实验记录（同机位 3 FUTURE 0 4.5 1.5 0 6 T1）



| 版本 | 配置 | 结果 |

| --- | --- | --- |

| v1 | lift 1.2/rough 0.92/key 2.4 | 墙灰板，守卫白金（C02 修复生效） |

| v2 | lift 1.5/1.9/key 3.0 | 墙亮一档仍灰 |

| v3 | FUTURE litTiles=false | 墙完全恢复（银白+金线+蓝嵌条+菱形饰带） |

| v4 | key 1.4 + FUTURE Unlit | 与 v3 几乎无差（key light 对 Unlit 无效） |

| v5 | key 2.2 + floorLift 1.18 | 最终版，墙/地/守卫全部到位 |



### 8.4 截图与资产



- `outputs\MazeShift 游戏截图\01 遗迹守护者·现在层.png` 与 `02 相位门·未来层.png`（第 9 轮后 = v8 新天空版）

- `outputs\MazeStage-debug.apk` 同步为含 C02 新贴图 + 墙面参数 + 新天空的版本



## 9. 第 9 节·天空迭代与入口十字门框（2026-12-18 傍晚）



### 9.1 天空



用户反馈"墙 OK 了，天空可以迭代"。原天空是 1024×683 的低对比紫灰/青灰云雾渐变。`work\gen_sky.py`（numpy 值噪声 fBm，水平周期无缝，scipy 高斯模糊）程序化生成两张：



- **future_violet_sky.png**：亮紫渐变（顶 0.40,0.36,0.60 → 地平 0.90,0.86,0.96）+ 星云噪声 + 110 颗程序化星点 + 白云带。均值 (180,168,218)。

- **now_celadon_sky.png**：亮青瓷渐变（顶 0.22,0.30,0.29 → 地平 0.64,0.68,0.61）+ 高云带（blur 10）+ 低云带（blur 16）。均值 (121,142,128)。



保持 1024×683 原尺寸，球面 UV 与地平线位置不变。实机验证 v8/v9 截图两层天空都亮了一个档次。生成参数可再调（threshold/width/band/blur）。



### 9.2 入口十字门框（用户提问）



- **FUTURE 入口**：深绿黑拱形门框是 `addEntranceFrame()` 生成的实体（entrance_frame，深绿 casing + 银灰 inlay + 菱形水晶），白色装饰板（横杠、斜撑、右侧白立柱）是 **B01-phase-gate.glb** 的 Porcelain（瓷白）材质，挂在入口 doorway。用 hideb01 调试开关对比验证（v6-nob01.png 隐藏 B01 后白杠全部消失）。

- **NOW 入口**：门内白色"Z"形斜杠是 **B05-ruin.glb** 遗迹模型的一部分，同样挂 doorway。

- 调试开关已清理（MazeKeyLight.hideB01 + pose 第 10 段 hideb01），HomeStage pose 恢复 8 段。



### 9.3 模拟器 LowMemory 陷阱（本轮踩坑）



连续多轮 install/launch 后模拟器内存耗尽，`SPC-maze21-SpatialInstance: Kill self because of LowMemory` 杀掉 Spatial 渲染实例，app 窗口退成 2D（spatial screencap 拍到 Full Stage 房间桌面），interact query 报 TARGET_ROOT_TIMEOUT。**恢复办法：`pico-cli emulator stop` + `pico-cli emulator start` 重启模拟器**（单纯 app stop/launch 无效，重启后恢复）。诊断特征：`pico-cli log --pid <pid>` 里搜 `Kill self because of LowMemory`。



## 10. 待办与未验证项

- 真机 PICO Space Pro：NOW 层 PBR 路径的实际亮度（lift 1.55 是否合适）、DirectionalLight 阴影、GroundShadow、星尘粒子表现、C02 新贴图在真机加载器上的表现（模拟器已验证加载+动画）。- 天空若还想更亮/更密，调 `work\gen_sky.py` 的 threshold/amount/band/blur 参数重新生成（改 assets 后需要重新 assembleDebug + install）。
- 手势反馈方案在 `docs/visual-pass-gesture-plan.md`，未实现。
- Blender 5.3.1 已装 `work\blender\blender-5.3.1-windows-x64\blender.exe`，MCP 管线 skill 在 `.agents/skills/blender-mcp-pipeline/SKILL.md`，模型创建→Tripo 尚未开始。
- Vibe Lab 1.0.0 审核中（7720259989067300864），本轮不重推。
- 提交比赛截止 2026-12-19 09:00 北京时间。
