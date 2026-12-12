# 02: 三条半——关键字与成员有，stdlib、扩展、调用型限定符没有

**Status:** done（2026-12-13，`PanelViewTest` +1、`ScriptNamespaceTest` +1；同一轮的 144 / 739 与 build 绿）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C 的「3 条只能搬一半」；ADR-0050 決定「限定符只解析、不求值」
**Blocked by:** 01（同一测试文件，串行改）

## 要什么

**1. 面板层：关键字有、stdlib 顶层函数没有**（ki `topLevelCallablesAndKeywords`）

`app/src/test/kotlin/ktsidle/app/PanelViewTest.kt` 加一条：

```kotlin
val fake = session().apply { completionNames = emptyList() }
val panel = KtsIdlePanel(fake, direct)
onEdt { panel.setScriptText("pri") }
onEdt { panel.editorView().placeCaret(3) }
onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }

assertEquals(listOf("private"), panel.completionShown(), "关键字来自词法器，不来自会话")
assertFalse("println" in panel.completionShown(), "println 是 stdlib 顶层函数，不是关键字")
```

同一测试里再做一个面板，前缀 `mutableL`：`Candidates.merge` 既没有关键字也没有会话名字，弹窗应当**不开**。

```kotlin
assertFalse(panel2.completionVisible(), "命名空间里没有 stdlib 函数，就不该有线")
```

ki 的 `println` / `print` / `mutableListOf` 三个断言，对我们化成「关键字有 + 函数无」两半——`println` 不在 `KotlinSyntax.KEYWORDS` 里，它本来就不是关键字。

**2. 服务端：成员有、扩展没有**（ki `allMembersAfterDot`）

`ScriptNamespaceTest` 加一条：

```kotlin
val members = session.complete("greeting")
assertTrue("length" in members && "substring" in members)
assertFalse(members.any { it in setOf("let", "run", "also", "takeIf", "uppercase") }, "扩展不是 JVM 成员：$members")
```

`let` / `run` / `also` / `takeIf` / `uppercase` 都是 Kotlin 扩展：编译成静态辅助函数，`String` 的 `javaClass` 上没有它们。`length` / `substring` 是成员，所以在。**这条用例的否定半部分与 03 的 `gapNoExtensionCompletion` 是同一个根因**，但这里钉的是「成员表本身是完整的」，03 钉的是「接收者类型不同也补不出扩展」——两条一起才说明白「不是成员过滤写漏了，是扩展根本不在反射可见范围里」。

**3. 声明有、调用型限定符与 `res*` 没有**（ki `historyDeclarationsAndResults`）

**不新增用例**，引用既有的两条，并在票的交付说明里写清对应关系：

- `a call-style qualifier answers nothing and runs nothing` 覆盖 ki 的 `MyClass(1).myProperty`：调用表达式之后不再解析。
- `repl result slots and the earlier-scripts array are not candidates` 覆盖 `res*`：ki 断言「`res` 前缀能补出 `res0`」，我们断言「一个都不出现」。**这是反向差异，不是缺口**——ADR-0050 把机器名当噪音，隐藏是决定。

## 不做

- 不为了「凑齐 ki 的三条」去改 `KEYWORDS` 加 `println`。关键字集合是语言关键字，stdlib 函数名进它会让染色与补全同时变味。
- 不在服务端加 stdlib 函数表：那是一张要跟着 Kotlin 版本走的表，ADR-0050 的「反射可及」不为它开口子。

## 用例

- 新增 2 条（面板 1、服务端 1），其余 1 条以引用方式登记。
- 面板用例用 `completionShown()` / `completionVisible()`，不开窗（headless）。
- 服务端用例复用夹具里的 `greeting`，零编译。

## Comments

- **stdlib 那半边是「IDLE 有、我们没有」**：IDLE 的 `eval("dir()")` 在用户进程里跑，会列出内建函数，`print` 在候选里；我们的命名空间只读脚本实例，`println` / `mutableListOf` 一条也没有。这与上面「半」的说法不冲突，但它是**真实差异**，不是「ki 超前」。本批不改判台账结论：ADR-0050 已经把边界写成「反射可及」，台账那行是 `对齐（形态差异）`，要为 stdlib 函数表开口子得另立 ADR。这里的用例只负责把差异钉住，供将来重开讨论时直接引用。
- **`private` 的断言写成整表相等**：`pri` 前缀下 `KEYWORDS` 只有 `private` 一个命中。若将来加了新关键字，这条会红——那时该确认的是「新关键字确实该出现」，改期望值即可，不是设计缺陷。
- 2026-12-13 交付：面板 1 条（两个前缀合一例）+ 服务端 1 条。`pri` 的整表断言按预期只有 `private`；`mutableL` 弹窗不开。
