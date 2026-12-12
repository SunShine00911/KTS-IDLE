# 01: 服务端正向——能原样搬的 5 条

**Status:** done（2026-12-13，`ScriptNamespaceTest` +4；`:core:fastTest` 144 例 1 跳过、`:app:fastTest` 739 例、detekt 零报告、`./gradlew build` 绿 5m15s）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C 的「5 条可原样搬」；ki `CompletionTest.kt`
**Blocked by:** 无

## 要什么

在 `core/src/test/kotlin/ktsidle/core/ScriptNamespaceTest.kt` 加 4 条用例。第 5 条（字符串/注释）已覆盖，本单只登记，不写代码。

**1. `a named receiver answers the members it has`**（ki `membersOfReceiver`）

```kotlin
val members = session.complete("greeting")
assertEquals(listOf("length"), members.filter { it.startsWith("len") })
assertTrue("substring" in members)
```

ki 用 `"abc".len`——字面量接收者。我们不做字面量接收者补全（`CompletionText` 的链只吃标识符），用夹具里的 `greeting` 等价；「类型是 `Int`」那条断言去掉，`Complete` 响应只回名字。

**2. `completion leaves the history where it was`**（ki `completionDoesNotAffectHistoryOrNumbering`）

用**专用会话**，不碰类上那个共享的：

```kotlin
val fresh = DefaultKtsSession()
assertTrue(fresh.evaluate("1 + 1").errors.isEmpty())          // res0
repeat(3) { fresh.complete(""); fresh.complete("greeting") }
val next = fresh.evaluate("2 + 2")                            // 必须仍是 res1
assertEquals("4", next.value)
assertTrue(next.errors.isEmpty(), "补全把历史推歪了：${next.errors}")
val echo = fresh.evaluate("res1")
assertEquals("4", echo.value, "补全占了结果槽：res1 不是 2 + 2 的值")
assertTrue(fresh.complete("val local = 1").isEmpty())
assertTrue(fresh.evaluate("local").errors.isNotEmpty(), "只在请求文本里出现的名字不能真的存在")
```

钉的是三件事：补全不往 REPL 历史里追加条目（追加了，下一次求值会撞 `历史不匹配`）；补全不占用结果槽（`res1` 必须还是 `2 + 2` 的值——若它被探针结果占掉，这一句拿到的是别的数或直接 unresolved）；补全**不编译**它看见的文本（`val local = 1` 求值后 `local` 仍不存在）。ki 断言的是 `currentSnippetNo` 不变，我们没有暴露槽号，用「`res1` 的值」作同构物——它比槽号更严：槽号对了但内容被占，一样红。

**3. `a failed snippet leaves no name behind`**（ki `completionAfterFailedSnippet`）

```kotlin
val fresh = DefaultKtsSession()                       // 见下：编译必须自建会话
val bad = fresh.executeScript("val broken: Int = \"s\"", tempPath("failure"))
assertTrue(bad.errors.isNotEmpty())
assertFalse("broken" in fresh.complete(""))
val good = fresh.executeScript("val fixed = 1", tempPath("failure"))
assertTrue(good.errors.isEmpty(), "失败片段之后会话必须还能用：${good.errors}")
assertTrue("fixed" in fresh.complete(""))
```

`complete("broken")` 是限定符、必然空，没有信息量——断言写成 `complete("")` 里没有这个名字。

**4. `two sessions answer from their own history`**（ki `shellsCompleteAgainstTheirOwnHistory`）

```kotlin
val first = DefaultKtsSession()
val second = DefaultKtsSession()
assertTrue(first.executeScript("val firstOnly = 1", firstPath).errors.isEmpty())
assertTrue(second.executeScript("val secondOnly = 2", secondPath).errors.isEmpty())
assertTrue("firstOnly" in first.complete(""))
assertFalse("secondOnly" in first.complete(""))
assertTrue("secondOnly" in second.complete(""))
assertFalse("firstOnly" in second.complete(""))
```

两条路径都写成 `File(tmp, "ktsidle-matrix-first.kts")` / `…-second.kts`。`executeScript` 必须有 path（ADR-0024 不替未保存文档编名字）。

**5. 字符串/注释：登记，不新增。** `CompletionTextTest` 的 `a caret inside a string or comment asks nothing` 已同时钉字符串与注释；`CompletionControllerTest` 另有「a caret inside a string is not a query」钉控制器不再往下问。重复写只会多一条永远绿的用例。

## 不做

- 不把共享会话换成每例一个：`ScriptNamespaceTest` 的 `@BeforeAll` 夹具（9 行声明）就是它贵的地方，01/02/03 都直接用它。
- 不给 `complete` 加任何参数。请求只带限定符，这是 ADR-0050 的协议形状。
- 不反射内部槽号（`nextLineNo`）：只用公开的求值语义（`res1` 的值）间接钉。测试不该伸手进实现字段。

## 用例

- 四条新用例在 `ScriptNamespaceTest`。**2、3、4 都自建会话**：`DefaultKtsSession` 的 REPL 引擎是线程亲和的，而构建里每条用例跑在 `separate_thread` 上（`junit.jupiter.execution.timeout.thread.mode.default`）——在 `@BeforeAll` 线程建的会话里编译，会直接崩在 `psi2ir` / `SymbolTableSlice$Scoped.noScope`（v2-31 记录过同一签名）。反射不编译，所以共享夹具仍可给 1 用。
- 实现期实测：03 与 04 若沿用共享会话编译，会踩同一个坑；票里已改为自建会话。
- 时间预算：01 新增约 8 次编译（2 条会话用例各 2 行、编号用例 4 次求值），都走进程内 `DefaultKtsSession`；`fastTest` 不打 `@Tag("process")`。

## Comments

- **为什么编号那条要用专用会话**：共享会话里已有 `res0`（夹具末行的 `greeting.length`），槽号随用例执行顺序漂移；专用会话从 0 开始，断言才是确定的。这也是它和 ki 用 `currentSnippetNo` 的差别：我们要自己造一个干净的起点。
- **`2 + 2` 那条比看起来重要**：如果有人把补全改成「编译探针」，最省事的实现就是把探针片段编译进会话状态——下一次真实求值立刻 `HistoryMismatch`。这条用例是那个改动的第一道闸。
- 2026-12-13 交付：4 条用例落地。红在第一轮出现过一次——失败片段用例借用共享夹具，第二次编译崩在 `psi2ir`（线程亲和，见上）；改为自建会话后绿。
