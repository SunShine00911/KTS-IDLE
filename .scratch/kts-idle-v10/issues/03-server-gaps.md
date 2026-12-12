# 03: 服务端缺口——扩展、类型表、包、静态成员、可空、泛型

**Status:** done（2026-12-13，`ScriptNamespaceTest` +7，其中 2 条自建会话；同一轮的 144 / 739 与 build 绿）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 C 的「10 条是缺口」；ADR-0050 的三条边界
**Blocked by:** 01、02（同一测试文件，串行改）

## 要什么

在 `ScriptNamespaceTest` 加 7 条 `gapXxx` 负向断言。它们是 tripwire：现在全绿（服务端返回空），一旦有人接上 K2、编译探针或别的候选来源，红的用例会把他带回 ADR-0050 / ADR-0054。

**`gapNoExtensionCompletion`**（ki `extensionsOfReceiver`）

```kotlin
val members = session.complete("xs")
assertTrue("size" in members, "成员本身必须还在：$members")
assertFalse(members.any { it in setOf("map", "filter", "mapNotNull", "sorted", "take") }, "扩展不是 JVM 成员：$members")
```

用 `map` / `filter` / `mapNotNull` / `sorted` / `take`——都是 Kotlin 扩展，`Arrays$ArrayList` 上没有。**不要写 `forEach`**：它是 `Iterable` 的 Java 默认方法，真在成员表里。

**`gapNoDeclaredExtensionOnReceiver`**（ki `historyExtensions`）

```kotlin
// 自建会话：REPL 引擎线程亲和，共享夹具里不能编译（v2-31，v10-01 实测）
val fresh = DefaultKtsSession()
val path = tempPath("extension")
assertTrue(fresh.executeScript("val greeting = \"hello\"", path).errors.isEmpty())
assertTrue(fresh.executeScript("fun String.shout() = uppercase() + \"!\"", path).errors.isEmpty())
assertFalse("shout" in fresh.complete("greeting"), "脚本内扩展不在接收者的成员表里")
```

脚本里的顶层扩展编译成脚本类上的方法（首参是接收者），不是 `String` 的成员，所以接收者上永远看不到它。**已知且本批不动**：它会以裸名字出现在 `complete("")` 里（脚本类的 public 方法都进命名空间），本单不为这个行为写断言——那是另一个取舍（要不要过滤「首参是接收者的方法」），得单独立票。

**`gapNoClassifiers`**（ki `classifiers`）

```kotlin
assertFalse("StringBuilder" in session.complete(""), "命名空间里没有任何 stdlib 类型名")
assertTrue(session.complete("StringBuilder").isEmpty())
```

第二条对任何非值都成立（限定符不是值就是空），真正钉的是第一条。用户**自己声明的**类在候选里（`Point`，既有用例已钉），缺的是语言/stdlib 的类型表——这正是 ADR-0050 第二条排除。

**`gapNoPackageQualifiers`**（ki `javaPackageClassifiersArePublicTopLevelNames` + `kotlin.math.ab`）

```kotlin
assertTrue(session.complete("java.util").isEmpty())
assertTrue(session.complete("kotlin.math").isEmpty())
```

`resolve` 的第一步是 `lookupRoot`：在脚本实例的字段里找 `java` / `kotlin`，找不到就结束。包名从来不是值。

**`gapNoStaticMembers`**（ki `qualifiers` 的 `Integer.MAX_VALUE`）

```kotlin
assertTrue(session.complete("Integer").isEmpty(), "类名的静态成员不在「实例字段 + 访问器」路径上")
assertTrue(session.complete("Point").isEmpty(), "自己声明的类名也一样：类名不是值")
```

第二条把「不是 JDK 的问题」说清楚：`Point` 明明在候选里，`complete("Point")` 仍然空——因为限定符必须解析到一个**值**。

**`gapNoNullableReceiverSupport`**（ki `nullableReceiverOnlyOffersApplicableExtensions`）

```kotlin
val fresh = DefaultKtsSession()                       // 同样自建：编译不能借用共享夹具
val path = tempPath("nullable")
val declared = fresh.executeScript("val nothing: String? = null", path)
assertTrue(declared.errors.isEmpty(), "夹具声明失败：${declared.errors}")
assertTrue("nothing" in fresh.complete(""), "可空 val 本身是候选")
assertTrue(fresh.complete("nothing").isEmpty(), "值为 null 时一个成员都不给，连 isNullOrEmpty 也没有")
```

我们不建模可空性：`lookupRoot` 跳过 null 值，于是连「可空类型上能用的成员」都给不出来。ki 的断言是「`nullableString.` 不给 `length`、给 `isNullOrEmpty`」；我们是「两边都不给」——同一个缺口的更粗糙版本。

**`gapNoGenericExtensionMatching`**（ki `genericExtensionsMatchReceiverArguments`）

```kotlin
val members = session.complete("xs")
assertFalse(members.any { it in setOf("sum", "flatten") }, "泛型扩展要元素类型才能匹配：$members")
assertTrue(session.complete("listOf(listOf(1))").isEmpty(), "调用型限定符不进解析")
```

`sum` / `flatten` 与上一条的扩展是同一个根因（反射看不见扩展），这里单独留一条是因为 ki 按「类型实参匹配」单列了场景；将来若上了 K2，这两条会一起变绿，改的人会看到是同一件事。

## 不做

- **不补任何候选**：不改 `ScriptNamespace`，不加类型表、不解析类名、不建模可空性。
- **不把 `shout` 从 `complete("")` 里过滤掉**：见上，另一个取舍。
- **不写「缺口清单」到产品代码注释**：缺口是测试的事，产品代码注释只写「为什么这样够了」（ADR-0050 已有）。

## 用例

- 7 条全部在 `ScriptNamespaceTest`。其中 `gapNoDeclaredExtensionOnReceiver` 与 `gapNoNullableReceiverSupport` **自建会话**（各 2 次 / 1 次编译）：REPL 引擎线程亲和，共享夹具里只能反射、不能编译（v10-01 实测，v2-31 记录过崩溃签名）。其余 5 条纯反射，复用共享夹具。
- 每条都先断言「正向的一半还在」（`size`、`nothing` 在候选里），避免用例因为夹具坏掉而以空对空通过。

## Comments

- **负向断言的价值在「谁会把它弄红」**：现在它们全是「服务端返回空」。真正会让它们红的只有一类改动——候选来源从反射换成编译/类型分析。那正是 ADR-0054 决定 A 排除、但留了重开信号的那条路。用例名带 `gap` 是为了让红的输出自己说明「这是已知缺口，不是回归」。
- **`Point` 那条容易被误读成「类名补全坏了」**：它钉的是限定符语义（`complete` 的参数是「点号左边的值」），不是候选表。注释里要写这一句，否则下一个人会去「修」`resolve`。
- 2026-12-13 交付：7 条负向断言全绿。`shout` 与 `nothing` 两条按线程亲和改成自建会话（原票借用共享夹具的写法会崩）。
