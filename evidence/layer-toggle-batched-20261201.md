# 分批切层与并发保护复测（2026-12-01）

## 实现

- `MazeScene.setActiveLayerBatched()` 先创建并挂载目标层壳体，发布新的 active 场景，再销毁旧层；HMD tracking 在让出主线程期间不会访问空的旧层。
- 目标层壳体阶段不加载墙体、地面纹理、地面砖和天花板实体。
- `populateDeferredWallsBatched()` 后续逐个地面段、每两个墙段让出一次主线程，并输出 `layer_visual_batch` 日志。
- UI 切层显示“切换中…”并禁止重复点击；控制器切换也通过 `isLayerSwitching` 暴露进行中状态。
- `MazeSession` 的布局、机关、存档、玩家逻辑状态没有迁移到视觉层，不因分批创建改变。

## 构建与运行

- `testDebugUnitTest assembleDebug`：`BUILD SUCCESSFUL`
- APK 安装：`Success`
- 设备：`MazeStage_62 / emulator-5554`
- 最新 APK 启动：`running=true`，最终 PID `15513`

## 运行证据

在最终几何实现（UI 状态字段加入前）上完成 FUTURE → NOW → FUTURE 两次切层，进程保持运行：

```text
layer_visual_shell_ready layer=NOW resident_layers=1
layer_visual_batch layer=NOW phase=surface index=1/11 elapsed_ms=1443
...
layer_visual_batch layer=NOW walls=30/31 elapsed_ms=3220
layer_visual_ready layer=NOW build_ms=4816 resident_layers=1
layer_switched layer=NOW revision=4 switches=1

layer_visual_shell_ready layer=FUTURE resident_layers=1
layer_visual_batch layer=FUTURE phase=surface index=1/13 elapsed_ms=1391
...
layer_visual_batch layer=FUTURE walls=30/31 elapsed_ms=3922
layer_visual_ready layer=FUTURE build_ms=5624 resident_layers=1
layer_switched layer=FUTURE revision=5 switches=2
```

批次之间的墙体创建通常约 60–200 ms；总 `build_ms` 仍包含一次性纹理加载和首批资源准备，因此没有宣称总耗时已经降到 1 秒以内。相比连续同步创建，主线程不会连续阻塞完整 4–6 秒；切层期间由“切换中…”状态承接交互。

## 回归与修复记录

第一版分批实现曾在旧层销毁到目标层发布之间留下空窗口，HMD tracking 触发 `MazeScene.activeScene()` 空引用并导致崩溃。现已改为“先挂目标壳体、发布 active、再销毁旧层”，重新构建后进程保持运行；该崩溃不会作为当前版本结果保留。

## 下一步

若要继续压缩总耗时，优先做共享墙/地面纹理缓存或异步纹理预热；不再增加常驻第二层，也不提高动态重组数量。
