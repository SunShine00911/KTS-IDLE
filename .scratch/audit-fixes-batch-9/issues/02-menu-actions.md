# 02 右键菜单与勾选菜单项走动作兜底

**决策：** ADR-0070 决定 2

## 问题

`ConsoleMenu` 的菜单项与折叠开关、`ScriptEditor` 右键菜单的「转到行…」、`KtsIdlePanel` 的 `viewCheckBox` 与 `trimOnSave` 勾选项都用裸 `addActionListener`，动作体异常没有动作名。

## 验收

- `ConsoleMenu.item` 用 `JMenuItem(action(label, body = body))`；`foldItem` 监听用 `action(label) { setFolding(!isSelected) }`。
- `ScriptEditor` 右键「转到行…」用 `JMenuItem(action(label) { onGoToLine() })`。
- `KtsIdlePanel.viewCheckBox` 与 `trimOnSave` 勾选项监听用 `action(label) { … }`；文案与勾选行为不变。
- 按钮/输入框上的普通 `addActionListener` 维持 ADR-0068 边界，不统一包装。
- 回归用例：`ConsoleMenuActionsTest`「a failing context menu item is reported under its label」、`PanelMenuTest`「a failing view checkbox is reported under its label」、`ScriptEditorTest`「a failing go-to-line menu item is reported under its label」。
