# 04: 文本层缺口——未运行的声明、lambda 参数、调用表达式

**Status:** done（2026-12-13，`CompletionControllerTest` +3；同一轮的 144 / 739 与 build 绿）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C 的「10 条缺口」中依赖编辑器文本的三条
**Blocked by:** 无（只动 `CompletionControllerTest`）

## 要什么

在 `app/src/test/kotlin/ktsidle/app/CompletionControllerTest.kt` 加 3 条 `gapXxx`。它们的共同点：**缺口的证据在「请求发了什么」上，不在服务端返回了什么**——所以落控制器，不落 `ScriptNamespaceTest`。

> ADR-0054 说缺口「同文件、命名 `gapXxx`」，并把落点列为 `ScriptNamespaceTest` / `CompletionControllerTest` / `PanelViewTest` 三者之一。这三条选控制器：放进 `ScriptNamespaceTest` 只能写成「对任何名字都成立」的空话（服务端拿不到文本，无从失败）。按「断言钉在能红的那一层」选文件，不改变缺口判断。

**`gapNoNamesFromUnrunText`**（ki `declarationsInCurrentSnippet` 的本地 val 部分）

```kotlin
onEdt {
    field.text = "val local = 1\nloc"
    field.caretPosition = field.text.length
    controller.forceOpen()
}
assertEquals(listOf(""), queue.calls.map { it.first }, "请求只带标识符链，不带上下文")
onEdt { queue.answer(listOf("location")) }
assertEquals(listOf("location"), view.items)
assertFalse("local" in view.items, "还没运行的 val 不在命名空间里")
```

答 `location` 不是 `greeting`：前缀是 `loc`，`Candidates.merge` 会按前缀过滤，答 `greeting` 只会让弹窗关掉——那是票面初稿写错的地方，已按实现改正。

真正会红的是第一句：任何「把缓冲区喂给服务端再编译」的实现都会让请求不再是 `""`。`assertFalse("local" in view.items)` 只是把界面行为写下来（fake 本来就没返回它），注释里要说明这一点，别让下一个人以为它是主断言。

ADR-0054 把「未提交文本里的局部变量」记为**不算缺口**（ki 的超前能力，IDLE 的 `dir()` 也看不见）。这里仍留一条负向断言，因为它是「我们没接编译探针」这个决定的 tripwire——与台账第 1 节第四项排除对应。

**`gapNoLambdaParameterCandidates`**（ki `localsAndLambdaParameters` 的 lambda 部分）

```kotlin
onEdt {
    field.text = """listOf("a").map { it.len"""
    field.caretPosition = field.text.length
    controller.forceOpen()
}
assertEquals(listOf("it"), queue.calls.map { it.first }, "lambda 参数被当成限定符原样发出")
onEdt { queue.answer(emptyList()) }
assertFalse(view.visible, "服务端不认识 it，弹窗不该出现")
```

`CompletionText` 把 `it.len` 读成「限定符 `it`、前缀 `len`」，它不知道 `it` 是 lambda 参数——所以请求照发，服务端按「解析不到值」回空。ki 能补出 `length`（它真编译了那段代码），我们补不出。**这就是缺口本身**：不是界面发错了请求，是服务端没有类型/作用域信息。

**`gapNoCompletionAfterACallExpression`**（ki `incompleteCode`）

```kotlin
onEdt {
    field.text = "println(listOf(1, 2).fi"
    field.caretPosition = field.text.length
    controller.forceOpen()
}
assertTrue(queue.calls.isEmpty(), "调用表达式之后的链不算接收者，连请求都不发")
assertFalse(view.visible)
```

`CompletionText.completionAt` 在 `).` 处返回 null（链以 `.` 开头），控制器因此不问。ki 会把这段补成可编译片段再探，我们不做——ADR-0050 第三条排除（限定符是调用表达式）。`CompletionTextTest` 的 `a call-style chain asks nothing` 已钉纯函数，这条钉「控制器确实没问」，两层都留。

## 不做

- **不为了「让请求更聪明」去解析 lambda / 局部作用域**：那是编译探针的活，ADR-0054 决定 A 已排除。
- **不改 `CompletionText`**：三条缺口都不是它的错；它按「标识符链」这一条规则工作，规则本身没错。
- **不在面板层重写一遍**：控制器是请求的唯一出口，`PanelViewTest` 再钉一次只会重复。

## 用例

- 3 条都在 `CompletionControllerTest`，用既有的 `field` / `queue` / `view` 夹具，零编译、零开窗。
- 断言分两层：请求列表（主断言）+ 弹窗状态（行为）。
- 三条用例名都以 `gap` 开头，与 03 的服务端缺口同一命名法。

## Comments

- **为什么这三条不写「服务端返回空」**：`complete("it")` 对任何没有该名字的会话都是空，写成服务端断言无法区分「缺口」与「名字恰好不存在」。只有把「请求里带了什么」钉住，缺口才有证据。
- **`it` 这条最容易被误解成 bug**：注释要写「服务端没有 lambda 作用域，这是已知缺口，不是 `CompletionText` 解析错」。解析没错——`it.len` 的限定符就是 `it`。
- **未运行的 val 与 lambda 参数分开两条**：ADR-0054 把前者记「不算缺口」（ki 超前），后者记缺口（作用域信息）。合并成一条会让台账那两个不同的结论落到同一个名字上。
- 2026-12-13 交付：3 条全绿。`it.len` 的限定符确实是 `it`；调用表达式后控制器一次请求都不发。
