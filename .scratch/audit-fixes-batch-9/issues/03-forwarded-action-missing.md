# 03 转发动作缺失或抛错留痕

**决策：** ADR-0070 决定 3

## 问题

转发式动作在 `actionMap` 查不到目标时直接 `?.actionPerformed(...)`，点击后界面无变化、日志也无一行；目标动作抛错时也没有以菜单标签记录。

## 验收

- `ui/Actions.kt` 新增 `dispatchAction(map: ActionMap, name: String, label: String, event: ActionEvent)`：缺失时以 `actionFailed(label, IllegalStateException("no action named '<name>'"))` 记录；委托抛出 `Exception` 时以同一 `label` 记录；不向外抛。
- `ScriptEditor` 右键转发项、智能退格的默认删除回退、`ClipboardActions.runClipboardAction`、`ReplInput` 私有 `runAction` 改走 `dispatchAction`。
- 回归用例：`ActionsTest`「a missing forwarded action is reported instead of doing nothing」「a throwing delegate is reported under the forwarding label」、`ClipboardActionsTest`「a missing clipboard action is reported instead of doing nothing」、`ScriptEditorTest`「context menu forwarding reports a missing target action」。
