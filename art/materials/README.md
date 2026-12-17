# 迷宫墙面与地板底图

| 主题 | Rings 任务 | 原图 | 边缘连续版 |
| --- | --- | --- | --- |
| 古青藤蔓 | `tpub_07a09433b29c4206` | `ancient_celadon_wall.png` | `ancient_celadon_wall_tile.png` |
| 干净高科技 | `tpub_294d1edcb8bb42b1` | `clean_tech_wall.png` | `clean_tech_wall_tile.png` |

地板贴图由 Rings CLI 的 `gpt-image-2-6-openai` 生成，任务记录如下：

| 主题 | Rings 任务 | 应用贴图 |
| --- | --- | --- |
| 青石藤纹地面 | `tpub_669b611e958d4846` | `ancient_celadon_floor_tile.png` |
| 洁净模块地面 | `tpub_7c37241ee1ed4f60` | `clean_tech_floor_tile.png` |

任务均使用 `gpt-image-2-6-openai` 的 `gpt-image-2.6-sunburst`、1024×1024、高质量 PNG。输入保存在相应的 `.input.json` 文件。

原图并非严格无缝。`make_seamless.ps1` 将相对边缘的 48 px（古青）或 24 px（高科技）带对称混合，再生成 `_tile.png`。两张 `_tile.png` 的左右、上下边界逐像素比较均为 0 处不一致。`_repeat_preview.png` 是 2×2 铺贴检查图。应用实际打包的是 `app/src/main/assets/textures/` 中的两张 `_tile.png`。

这些墙面与地板图都是底色图，没有法线、粗糙度或独立发光图。当前原型使用 `UnlitMaterial`，视觉上不受场景灯光影响。机关导向线、开门反馈和出口标记仍应作为独立材质或实体实现。

## 两层运行纹理

| 时间层 | 墙面 | 地面 | 天空 |
| --- | --- | --- | --- |
| NOW | `now_ancient_wall.png`，部分入口墙面使用同底图的藤蔓版 `now_ivy_wall.png` | `now_stone_floor.png` | `now_celadon_sky.png` |
| FUTURE | `future_inlaid_wall.png` | `future_inlaid_floor.png` | `future_violet_sky.png` |

当前底图位于 `dual-era/`。两层共用石板分缝、削角与菱形嵌件的位置。NOW 墙面和地砖有铜锈、剥落和表面裂缝，FUTURE 使用珍珠白面板、银灰地面和蓝紫嵌条。上版用户提供的四张原图保存在本目录的 `*.source.png`。

墙面尺寸为 768 × 1024，地面为 1024 × 1024，边缘混合带为 12 像素。`WallTextureCrop.kt` 默认以贴图全高覆盖 4.6 米主墙，低围墙取竖向的一部分，长墙沿水平方向连续重复。入口藤蔓版从 NOW 古墙底图生成。

`now_plate.png` 和 `future_plate.png` 分别取自 A01 和 A02 的正交俯视渲染，尺寸为 576 × 448，直接随应用打包。三个机关按所在时间层共用同一张踏板纹理。

双层墙面使用相同的 3:4 取样规则。窄墙居中裁切，长墙横向平铺。同一条墙因水波显形而分段时，各段按各自在墙上的位置连续取样。

在工程根运行 `python art/materials/build_layer_textures.py` 可重建运行纹理，依赖 Pillow 与 NumPy。运行纹理都在 `app/src/main/assets/textures/`。藤蔓烘焙在入口的少量墙片上，双层天空中的云雾感来自天空贴图。
