# 01 启动参数走面板的错误出口

**决策：** ADR-0068 决定 1

## 问题

`Main.startWindow` 用 `args.firstOrNull()?.let { path -> File(path).takeIf { it.isFile }?.let(frame::open) }` 取启动脚本。参数指向不存在的文件或目录时 `takeIf` 返回 null，窗口照常打开空白标签，没有任何状态栏或对话框说明；而第二实例交路径（`openHandedOver`）与菜单打开都会说「无法打开 / 原因」。

## 验收

- `Main.startWindow` 把第一个参数直接交给 `frame.open(File(path))`，不存在的路径进入 `loadScript` 失败分支：状态栏写 `panel.openUnknownReason`，弹窗写 `panel.readUnknownReason`，不创建新标签。
- `UIManager.setLookAndFeel` 的 `runCatching` 失败补记 `AppLog.report("look and feel failed", it)`。
- 回归用例：`PanelDocumentsTest`「opening a path that does not exist says so and keeps the blank tab」。
