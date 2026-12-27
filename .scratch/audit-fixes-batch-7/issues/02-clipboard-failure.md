# 02 剪贴板写入失败有回音

**决策：** ADR-0068 决定 2

## 问题

`ConsoleView` 右键菜单的「复制选中 / 复制可见部分 / 复制全部」与 `KtsIdlePanel.editCopy` 在控制台焦点下的「复制」最终都调用 `Toolkit.getDefaultToolkit().systemClipboard.setContents(...)`。没有 try/catch：剪贴板被其他程序占用时（Windows 上 `IllegalStateException: cannot open system clipboard`）或无剪贴板环境下，异常直接抛到事件线程——用户点完没有任何反馈，只进日志。

## 验收

- `ConsoleView` 增加 `internal var clipboardWriter: (String) -> Unit` 与 `internal var onCopyFailed: (Throwable) -> Unit` 接缝；三个复制动词统一走 `writeClipboard`，捕获 `Exception` 交 `onCopyFailed`。
- 默认 `onCopyFailed` 写 `Log.write("[console] clipboard write failed: ...")`；`KtsIdlePanel` 在 `init` 中把它接到 `Log.write("[clipboard] ...")` + `reportNotice(labels["console.copyFailed"])`。
- 编辑菜单的控制台复制走 `copyToClipboardOrReport`：接缝 `writeClipboard` 抛异常时同样记日志并提示。
- 新增中英文 `console.copyFailed` 文案键。
- 回归用例：`ConsoleViewTest`「a clipboard that refuses the text reports the failure instead of throwing」、`PanelMenuTest` 两条（右键复制与编辑菜单复制）。
