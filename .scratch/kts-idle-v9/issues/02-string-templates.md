# 02: 字符串模板：把 `${…}` 切成 `STRING_TEMPLATE`

**Status:** done（2026-12-13，`KotlinSyntaxTest` +8、`CompletionTextTest` 加一条 `${|}`；同一轮的 770 / 144 与 build 绿）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 B 第四行；`KotlinSyntax.kt` 开头「已知近似：`${...}` 不重新词法」
**Blocked by:** 01（同一处主循环；01 的「进入/退出类型位置」状态机与这里的状态互不干扰，但先后分开做）

## 要什么

字符串不再是一整块：`"abc${x}def"` 切成三段——`STRING`(`"abc`)、`STRING_TEMPLATE`(`${x}`)、`STRING`(`def"`)，段与段**首尾相接、不重叠**（既有不变量照旧）。

- 三种字符串都适用：普通字符串、raw string `"""…"""`、以及已被转义处理的 `\"` 之后。
- `STRING_TEMPLATE` 的边界是 `${` 到配对的 `}`。配对按花括号深度数：`${ if (a) { 1 } else { 2 } }` 里第一个 `}` 属于内层块，不结束模板。
- **只切、不进去词法**：模板里的 `val`、`1`、`"x"` 都不再分类，整段就是 `STRING_TEMPLATE`。
- 结尾引号属于最后一段 `STRING`。`"${x}"` 因此是三段：`"`（`STRING`）、`${x}`（`STRING_TEMPLATE`）、`"`（`STRING`）——中间不夹任何空段。
- **未闭口就回退**：`"a${b` 到行尾仍未遇到配对的 `}`，整段按 `STRING` 处理（与现有「未终止字符串止于行尾」一致），不产生半截模板。

**`$name` 不切。** Kotlin 的简单模板（`"hi $name"`）没有花括号，切它要判断标识符边界，收益是一个名字变色，不加。整段仍是 `STRING`，写进代码注释。

**掩码把 `STRING_TEMPLATE` 算作字面量**（ADR-0054 Consequences 的定案）：`literalMask`、`CodeContext.enclosingBlocks`、`IndentationPolicy` 三处白名单各加一项。于是 `${}` 内侧的补全、括号配对、缩进判断**保持今天的样子**——本单只改颜色，不改行为。

## 不做

- **`${}` 内侧能补全**：那需要掩码不认模板，且要重定「光标在字符串里」的语义，是另一个行为变化，另立票。
- **模板内的嵌套字符串**（`"${"x${y}"}"`）：按花括号深度数，字符串里的 `{`/`}` 会被当括号——已知近似，测试里钉一条 `gap-` 用例写明结果，不假装没有。
- **重新词法模板内容**：ADR-0054 已排除（要嵌套状态机，收益是一个 `$` 里的关键字变蓝）。

## 用例

`KotlinSyntaxTest`，用 01 引入的 `mnemonicOf`（`$`=STRING_TEMPLATE）：

- `"abc${x}def"` → 三段，中段是 `$`。
- `"""${x}"""` → raw string 同样切。
- `"\${x}"` → 转义的 `$` **不**开模板，整段是 `s`。
- `"${ if (a) { 1 } else { 2 } }"` → 单个 `$` 段，深度配对正确。
- `"a${b` → 整段 `s`（回退）。
- `"hi $name"` → 整段 `s`（`$name` 不切）。
- `"${"x"}"` 的嵌套近似：不规定它该切成什么，只钉住**今天的实际结果**并要求不变量仍成立（tokens 有序、不重叠）——外层字符串的扫描在模板内那个 `"` 处就会结束，所以这一条只能记现状，名字里带 `gap`。
- 首尾引号归属：`"${x}"` 的第一段与第三段都能被 `text.substring(start, end)` 还原成 `"`。
- 不变量仍绿：有序、不重叠、在界内。
- 掩码：`literalMask("\"a${(1)}\"")` 里 `(`、`)` 的位置必须是 `true`（模板算字面量，见上）。同时 `BracketMatchTest` 既有用例全绿。
- `CompletionText`：`"${|}"` 光标处不给候选（既有「字符串里不补全」的行为不变）。

- 2026-12-13 交付：三种字符串走同一个 `stringTokens`；`${…}` 按花括号深度切段，未闭口整段回退成 `STRING`；`$name` 不切。
- 三处字面量白名单收敛成 `TokenKind.isLiteral`（替代 `literalMask` / `CodeContext` / `IndentationPolicy` 各一份拷贝）——比票面「各加一项」更稳，因为漏掉第四份拷贝正是票里担心的半新半旧。这是对票面写法的细化，记在此处。
- detekt 报 `stringEnd` 四个 `return`（`ReturnCount` 上限 3），改成单循环两处返回。
- 复审补一条：`\"` 之后的模板仍要切（`"a\"b${x}"`），已加用例。

## Comments

- **切分而不是叠加**：`Token` 是 `[start, end)` 的半开区间，`tokens are ordered non-overlapping` 这条测试从头就在。叠加方案要让字符串与模板两个区间重叠，就得先改这条不变量，再定义「重叠时谁压谁」、掩码怎么算、三处消费者各自怎么读；切成三段只需在白名单里加一项，其余一行不改。选切。
- **掩码那一项是这张单唯一的「会波及别处」的决定**：`literalMask`、`CodeContext.enclosingBlocks`、`IndentationPolicy` 各有一份字面量白名单，都要加 `STRING_TEMPLATE`（`BracketMatch` 与 `CompletionText` 读的是 `literalMask`，自动跟随）。漏一条就会出现「括号在模板里开始配对」这种半新半旧的状态。用例里为此各留一条。
