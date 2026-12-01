# NOW/FUTURE 层资源生命周期（2026-11-25）

## 问题

Spatial ECS 中把层根节点设为 `enabled=false` 只会停止可见性/更新，不会自动释放该层持有的 Mesh、Material、Texture 和实体对象。启动时同时构建两套完整层会产生峰值；切换后长期保留两套则会使常驻内存继续偏高。

## 当前实现

- `MazeScene.create()` 首帧只创建 NOW。
- FUTURE 通过 `layerFactories` 延迟到第一次切换时创建。
- 切换层时先对旧层根节点执行 `destroy(true)` 并从 `layers` 移除，再创建目标层。
- NOW/FUTURE 的逻辑布局、动态封路、跨层机关、checkpoint 和当前玩家位置仍由 `MazeSession` 保存；重建只影响视觉实体。
- 可选 Tripo GLB 仍不在首帧解析，避免模拟器主线程 ANR。

## 取舍

切层时有很短的视觉重建窗口，换来单层常驻内存。切回已离开的层会重新创建其视觉树，因此后续可再加“切换遮罩/淡入淡出”，但不能用隐藏实体替代销毁来解决内存。

## 验证

```text
testDebugUnitTest assembleDebug
BUILD SUCCESSFUL in 5m 4s
```

下一次模拟器验证应重点观察：多次 NOW → FUTURE → NOW 循环后，进程是否保持存活、是否出现 lowmemorykiller/ANR，以及切回层后 HUD、根节点重定位和动态墙状态是否仍正确。
