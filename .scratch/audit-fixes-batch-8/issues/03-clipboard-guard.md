# 03 剪贴板动作统一兜底

**决策：** ADR-0069 决定 3

## 问题

编辑器、REPL、查找框仍走未包装的默认剪切/复制/粘贴动作，剪贴板被占用时异常逃到 EDT，用户没有反馈。

## 验收

- 新增 `ui/ClipboardActions.kt`：`guardClipboardActions` 包装 DefaultEditorKit 三动作，`runClipboardAction` 按名字调用包装后的动作。
- `ScriptEditor`、`ReplInput`、`FindBar` 安装包装并暴露 `onClipboardFailed`；`KtsIdlePanel` 统一写 `[clipboard]` 日志并 `reportNotice(label console.copyFailed)`。
- 编辑菜单对 REPL/查找框用 `runClipboardAction`，编辑器继续走被包装的 `editor.cut()/copy()/paste()`。
- 回归用例：`ClipboardActionsTest`、`PanelMenuTest`「an editor clipboard failure is reported in the window」。
