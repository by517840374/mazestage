---
name: tripo-asset-pipeline
description: 在 MazeStage 中用 Tripo 生成、改色或替换双时空道具与人物模型时使用。统一青瓷青铜与珍珠银白两套色板、面数预算、GLB 后处理、资产登记和模拟器验证。
---

# MazeStage Tripo 资产

先读 `art/concepts/dual-era-v1/previews/` 的预览图和 `art/generated/tripo/guardian/` 的任务记录，再看 `MazeEntranceModels.kt`、`MazeTriggerProps.kt` 的挂载方式，确认新资产要替换的是哪一个占位体。

## 色板

两个时空共用一套形状语言：倒角、分层、环形嵌入。差别只在材质与发光。新道具的提示词从下表取词，不要引入表中没有的主色。

| 用途 | 古代层（青藤青石） | 未来层（灰紫梦核） |
| --- | --- | --- |
| 主体 | 氧化青铜 patinated bronze、青瓷 celadon、灰绿石材 | 珍珠白陶瓷 porcelain、拉丝银 alloy、灰紫石板 slate-violet |
| 金属 | 磨损黄铜 worn brass、铜绿 verdigris | 银白 satin、虹彩钢 iris steel |
| 发光 | 琥珀 amber、玉色 jade | 蓝紫 blue-violet、薰衣草 lavender |
| 深色 | 木炭灰 charcoal、深绿锈 | 深蓝黑 iris steel 暗部 |
| 禁色 | 饱和橙、纯红、亮紫罗兰 | 荧光青、纯黑、暖金大面积 |

发光只出现在一处小面积晶体或符文上，亮度控制在自发光系数 0.2 到 0.5，避免整件道具发白。金属度 0.2 到 0.7，粗糙度 0.2 到 0.7，与 `MazeLayerTheme` 的墙地质感一致。

## 生成

1. 用 `text-to-model`，模型 `v3.1-20260211`，`texture`、`pbr` 打开，`texture_quality` 取 `standard`，`face_limit` 与 `smart_low_poly` 按下表设定，`auto_size` 打开。
2. 提示词固定写清：单一主体、正面全身或全物视角、对称、无基座、无场景、无武器、无文字贴花、隔离主体。人物额外写 A-pose、双腿微分、手臂外展 40 度、手不贴臀、脚掌平放。
3. 需要换皮时走 `models/texture`，模型 `v3.5-20260815`，传 `texture_prompt`，并在提示词里要求保留所有分块边界、不加锈迹污渍文字。
4. 需要骨骼动画时依次走 `animations/rig-check` 到 `animations/rig`（`v3.0-20260909`，`rig_type` 取 `biped`，`out_format` 取 `glb`）再到 `animations/retarget`（`preset:idle`，`export_with_geometry` 与 `animate_in_place` 打开）。`rig-check` 返回 `riggable` 为假就停，改用静态资产。

| 资产 | 面数上限 | 说明 |
| --- | ---: | --- |
| 踏板、石盘、平面道具 | 6000 | 贴地，几乎不需要侧面细节 |
| 手持道具、钥匙、碎片 | 6000 | 单件小于 0.4 m |
| 石碑、门框、装置 | 12000 | 场景内 1 至 2 件 |
| 人物、守护者 | 16000 | 带骨骼，需要蒙皮余量 |

## 后处理

1. 用脚本读出 GLB 的场景树、逐材质包围盒和贴图尺寸，确认原始尺寸、朝向和落地面。Tripo 的 Y 轴向上、原点多在底面或几何中心，接入前必须实测，不要照搬提示词里的尺寸。
2. 场景光照偏暗，纯金属和深底色会发黑。给带 `baseColorTexture` 的材质补 `emissiveTexture` 与 `emissiveFactor`，系数取 0.45 到 0.78，参照 `work/mobile_models.py` 的做法。没有贴图的纯色材质按主色调暗后再补发光。
3. 贴图超过 1024 的缩到 1024，次级贴图缩到 512，转 JPEG 质量 3。单件 GLB 控制在 1.5 MiB 以内，场景内总量控制在 6 MiB 以内。
4. 成品写入 `app/src/main/assets/models/`，文件名与 `art/concepts/dual-era-v1/models/` 保持一致。概念稿和预览图留在 `art/` 下，不进 assets。
5. 挂载时保留 GLB 自身的缩放与朝向，只在锚点上设高度和朝向；道具落地点用包围盒的 y 最小值反推锚点高度。锚点用 `Entity` 包一层，可见性挂在锚点上，程序化占位体在挂载成功后 `enabled = false`。
6. 双层都要挂载。`MazeScene.setActiveLayer` 与 `setActiveLayerBatched` 都会销毁旧层重建，道具必须像入口模型一样在两条路径里重新 attach。

## 登记与验证

1. 在 `art/concepts/dual-era-v1/` 下登记编号、名称、提示词要点、面数、尺寸和用途，人物与场景装置另记任务 ID 与 `art/generated/tripo/guardian/` 下的任务 json。
2. API Key 只放用户环境变量 `TRIPO_API_KEY`，不写进脚本、skill 或仓库。
3. 在项目根运行 `.\gradlew.bat testDebugUnitTest assembleDebug`。安装后用 `pico-cli app install <apk> --replace` 与 `pico-cli app launch com.example.mazestage --device emulator-5554` 启动，走随机挑战、进入入口、Debug 回放三条路径。
4. 看 `adb -s emulator-5554 logcat -d -s MazeStage:I` 里的 `trigger_prop_loaded`、`trigger_prop_attach_failed`、`entrance_loaded`、`layer_visual_ready`，再用 `pico-cli capture screenshot` 截图，确认道具落地、朝向和亮度，重点看金属件有没有发黑。

## 当前资产

| 编号 | 名称 | 状态 |
| --- | --- | --- |
| A01 | 古文明机关踏板 | 已烘焙为 `now_plate.png` 贴到程序化踏板 |
| A02 | 未来机关踏板 | 已烘焙为 `future_plate.png` 贴到程序化踏板 |
| A03 | 记忆钥匙 | 已接入 K 触发格 |
| A04 | 时空碎片 | 已接入三颗星标 |
| A05 | 跨时空提示碑 | 已接入 FUTURE 层跨层提示格 |
| A06 | 终点传送装置 | 已接入 EXIT 触发格 |
| B01 | 相位门 | 已接入入口门框 |
| B05 | 半毁石像 | 已布置在入口侧翼 |
| C01 / C02 | 双时空守护者 | 已接入入口待机动画 |
