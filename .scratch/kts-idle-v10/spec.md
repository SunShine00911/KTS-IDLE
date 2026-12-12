# KTS IDLE v10 — 规格：补全验收矩阵（ki 的 19 条逐条落成断言）

**Status:** 已交付（2026-12-13，16 条用例全绿）：`:core:fastTest` 144（1 跳过）、`:app:fastTest` 739，detekt 零报告，`./gradlew build` 绿 5m15s。版本落点：`0.2.0-alpha.5`，与 v9 同批发（发行说明 2026-12-13 已写，第 5 节）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0054](../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C；台账第 1 节「Show Completions」行

## Problem Statement

v6 的补全已经交付，但「它能做什么、不能做什么」只写在 ADR-0050 的三条排除和台账的一句话里。`kotlin-interactive-shell` 0.6.1 的 `CompletionTest` 19 条正好是一张现成的验收矩阵：同一个能力的边界，按用例名字列了出来。

把它逐条对我们的行为过一遍：做得到的落成断言，做不到的写成负向断言。缺口从此是「有测试证明做不到」，而不是「文档说做不到」——一旦候选来源变化（有人偷偷上 K2、换实现、接上编译探针），红的用例会把他带回 ADR-0054 与 ADR-0050。

**出票时校正了 ADR-0054 决定 C 的三处事实**（已改文档）：`qualifiers` 从「半」改判「缺口」（`Integer.MAX_VALUE` 拿不到，类名静态成员不在「实例字段 + 访问器」路径上）；`topLevelCallablesAndKeywords` 从「正」改判「半」（`println` / `mutableListOf` 不是关键字，是 stdlib 顶层函数，命名空间里没有）；`historyDeclarationsAndResults` 从「正」改判「半」（`MyClass(1).myProperty` 是调用型限定符；`res*` 是我们刻意隐藏，属反向差异）。矩阵因此从 6 / 3 / 9 变为 **5 正 / 3 半 / 10 负 / 1 不搬**。

## Solution

本批**只加测试与台账，不改产品代码**。除了在用例里向会话声明两个名字（一个 null 值的可空 val、一个脚本内扩展函数），`app/` 与 `core/` 的 main 源集不动一行。这是可检查的验收条件。

| ki 用例 | 我们的行为 | 落点 | 票 |
| --- | --- | --- | --- |
| `membersOfReceiver` | 等价：字面量接收者不支持，命名值接收者取代（`greeting.len`） | `ScriptNamespaceTest` | 01 |
| `shellsCompleteAgainstTheirOwnHistory` | 等价：两个会话各自的命名空间 | `ScriptNamespaceTest` | 01 |
| `noCompletionInsideStringsAndComments` | 已覆盖（`CompletionTextTest`「a caret inside a string or comment asks nothing」） | 不改 | 01 登记 |
| `completionDoesNotAffectHistoryOrNumbering` | 等价：专用会话钉 `res1` 仍是 `2 + 2` 的值，且历史没被追加 | `ScriptNamespaceTest` | 01 |
| `completionAfterFailedSnippet` | 等价：失败编译不进历史，名字不残留 | `ScriptNamespaceTest` | 01 |
| `topLevelCallablesAndKeywords` | 半：关键字有（面板层），`println` / `mutableListOf` 没有 | `PanelViewTest` | 02 |
| `allMembersAfterDot` | 半：成员有，`let` 这类扩展没有 | `ScriptNamespaceTest` | 02 |
| `historyDeclarationsAndResults` | 半：声明有；调用型限定符与 `res*` 是既有决定 | 引用既有两条用例，不新增 | 02 |
| `extensionsOfReceiver` | 缺口：`xs` 没有 `map` / `filter` | `gapNoExtensionCompletion` | 03 |
| `historyExtensions` | 缺口：脚本里声明的扩展不出现在接收者上 | `gapNoDeclaredExtensionOnReceiver` | 03 |
| `classifiers` | 缺口：命名空间里没有任何 JDK 类型名 | `gapNoClassifiers` | 03 |
| `javaPackageClassifiersArePublicTopLevelNames` | 缺口：`java.util` / `kotlin.math` 都解析不出东西 | `gapNoPackageQualifiers` | 03 |
| `qualifiers` | 缺口：`Integer.MAX_VALUE` 拿不到（包级 `abs` 见上一行） | `gapNoStaticMembers` | 03 |
| `nullableReceiverOnlyOffersApplicableExtensions` | 缺口：null 值接收者一个成员都不给，连 `isNullOrEmpty` 也没有 | `gapNoNullableReceiverSupport` | 03 |
| `genericExtensionsMatchReceiverArguments` | 缺口：`xs` 没有 `sum` / `flatten` | `gapNoGenericExtensionMatching` | 03 |
| `declarationsInCurrentSnippet` | 缺口：请求只带标识符链，未运行的文本不进请求 | `gapNoNamesFromUnrunText` | 04 |
| `localsAndLambdaParameters` | 缺口：lambda 参数作为限定符被原样发出，服务端不认识 | `gapNoLambdaParameterCandidates` | 04 |
| `incompleteCode` | 缺口：调用表达式之后的链根本不发请求 | `gapNoCompletionAfterACallExpression` | 04 |
| `closingBracketsOfIncompleteCode` | 不搬：我们没有「为探针补右括号」这个函数 | 不改 | — |

## 依赖与顺序

01 → 02 → 03 串行（同一测试文件，避免冲突）；04 只动 `CompletionControllerTest`，可并行；05 依赖前四单跑出的实际用例数。

**计数口径**：矩阵的 5 / 3 / 10 是 ki 19 条的分类；本批实际新增 **16 条**用例——`noCompletionInsideStringsAndComments` 与 `historyDeclarationsAndResults` 已有覆盖，只登记不新增，所以 5 + 3 + 10 里有 2 条不产生新用例（另有 1 条「不搬」）。16 = 01 的 4 + 02 的 2 + 03 的 7 + 04 的 3。

**实现期发现（v10-01 实测）**：`DefaultKtsSession` 的 REPL 引擎是线程亲和的，而构建让每条用例跑在 `separate_thread` 上（`junit.jupiter.execution.timeout.thread.mode.default`）。凡是要编译的用例必须**自建会话**；`@BeforeAll` 夹具只能供反射读，往里编译会崩在 `psi2ir` / `SymbolTableSlice$Scoped.noScope`（v2-31 记录过同一签名）。01 的失败片段用例、03 的两条声明用例都按此写成专用会话。

## 范围之外

- **补上这些缺口**：本批只钉边界，不上 K2、不上编译探针、不改协议、不接类型分析——那些要另立 ADR。
- **字面量接收者补全**（`"abc".`）：`CompletionText` 不把字面量当接收者，这是编辑器层的既有形态，不是服务端能力。
- **脚本内的扩展真出现在接收者上**：需要类型图，ADR-0050 第二条排除。
- **`res*` 改成候选**：ADR-0050 刻意隐藏机器名，本批不改。

## 完成标准

- [x] 01–04 的用例全绿，全部 `fastTest`：`DefaultKtsSession` 是进程内会话，不起子进程，**一律不打 `@Tag("process")`**（ADR-0035）。
- [x] `git diff --stat` 里 `app/src/main`、`core/src/main` 零改动——本批除测试夹具外不碰产品代码。
- [x] `./gradlew detekt :core:fastTest :app:fastTest` 绿；交付前跑一次 `./gradlew build`。
- [x] 台账「Show Completions」行的用例计数按 `grep -c '@Test'` 实数回填（05），**不抄本单里的预计数**。
- [x] 发版那一轮：在 `0.2.0-alpha.5` 的发行说明写一句——补全边界由新增用例钉住，其中 10 条是负向断言（`gapXxx`）。（2026-12-13 写入，见该文第 5 节；本批与 v9 同批发，未顺延 alpha.6。）
