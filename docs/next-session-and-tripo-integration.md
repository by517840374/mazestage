# 下一次继续执行记录与 Tripo3D 接入评估

## 探索版状态（2026-12-17）

运行时使用 `MazeEntranceModels` 管理四个入口 GLB。NOW 加载 `C01-now` 和 `B05-ruin`，FUTURE 加载 `C02-future` 和 `B01-phase-gate`。模型按局复用，切层前从旧场景移除，波纹完成后挂到新场景。当前层守护者在游玩时循环待机，失焦、暂停和切出该层时暂停。相位门挂载成功后才隐藏备用门框。

守护者源模型、绑定和任务记录保存在 `art/generated/tripo/guardian/`。两版守护者各保留 78 根骨骼与待机动作，移动端颜色贴图缩至 1024 像素，法线和材质贴图缩至 512 像素。运行版 GLB 增加材质自发光补偿，改善模拟器里人物偏暗的问题。相位门源模型在 `art/concepts/dual-era-v1/models/`。历史藤蔓石门保存在美术目录。

## 机关道具接入（2026-12-17）

`MazeTriggerProps` 按局持有四个道具 GLB，和入口模型一样在 `setActiveLayer` 与 `setActiveLayerBatched` 两条路径里重新挂载。A03 记忆钥匙挂在 K 触发格并贴墙，A04 时空碎片替代三颗程序化紫星，A05 跨时空提示碑立在 FUTURE 层两处跨层提示格，A06 终点传送装置放在 EXIT 触发格。钥匙与终点装置的可见性沿用 T1 与 T4，碎片按格子收集状态隐藏，提示碑按链接或提示发现状态隐藏。

A03、A04、A05 带内嵌贴图，A06 只有材质颜色。A06 有 11462 个三角面，是场景内最大的一件，放在终点死胡同里不影响其余道具的加载。概念稿与预览图在 `art/concepts/dual-era-v1/`，运行版在 `app/src/main/assets/models/`。

`MazeWorldGeometry` 新增 `wallRunByCell`，按格子索引背后的墙段，道具据此贴墙摆放并让出格子中心。生成和替换流程、色板、面数预算与验证步骤见 [.agents/skills/tripo-asset-pipeline/SKILL.md](../.agents/skills/tripo-asset-pipeline/SKILL.md)。

开发机按下文的 TRIPO_API_KEY 环境变量约定配置。恢复接入时，先在开发机验证官方服务可达并只读查询账户状态。不要把密钥放入源码或 APK，也不要用创建付费模型任务来验证连通性。

### Tripo API v3 接入现状（2026-12-17）

- Base URL 已迁移为 `https://openapi.tripo3d.ai/v3`，旧文档里的 `https://api.tripo3d.ai/v2/openapi` 已停用；脚本端点按 v3 重写，官方迁移说明见 developers.tripo3d.ai 的「v2 至 v3 迁移」。
- 认证仍是请求头 `Authorization: Bearer {api_key}`，但 v3 只认 `tsk_` 开头的 secret key；`tcli_` 开头的是 Tripo CLI 的 client_id，不能直接当 API Key 用（会报 401 "Invalid API key"）。
- 只读连通性验证用 `GET /v3/account/balance`：`curl.exe -s https://openapi.tripo3d.ai/v3/account/balance -H "Authorization: Bearer $env:TRIPO_API_KEY"`，不消耗 credits。
- 2026-12-17 已验证：环境变量 `TRIPO_API_KEY`（用户级）存 `tsk_` key，balance 返回 200，余额 $42.50（4250 credits，无冻结）。
- 若账号配 `tripo-cli` 使用，还需设置对应的 `TRIPO_REGION`（`ov` 国际站或 `cn` 中国站）；直接设 `TRIPO_API_KEY` 不会自动探测区域。
- 2026-12-01 起控制台以 USD 显示价格（1 credit = $0.01），余额价值不变，上文 credits 估算口径仍然适用。

以下为 2026-11-24 的历史记录，模型参数与积分以实际提交前官方报价为准。

## 下班后继续的未完成项

1. 启动 `MazeStage_62` 模拟器并确认 `emulator-5554` 在线。
2. 将 PICO Emulator 切换到 **controller mode**，把窗口置前；本轮 Computer Use 曾被物理 Escape 中止，因此还没有完成可靠的 UI 点击验证。
3. 进入 MazeStage 的档案页，选择/创建档案，再点击“从入口进入”。
4. 验证空间 HUD 的“切换到未来层”按钮：
   - 文案由“现在层”变为“未来层”；
   - FUTURE 层的蓝紫色调和当前层根节点位置可见；
   - logcat 出现 `layer_switched layer=FUTURE revision=1`。
5. 再切回 NOW，确认出现 `layer_switched layer=NOW revision=2`，且没有 `FATAL EXCEPTION` / `AndroidRuntime`。
6. 记录一次运行时性能基线：启动首帧、切层前后是否掉帧、实体数和内存；启动日志已有一次 `Skipped 160 frames`，需要区分首次编译/场景创建开销与稳定帧率。
7. Phase B 已完成第一条因果切片：NOW/FUTURE 独立几何、稳定 `LayerMapping`、FUTURE 提示打开 NOW 非核心支路，以及生成阶段产品图 BFS。后续仍需扩展为多效果组合和不同拓扑；不要把当前镜像拓扑误报为最终双层随机解谜完成。

### 已确认的键位

- 右手柄 A：切换 NOW/FUTURE（主切换键）
- 左手柄 X：重置到 T0/入口
- 左手柄 Y：切换移动速度
- 左摇杆：移动

### 当前验证证据

- APK：`outputs/MazeStage/app/build/outputs/apk/debug/app-debug.apk`
- 模拟器：PICO Emulator 6.2.1，AVD `MazeStage_62`，设备 `emulator-5554`
- `pico-cli emulator status`：`bootCompleted=true`、ADB online
- 应用启动日志：未发现崩溃；空间截图尝试因当前空间层未显示而被 CLI 判定为全黑

## Tripo3D 是否能用于本项目

可以。Tripo API 官方文档列出了文本、单图和多视图生成 3D 模型的异步任务接口，并提供模型贴图、格式转换、网格分割、网格补全、重拓扑和自动绑骨等后处理接口。任务成功后返回 `model_url`；文档示例使用 `model_pbr.glb`。

### 适合直接放入 MazeStage 的资产

- **GLB/GLTF**：首选，用于门楣、机关台、记忆钥匙、未来层终点装置、墙面雕像和环境道具。
- **OBJ/STL**：可作为交换或几何加工格式，但需要额外处理贴图和材质；STL 不适合游戏内彩色资产。
- **FBX**：适合先进入 Blender/Unity/DCC 做清理、减面或动画，再转成项目可消费格式；Tripo 文档说明开启四边面 `quad` 会强制输出 FBX。

### 不建议让 Tripo 直接生成的部分

- 迷宫墙体、地板、天空球、碰撞墙和动态门：这些必须由当前确定性脚本生成，才能保证入口、30–50 个决策点、动态封路以及 NOW/FUTURE 可解性。
- 玩家移动、层切换、存档和跨层机关：属于 Kotlin 运行时逻辑，不应依赖生成模型。

### 推荐接入流程

1. 在 Tripo 生成“单个、可复用、低面数”的道具，而不是整张迷宫。
2. 下载 GLB 后放入 `app/src/main/assets/models/`，记录来源、版本、面数、纹理大小和许可证。
3. 用 Blender 或 glTF 检查工具清理原点、朝向、缩放、材质和碰撞代理；必要时减面/烘焙贴图。
4. 在 `MazeScene` 中通过 Spatial SDK 当前支持的 `Entity.load("asset://models/<name>.glb")` / `Entity.loadSuspend(...)` 加载 API 创建模型实体，并把模型挂到确定性的机关/装饰节点上；复杂模型应放到 IO 协程，不能阻塞主线程。
5. 运行单元测试、构建 APK，再用模拟器/真机检查加载耗时、显存/内存、遮挡和碰撞。

### 第一批建议生成资产

1. 古青色藤蔓石门（NOW 层入口/出口视觉锚点）。
2. 蓝紫色未来层相位门（FUTURE 层入口/切换反馈）。
3. 记忆钥匙或悬浮核心（T1 机关目标）。
4. 跨层提示碑（NOW 看见轮廓，FUTURE 显示方向箭头）。

第一批只接入一个门和一个钥匙，先验证 GLB 资源链路与性能，再扩展到更多装饰，避免把生成模型的几何问题混入迷宫核心逻辑。

## H 系列还是 P 系列

按 2026-11-24 官方定价，当前项目的**演示阶段默认选择应改为 H 系列 + `smart_low_poly=true`**：

- H 文生 3D：无贴图 10 credits，标准贴图 20 credits；`smart_low_poly` 额外 +10 credits，单个演示资产约 30 credits。
- P1 文生 3D：无贴图/标准贴图 30/40 credits。
- P2 文生 3D：无贴图/标准贴图 100/110 credits；P2 支持四边面，但预算消耗明显更高。
- H 系列（例如 `v3.1-20260211`）需要用 `face_limit` 和 `smart_low_poly` 控制几何；P 系列才是拓扑和实时场景的专用系列，但不必在 Demo 阶段承担 P2 的成本。
- H 演示资产建议 `face_limit=8,000–10,000`、`smart_low_poly=true`、`auto_size=true`、PBR/标准贴图；不使用 `detailed` 或 `extreme`。
- 5000 credits 按约 30 credits/资产估算可做约 160 个 H 演示资产；实际应保留预算给失败重试和少量最终资产。墙体贴图继续使用图像生成，不要用 Tripo 逐格生成。

示例（开发机/CI 生成资产，不放进 APK）：

```json
{
  "prompt": "low-poly ancient celadon vine-covered stone gate, modular game prop, clean topology, centered origin, front-facing, no floor, no background",
  "model": "v3.1-20260211",
  "face_limit": 10000,
  "smart_low_poly": true,
  "auto_size": true,
  "texture": true,
  "pbr": true,
  "texture_quality": "standard"
}
```

## API Key 放在哪里

不要把 API Key 放到 Kotlin 源码、`AndroidManifest.xml`、`assets/`、APK、README、提交记录或聊天消息中。APK 里的密钥可以被提取，不能视为秘密。

- **一次性开发/本地脚本**：放在当前用户的环境变量 `TRIPO_API_KEY`，脚本通过环境变量读取；PowerShell 示例：`$env:TRIPO_API_KEY = '<key>'`。不要把真实值写进项目文件。
- **CI/团队构建**：放在 CI 的 secret/credential store，任务运行时注入 `TRIPO_API_KEY`，并确保日志不会打印请求头。
- **未来运行时生成**：由自己的服务端保存 Key，APK 只调用自己的后端；后端代调用 Tripo、轮询任务并返回经过审核的模型地址或资产 ID。不要让头显 APK 直接持有 Tripo Key。

当前 MazeStage 应采用“开发期生成、审核后随 APK 打包”的离线资产流程，不在玩家走迷宫时调用 Tripo。这样才能保持关卡可复现、无网络也能运行，并避免把生成延迟和积分费用带进游戏循环。

## Codex 插件能不能用

可以用于**开发期资产生产**。Tripo 官方 Codex 插件的定位是：在 Codex 中用自然语言生成模型，并把文件保存进项目；官方流程使用浏览器一次性授权，不要求把 API Key 粘贴到对话里。它不能作为 APK 内的运行时插件，也不会替代 PICO Spatial 的 `Entity.load`。

建议将插件生成物先保存到：

`art/concepts/dual-era-v1/models/`

通过面数、贴图大小、原点/朝向、材质和加载耗时审核后，再复制到：

`app/src/main/assets/models/`

项目级 skill `.agents/skills/tripo-asset-pipeline/SKILL.md` 已登记，固定了双时空色板、按资产类型的面数上限、自发光补偿、贴图降采样、资产登记和模拟器验证步骤，以及 Key 只放环境变量的约定。一次性试做可以只用本文档和官方插件。

## 第一轮生成顺序

不要一开始批量生成整套资产。先生成并导入一个 NOW 层古青石门，验证 P2→GLB→Spatial `Entity.load`→模拟器显示的完整链路；成功后再生成视觉配对的 FUTURE 门和记忆核心。

建议顺序：

1. `now_vine_gate_p2.glb`：青藤古青石门，作为入口/出口视觉锚点。
2. `future_phase_gate_p2.glb`：蓝紫色未来相位门，与 NOW 门保持相同占地和原点。
3. `memory_core_p2.glb`：悬浮记忆核心，用作 T1 的可收集目标。
4. `cross_layer_stela_p2.glb`：跨层提示碑，等 Phase B 的层间机关接入后再加入。

前三个资产的尺寸、原点和朝向必须记录在 `art/generated/tripo/manifest.json`，这样同一模型才能在不同用户生成的迷宫中稳定复用。

### 首次真实生成测试（2026-11-24）

- 任务：`dc78dcc6-ea3d-4851-aaba-861c49727d9e`
- 模型：`P2-20260801`，`face_limit=8000`，`auto_size=true`，PBR/贴图开启
- 消耗：110 credits
- 文件：`art/generated/tripo/now_vine_gate_p2.glb`（约 2.74 MB）
- 预览：`art/generated/tripo/now_vine_gate_p2.preview.webp`
- glTF 检查：GLB 文件头为 `glTF`，Y-up、米制单位已确认
- 源模型尺寸：X 0.829 m，Y 1.800 m，Z 1.751 m
- 评估：视觉风格符合“古青藤蔓”，但宽度不足、纵深过厚；暂不替换迷宫主入口碰撞门。下一版应明确要求约 2.2–2.6 m 宽、2.4–2.8 m 高、0.25–0.45 m 厚，或把本模型定位为侧门/装饰拱门。

第二版“风化宽门”提交于同日遇到传输层 `unexpected EOF`，未返回任务 ID；为避免服务端已创建任务但响应丢失导致重复扣费，暂未自动重试。需要继续时应先确认账户任务/积分状态，再重试同一提示词。

### H 系列低成本 Demo 生成（2026-11-24）

- 任务：`d4fbef56-35a7-42f7-87a9-c828db8deeac`
- 模型：`v3.1-20260211`，`smart_low_poly=true`，`face_limit=10000`，标准 PBR 贴图
- 文件：`art/generated/tripo/now_vine_gate_h_weathered.glb`（约 4.47 MB）
- 生成状态：success；GLB 文件头为 `glTF`
- 源模型尺寸：X 1.299 m，Y 2.500 m，Z 2.505 m；Y-up、米制单位已确认
- 评估：做旧、裂纹、苔藓和青绿色氧化效果明显优于第一版；宽度仍不足且纵深偏厚，先作为 Demo 装饰拱门，不直接替代入口碰撞门。后续可在 Blender 中做轻量的正面化/减深处理，或继续用同一提示词做一版更浅的门。

### 曾接入 MazeStage（2026-11-24，当前未启用加载）

- APK 资源路径：`app/src/main/assets/models/now_vine_gate_h_weathered.glb`。
- `MazeScene` 通过 `Entity.loadSuspend("asset://models/now_vine_gate_h_weathered.glb")` 异步加载到 NOW 层入口侧边；FUTURE 暂不复用这件石门，继续使用程序化蓝紫门框，直到 `future_phase_gate_p2.glb` 完成并审核。加载失败时保留程序化门框和迷宫，不阻塞首帧。
- 模型放在入口通道侧边，作为装饰拱门；不参与 `MazeWorldGeometry` 的碰撞、触发器、动态封路或可达性计算，因此可以直接替换同名 GLB 做后续视觉迭代。
- 当前不做非均匀缩放：源模型约 `1.299 × 2.500 × 2.505 m`，保留比例并以入口侧偏移避免遮挡通道。若新资产尺寸不同，应先更新源资产检查记录，再调整单一统一缩放和锚点。
- 构建验证：实验 API 检查通过；JDK 21 配置完成后，Gradle 单元测试和 Debug APK 构建均已通过。

> 后续更新：Windows 用户级 JDK 21 已配置为 Temurin 21.0.13，`testDebugUnitTest assembleDebug` 已成功；APK 已安装启动。下一步仍需在模拟器手柄模式进入迷宫，才能验证异步 GLB 加载后的空间可见性。
