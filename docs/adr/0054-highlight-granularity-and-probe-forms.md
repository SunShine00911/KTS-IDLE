---
status: accepted
---

# 高亮只加「结构」，补全不换引擎：探针的三种形态与高亮粒度边界

起因是读 `kotlin-interactive-shell` 0.6.1（下称 ki）的实现。它做对了一件事：**把「上色」和「补全」当成两件毫无关系的事，各配一套引擎，中间不共享任何数据。** 上色走一份 ANTLR 语法树，补全走真编译器 + 编译器插件。这个切分比它任何一段代码都更值得抄；而它补全的那套做法，正好落在 [ADR-0050](./0050-reflection-scoped-completion.md) 论证的一个盲区里。

本条要修的是那个盲区（A）、定下高亮能加到哪里为止（B）、并把 ki 的测试当验收矩阵用（C）。它不引入新引擎，也不动协议与执行层。

## 事实：ki 的两个引擎

| | 高亮 | 补全 |
| --- | --- | --- |
| 引擎 | ANTLR 生成的 `KotlinParser`（官方 `KotlinParser.g4`，1.9 万行生成码直接入库） | 真 `K2ReplCompiler.compile()` + 本仓库自带的编译器插件（FIR checker） |
| 输入 | 当前输入行 | 光标前文本 + `__ki_c0mpl__` + 补齐的右括号 |
| 输出 | 10 类区间（keyword/function/type/string/stringTemplate/number/parenthesis/typeParameter/label/comment） | 候选名 + 类型 + 参数表 |
| 是否懂语义 | 不懂 | 懂 |

两个细节决定了它的成本结构：

- **函数名不是靠语义认的。** `KotlinParserListenerForHighlighting.kt:553` 看到「上一个元素还是 Identifier，紧接着遇到 `(`」，就把它改判成 FunctionIdentifier。类型名靠 `:`/`<`/`as`/`is` 的位置，也不需要类型信息。
- **补全做的是一次「注定失败的编译」。** marker 是未解析引用，编译必然报错；K2 REPL 在编译失败时回滚自己的历史，探针因此拔得出来（`CompletionTest.completionDoesNotAffectHistoryAndNumbering` 专门钉这条）。源文件名带 `_probe` 且不占 snippet 编号（`Shell.kt:358`）。拿不到编译器锁就 `tryLock(2000ms)` 放弃，退回一张反射符号表。

## 决定 A：探针有三种形态，编译探针仍然排除——但理由要换掉

ADR-0050 用「探针」一个词指了两件事，它的实测否决的只是第一种。三种形态摊开：

| 形态 | 做法 | 成本 | 是否可回滚 | 结论 |
| --- | --- | --- | --- | --- |
| **求值探针** | `Evaluate("dir()")` / `eval(what)` 后 `dir(entity)`，IDLE 的做法 | 实测 233 ms/次，200 次堆 196→801 MB | **不能**：`history.pop()` 之后编译器记的行号比历史多一行，下次读变量直接崩 | 排除（ADR-0050 已定，证据仍有效） |
| **编译探针** | ki 的做法：标记符 + 故意失败 + 独立文件名 | 一次 K2 编译（未实测，量级在几十 ms 到秒） | 能，但依赖「失败编译不进 REPL 历史」这一 K2 内部行为 | **本条排除**，理由见下 |
| **反射探针** | 我们的做法：活会话命名空间 + `javaClass` 成员 | 实测 0.35 ms/次，不编译 | 无需回滚：什么都不改 | 采用（现状） |

编译探针 **不是** 因为污染被排除——它恰好解决了污染。排除它的是三件别的事：

1. **它要求跟 FIR 内部 API 绑死，而我们与 ki 不在同一条 Kotlin 线上。** ki 的 `pom.xml` 是 `kotlin.version 2.5.0`，我们的 `libs.versions.toml` 是 `2.4.21`，[ADR-0052](./0052-kotlin-24-is-the-only-k2-line.md) 又把产品锁在单一 K2 线。`FirAdditionalCheckersExtension`、`FirReplHistoryProvider`、`FirQualifiedAccessExpressionChecker` 在两条线上不是同一个形状——`KiFirExtensionRegistrar` 照抄不过来，只能按我们的版本重写一遍，然后每次升 Kotlin 都重写一遍。这与 [ADR-0028](./0028-static-analysis-detekt-and-compiler-warnings.md) 划的「静态检查只有两条线」是同一类取舍：把编译器内部当 API 用，就得付它的小版本税。
2. **编译只发生在执行进程里，于是补全变成「跨进程 + 一次编译」。** 编译器在我们的执行进程（ADR-0023），补全请求要过 loopback 协议。ki 是同步阻塞地等（最长 2 s），那是终端可以接受的代价；我们在 Swing EDT 上不可接受，只能异步——异步 + 每次按键级触发 + 首次触发还要门控 `Ready`，三层叠起来，用户看到的会是「补全偶尔晚到、偶尔不来」。ADR-0050 选反射，买的就是「快且必然到」。
3. **它买到的东西在 IDLE 那边不是缺口。** 编译探针的独门收益是扩展函数与类型感知。IDLE 的 `dir(entity)` 也看不见扩展、看不见未提交代码里的局部变量——它俩是「超出对标」的能力，不是「没对齐」的能力。按 [ADR-0044](./0044-idle-source-is-the-scope-oracle.md) 的门：想做 IDLE 没有的功能必须有显式豁免。本条不豁免。

**触发条件（进台账第 5 节）**：有人拿 ki / IDEA 的补全体验要求「`xs.filter` 也该出来」，且愿意接受升 Kotlin 时跟着改插件。届时的第一步不是写代码，是 spike 两件事：热编译一个探针片段的毫秒数、目标版本上那几个 FIR 符号是否还在。

> 2026-12-13 附注（spike 已做）：上面第一个问题量出了数，还多试了一条不写插件的路——直接编成 `.main.kts` 再读字段的 `Signature` 属性。**泛型完整**（`List<Int>`、`Map<Int,String>`、嵌套都在），**可空性丢失**（`String?` 与 `String` 在 JVM 上同形）；代价是热的编译器也要 **280–360 ms / 一个表达式**，40 行 628 ms，**500 行 2.0 s**，1000 行 2.3 s，而现有反射是 0.35 ms。候选质量另量了一次：知道类型只砍掉「类型不符」的那部分（`List<Int>` 上 274 → 231），**剩下的多与乱仍要靠排序**。所以决定不变，但排除理由 1 的口径要改：不是「拿不到类型」，是「拿到的代价是每个按键一次整篇编译，而它只治 16% 的问题」。详见 [spike](../spikes/2026-12-13-extension-completion-spike.md)。

## 决定 B：高亮加四类「结构」，判据是「词法 + 两个状态位」

现状（[ADR-0016](./0016-self-lexed-syntax-highlighting.md)）只染关键字、字符串、字符、数字、注释、注解。函数名、类型名、类型参数全混在正文里——这是编辑器最显眼的一处粗糙，而它离「能染」只差两个状态位：**上一个 token 是什么**、**上一个非空白字符是什么**。

**加四类**（`TokenKind` 增四项，`KotlinHighlighter` 增四种取色）：

| 新增 | 认法 | 对标 | 为什么不需要语法树 |
| --- | --- | --- | --- |
| `DECLARATION_NAME` | `fun` / `class` / `interface` / `object` / `typealias` 后紧跟的标识符 | **对齐**：IDLE 有 `DEFINITION` 一类（`config-highlight.def:15`），`colorizer.py:373` 看到 `def` / `class` 就把紧随的标识符打上该 tag，每套主题都为它单独配色 | 声明头是定式的：关键字之后第一个标识符就是名字 |
| `TYPE_REF` | `:` 之后的标识符链、`as` / `is` 之后的标识符链、声明头 `<…>` 内 | **已超**：IDLE 没有类型着色 | Kotlin 的 `:` 几乎只出现在类型位置：三元不存在，命名实参用 `=`，标签用 `@`，`when` 分支用 `->`。需要显式排除的三个例外是 `::`、`?:`、`@file:`（后者已被注解 token 吃掉） |
| `TYPE_PARAMETER` | 声明头里 `<` 与配对 `>` 之间的标识符 | **已超** | **只在 `fun NAME` / `class NAME` 之后认 `<`**；其余位置一律当小于号。这条限制是有意的：把 `<` 当泛型去猜，会在 `a < b` 上制造假阳性，而假阳性比漏染更伤 |
| `STRING_TEMPLATE` | 字符串内的 `${…}` 整段 | **已超**（IDLE 的 f-string 内容也不重染色） | 只涂整段，不进去重新词法。进去就得嵌套状态机，收益是一个 `$` 里的关键字变蓝，不值 |

四类里只有第一类是「补 IDLE 已有的」，其余三类是超出去的。第一类让台账第 1 节必须拆出一行：IDLE 有 `DEFINITION`（`def` / `class` 后的名字单独配色），我们没有，按 ADR-0044 的维护规则（「`对齐` 是结论，不是目标」）它当前落在 `补`。拆行而不是改判模块表那行：`colorizer.py` 行的 `对齐（换实现）` 判的是着色**调度**，缺的是 **tag 集合**，两件事按「一行只落一个值」分开记。

**三条「已超」按 ADR-0044 的门做显式豁免**：它们服务的是「一分钟看懂一段 Kotlin」这个 IDLE 已有的场景（IDLE 给 Python 染 `DEFINITION`，就是为这个场景），不是新场景。豁免的代价必须说清——多认三类意味着多三处可能判错的地方，所以「认不准就不认」（`<` 只在声明头、`${}` 只涂整段、`:` 的三个例外）不是保守，是这条豁免的兑现条件。

**不加两类**（这是与 ki 的明确分歧）：

- **函数调用名不染色。** ki 把所有 `xxx(` 都染黄，因为它是终端单行、发花无所谓；我们是整屏编辑器，满屏调用名会让色块失去信息量。更关键的是它违反我们「不猜」的纪律：`Foo(` 是构造器调用还是函数调用，词法器不知道。
- **变量名不染色。** IDEA 默认也不染。

**不做的四件**：

- **ANTLR 那套第二份语法**。它是 K1 时代官方 grammar 的快照，K2 新语法（context parameters 等）它解析不了，而我们要维护的是一份永远落后于编译器的语法文件。手写词法器认 10 类 token 就够，成本低一个数量级，且不会跟编译器版本打架。
- **增量着色**。现状是 250 ms 防抖后整篇重词法；加状态位不改变复杂度（仍是一遍线性扫描）。模块表 `colorizer.py` 行的调度口径不受影响。
- **主题**（4 套配色 + 自定义）。仍留在台账第 1 节 `延后`，与粒度是两件事。
- **改 `KEYWORDS` 的成员**。这次只加染色类别，不动关键字集合。

**验收用助记符串，不用像素。** ki 的 `KotlinHighlighterTest` 把每个样式映射成一个字符，断言 `"kkkkf(x: Int) = x"` 这样的串（`KotlinHighlighterTest.kt:204`）。这比「断言某偏移的前景色等于 `0x0033B3`」可读得多，且漏染/错染一眼就能看出位置。我们的 `KotlinSyntaxTest` 照这个写法加断言。

## 决定 C：ki 的 19 条补全测试当验收矩阵，缺口写成负向断言

`CompletionTest.kt` 有 19 条（不是 21——先前口头估多了一条，落文档时按 `@Test` 数过）。逐条对我们过了一遍：

- **5 条可原样搬**（只把「类型」断言去掉，因为 `Complete` 响应只回名字）：`membersOfReceiver`（接收者从字面量换成命名值，我们没有字面量接收者补全）、`shellsCompleteAgainstTheirOwnHistory`、`noCompletionInsideStringsAndComments`、`completionDoesNotAffectHistoryOrNumbering`、`completionAfterFailedSnippet`。
- **3 条只能搬一半**：`topLevelCallablesAndKeywords`（关键字有，`println` / `mutableListOf` 这类 stdlib 顶层函数没有——它们不在脚本实例的命名空间里）、`allMembersAfterDot`（成员有，`let` 这类扩展没有）、`historyDeclarationsAndResults`（声明有；`MyClass(1).myProperty` 是调用型限定符，拿不到；`res*` 是我们**刻意隐藏**的机器名，这一半是反向差异，不是缺口）。
- **10 条是缺口**：`extensionsOfReceiver`、`historyExtensions`（扩展函数，ADR-0050 第一条排除）、`classifiers`、`javaPackageClassifiersArePublicTopLevelNames`（看不到类型与包，第二条排除）、`nullableReceiverOnlyOffersApplicableExtensions`、`genericExtensionsMatchReceiverArguments`（要类型才能分 `?.` 与泛型实参）、`declarationsInCurrentSnippet`、`localsAndLambdaParameters`（文本还没编译，见下条「不算缺口」）、`incompleteCode`（限定符是调用表达式，第三条排除）、`qualifiers`（`Integer.MAX_VALUE` 与 `kotlin.math.ab` 都拿不到——类名的静态成员与包级函数都不在「实例字段 + 访问器」这条解析路径上；先前把 `Integer.MAX_VALUE` 写成「有」是笔误，ADR-0050 的边界本来就是「值上的 public 成员」）。
- **1 条不搬**：`closingBracketsOfIncompleteCode`。它测的是为探针合成右括号的纯函数，我们没有这个函数——未完成的片段交给编译器判 `incomplete`（续行），比手工补括号稳。

前三类落进既有测试（`ScriptNamespaceTest` / `CompletionControllerTest` / `PanelViewTest`）。**第三类写成负向断言**，同文件、命名 `gapXxx`，例如 `gapNoExtensionCompletion`、`gapNoPackageQualifiers`。文本层的三条落 `CompletionControllerTest`：缺口的证据在「请求发了什么」上，服务端拿不到文本，断在服务端无法失败。理由：现在这些是「服务端返回空」，界面层的行为是对的，所以断言该钉在服务端；而一旦有人偷偷上了 K2 或换了候选来源，这些用例会红，逼他回来读本条、改测试、改 ADR——与 ADR-0050 给 `$$earlierScripts` 留 tripwire 是同一个手法。

**一条不算缺口**：ki 能在「还没提交的代码」里补出局部变量（它把光标前文本真编了一遍）。IDLE 做不到，我们也做不到，这不是缺对齐，是 ki 的超前能力。台账不为此新增行——第 1 节 `Show Completions` 行的排除清单里加第四项即可，那行本来就是「候选表边界」的清单。

## Considered options

- **照 ki 上 ANTLR**：能拿到最完整的语法树，代价是一份永久落后的第二语法 + 一个生成器依赖。上色只需要 token 级信息，把语法树当上色的必需品是拿大炮打蚊子。排除。
- **照 ki 上编译探针**：能力上限最高，一次解决扩展函数与类型感知。见决定 A 三条理由，排除；但把「为什么排除」写清楚，因为第 1 条理由会随 Kotlin 版本的 API 稳定性变化，第 3 条会随对标口径变化——两条都可能是将来的入口。
- **只做主题不做粒度**：观感收益集中在粒度（函数名与类型名）而非配色。主题仍延后，粒度先做。排除。
- **只补 `DEFINITION` 一类，其余三类不做**：这样一行都不用豁免，台账只动一处。不取的理由是这四类由同一遍扫描、同一对状态位产出——单独砍掉三类省不下实现，只会让下一次「想染类型名」时重开一轮讨论；而三类各自的「认不准就不认」已经把风险限定在局部。
- **高亮也改走编译器（PSI / FIR）**：给整篇脚本建 PSI 再上色，才是「真正准」的做法。成本是每次按键一次前端分析，而我们连编译探针都因为跨进程与 EDT 而排除——同一条理由在这里更强。排除。

## Consequences

- **[ADR-0050](./0050-reflection-scoped-completion.md) 补一条附注**：把「探针」拆成求值与编译两种，说明后者也被排除、理由不是污染。原文的实测与结论（反射可及的三条边界）不变。
- **台账**：第 1 节 `Configure IDLE → Highlighting` 行按「一行只落一个值」拆成两行——配色仍是 `延后`，新拆出的「定义名单独配色（`DEFINITION` tag）」落 `补` 并指向本条，交付后改判 `对齐` 附测试名。第 1 节 `Show Completions` 行的排除清单由三条变四条（加「未提交文本里的局部变量」）。第 5 节「补全 / 调用提示」行补一句指向本条（编译探针的排除与重开信号）。模块表 `colorizer.py` 行不动：它的「对齐（换实现）」判的是着色**调度**，而 `DEFINITION` 缺的是**tag 集合**，两件事按规矩分开记。
- **测试名是本条的交付物之一**：高亮 10 类助记符断言 + 补全 5 正 / 3 半 / 10 负。没有这些名字，本条就只是一次读后感。
- **`TokenKind` 从 6 项变 10 项，读它的四处都要过一遍**：`KotlinHighlighter` 的取色表、`literalMask`、`CodeContext.enclosingBlocks`、`IndentationPolicy`。后三处各自维护一份**字面量白名单**（只认 STRING/CHAR/COMMENT），所以标识符类的新 token 天然落在外面，不会污染括号配对、缩进与「字符串里不补全」。真正要决定的是 `STRING_TEMPLATE`：它从字符串里切出来之后是否仍算字面量。本条定为「算」——三处白名单显式加上它，于是 `${}` 内侧的补全、括号配对、缩进判断保持今天的样子；放它出来的收益（`${|}` 里能补全）是另一个行为变化，另立票。
- **若将来真走编译探针**，发行形态会多一个硬要求：插件 jar 必须与主 jar 一起进启动包，且在用户显式传 `-Xplugin` 时手工追加路径（ki 的 `KotlinShell.withCompletionPlugin` 就是这么做的，缺 jar 时它只在 stderr 留一行 warning，补全静默消失）。这条写在这里，是为了那天不用重新踩一遍。
- 本条不产生产品代码；下一步是 spec 与 tickets（高亮粒度一批、补全矩阵一批），各自走 `tdd`。

> 2026-12-13 附注（v9-03 交付）：决定 B 原写「`KotlinHighlighter` 增四种**取色**」，落地时 `STRING_TEMPLATE` 定为「字符串绿 + 加粗」——字重是这条决定里唯一会碰几何的东西，所以量过再定：Monospaced 12/13/16/20 pt，加粗前后 `charWidth('i')`、`charWidth('W')`、`getHeight()`、`getAscent()` 完全一致，列宽与行高都不动（JDK 21，Windows）。台账第 1 节「粗体（font-bold）」行的 `延后` 指的是**整篇**换粗体（IDLE `FontPage` 的那个勾选），与本条按 token 给模板加粗不是一件事；那一行已同步写明这条例外。
