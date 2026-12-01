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
