# 02 Find Again 从当前选区重锚

**决策：** ADR-0073 决定 1

## 问题

查找条开着时把光标/选区移到别处，再按 F3，`FindController.index` 仍指向上次命中，`ensureMatches` 只看文本与查询变没变（`FindController.kt:172-177`），于是不看新插入点，接着旧位置往下走（台账「Find Again 的第二个起点问题」）。

## 验收

- `FindSurface` 增加 `selectionRange(): IntRange?`：`EditorFindSurface` 取编辑器的选区范围（`ScriptEditor` 加内部接缝，折叠/空选区返回 `null`），`ConsoleFindSurface` 委托 `ConsoleFind.selectionRange()`。
- `FindController` 引入「当前匹配」判定：`index in matches.indices && surface().selectionRange() == matches[index]` 才算有效；无效时视作没有当前匹配，`next(forward)` 从 `surface().caret()` 用 `Search.indexAfter` / `Search.indexBefore` 起算（与首次按下同一分支），之后 `index = target` 并更新计数器。`replaceOne` 用同一判定；无效时走既有「先跳到下一处」路径，不替换旧索引处。`shift-f3` 对称；`ensureMatches` 的文本/查询失效规则不变。
- 连续 F3 手感不变：上一处匹配仍被选中时仍按 `Search.nextIndex` 顺序推进，环绕与「到达端点提示」保持原样。
- 用例（`PanelFindTest`，编辑器与控制台都覆盖）：
  - 点别处（光标移到文本中别的位置、无选区）后按 F3：从新光标之后的第一个匹配开始，而不是旧 `index` 的下一处。
  - 点别处后按 Shift+F3：从新光标之前开始。
  - 选中非匹配文本后按 F3：同上从光标重锚。
  - 连续 F3 / Shift+F3 在不动光标时行为与既有断言一致（回归）。
  - 控制台里移动光标后 F3 同样跟控制台光标走（沿用 `ConsoleFindSurface`）。
  - 失效后按「替换」：先跳到下一个匹配而不是替换旧索引处。
