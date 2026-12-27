# 01 编辑器按键动作走 `ui.action()`

**决策：** ADR-0070 决定 1

## 问题

`ScriptEditor.bindKeys` 的按键 `AbstractAction` 与 `bindCloser` 的闭合符动作直接写 `actionMap.put`，绕过 `ui.action()`：动作体抛异常时日志没有动作名，与 README §9 的描述不符。

## 验收

- `bindKeys` 与 `bindCloser` 改用 `JComponent.bindKey(key, name, body)`，键位与动作体不变。
- 动作体抛 `Exception` 时由 `action()` 兜住并调用 `actionFailed(name, error)`，动作名沿用 `ktsidle.*` 键名。
- 回归用例：`ScriptEditorTest`「a failing bound key action is reported under its action name」。
