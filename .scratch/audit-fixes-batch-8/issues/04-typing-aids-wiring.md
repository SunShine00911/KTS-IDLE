# 04 补全与调用提示的接线

**决策：** ADR-0069 决定 4

## 问题

补全弹窗打开后键入空格/括号会弹回根命名空间；调用提示 `onOpen` 调用 `tabSet.closeAids()` 把自己也关掉并清空 pending，逗号刷新永远不触发。

## 验收

- `CompletionController.onInserted` 仅在键入全为标识符字符时重问。
- `TabSet` 拆出 `closeCompletions()`/`closeCallTips()`；`TypingAids` 的 `closeCompletions` 只关补全、`closeCallTips` 只关调用提示。
- 回归用例：`CompletionControllerTest`「a separator closes the list…」、`PanelViewTest`「a comma after an editor call tip…」。
