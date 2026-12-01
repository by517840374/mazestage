# 共享纹理缓存与异步预热验证（2026-12-01）

本文件记录缓存初版。后续切回 NOW 时复现了纹理已关闭的问题，修复后通过四次连续切层。根因、提交和最终计时见 [运行时修复交接](../docs/handoff-20261201-runtime.md)。

## 改动

- `MazeTextureCache` 由 `MazeScene` 持有，按资源路径缓存 `TextureResource`。
- NOW/FUTURE 的天空、墙体、地面、动态封墙和跨层效果墙都从同一个缓存取纹理。
- 单层视觉树销毁时不关闭共享纹理；`MazeScene.dispose()` 在整个 MazeRuntime 退出时统一销毁根节点并释放缓存。
- 首帧仍只构建 NOW。进入场景约 500 ms 后，`prewarmFutureTextures()` 逐个加载 FUTURE 主题资源并在资源之间 `yield()`；这不会创建 FUTURE 实体树。
- 首次加载记录 `texture_cache_miss asset=... load_ms=...`，预热完成记录 `texture_prewarm layer=FUTURE elapsed_ms=...`。后续切层只应看到 `layer_visual_shell_ready` / `layer_visual_batch` / `layer_visual_ready`，不应重复出现同一资源的 cache miss。

## 构建与目标验证

工程：`C:\Users\baita\Documents\Codex\2026-11-19\https-developer-cn-picoxr-com-document\outputs\MazeStage`

```text
JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot
:app:compileDebugKotlin       BUILD SUCCESSFUL
:app:assembleDebug           BUILD SUCCESSFUL
APK: app/build/outputs/apk/debug/app-debug.apk
```

APK 已通过 PICO CLI 安装并启动：

```text
device: emulator-5554 (MazeStage_62)
package: com.example.mazestage
install: Success
launch: Starting Intent .../.platform.LaunchActivity
app info: running=true
```

当前启动日志确认 Spatial `YourStage` 已创建、应用进程仍存活。启动阶段仍可能出现模拟器自身的 `Skipped frames` 和 `SPC-maze21-Resource NO_MEMORY` 警告；这说明模拟器空间运行时内存紧张，不等于应用崩溃。尚未在本轮通过空间 UI 完成进入关卡和连续切层，因此 cache miss / prewarm / build_ms 的前后对照需要下一次可操作模拟器时补采。

## 环境记录

`pico-cli doctor --format json`：PICO CLI 0.7.0、空间插件 0.7.0、空间知识 6.2、PICO Emulator 6.2.1、JDK 21 均可用；性能诊断依赖和未使用的托管 CLI 有非阻塞 warning。AVD `MazeStage_62` 与 `emulator-5554` 可用。

## 复测命令

```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
pico-cli app install .\app\build\outputs\apk\debug\app-debug.apk --device emulator-5554 --replace
pico-cli app launch com.example.mazestage --device emulator-5554
pico-cli app logcat --device emulator-5554 --package com.example.mazestage --tag MazeStage --lines 300
```

进入迷宫后记录首次 FUTURE 切换和再次 NOW/FUTURE 切换的 `layer_visual_ready build_ms`，确认资源路径的 `texture_cache_miss` 只在首次加载或预热时出现，并检查 `resident_layers=1`、无 `FATAL EXCEPTION` / `ANR` / `lowmemorykiller`。
