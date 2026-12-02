# 档案菜单可见性修复

2026-12-02 · PICO Emulator 6.2.1，AVD `MazeStage_62`。

- 在重启 AVD 后测试旧版。应用存活，Android UI 树可读到「迷宫档案」和「新用户 · 创建独立迷宫」，同状态的空间截屏非黑像素为 0.000%。原启动入口直接声明 Full Stage，而档案页没有 3D 环境。另一次 AVD 内存耗尽时应用进程已退出，记录见 [方向键与黑屏复测](keyboard-movement-20261202.md)。
- 默认入口改为共享空间的 Planar WindowContainer `MazeMenu`。档案、说明、图鉴及错误页在有浅色底板的窗口内显示。选档后用 `openStage` 打开 `MazePlay`，进入沉浸空间。场景关闭后共享的档案状态用于恢复菜单。关内键盘事件由 `MazePlayActivity` 接收。
- 用最终 Debug APK 复测。冷启动的空间 FOV 可见档案标题、列表和按钮。点击使用说明再返回，滚动选中已有测试档案，从入口进入，发送方向键及 F6/F7，再用「保存并返回档案」回到了可见窗口。F6 切至 FUTURE 用时 2160 ms，F7 重置至 NOW 用时 2200 ms，均收到 `applied=true`。最终让应用停在档案页。
- Debug APK 构建成功。键盘输入、存档和水波规则的 13 项定向测试通过。实测使用 Android 输入和模拟器空间截屏，Windows 实体键与长时间驻留待复核。

![保存并返回后的档案窗口实拍](planar-archive-menu-20261202.jpg)
