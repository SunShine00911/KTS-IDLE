# 36: 撤销按字符类合并连续输入

**What to build:** 连续键入的单字符按「字母数字 / 换行 / 其它」三类分段合并成一条撤销记录，按一次 Ctrl+Z 撤销一个词或一串符号，而不是一个字符。

**Blocked by:** —

**Status:** done

## 现象

实测（JDK 21，`JTextPane` + `UndoManager`，三次 `replaceSelection`）：输入 `abc` 后一次 `undo()` 只剩 `ba`。写一行 `println("hello")` 想撤销要按 15 次。

## 决策

对齐 IDLE 的 `UndoManager.Command.merge`（`idlelib/undo.py:192-206`）：同类、连续的**单字符插入**合并。

- 类别只分三档：字母数字（`isLetterOrDigit` 或 `_`）、换行、其它。
- 光标移动（用编辑的偏移是否相接判断）、粘贴、替换全部、注释/缩进区域操作都会**断开**当前段。
- 本轮只合并**插入**，不合并退格：合并删除需要在字符消失之前拿到它，那要装 `DocumentFilter`，为一个尚不痛的点引入一条全局钩子不划算（记录在 ADR 之外，写在 ticket 里）。
- `addEdit` 走不通：实测 `DefaultDocumentEvent.addEdit(next)` 返回 false（文档事件已被 `end()`），所以自己实现一条 `AbstractUndoableEdit`。

## 任务

- [ ] `ScriptEditor` 的 `UndoableEditListener` 不再直接 `undoManager.addEdit`，改为 `recordEdit(edit)`。
- [ ] `TypingRun(offset, inserted: StringBuilder) : AbstractUndoableEdit()`：`undo` = 删除 `[offset, offset+len)`；`redo` = 插回；`absorb(edit)` 判断单字符插入、偏移相接、字符同类才扩展。
- [ ] 非可合并编辑：`typingRun = null` 后照常 `addEdit`。
- [ ] `undo()` / `redo()` 后清空 `typingRun`（否则撤销完再打字会接在上一条后面）。
- [ ] 保留 `WholeTextEdit` 与 `replaceSilently` 不动。

## 验收

- [ ] `ScriptEditorTest`：连续输入 `ab` → 一次撤销清空；输入 `a`、` `、`b` → 三类分段，撤销三次清空。
- [ ] `ScriptEditorTest`：输入 `ab` 后把光标移开再输入 `c` → 撤销只掉 `c`。
- [ ] `ScriptEditorTest`：输入 `ab` 后 `replaceAll`，一次撤销只回退替换（`ab` 仍要再撤销一次才消失）。
- [ ] `ScriptEditorTest`：粘贴（一次多字符插入）不进合并段。
- [ ] 既有 undo 用例（颜色不进历史、标记不进历史）全绿。

## 不做

- 不合并删除（见上）。
- 不合并 Enter：我们的回车一次插入 `"\n" + 缩进`，本来就是一条编辑。

## Comments

实现与验收完成（2026-12-07）。`TypingRun` 是一条 `AbstractUndoableEdit`：只删除/插回自己记录的字符区间，按「字母数字 / 换行 / 其它」三类合并。

**两个坑：**

1. **必须把 `TypingRun` 本身交给 `UndoManager`，不能交原始 `DefaultDocumentEvent`。** 第一版两者都建：把事件加进栈、另外拿一个 `TypingRun` 当状态。结果 absorb 成功（第二次输入没进栈），撤销却只掉一个字符——栈里的那条是文档事件，只有一字符长。测试直接卡在 `expected: <> but was: <b>`。
2. **`ScriptEditor.type()` 的光标假设本来就是错的。** 它写 `caretPosition += text.length`，在没有 UI 的探针里成立（光标不动），在带 UI 的测试里光标已随插入前移，于是算到文档末尾之外，`IllegalArgumentException: bad position`。改成 `at + text.length`——顺带说明这条接缝以前只被单次调用过。

**已知不对称：** 删除不合并（退格一段删掉后要按逐个 Ctrl+Z）。合并删除需要在字符消失前拿到它，得装 `DocumentFilter`；这一轮不做，理由写在类注释里。
