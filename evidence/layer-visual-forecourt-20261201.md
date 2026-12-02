# 双层视觉与入口前庭

2026-12-01 · Kotlin / PICO Spatial SDK 6.2.8。

![同一测试关入口的 NOW 和 FUTURE](layer-visual-forecourt-20261201.jpg)

## 落地改动

- NOW 使用青绿古墙、入口藤蔓、灰绿石板与炭青天幕。FUTURE 使用灰蓝紫墙面、月灰蓝石板和雾紫天幕。时间层统一决定 HUD 名称、墙地、天空、动态墙和水波用色。
- 修正前庭地板的基色乘暗问题。前庭与迷宫用相同的地砖材质，沿门槛拼接。长墙分段贴图，沿 Z 方向的墙片旋转网格，使正面与侧面的石缝和藤蔓朝向一致。
- 前庭左右和后方增加 0.95 米高、0.22 米厚的低墙，内侧对齐移动边界，前端接入口门柱。门槛内的外伸碰撞区限制在门洞范围内，避免穿进低墙。左、右入口随保存的布局镜像。玩法机关、档案数据和种子规则沿用现有实现。
- 首次进入、同步恢复和水波构建共用表面数据与网格材质缓存。切层保留单层场景并更新天空，低墙与地板随相应波段显形。

## 验证

- `testDebugUnitTest assembleDebug` 全量 44 项通过。完成侧墙朝向和资源复用调整后，最终 APK 重建成功，并复跑前庭边界、波段规则与键盘命令共 5 项。
- 模拟器测试使用 PICO Emulator 6.2.1 的 `MazeStage_62 / emulator-5554` 与单独创建的 `用户 13`。该轮验证覆盖关卡入口和 Debug 键盘切层。真机亮度、头显侧移、手柄跟踪和连续帧时间待复测。
- 两次重装复测在模拟器长时间运行后出现 `Kill self because of LowMemory`。共享首建网格与材质后重启同一 AVD，最终包可进关并完成以下三条命令，景物维持 `resident_layers=1`，crash buffer 无新记录。已知的 `ControllerTrackingProvider` 启动失败仍可复现。

| 命令 | 收到命令至首个显形段 | 收到命令至完成回执 |
| --- | ---: | ---: |
| F7，从 FUTURE 重置到 NOW / T0 | 约 651 ms | 2151 ms |
| F6，从 NOW 切换到 FUTURE | 约 592 ms | 2020 ms |
| F7，再从 FUTURE 重置到 NOW / T0 | 约 650 ms | 2137 ms |

首个显形段由 `layer_ripple_revealed` 时间戳与命令回执反推。该进程 `VmHWM` 为 625096 kB，首次载入及预热附近仍有 32–83 帧的 Choreographer 跳帧提示，首轮 F7 附近另有一次 30 帧提示。该轮切层耗时与历史记录来自不同测试种子和模拟器运行状态。

## 资源与复测

- 条件、源图、重建方法见 [材质说明](../art/materials/README.md)。运行资源在 `app/src/main/assets/textures/`。Debug APK 在 `app/build/outputs/apk/debug/app-debug.apk`。
- `tools/maze-input.ps1 SwitchLayer` 和 `tools/maze-input.ps1 Reset` 分别触发 F6、F7。用 `input_command`、`layer_visual_ready`、`layer_ripple_revealed` 和 `texture_prewarm` 查命令回执、单层驻留、波前与纹理准备。
- 旧版同类命令耗时见 [水波式显形复测](layer-ripple-transition-20261201.md)。

## 2026-12-02 围墙加高复测

首轮 0.95 米低墙只能标明边界。左右围墙、后墙和门柱旁的连接段统一升至 2.4 米。沿用原墙厚、移动边界和门洞通行宽度。两层首建与水波重建读取同一墙高。

![同一关卡的围墙对比与左右后方实拍](forecourt-height-20261202.jpg)

- PICO Emulator 6.2.1，`用户 13` 的左入口首关。相机固定在出生点，正面门洞和导向线可辨。平视左右各 90° 及回头 180° 时，墙体遮住外侧地面，墙顶保留天空视线。
- F6 切至 FUTURE 后实拍确认高墙重建，F7 回到 NOW / T0。两次键盘命令分别用时 3246 ms 和 2571 ms，均返回 `applied=true`。
- Debug APK 构建成功。前庭边界、水波与键盘命令的 5 项定向单测通过。遮挡效果待真机确认。

## PICO 4 Ultra 部署反馈

PICO 4 Ultra 的系统版本为 `5.15.8.U`，由用户在头显上确认。头显文件安装器显示 APK 解析失败。对交付的 2.4 米版 APK 执行 `aapt dump badging` 和 `apksigner verify --verbose`，确认包名 `com.example.mazestage`、`minSdk=35`、`arm64-v8a` 和有效的 APK Signature Scheme v2 签名。同一 APK 已在 PICO Emulator 6.2.1 安装和启动。头显未通过 ADB 连接，具体 Package Manager 失败码待采集。

当前项目用的是面向 PICO OS 6 的 Spatial SDK 6.2.8，场景依赖该系统的 Stage / Spatial 运行服务。面向仍运行 PICO OS 5 的头显部署，需要单独构建支持其运行时的沉浸式应用。PICO Unity OpenXR SDK 1.4.0 的官方文档列出系统要求为 5.13.0 或更高，可作为适配路线验证。 [PICO 开发者平台](https://developer-cn.picoxr.com/) · [PICO Unity OpenXR SDK](https://github.com/Pico-Developer/PICO-Unity-OpenXR-SDK/blob/main/README.md)

## 2026-12-02 未来层墙面与地砖

采用用户提供的象牙白金蓝嵌纹墙图和地板正视图。墙图裁去底部地面及倒影，输出为 1024 × 543。地砖输出为 1024 × 1024。两张运行贴图的左右、上下相对边缘像素一致，原图和重建说明见 [材质目录说明](../art/materials/README.md)。

Debug APK 构建与 6 项输入、水波定向单测通过。PICO Emulator 6.2.1 的用户 14 首关切至 FUTURE，两张新纹理均加载并显示在入口场景，F6 命令回执耗时 2408 ms。

![未来层墙面和地砖实拍](future-inlaid-textures-20261202.jpg)

### 按墙宽裁切复测

首版 FUTURE 墙图在 `WallTextureCrop.kt` 中依据连续墙的实际宽高比居中裁切。固定墙、前庭围墙、动态封墙和带贴图的 W2 机关墙使用同一规则。连续墙的渲染分段共用裁切范围，侧墙旋转后的取样顺序与网格方向一致。地板沿用原有贴图。

最终 Debug APK 构建及 8 项裁切、水波、输入单测通过。PICO Emulator 6.2.1（`emulator-5554`）在用户 14 首关验证 F7 回 NOW 和 F6 切至 FUTURE，F6 回执为 `applied=true`，耗时 2068 ms。入口正视和向右转 90° 的空间截图用于检查墙纹比例与长墙连续性。真机及机关触发后的墙体外观待验证。

![未来层入口裁切后实拍](future-wall-crop-entry-20261202.jpg)

[未来层长墙正对实拍](future-wall-crop-side-20261202.jpg)

### NOW 层破旧石砖

使用用户提供的破旧石砖图，保留剥落的浅色嵌片、苔缝和金蓝残纹。运行图为 1024 × 1024，四边做 24 像素窄带混合，相对边缘像素逐一比对一致。前庭与迷宫通道通过既有 `now_stone_floor.png` 入口加载。

Debug APK 构建成功。PICO Emulator 6.2.1（`emulator-5554`）在用户 14 首关通过 F7 回到 NOW，确认站在入口可见新地砖，入口内外均显示同一纹理。真机显示待验证。

![NOW 层破旧石砖的模拟器实拍](now-weathered-floor-20261202.jpg)

### NOW 层古石墙贴片

主墙和前庭围墙使用用户提供的竖版苔藓古砖。运行图保留 3:4 比例，略提亮中间调。墙窄时裁切，长墙横向重复，低围墙按同一比例取中段。入口藤蔓版复用古砖底图并校正纵向纹理坐标。

最终 Debug APK 构建与 9 项纹理比例、水波和输入单测通过。PICO Emulator 6.2.1（`emulator-5554`）在用户 14 首关完成入口正视及直视左墙的检查，并验证双向切层。F6 切到 FUTURE 的单次回执为 2094 ms，F7 回到 NOW 为 2653 ms。真机待验证。

![NOW 层古墙与破旧石砖实拍](now-ancient-wall-20261202.jpg)

### FUTURE 层金蓝竖版贴片

采用用户提供的 1536 × 2048 象牙白金蓝贴片。全幅缩至 768 × 1024，四边做 24 像素窄带混合。两层统一使用 3:4 墙贴取样，窄墙裁切，长墙横向平铺，各渲染分段按墙上的位置连续取样。

Debug APK 与 9 项纹理比例、水波和输入单测通过。PICO Emulator 6.2.1（`emulator-5554`）在用户 14 首关从 NOW 切到 FUTURE，F6 单次回执为 2100 ms。入口正视和右侧围墙近照确认新纹样显示。真机待验证。

![FUTURE 层竖版墙面实拍](future-wall-portrait-20261202.jpg)

### FUTURE 层珍珠白引导线

入口地面两段引导线使用接近未来墙板的暖珍珠白 `#DBD9D1`，每侧留 8 毫米暖灰细边，贴近地砖表面。入口门框颜色单独配置。

Debug APK 与 9 项相关单测通过。在 PICO Emulator 6.2.1 的用户 14 首关切到 FUTURE，从入口平视和向下 28° 检查地砖上的引导线。真机待验证。

![FUTURE 层珍珠白引导线实拍](future-pearl-guide-20261202.jpg)
