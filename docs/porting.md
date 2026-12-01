# MazeStage 迁移到其他电脑

## 找到并复制工程

原电脑上的工程根目录是：

```text
C:\Users\baita\Documents\Codex\2026-11-19\https-developer-cn-picoxr-com-document\outputs\MazeStage
```

这个路径仅用于定位原文件。新电脑可以用 `D:\Projects\MazeStage`、`~/Projects/MazeStage` 等任意位置。**以同时含 `settings.gradle.kts`、`gradlew.bat`、`app/` 的目录作为工程根**；不要误选上级的 `outputs/` 或 `https-developer-cn-picoxr-com-document/`。

可复制整个 `MazeStage` 目录，排除下面列出的本机文件与缓存。至少保留：

| 内容 | 用途 |
| --- | --- |
| `app/src/`、`app/build.gradle.kts`、`app/proguard-rules.pro` | Kotlin 源码、Android 配置、应用资源和两张已打包墙面贴图 |
| `build.gradle.kts`、`settings.gradle.kts`、`gradle.properties` | 顶层构建与依赖仓库配置 |
| `gradle/libs.versions.toml` | PICO Spatial SDK BOM `6.2.8` 等版本 |
| `gradle/wrapper/`、`gradlew`、`gradlew.bat` | Gradle 8.13 Wrapper；新机无需另行安装同版本 Gradle |
| `docs/` | 迷宫行动路径、从源码生成的 `maze-layout-v2.svg` 和本迁移说明 |
| `art/render_maze_map.py` | 从 `MazeGeometry.kt` 重新生成俯视布局图；只运行 APK 时可不复制 |
| `art/materials/` | Rings 原图、提示词、无缝处理脚本与贴图预览；只运行 APK 时可不复制 |
| `evidence/` | 现有模拟器截图；只运行 APK 时可不复制 |
| `.pico/accessibility/` | 已生成的空间无障碍合同；移植后需重新跑项目和运行审计，当前合同没有 3D 交互实体 |

`local.properties` 含原电脑的本机路径，不要沿用。`.gradle/`、`.kotlin/`、`app/build/`、根目录的 `build/`、`.idea/`、旧 APK 和日志均可在新机重新生成。不要把原电脑的 PICO SDK、Android SDK 或 AVD 目录当作工程文件直接复制。

项目源码与玩家数据是两类文件。新版本每个本地档案的当前地图快照、机关状态、路线和奖励保存在设备应用私有 `SharedPreferences`（应用包名 `com.example.mazestage`，存储名 `maze_profile_store`）；复制工程源码或 APK **不会带走已有用户进度**。如需在另一台设备继续同一用户，须另做经用户授权的数据导出/导入或账号同步，不应把原机私有数据目录直接当作工程文件复制。旧版 `maze_progress` 会在原设备升级运行时迁入 `legacy-default` 档案。

## 新电脑环境

1. 安装 JDK 21、Android SDK Platform 35，以及 PICO CLI（见 [PICO CLI 安装指南](https://sf16-va.tiktokcdn.com/obj/eden-va2/bvonuhmlkbps/other/pico-cli-installation-guide.md)）；使 `JAVA_HOME` 指向新机 JDK。PICO CLI 安装的 JDK 也可使用，只需在新机找到其实际目录，例如本机位于 `.pico/primer-cli/jdk/` 下，不能直接照抄用户名或版本号。项目使用 PICO Spatial SDK BOM `6.2.8`，`settings.gradle.kts` 中的依赖仓库需要联网访问。PICO CLI 先完成用户级设置，例如中国大陆地区的 Codex 主机可运行 `pico-cli setup --agent-tool codex --region cn --yes`。已打包的墙面 PNG 不需要 Rings CLI；只有重新生图时才需另行安装并登录 Rings。
2. 在新机创建 `local.properties`，填新机的 SDK 路径。例如 Windows 的文件内容可以是：

   ```properties
   sdk.dir=C:/Users/<用户名>/AppData/Local/Android/Sdk
   spatial.tools.dir=C:/Users/<用户名>/AppData/Local/PICO/sdk
   ```

   使用正斜杠可避免 Java properties 对反斜杠的转义；将尖括号占位符替换为真实用户名。若 Android Studio 自动生成 `sdk.dir`，仍需核对 `spatial.tools.dir` 是否指向新机的 PICO 工具目录。
3. 若要在 Codex 上使用 PICO 插件与知识库，进入新机工程根，执行 `pico-cli project configure --platform spatial --project <工程根> --workspace-root <Codex 工作区根> --agent-tool codex --yes`。两个路径可以相同；如果工程在工作区的 `outputs/MazeStage` 下，`--workspace-root` 应填工作区根。项目的 Kotlin/Gradle 构建不依赖原电脑的 `.pico-env.json` 绝对路径。

## 构建与模拟器运行（Windows PowerShell）

先把 `$ProjectRoot` 改成新电脑上的实际路径：

```powershell
$ProjectRoot = 'D:\Projects\MazeStage'
Set-Location $ProjectRoot
.\gradlew.bat assembleDebug
```

构建成功后，APK 位于工程内相对路径 `app/build/outputs/apk/debug/app-debug.apk`。若要在 PICO 模拟器运行：

```powershell
pico-cli emulator create --avd MazeStage_62 --version 6.2.1 --yes
pico-cli emulator start --avd MazeStage_62 --version 6.2.1
pico-cli device list
$DeviceId = 'emulator-5554' # 按上一行的实际输出修改
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device $DeviceId --replace
pico-cli app launch com.example.mazestage --device $DeviceId
```

以上 `emulator create/start` 参数已按 PICO CLI 0.7.0 的 `--help` 核对。选择 **PICO Emulator 6.2.1** 及兼容的 6.2 系列镜像。原机上的 6.1.0 镜像与 SDK 6.2.8 的 Stage 接口不兼容。若已有合适 AVD，跳过 `emulator create`；设备编号也可能不是 `emulator-5554`。当前应用包名为 `com.example.mazestage`。若长时间运行模拟器后应用被 Spatial 服务以 `LowMemory` 结束，可先用 `pico-cli shell free -m --device $DeviceId` 检查，再重启该 AVD；这不代表 Kotlin 异常。

在 macOS/Linux，使用 `./gradlew assembleDebug` 代替 `gradlew.bat`；`local.properties` 改填该系统的实际 Android/PICO SDK 绝对路径。模拟器可用性仍须按新机系统和 PICO CLI 的实际安装结果确认。

## 迁移核对

- `gradle/libs.versions.toml` 仍指定 `spatialBom = "6.2.8"`。
- `app/src/main/assets/textures/` 中有 `ancient_celadon_wall_tile.png` 和 `clean_tech_wall_tile.png`；缺任一张时可从 `art/materials/` 重新复制。
- `app/src/main/assets/models/now_vine_gate_h_weathered.glb` 是当前低成本 Tripo Demo 装饰门；复制工程时要保留该文件，或用同名、已检查尺寸/朝向的 GLB 替换。它不承载碰撞和路线逻辑。
- `docs/maze-layout-v2.svg` 与 `MazeGeometry.kt` 的 23 单元地图一致；改动网格后在工程根运行 `python art/render_maze_map.py` 更新图示。
- 新关卡从 `MazeGenerator.kt` 的种子生成，真实旧关布局在各用户存档快照内；不要把固定图 SVG 当作新用户关卡图。
- 新机 `local.properties` 不再含 `C:\Users\baita\...`。
- `assembleDebug` 成功、APK 能安装启动；画面和触发验证需在新机模拟器或真机重新执行，不能沿用原电脑的截图结论。
