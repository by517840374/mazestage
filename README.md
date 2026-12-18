# MazeStage · 双时空迷宫

在同一座遗迹中切换现在与未来。穿过一堵在未来才消失的墙，在未来读懂碑文，回到现在探索新开的支路。找到记忆钥匙，重排通道，抵达出口。

## 第一次游玩

1. 打开「迷宫档案」，点击「探险记录 · 新窗口」。两个窗口可同时查看，选中关卡后记录窗口会显示本局地图和目标。
2. 选「首次体验 · 有引导」→「从入口进入」。固定地图 A37E23 支持反复试玩，进场后两个窗口自动收起。用左摇杆移动，或展开「移动与设置」点「前进一步」。[手柄教程与按键图](docs/controller-guide.md) · [手势操作指南](docs/gesture-guide.md)
3. 在蓝墙前切到未来，通过后沿提示转向。遇到橙墙时切回现在。踩下 P1 后，在中央踏板 P2 处切到未来，读碑开启现在的支路。拿到钥匙后回到 P2 站稳，等待通路重排。
4. 踩下 P3，走到出口，在结算页回顾双时空路线。想保留进度并获得记忆碎片，选「新建档案」。想尝试新图，选「随机挑战」。

项目基于 PICO Spatial SDK 6.2.8。现在与未来共用同一张地图，切换时保留位置、朝向和机关进度。核心流程为 P1 → 钥匙 → P2 → P3 → 出口，读碑与紫星收集均可选。

## 探索版 · 第 7 版生成器

参见[本版验收清单和后续路线图](docs/exploration-roadmap.md)。入口地标、机关道具、双层墙地材质和双层音效已接入。绕圈提示、断桥机关、难度分级、每日同图列为后续计划。

- 原档案按布局快照续玩，不重排旧图。新档案、下一关和「随机挑战」使用新生成器。随机挑战不写档案、奖励或图鉴，避开已有存档的地图和本次运行最近 32 张挑战图，允许主动重玩。
- 新图至少有 27 个三岔及以上路口，静态最短解至少 36 步。路口按两层合并后的图计算，并非所有方向同时开放。浅绿色地标记录已探索的普通路口。
- 入口、钥匙、P3 三个区域的支路各有一颗紫星。两层共用收集进度，从已访问格子恢复。通关得一枚碎片，集齐紫星再加一枚，不重复发放。旧版存档没有紫星时按原奖励结算。
- 「控制设置」可关闭远雾。4.5 米和 8 米的深度测试透明球壳模拟轻雾，不写深度，不修改碰撞和可达性。不是物理体积雾。
- 双层墙地贴图按 A01–A06 概念稿统一为青瓷青铜与珍珠银白两套材质。P1、P2、P3 踏板、记忆钥匙、时空碎片、跨时空提示碑和终点传送装置都使用同一套色板。生成与替换流程见 [Tripo 资产管线](.agents/skills/tripo-asset-pipeline/SKILL.md)。

## Git 与快速开始

本目录就是可独立迁移的 Git 工程根，已初始化 Git 仓库。源码、Gradle Wrapper、PICO 配置说明、迷宫设计文档和可复用素材应提交；本机 SDK 路径、构建产物、IDE 缓存、日志、APK、keystore 和环境变量不会提交。对应规则见 [.gitignore](.gitignore)。

```powershell
# 新电脑：先安装 JDK 21、Android SDK Platform 35、PICO CLI 0.7.x
Set-Location <MazeStage>
$env:JAVA_HOME = '<JDK 21 安装目录>'
# 按本机 SDK 路径创建 local.properties（该文件已被忽略）
@"
sdk.dir=<Android SDK 目录>
spatial.tools.dir=<PICO SDK 目录>
"@ | Set-Content local.properties

.\gradlew.bat testDebugUnitTest assembleDebug
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。需要模拟器时，使用 PICO Emulator 6.2.1（不要使用与 Spatial SDK 6.2 不兼容的 6.1 镜像），然后执行：

```powershell
pico-cli device list
$DeviceId = '<device list 返回的设备编号>'
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device $DeviceId --replace
pico-cli app launch com.example.mazestage --device $DeviceId
```

不要把 `local.properties`、`app/build/`、`.gradle/`、`.kotlin/` 或发布 keystore 复制进仓库。完整换机步骤见 [迁移指南](docs/porting.md)。

## 工程位置与迁移

本机工程根目录：`C:\Users\baita\Documents\Codex\2026-11-19\https-developer-cn-picoxr-com-document\outputs\MazeStage`。含 `settings.gradle.kts`、`gradlew.bat`、`app/` 的目录就是工程根；迁移到其他电脑时可以放在任意目录，不需要保留这段绝对路径。完整复制清单、新电脑的 `local.properties` 和环境配置见 [迁移指南](docs/porting.md)。

## 当前验证

2026-12-01 最新运行时修复的提交、四次切层计时、通关复测与后续事项见 [运行时修复交接](docs/handoff-20261201-runtime.md)。以下为各阶段的验证记录。

- 2026-11-24：配置 Windows 用户级 JDK 21（Temurin 21.0.13），`testDebugUnitTest assembleDebug` 构建成功；APK 已安装并启动到 `emulator-5554`。通过 PICO CLI Accessibility 进入新用户首关、切换 NOW/FUTURE、保存返回档案并重新进入，空间 FOV 截图已确认入口石门、洁净科技墙和未来青绿色墙体可见；证据见 `evidence/session-entry-spatial.png`、`evidence/session-future-spatial.png` 和 `evidence/session-future-controller-mode.png`。未进入关卡时的全黑截图是模拟器没有唤醒空间层，不代表应用渲染黑屏。模拟器手柄模式已激活，但 SDK 日志报告 `ControllerTrackingProvider: controller tracking provider start failed`，因此左摇杆端到端移动仍待修复/真机验证。
- 在「控制设置」里可以静音，或分别调整环境声和音效。默认环境为「轻」，音效为「标准」。设为「环境：关」可单独保留机关、收集和脚步声。详见[音效设计与来源](docs/audio-design-plan.md)。
- 2026-11-24（晚间对照）：在 `YujianFlight_61`（PICO Emulator 6.1.0）上重复安装、启动、创建新用户、进入入口并切换 NOW/FUTURE；空间 FOV 有效，证据见 `evidence/simulator-yujian-future-20261124-r1.png`。该 AVD 同样报告 `SPR-ControllerServiceAPI: initialize failed`，没有产生 `player_moved`/机关/出口事件；因此问题属于当前两套 AVD 的虚拟控制器服务能力，不是 6.2 单一镜像或迷宫碰撞逻辑。测试后已恢复 `MazeStage_62`。
- 2026-11-25：排查 PICO Emulator 6.2.1 启动后回到卧室的问题。应用实际创建了 `YourStage`（`stageStyle=3`、`immersion=100`），但同时构建 NOW/FUTURE 两套完整渲染实体会触发模拟器低内存回收（约 166 MB RSS、低 swap），并造成主线程跳帧。`MazeScene` 现改为只在首帧创建 NOW，首次切换到 FUTURE 时再创建未来层；可选 4.4 MB GLB 入口装饰暂不在首帧加载，先保留程序化石门。重启 AVD 后进程可稳定存活，日志持续出现 `RenderWatchdog focus=com.example.mazestage`；空间截图仍受模拟器 FOV 预览限制，不能据此判定渲染黑屏。
- 2026-11-25（资源生命周期补强）：层切换不再长期保留另一层的 disabled 实体。`MazeScene` 现在在切层时销毁旧层视觉树（`destroy(true)`），再通过对应工厂重建目标层；NOW/FUTURE 的布局、checkpoint、机关状态仍由 `MazeSession` 保存，因此不会丢失进度。这样切换后的常驻视觉内存保持单层规模，代价是切回另一层需要重新创建一次视觉实体。
- 2026-12-01（路线与切层观测优化）：`MazeSession` 新增运行时决策统计，记录实际遇到的静态路口、动态重组和层切换；日志会输出 `decision_summary`，用于与生成器的 30–50 次设计预算对照。层视觉重建会记录耗时，重复的 A 键切层请求在重建期间会被忽略。该轮未改变地图算法、存档格式或核心 T0–T4 规则。
- 2026-12-01（模拟器连续切层复测）：新 APK 安装到 `MazeStage_62 / emulator-5554` 后完成 `NOW → FUTURE → NOW → FUTURE → NOW`；四次切换均报告 `resident_layers=1`，进程保持运行，未发现 ANR、lowmemorykiller 或进程死亡。FUTURE/NOW 视觉树构建耗时约 5–7 秒，内存峰值方案有效但切层卡顿仍需下一轮分批建实体/遮罩优化；证据见 `evidence/layer-toggle-test-20261201.md`。
- 2026-12-01（懒加载实体优化复测）：路线标记、动态封墙、跨层提示/效果墙改为首次需要时才创建，天空、地面、墙体和核心机关保持不变。新 APK 完成相同 `NOW → FUTURE → NOW → FUTURE → NOW` 流程，四次切换耗时 `4615/4241/4392/4370 ms`，均为 `resident_layers=1`，进程仍存活；证据见 `evidence/layer-toggle-lazy-entities-20261201.md`。切层仍需后续分批创建或遮罩优化。
- 2026-12-01（最终构建冒烟）：收口跨层懒加载条件后重新构建、安装，最新 APK 的 Debug 回放再次完成 `P1 → K → P2 → P3 → EXIT`，显示通关印章与记忆碎片；日志确认两条跨层链接激活、`exit_reached` 和 `debug_replay_completed`。同一证据文件已追加最终构建记录。
- 2026-12-01（分批切层）：目标层先挂载壳体，再分批创建地面/天花板/墙体；HMD tracking 期间不会看到空的 active 场景，UI/控制器均有切换中保护。批次通常约 60–200 ms，`resident_layers=1`；总 `build_ms` 仍包含纹理加载，完整证据见 `evidence/layer-toggle-batched-20261201.md`。
- 2026-12-01（共享纹理缓存/延迟预热）：`MazeScene` 以场景生命周期持有 `MazeTextureCache`，NOW/FUTURE 重建复用天空、墙体和地面 `TextureResource`；旧层销毁不会关闭缓存，整个 MazeRuntime 退出时由 `MazeScene.dispose()` 统一释放。进入场景 500 ms 后按资源逐个 `yield()` 预热 FUTURE 主题，首帧不增加 FUTURE 实体树。日志会输出 `texture_cache_miss`（首次加载）与 `texture_prewarm`，用于和后续切层的 `layer_visual_ready` 对照。最新 APK 已重新构建并安装到 `MazeStage_62 / emulator-5554`；应用进程确认存活。

- PICO CLI 0.7.0，PICO Emulator 6.2.1（AVD：`MazeStage_62`）。
- 2026-11-23：`testDebugUnitTest assembleDebug` 成功；生成器 256 个种子通过逐状态校验，新增入口与机关门碰撞测试通过。新 APK 已在 `emulator-5554` 安装启动，进程存活。
- 新版在模拟器中已通过公开可访问性操作创建三个新档案、进入各自首关，并确认老用户重新选择后仍返回原关。`evidence/procedural-entry.png` 与 `evidence/procedural-entry-ancient.png` 分别显示高科技和古青墙面、右前入口；`evidence/procedural-entry-left.png` 显示左前入口。门框与引导线可见。档案/入口按钮在可访问性树中可见，档案面板本身不进入空间 FOV 截图。
- `evidence/memory-hub-empty.png` 显示空态空间中枢；其碎片随实际通关数点亮。结算后的空间地图和点亮态仍需完成关卡后拍摄。
- 2026-11-24：Debug 回放已在 `MazeStage_62 / emulator-5554` 走通新版生成关的 P1→K→P2→P3→出口，进入结算页并显示通关印章、记忆碎片和路线回顾；证据见 `evidence/debug-route-replay-20261124.md`。
- 新布局已在模拟器从 T0 走通 P1→K→P2→P3→出口。后半程保存在[迷宫路线日志](evidence/maze-v2-route.log)，其中有 P2/P3 状态变化和 `exit_reached`；前半程 P1/K 记录在收集文件前被模拟器 logcat 环形缓冲区覆盖。旧布局的[完整路线日志](evidence/maze-five-room-route.log)只用于状态机历史参考。
- 2026-11-24：新生成器候选扩大到约 37–50 个单元，并为新图携带 4–8 个经过逐状态可达性检查的远程重组闭路；生成器额外拒绝低于 30 次判断或最短解低于 28 步的候选，动态闭路状态写入 checkpoint。该版本已通过 256 个种子布局单测和动态碰撞单测，但尚未在模拟器手柄/真机上完成长局体验验证。
- 新布局的[起点转角](evidence/maze-v2-start.png)和[C 区转角](evidence/maze-v2-c-view.png)截图显示内墙遮挡视线。[旧版画面](evidence/maze-initial.png)仅供材质参考。
- Rings CLI 生成的[古青藤蔓墙](evidence/maze-textured-ancient.png)和[高科技墙](evidence/maze-textured-tech.png)均已在 6.2.1 模拟器中显示；当前墙面按地图边界生成，并把长墙分段以控制贴图拉伸。天空球已恢复，用于 Full Stage 的虚拟背景；系统安全透视出现时仍由 PICO 系统接管。

PICO Emulator 6.1.0 与此工程的 SDK 6.2.8 不兼容。旧镜像缺少 `SpatialContainerInfo.passThroughDim` 字段，导致 Stage 注册失败，并进一步出现 `Stage(YourStage) not registered`。使用 6.2.1 镜像后，原始空模板即可启动。

## 构建与调试

先将 `JAVA_HOME` 指向本机 JDK 21，并在工程根目录执行。若尚未创建 `MazeStage_62` AVD，先按[迁移指南](docs/porting.md)创建。`$DeviceId` 以模拟器启动后 `pico-cli device list` 返回的设备编号为准：

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
pico-cli emulator start --avd MazeStage_62 --version 6.2.1
pico-cli device list
$DeviceId = 'emulator-5554' # 换成当前电脑返回的设备编号
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device $DeviceId --replace
pico-cli app launch com.example.mazestage --device $DeviceId
pico-cli app logcat --device $DeviceId --tag MazeStage
```

先在档案页选老用户或创建新用户，再在迷宫外约 5 米的观察区辨认左/右入口；沿门楣和地面引导线进入 S。老用户可从观察区继续，也可选择上次安全位置。左摇杆沿头显朝向平移，现实中的小幅走动也会折算到虚拟玩家位置；左手柄 X 键重置本关到 T0/入口，Y 键切换 1.35/0.75 m/s 并保存。`MazeGenerator.kt` 和 `MazeLayout.kt` 定义并验证关卡，`MazeWorldGeometry.kt` 计算碰撞与可见墙体，`MazeScene.kt` 构建场景，`MazeModel.kt` 定义 T0–T4，`MazeSession.kt` 驱动机关与路线，`MazeProgressStore.kt` 保存各用户布局和奖励，`HomeStage.kt` 连接档案、入口、游戏、结算与图鉴。

Debug APK 还提供一条仅用于模拟器验收的“Debug 回放 P1→K→P2→P3→出口”，它按实际碰撞图注入小位移，验证完整机关链而不绕过状态机。手柄与手势均通过同一套移动和碰撞逻辑。完整说明、命令和 2026-11-24 复测结果见 [Debug 路线回放](docs/debug-route-replay.md)。

当前内测包：`app/build/outputs/apk/debug/app-debug.apk`（已通过 APK v2 签名校验，可用于开启开发者模式的模拟器/头显）。`app/build/outputs/apk/release/app-release-unsigned.apk` 是未签名产物，不能直接安装；正式发布前必须使用发布 keystore 重新签名，不能把该文件复制到头显安装。

共享纹理缓存的专项记录见 [共享纹理缓存验证](evidence/shared-texture-cache-20261201.md)。

### 进入迷宫与查看帮助

档案页、入口和关内都能打开「手势与操作说明」。默认显示「手势玩法」，可切换到「手势没反应」「路线与存档」和「手柄操作」。[查看完整指南](docs/gesture-guide.md)

**删除存档**　在「迷宫档案」点对应用户右侧的「删除存档」，核对用户名和关卡后点「确认删除」。该用户的地图、进度、路线、图鉴和碎片将永久删除。确认前点「取消」可以返回。详见 [删除存档](docs/gesture-guide.md#删除存档)。

「迷宫档案」和「准备出发」都在共享空间的平面窗口中，均显示当前控制方式和「控制设置」。点「从入口进入」或「继续上次安全位置」才打开沉浸式场景，进场即可操作。关内在视野下方的操作栏点「保存并返回档案」回到档案窗口。

### 真机手势操作

- **转向**：右手拇指捏食指约 0.25 秒，左右移动超过 3 厘米。默认分段转向 30°，回中再拨或松开重捏；可在控制设置改为平滑转向，最大每秒 60°。可以同时用左手前进，轻捏依然点击菜单。
- **切层**：右手拇指捏中指，保持食指伸开。如果所在位置在目标时间层内是墙，先走出门框再切换。前庭、墙边和门口采用 0.42 米的水平头部避让距离。

在头显系统中启用手部追踪。在「控制设置」点「开启手势」，首次使用时允许手部追踪权限。控制方式保存在本机，与档案独立。授权不等于正在追踪，只有进入沉浸关卡后才开始读取手部数据。将左手放在视野内，先张开手指。

- 左手拇指和食指捏住约四分之一秒，沿头部朝向逐渐加速，松开即停止。点「慢速」可降低速度。
- 右手食指伸开，拇指与中指捏住约 0.35 秒，切换现在和未来。松开后才能再次触发。右手拇指和食指用于点击菜单。
- 切层、打开设置或帮助、失焦或手部追踪中断后，先松开再捏合。「控制设置」→「仅用手柄或按钮」可停用游戏手势。即使未授权，也可以点「前进一步」沿头朝向试走一小步。

### 模拟器键盘验证

Debug 版进入关卡后，↑↓←→ 按视线方向移动虚拟角色，支持长按和斜向移动。方向键与左摇杆使用相同的碰撞、机关和移动速度。F6 在 NOW / FUTURE 间切换，F7 重置本关并回到 NOW 入口。切层、重置、回放和窗口失焦会清除已按住的方向键。

如果模拟器窗口拦截了电脑键盘的功能键，在工程根目录运行：

```powershell
.\tools\maze-input.ps1 SwitchLayer -Device emulator-5554
.\tools\maze-input.ps1 Reset -Device emulator-5554
.\tools\maze-input.ps1 MoveForward -Device emulator-5554 -DurationMs 800
```

脚本发送 F6 或 F7 后等待应用回执。成功输出包含 `source=keyboard`、`applied=true` 和目标 `layer`。移动命令还支持 `MoveBack`、`MoveLeft` 和 `MoveRight`，通过 Android 发送按住方向键的事件。当前档案的碰撞和状态决定角色能否移动。

场景构建耗时、Android 跳帧日志和复测命令见 [键盘切层与重置延迟](evidence/keyboard-switch-latency-20261201.md)。

切层与跨层重置使用 360° 水波式过渡。目标层从玩家落点由近到远显形，已经扫过的墙和地面保持可见。见 [水波式显形复测](evidence/layer-ripple-transition-20261201.md)。

### 模拟器里出现卧室画面

若窗口全黑且设备查不到应用进程，可用 `pico-cli log --device emulator-5554 --regex 'Kill self because of LowMemory'` 检查 Spatial 运行时日志。此故障曾在 AVD 只剩约 200 MB 可用内存时出现，重启同一个 AVD 后恢复。现版档案页可用空间 FOV 截图检查窗口。 [历史黑屏与方向键复测](evidence/keyboard-movement-20261202.md)

PICO Emulator 的 W/A/S/D 当前用于平移模拟头显，**不是本应用的摇杆行走**。按它们走出初始位置约 0.5 米时，PICO Spatial 安全模式会逐渐显示模拟的真实房间；约 1 米时透视已很明显，1.5 米时完全透视。此时应用进程仍在运行，不是跳转到卧室 Demo。2026-11-23 在 `emulator-5554` 实测 0.4 米正常、0.6 米开始出现卧室、1 米卧室占据视野，日志同时出现 `safeGuardEnabled=true`。

测试迷宫时，先在模拟器中将头显位置重置到初始中心，再切到**手柄交互模式**，用模拟器的**左手柄摇杆**推动玩家；若模拟器提供键盘到左摇杆的映射，也可在其手柄按键模式里设置后使用。鼠标可用于转头观察。不要用 W/A/S/D 平移头显来走完整张迷宫。真机同样用左摇杆行走，身体只在安全范围内小幅调整。左摇杆已由 `ControllerTrackingProvider` 接入 `MazeSession.onTracking`；本轮已确认手柄模式视觉状态和跨层 UI/存档链路，但因 provider 启动失败尚未完成左摇杆长局复测，详见 `evidence/simulator-test-20261124.md`。

依据：PICO SDK 6.2 自带文档 `spatial-design_security-protection.md`（Spatial safe mode）和 `spatial-toolkit_pico-emulator_what-is-pico-emulator.md`（手柄按键模式）；换机后可在该机安装的 SDK 文档目录查阅。

## 两层环境材质

`MazeLayerTheme` 按时间层配置画面。NOW 使用青绿色古石、灰绿石板、入口藤蔓和炭青天幕。FUTURE 使用象牙白金蓝嵌纹墙面和地砖，搭配雾紫天幕。前庭与迷宫内部共用地板材质，在门槛处拼接。出生区的 2.4 米石墙沿左右和后方移动边界围合并遮挡墙外地面，前端收至门柱，保留原门洞。首次进关和 360° 水波重建共用这些表面。

源图、运行纹理和重建方法见 [材质说明](art/materials/README.md)。验证见 [两层视觉与入口前庭](evidence/layer-visual-forecourt-20261201.md)。

### 墙体高度实验

墙体高度已从场景代码中抽成 `MazeHeightProfile`，不改变网格、碰撞、机关触发区或 NOW/FUTURE 拓扑。当前三个档位为：`BASELINE` 3.2 m、`MONUMENTAL` 4.6 m、`PERIMETER` 6.0 m；`MazeHeightProfile.DEFAULT` 当前设为 `MONUMENTAL`，用于第一轮宏伟感验证。墙体、入口门楣、动态封路墙、升降门和顶部视觉边界会同步使用该档位，避免门墙出现高度不一致。

要切换实验档位，修改 `MazeHeightProfile.DEFAULT` 后重新构建即可。6.0 m 档是高墙压力测试，不建议直接作为最终全图高度；真机确认视野遮挡、天空可见度、舒适度和性能后，再决定是否把高墙只用于外围与英雄地标。

天空球继续使用双面 Unlit 材质，两个天空以原 `celadon_memory_sky.png` 为源图分别调色。场景根保留当前时间层的天空实体。P1、P2、P3 踏板按时间层显示青铜石盘或银白能量环，中央的金色菱形标识机关。迷宫路线见 [行动路径方案](docs/maze-path-design.md)。

入口前庭会随时间层变化。NOW 放置古代守护者和半毁石像，FUTURE 放置银白守护者与完整相位门。守护者使用 Tripo 生成的待机动画。模型在场景纹理预热后异步加载，相位门挂载成功后隐藏备用门框。

关内的四个机关道具同样来自 Tripo。记忆钥匙挂在 K 触发格，时空碎片替代三颗程序化紫星，跨时空提示碑立在 FUTURE 层的两处跨层提示格，终点传送装置放在 EXIT 触发格。钥匙和终点装置贴墙摆放，格子中心留给玩家。`MazeTriggerProps` 与入口模型一样由场景持有，切层时重新挂载，GLB 缺失时回落到程序化占位体。

入口模型和机关道具都只负责显示。门洞、机关触发和通行范围由迷宫几何决定。色板、面数预算、GLB 后处理和验证流程见 [Tripo 资产管线](.agents/skills/tripo-asset-pipeline/SKILL.md)，模型来源、移动端处理和历史石门记录见 [Tripo 接入说明](docs/next-session-and-tripo-integration.md)。

## 种子关卡实现

[“无限流”设计](docs/procedural-maze-plan.md)已接入原型：生成器改变走廊、环路、死路与机关单元，每张图通过逐状态可达性校验。**新用户首次进入获得自己的地图；老用户回来继续自己未完成的地图与稳定机关状态；通关确认后才生成下一关。**按用户保存种子、完整布局快照、进度与最近安全单元。新图会避开本机用户已用过的迷宫内部布局；跨设备严格不重复仍需服务端协调。

每张生成关在迷宫外设置[入口观察区](docs/procedural-maze-plan.md#入口观察区先看见迷宫再进入)：虚拟观察点与门洞约 5.15 米，门洞在左前或右前。首次有效头显追踪时，整张场景按玩家水平朝向对齐，摇杆与真实走动位移转换到同一迷宫局部坐标；场景与水平碰撞共用入口通道。老用户可回到保存的安全单元；传送淡入淡出尚未实现，初始朝向仍需真机检验。

## 通关回报方案

[通关回报与长期进度设计](docs/completion-progression-design.md)的存档闭环已接入：到 E 后保存单元路线，结算页可逐步回看字符迷你地图和空间缩小地图；每关一枚由布局哈希标识的印章与一到两枚记忆碎片，按用户关卡幂等发放。图鉴可回看，六块空间中枢碎片按累计通关数逐块出现，确认后生成下一关。空间路线图和中枢原型已编译，中枢空态已在模拟器显示；抵达 E 时，迷宫内会按玩家实际走过的单元回亮低矮导光标记约 1.8 秒，再进入结算页。新版完整通关态仍需在模拟器手柄或真机上端到端复测。

## 下一步

下一轮重点是验证“进入下一关”后的新拓扑、路线回亮可读性，并在真机上复测移动舒适度与性能。当前碰撞仍是水平灰盒约束，尚无完整 3D 胶囊物理或应用内主题切换。已生成 `.pico/accessibility/contract.json`，项目与运行审计均为零错误，但合同目前没有 3D 可操作实体，只覆盖原生 Compose 控件的运行树。

出发页显示关卡类型和时空墙提示。静态路口数与动态重组的加权和只是设计预算，不等于玩家真正面对的选择次数。见 [方案文档](docs/decision-depth-design.md)。通关后自动回到平面结算页，点「进入下一关」继续游玩，或主动打开「查看空间全图」并通过随头显显示的按钮返回结算。

双层“现在 / 未来”方案见 [双层迷宫设计](docs/dual-layer-maze-design.md)。该方案先采用逻辑双层、单层近场激活；制作阶段可把未来层放在 `Z=-900`，运行时不移动真实头显。

当前双层核心实现和待评审边界见 [双层核心架构评审稿](docs/dual-layer-core-architecture.md)。

实现前的状态机和对接预演见 [双层逻辑预演](docs/dual-layer-logic-rehearsal.md)。其中场景 A–H、跨层 BFS、层切换安全落点、并发保护和旧存档恢复是进入代码实现前的门槛。

新关卡使用 generatorVersion=6，快照的 timePassages 字段记录限时通路及开放层。生成验证拒绝任一单层能独自走到 P1 的地图，并以双层图验证出口可达。时空墙不与机关门或动态封路重叠。没有该字段的旧快照继续按原算法生成独立未来地图，以逻辑房间映射切层位置，不重写存档。

动态重组也已纳入产品图：`R1 → R2 → ...` 按顺序推进，每次封路前重新检查当前目标可达，并与两条跨层效果组合验证。

下班后继续执行的验证清单、模拟器阻塞点和 Tripo3D 模型接入评估见 [下一次继续与 Tripo3D 接入记录](docs/next-session-and-tripo-integration.md)。
