# 05: 右键先毁选区，于是「复制」拿不到东西

**What to build:** 右键点在已有选区内时，保留选区与光标；点在选区外才移动光标。

**Status:** done（2026-12-10）

## 现象

- `ScriptEditor.kt:249` 与 `:255`（`mousePressed` / `mouseReleased` 两处 popup trigger）都调 `moveCaretTo(e)`。
- `moveCaretTo`（`ScriptEditor.kt:767-770`）无条件 `textPane.caretPosition = offset`。给 `caretPosition` 赋值会先塌掉选区——于是菜单弹出时选区已经没了。
- IDLE `editor.py:508-518` 的做法是：点击位置落在选区内就保留选区与光标，落在外面才移动。

后果：选中五行 → 右键 → 点「复制」→ 剪贴板里是上一次的内容（或者空）。用户会以为复制坏了，实际是菜单弹出前就把选区删了。

这也解释了为什么这条和 04 是同一类问题：编辑器右键菜单是对的（四项都在），毁掉它的是弹菜单前那一步。

## 要做的

- 判定用 `selectionStart < selectionEnd`（非空选区）且 `offset` 落在 `[selectionStart, selectionEnd]` 内 → 什么都不做。
- 否则：`caretPosition = offset`（Swing 会自行塌掉选区）。
- 两个 popup 时机（Windows 按下报、macOS/Linux 松开报）都改，不要只改一处——`:249` 与 `:255` 是两行相同的代码，抽成一个 `maybePopUp(e)` 比改两遍便宜。
- 「转到行…」与「粘贴」仍按原逻辑用 caret 位置；选了区内右键时 caret 停在选区端点，这正是 IDLE 的行为。

## 测试

- `ScriptEditorTest`：
  - 选中 `[3, 20)`，在 10 处右键 → 选区仍为 `[3, 20)`、caret 未变
  - 选中 `[3, 20)`，在 30 处右键 → caret 变 30、选区塌掉
  - 空选区单击右键 → caret 到点击处（现状不变）
- `--acceptance`：选中一段 → 右键 → 触发「复制」→ 剪贴板等于选区文本。这条是用户实际会走的路径，控件级断言替代不了。

## 不做

- 不做「右键扩展选区到点击处」（IDLE 也不这么做）。
- 不动编辑器的四项菜单本身（ticket 11 定的，ADR 没有变更需求）。
