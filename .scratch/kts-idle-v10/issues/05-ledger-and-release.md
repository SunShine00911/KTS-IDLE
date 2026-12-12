# 05: 台账回填与发版注记

**Status:** done（2026-12-13，台账回填 23 / 13 / 6 并改对两处旧数；发行说明待发版那一轮）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C；台账第 1 节「Show Completions」行
**Blocked by:** 01、02、03、04（要用跑出来的真实用例数）

## 要什么

**1. 台账第 1 节 `Show Completions` 行**

- 用例计数**重数后回填**，不抄预计数。现状那行写的是 `ScriptNamespaceTest 11 + CompletionControllerTest 9 + CandidatesTest 6 + CompletionTextTest 9 + PanelViewTest 4 + ReplInputTest 1`；其中 `CompletionControllerTest` 已经是 **10** 条（台账的 9 是旧的），本批再加 3 条控制器、1 条面板、12 条服务端（01 的 4 + 02 的 1 + 03 的 7）。回填时按 `grep -n '@Test'` 逐文件数，**只数与本行相关的用例**（`PanelViewTest` 历来只数补全那几条，不是文件总数）。
- 边界句加一句：`（类名的静态成员、包级类型与函数、stdlib 顶层函数都不在这条路径上——见 ADR-0054 决定 C 的 10 条负向断言）`。
- 行尾补测试名清单：`gapNoExtensionCompletion`、`gapNoDeclaredExtensionOnReceiver`、`gapNoClassifiers`、`gapNoPackageQualifiers`、`gapNoStaticMembers`、`gapNoNullableReceiverSupport`、`gapNoGenericExtensionMatching`、`gapNoNamesFromUnrunText`、`gapNoLambdaParameterCandidates`、`gapNoCompletionAfterACallExpression`。
- 日期写 `2026-12-13`。

**2. ADR-0054 残留检查**

出票时已把决定 C 校正为 5 正 / 3 半 / 10 负（`qualifiers` 改判缺口、`topLevelCallablesAndKeywords` 与 `historyDeclarationsAndResults` 改判半）。交付时跑一遍：

```
grep -n "6 正\|3 半\|9 负\|Integer.MAX_VALUE` 有" docs/adr/0054-*.md docs/idle-parity.md
```

无输出即可。**不要**把 ADR 的 `status: accepted` 改回去——本条只核对数字与措辞。

**3. 发版注记**

下一次 alpha 的发行说明（`docs/releases/0.2.0-alpha.5.md`，若 v9 先占则顺延）的「测试」段加一句：

> 补全的边界由 16 条新用例钉住：6 条钉「能做的那一半」（正向与半），10 条负向（`gapXxx`）钉「已知做不到」。负向的那些不是回归防线，是「文档说做不到」变成「测试证明做不到」——红的输出会把你带回 ADR-0050 与 ADR-0054。

若该文件尚不存在，把这句话记在发行清单里，发版那一轮再落（与本批 spec 的完成标准同一条）。

## 不做

- 不把 10 条缺口写进产品 UI 或帮助文本（用户不需要知道「为什么不给扩展函数」）。
- 不新建台账行：`Show Completions` 已经存在，本批只是把它的证据补全。
- 不改模块表（`autocomplete.py` 行）：那一行判的是实现形态，本批没换形态。

## 用例

无新增用例；本单的验收是「台账里的数字与仓库里的 `@Test` 数一致」。回填后自己交叉核对一遍：

```
grep -c "@Test" core/src/test/kotlin/ktsidle/core/ScriptNamespaceTest.kt \
  app/src/test/kotlin/ktsidle/app/CompletionControllerTest.kt
```

两个数要能被台账那行解释（差额来自「只数相关用例」的口径），解释不了的差额就是数错了。

## Comments

- **台账那行的计数本来就有一处旧账**：`CompletionControllerTest` 写着 9，文件里是 10。本单顺手改对，并在交付说明里提一句——不是为了记账好看，是因为这行是「补全覆盖了什么」的唯一索引，数字错了，索引就不可信。
- **别把负向用例数进「覆盖」的分子**：`对齐` 的结论不因为多了 10 条「做不到」的断言而变，恰恰相反，它们是把「做不到」写清楚。台账措辞要让人读得出这个区别：先说边界，再列缺口名，不要写成「新增 16 条用例，覆盖更全」。
- 2026-12-13 交付：台账回填 `ScriptNamespaceTest` 23 / `CompletionControllerTest` 13 / `PanelViewTest` 6，并改对两处旧数（9→10、4→5）与新增 10 条缺口名。发行说明留到发版那一轮。
- 2026-12-13 复审后：面板两条合成一例（同一断言块），台账 `PanelViewTest` 由 7 改 6；缺口名 `gapNoNullableReceiverSupport`（原 …Model）；缺口用例补了 4 处正向锚。

