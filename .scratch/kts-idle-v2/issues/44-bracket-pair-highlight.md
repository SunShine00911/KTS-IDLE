# 44: 光标在括号旁时高亮配对的那一个

**What to build:** 光标紧挨着 `(`/`)`/`[`/`]`/`{`/`}` 时，把配对的另一端也上背景色；找不到配对就什么都不画。跳过字符串、字符与注释里的括号。

**Blocked by:** —

**Status:** done

## 现象

`ScriptEditor` 里已经有三种背景标记：诊断的红、查找的黄、跳转行的深红（`errorMarks` / `matchMarks` / `revealMark`）。没有括号配对。

三层嵌套的 `listOf(mapOf(...))` 里，靠数括号判断光标在哪一层是纯眼力活。IDLE 有 `parenmatch.py`，默认样式 `expression`（`config-extensions.def:16`），整段高亮。

## 决策

**取 `parens` 样式（只涂两端），不取 `expression`。** 一行 `f(g(h(x)))` 上整段高亮会把四层嵌套全涂上，看不出配的是哪一层；两端上色才回答「这个 `)` 配的是哪个 `(`」。代价相同，纯是取哪个更可读。

**不打铃。** IDLE 不匹配时 `bell()`；我们把它当「这次没有可显示的配对」跳过。写表达式的过程中括号常常半成品，每次不匹配响一声会让输入变成噪音场。IDLE 自己的 TODO 也写着不匹配的提示该进状态栏而不是铃。

**只在代码区判括号**，与 `KotlinSyntax` 共用词法：字符串里的 `)`、注释里的 `{` 都不参与配对。这是 IDLE `hyperparser` 的角色。

**候选位置两个**：`caret - 1`（刚敲完的括号）优先，其次 `caret`（光标停在括号左半边）。两者都不是括号就直接返回，不跑词法分析。

**配对方向**：起点是开括号往右扫，起点是闭括号往左扫；只数同种括号，遇到字面量/注释区间就跳过。

## 任务

- [ ] `KotlinSyntax` 增加 `literalMask(text): BooleanArray`（或等价物），标记字符串/字符/注释覆盖的偏移。
- [ ] 新增 `app/src/main/kotlin/ktsidle/app/editor/BracketMatch.kt`：`pairAround(text, caret): Pair<Int, Int>?`（返回两个括号的偏移，小的在前）。
- [ ] `ScriptEditor` 增加第四种标记列表 `bracketMarks` 与一个偏蓝的画刷（与红/黄/深红区分开）。
- [ ] 光标监听里重画：`clearBracketMarks()` → 算配对 → 两个各一个字符宽的 `addHighlight`。
- [ ] 标记不进文档、不进撤销栈（与既有三种一致）。

## 验收

- [ ] `BracketMatchTest`：`"f(a)"` 光标在 2（`(` 之后）→ 配对是 `(1, 3)`；光标在 4（`)` 之后）→ 同上。
- [ ] `BracketMatchTest`：`"f(g(h(x)))"` 光标在 4（`g(` 之后）→ 配到 `h(x)` 的那个 `)`（第 8 位），不是最外层。
- [ ] `BracketMatchTest`：`"val s = \"(\""` 光标在字符串里的 `(` 之后 → null（字面量里的不算）。
- [ ] `BracketMatchTest`：`"// (\nval a = 1"` 光标在注释的 `(` 之后 → null。
- [ ] `BracketMatchTest`：`"f(a"` 光标在 `(` 之后 → null（没有配对）。
- [ ] `ScriptEditorTest`：光标移到 `)` 后面，`bracketRanges()` 是两段各一字符；再移开就空了。
- [ ] `ScriptEditorTest`：配对标记不影响诊断标记与查找标记（各自还在）。

## 不做

- 不做 `expression` 样式与样式配置：一个产品只留一种表现，不给用户第二个要维护的选项（ADR-0007 的立场）。
- 不做「不匹配时响铃/状态栏提示」：没有高亮本身就是提示。
- 不做悬停在括号上高亮：要鼠标跟踪 + 延迟，收益比光标旁小。

## Comments

实现与验收完成（2026-12-07，ADR-0040）。`BracketMatch.pairAround` 先看光标两侧有没有括号，没有就直接返回、不做词法分析；`literalMask` 复用 `KotlinSyntax.tokenize`，与高亮和缩进同一份词法。标记是第四种 `Highlighter` 标记，不进文档、不进撤销栈。

**取两端而不是整段**：IDLE 的 `config-extensions.def:16` 默认是 `expression`（整段高亮），在 `f(g(h(x)))` 上等于把四层全涂上，反而看不出配的是哪一层。

**写反过一次扫描方向。** 第一版 `scan` 不分方向地「开括号加深、闭括号收浅」，向前扫没错，向后扫就永远配不上——向后时结束配对的是**开括号**。改成按 `step` 选 `ending`/`nesting` 两个角色才对。

**detekt 逼出的两处改写**：`pairAround` 的循环里有两个 `continue`（`LoopWithTooManyJumpStatements`），换成 `filterNot` + 命中即返回；`scan` 的 `if`+`when` 嵌套太深（`NestedBlockDepth`），摊成一个 `when` 的四支。
