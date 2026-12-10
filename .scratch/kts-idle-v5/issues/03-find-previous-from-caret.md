# 03: 反向查找首次按下忽略光标，直接跳到文件最后一个匹配

**What to build:** 首次 `Shift+F3`（查找上一个）从光标往上找最近的匹配，与正向对称。

**Status:** done（2026-12-10）
**结果：** `Search.indexBefore(matches, offset, wrap)`——最后一个 `first < offset` 的匹配，严格小于；无上方匹配时环绕开 → `lastIndex`（今天的行为，保留兜底）、环绕关 → `-1`。`findNext(forward = false)` 首次分支改用它，与正向 `indexAfter` 对称。
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 只修「首次」这一层**（补 `indexBefore`、替掉 `lastIndex`）。「点别处再按 F3 仍不跟光标」不并入本单，单开一单——它会改变用户已经习惯的连续 F3 手感，值得单独一轮验证。**这半仍然开着，没有工单号，记在下面「遗留」。**
**Blocked by:** 02（已完成；`indexBefore` 也带 `wrap`，边界语义只有一处）

## 现象

`KtsIdlePanel.kt:1569-1579` 的 `findNext`：

```kotlin
findIndex = if (findIndex !in findMatches.indices) {
    if (forward) Search.indexAfter(findMatches, currentTab().editor.caretOffset()) else findMatches.lastIndex
} else {
    Search.nextIndex(findMatches, findIndex, forward)
}
```

正向用 `Search.indexAfter(caretOffset)` 按光标起算；反向直接取 `lastIndex`——同一行里两条规则。`Search.kt` 里只有 `indexAfter`（`:47-51`），没有对应的 `indexBefore`。

IDLE 的行为（`searchengine.py:136-153`、`:180-198`）：

- `find_again` 从**选区或插入点**取起点：向上取选区的 `first`，向下取 `last`；没有选区就是光标。
- `search_backward` 的接受条件是 `ok or m.start() < col`——严格在起点之前。

后果：光标停在文件开头，按 `Shift+F3` 找上一个，落到文件末尾那一处。用户往上找，界面往下跳；在用一次 `↑` 就能确认的事情上，得先滚到文件尾再往回找。

## 要做的

- `Search` 加 `indexBefore(matches, offset): Int`——最后一个 `first < offset` 的匹配下标，没有则 `-1`。条件用**严格小于**：光标正落在一个匹配的开头时，向上应跳到再上一个，而不是自己。
- `findNext(forward = false)` 的首个分支换成 `indexBefore(caretOffset)`。
- 没有上方匹配时按 02 的决定走：环绕开 → 落到最后一个（即今天的行为，保留兜底）；环绕关 → 不动、给提示。

## Q1（需要你定）

同一个根因还有第二种表现：**查找条开着、已经高亮过一处，然后在编辑器里点别处，再按 F3**——`findIndex` 不会因光标移动而失效（`ensureMatches` 只看文本和查询是否变了，`:1550-1555`），于是继续从旧匹配推进，仍不看新光标。IDLE 因为每次都从选区/插入点重算，不受影响。

- (a) 只在「首次」这一层修（本工单原样）：改一行 + 一个函数，风险最低，但「点别处再 F3」仍不跟光标。
- (b) 改成每次按键都从光标起算（`findIndex` 只用来高亮当前位置，不再当游标）：更贴 IDLE，但 F3 的连续推进要在「当前匹配已被选中」与「光标已移走」之间分清，改动面到 `findNext` 整体。

我倾向先做 (a)，把 (b) 记成单独工单——理由是 (b) 会改变用户已经习惯的连续 F3 手感，值得单独一轮验证。

## 测试

- `SearchTest`：`indexBefore` 空表 → `-1`；光标在第一个匹配之前 → `-1`；光标落在某匹配首字符 → 跳过该匹配；光标在两匹配之间 → 取前者。
- `KtsIdlePanelTest`：
  - 三段匹配、光标置 0、按 `Shift+F3` → 选中最后一个（环绕开，兜底）
  - 三段匹配、光标置中间匹配之后、按 `Shift+F3` → 选中中间那处（回归本案）
  - 环绕关 + 光标在第一处之前 → 不动、状态栏提示
- `--acceptance`：不开这一条（控件级断言够，避免把验收流程拖长）。

## 不做

- 不改 `F3` 的语义（正向取「起点之后的第一个」，IDLE 取「结束位置在起点之后」；落在匹配内部时两者不同，这处差异记进台账措辞，不在本工单抹平）。
- 不引入「查找历史按方向分开」之类的新手感。

## 遗留（下一单）

`Q1` 的 (b) 那半没做：**查找条开着、光标移走之后再按 F3，仍从旧 `findIndex` 推进**，因为 `ensureMatches` 只看文本与查询变没变。改法是让 `findIndex` 只在「当前匹配仍被选中」时算数，否则退回「从光标起算」——会改动连续 F3 的手感，单开一单验证。
