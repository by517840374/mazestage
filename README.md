# MazeStage 灰盒原型

这是一个 PICO Spatial SDK 6.2.8 的第一人称空间迷宫原型。新用户创建档案时生成自己的 37–50 格迷宫，并保证每关 30–50 次有效路线判断；老用户回来读取原布局和稳定机关状态，通关确认后才换下一张图。每关保持 P1→K→P2→P3→出口及 T0–T4 规则。原固定 23 格图保留作旧存档迁移基准，[固定图俯视布局](docs/maze-layout-v2.svg)不代表所有生成关。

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
- 音效方案已保存到 `docs/audio-design-plan.md`：NOW/FUTURE 双环境、机关与远程重组提示、虚拟脚步、通关奖励、事件驱动架构，以及 AI 生成与授权音效库的混合制作策略。当前仅保存设计，尚未接入播放层。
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

Debug APK 还提供一条仅用于模拟器验收的“Debug 回放 P1→K→P2→P3→出口”，它按实际碰撞图注入小位移，验证完整机关链而不绕过状态机；正式版本仍只使用 `ControllerTrackingProvider`。完整说明、命令和 2026-11-24 复测结果见 [Debug 路线回放](docs/debug-route-replay.md)。

当前内测包：`app/build/outputs/apk/debug/app-debug.apk`（已通过 APK v2 签名校验，可用于开启开发者模式的模拟器/头显）。`app/build/outputs/apk/release/app-release-unsigned.apk` 是未签名产物，不能直接安装；正式发布前必须使用发布 keystore 重新签名，不能把该文件复制到头显安装。

共享纹理缓存的专项记录见 [共享纹理缓存验证](evidence/shared-texture-cache-20261201.md)。

### 模拟器键盘验证

重装并启动后，迷宫档案页只显示菜单。此时 3D 空间视野可能全黑。选档并按「从入口进入」后，才会加载天空和迷宫墙体。

Debug 版进入关卡后，F6 在 NOW / FUTURE 间切换，F7 重置本关并回到 NOW 入口。键盘事件由 `LaunchActivity` 转交给当前关卡，键盘、HUD 和手柄共用同一套游戏命令。长按只派发一次。

如果模拟器窗口拦截了电脑键盘的功能键，在工程根目录运行：

```powershell
.\tools\maze-input.ps1 SwitchLayer -Device emulator-5554
.\tools\maze-input.ps1 Reset -Device emulator-5554
```

脚本向 Android 发送 F6 或 F7，并等待应用回报实际执行结果。成功输出包含 `source=keyboard`、`applied=true` 和目标 `layer`。在说明页、切层执行中，或到达不允许切层的位置时，命令可能被拒绝。

场景构建耗时、Android 跳帧日志和复测命令见 [键盘切层与重置延迟](evidence/keyboard-switch-latency-20261201.md)。

切层与跨层重置使用 360° 水波式过渡。目标层从玩家落点由近到远显形，已经扫过的墙和地面保持可见。见 [水波式显形复测](evidence/layer-ripple-transition-20261201.md)。

### 模拟器里出现卧室画面

PICO Emulator 的 W/A/S/D 当前用于平移模拟头显，**不是本应用的摇杆行走**。按它们走出初始位置约 0.5 米时，PICO Spatial 安全模式会逐渐显示模拟的真实房间；约 1 米时透视已很明显，1.5 米时完全透视。此时应用进程仍在运行，不是跳转到卧室 Demo。2026-11-23 在 `emulator-5554` 实测 0.4 米正常、0.6 米开始出现卧室、1 米卧室占据视野，日志同时出现 `safeGuardEnabled=true`。

测试迷宫时，先在模拟器中将头显位置重置到初始中心，再切到**手柄交互模式**，用模拟器的**左手柄摇杆**推动玩家；若模拟器提供键盘到左摇杆的映射，也可在其手柄按键模式里设置后使用。鼠标可用于转头观察。不要用 W/A/S/D 平移头显来走完整张迷宫。真机同样用左摇杆行走，身体只在安全范围内小幅调整。左摇杆已由 `ControllerTrackingProvider` 接入 `MazeSession.onTracking`；本轮已确认手柄模式视觉状态和跨层 UI/存档链路，但因 provider 启动失败尚未完成左摇杆长局复测，详见 `evidence/simulator-test-20261124.md`。

依据：PICO SDK 6.2 自带文档 `spatial-design_security-protection.md`（Spatial safe mode）和 `spatial-toolkit_pico-emulator_what-is-pico-emulator.md`（手柄按键模式）；换机后可在该机安装的 SDK 文档目录查阅。

## 更换墙体主题

`MazeWallTheme.forLayout` 根据关卡种子稳定选择“青藤古墙”或“洁净科技”；旧固定图始终使用古青主题。墙面和地面各有一套边缘连续的 1024×1024 PNG，位于 `app/src/main/assets/textures/`：`ancient_celadon_wall_tile.png` + `ancient_celadon_floor_tile.png`，以及 `clean_tech_wall_tile.png` + `clean_tech_floor_tile.png`。地板按约 2 米宽度分段铺贴，避免整条走廊被拉伸成一张图；入口观察区也使用对应地板材质。Rings 原图、生成输入和拼接预览保存在 `art/materials/`。调整 `MazeWallTheme` 的贴图路径或选择规则后重新构建 APK 即可更换主题。

### 墙体高度实验

墙体高度已从场景代码中抽成 `MazeHeightProfile`，不改变网格、碰撞、机关触发区或 NOW/FUTURE 拓扑。当前三个档位为：`BASELINE` 3.2 m、`MONUMENTAL` 4.6 m、`PERIMETER` 6.0 m；`MazeHeightProfile.DEFAULT` 当前设为 `MONUMENTAL`，用于第一轮宏伟感验证。墙体、入口门楣、动态封路墙、升降门和顶部视觉边界会同步使用该档位，避免门墙出现高度不一致。

要切换实验档位，修改 `MazeHeightProfile.DEFAULT` 后重新构建即可。6.0 m 档是高墙压力测试，不建议直接作为最终全图高度；真机确认视野遮挡、天空可见度、舒适度和性能后，再决定是否把高墙只用于外围与英雄地标。

天空球、地板和墙体只影响视觉，不改变碰撞、触发体或可达路径。天空球现在使用 Rings CLI `gpt-image-2-6-openai` 生成的古青玉色云层贴图 `app/src/main/assets/textures/celadon_memory_sky.png`，由 `MazeScene.addSkySphere` 以双面 Unlit 材质加载；生成输入、任务结果和可移植副本在 `art/generated/gpt-image-2-6-sky-payload.json`、`art/generated/celadon_memory_sky_gpt26.png`。验证截图见 `evidence/sky-celadon-now-20261124.png` 与 `evidence/sky-celadon-future-20261124.png`。迷宫地板下还有环境地面兜底，避免不同渲染器或视角下露出黑色清屏；金色踏板、升门和绿色出口标记仍由独立材质表达。环境与雾效分阶段方案见 [环境视觉与雾效方案](docs/environment-visual-plan.md)，迷宫路线见 [行动路径方案](docs/maze-path-design.md)。当前还没有应用内的实时主题切换按钮。

Tripo3D Demo 资产先采用 H 系列 `v3.1-20260211` + `smart_low_poly` 的低成本方案；H 标准贴图约 20 credits，智能低模附加 10 credits。首个做旧藤蔓门已生成到 `art/generated/tripo/now_vine_gate_h_weathered.glb`，只作为视觉装饰候选，暂不接管入口碰撞。P2 资产成本约 110 credits，留到最终确认的关键英雄资产；预算和生成记录见 [Tripo 接入评估](docs/next-session-and-tripo-integration.md)。

当前 Demo 已将该 H 资产复制到 `app/src/main/assets/models/now_vine_gate_h_weathered.glb`。由于 PICO Emulator x86 在首帧解析 4.4 MB GLB 容易触发 ANR/内存回收，当前代码暂不自动加载它，NOW 入口仍显示程序化石门；待接入真正的异步资源管线后再恢复加载。FUTURE 暂不复用 NOW 石门，继续使用程序化蓝紫门框，等待 `future_phase_gate_p2.glb`。资产只负责视觉装饰，不参与碰撞或路线计算；后续用同名 GLB 替换即可迭代外观。由于模型源尺寸约 `1.299 × 2.500 × 2.505 m` 且纵深偏厚，当前保持原比例并避开入口通道，不直接替代程序化碰撞门。

## 种子关卡实现

[“无限流”设计](docs/procedural-maze-plan.md)已接入原型：生成器改变走廊、环路、死路与机关单元，每张图通过逐状态可达性校验。**新用户首次进入获得自己的地图；老用户回来继续自己未完成的地图与稳定机关状态；通关确认后才生成下一关。**按用户保存种子、完整布局快照、进度与最近安全单元。新图会避开本机用户已用过的迷宫内部布局；跨设备严格不重复仍需服务端协调。

每张生成关在迷宫外设置[入口观察区](docs/procedural-maze-plan.md#入口观察区先看见迷宫再进入)：虚拟观察点与门洞约 5.15 米，门洞在左前或右前。首次有效头显追踪时，整张场景按玩家水平朝向对齐，摇杆与真实走动位移转换到同一迷宫局部坐标；场景与水平碰撞共用入口通道。老用户可回到保存的安全单元；传送淡入淡出尚未实现，初始朝向仍需真机检验。

## 通关回报方案

[通关回报与长期进度设计](docs/completion-progression-design.md)的存档闭环已接入：到 E 后保存单元路线，结算页可逐步回看字符迷你地图和空间缩小地图；每关一枚由布局哈希标识的印章与一枚记忆碎片，按用户关卡幂等发放。图鉴可回看，六块空间中枢碎片按累计通关数逐块出现，确认后生成下一关。空间路线图和中枢原型已编译，中枢空态已在模拟器显示；抵达 E 时，迷宫内会按玩家实际走过的单元回亮低矮导光标记约 1.8 秒，再进入结算页。新版完整通关态仍需在模拟器手柄或真机上端到端复测。

## 下一步

下一轮重点是验证“进入下一关”后的新拓扑、路线回亮可读性，并在真机上复测移动舒适度与性能。当前碰撞仍是水平灰盒约束，尚无完整 3D 胶囊物理、音效或应用内主题切换。已生成 `.pico/accessibility/contract.json`，项目与运行审计均为零错误，但合同目前没有 3D 可操作实体，只覆盖原生 Compose 控件的运行树。

当前每张新关卡的入口页、游戏 HUD 和结算页都会显示有效路线判断、静态路口、远程重组和最短解步数。完整的“30–50 次决策深度方案”仍记录在 [方案文档](docs/decision-depth-design.md)；其中真机长局的实际行为次数、动态墙动画和性能仍需设备验证。旧 23 格存档继续按快照读取，不会被新生成器重写。

双层“现在 / 未来”方案见 [双层迷宫设计](docs/dual-layer-maze-design.md)。该方案先采用逻辑双层、单层近场激活；制作阶段可把未来层放在 `Z=-900`，运行时不移动真实头显。

当前双层核心实现和待评审边界见 [双层核心架构评审稿](docs/dual-layer-core-architecture.md)。

实现前的状态机和对接预演见 [双层逻辑预演](docs/dual-layer-logic-rehearsal.md)。其中场景 A–H、跨层 BFS、层切换安全落点、并发保护和旧存档恢复是进入代码实现前的门槛。

Phase B 的第一条垂直切片已接入：NOW/FUTURE 现在使用独立的 `MazeWorldGeometry`；未来层由同一用户关卡 seed 派生出确定性的不同拓扑，并按逻辑房间/安全节点映射切层落点。两层拥有独立墙体、地板、入口和碰撞坐标。右手柄 A 键切换时不会移动真实头显；动态重组使用稳定事件 ID，并兼容旧的 passage key 存档。当前已加入两条跨层链：NOW 的 P1/K 提交后分别激活 FUTURE 的 H/C 指引；发现 H/C 指引后，会分别解除 NOW 两条非核心支路的封锁，碰撞和墙体同步更新。核心门仍由 T0–T4 控制。新关卡使用 generatorVersion=4，旧版本存档保持旧行为。左手柄 X/Y 的重置和速度功能保持不变。生成阶段已加入双层产品图 BFS。

动态重组也已纳入产品图：`R1 → R2 → ...` 按顺序推进，每次封路前重新检查当前目标可达，并与两条跨层效果组合验证。

下班后继续执行的验证清单、模拟器阻塞点和 Tripo3D 模型接入评估见 [下一次继续与 Tripo3D 接入记录](docs/next-session-and-tripo-integration.md)。
