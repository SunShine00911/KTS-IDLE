# Spike：把执行层搬到 2.5 的 K2 REPL 栈

**日期**：2026-12-12（实测 12:50–13:12，Asia/Shanghai）
**环境**：Temurin 21.0.13.1+2、Windows 10。构件全部 2.5.0：`kotlin-compiler-embeddable`、`kotlin-scripting-compiler-embeddable`、`kotlin-scripting-compiler-impl-embeddable`、`kotlin-scripting-common/jvm/jvm-host`、`kotlin-main-kts`，外加 `kotlin-scripting-dependencies(-maven-all)` 与发行包自带的 `kotlinx-coroutines-core-jvm` / `annotations`。探针是一个单文件 Kotlin 程序，用 2.5.0 的 `K2JVMCompiler` 编译、JDK 21 运行；产品源码零改动。
**问题**：Ki 0.6 证明 2.5 上有一条**新**的 REPL 栈（`K2ReplCompiler` + `K2ReplEvaluator` + `kotlin-scripting-dependencies`）。它能接住 KTS_IDLE 的会话契约吗——变量延续、`__FILE__`、`args`、stdin/stdout、`@file:DependsOn`、诊断、性能，各缺几分？这份与 [JSR-223 那份](./2026-12-12-jsr223-repl-spike.md) 是**同一道题的两个候选**，不是续篇。

## 候选矩阵

| 候选 | 状态 | 证据 |
| --- | --- | --- |
| `jvmhost/repl`（现在用的） | 2.4.21 最后一个版本，2.5.0 删除 | [组件取证](./2026-12-11-repl-component-forensics.md) |
| `kotlin-scripting-jsr223` | 2.5 可用，但三项缺口 | 本文上篇，结论：关 |
| **K2 栈（本文）** | **2.5 可用，官方参考实现是 Ki 0.6** | 本文 |

JSR-223 的数字不在这里重跑；下表只填 K2 栈自己的读数。

## 结论

**能接住，但有一处必须自己补**：2.5 的 REPL 片段**不再继承脚本模板的基类**——`this.javaClass.superclass` 是 `java.lang.Object`，不是 `MainKtsScript`。所以 `__FILE__` / `args` 一上来都是 `Unresolved reference`。好消息是**补法成立**：先在会话里放两条前导片段（`val __FILE__ = File(...)`、`val args = arrayOf(...)`），后面所有片段就能正常看见它们——老引擎上「注入 `val __FILE__` 撞合成 getter」的死路（ADR-0024 取证时撞的墙），在新栈上不存在。

其余逐项：

| 能力 | 结果 |
| --- | --- |
| 变量 / 函数 / 类延续 | ✅ `val x=41` → `x+1`=42；`sq(7)`=49；`data class P` 可用 |
| `__FILE__` / `args` | ❌ 缺省没有；**✅ 前导片段注入后可用** |
| stdin | 未测（探针没接，见「未做」） |
| stdout / stderr | ✅ 换 `System.out/err` 即捕获 |
| `@file:DependsOn` | ✅ 走新 API：首解析 488 ms（`~/.m2` 已有 gson；冷解析见下文），下一片段 `Gson().toJson` 出 `{"a":1}` |
| 编译诊断 | ✅ 有消息与行列（`(1:12)`），但 `ScriptDiagnostic.code` 恒为 `-1` |
| 运行期异常 | ✅ `ResultValue.Error`，cause 是原始异常；无栈帧过滤 |
| 启动 / 稳态 | 1.4 s 建栈，首个片段 2.8 s，稳态 **60–68 ms/eval** |
| 200 次求值的历史成本 | 堆 **+114 MB**（三次：98.8→212.4、105.3→219.3、105.5→219.7） |

## 方法

单个 `K2Probe` 进程内直连 API，不用协议：

```kotlin
val history = FirReplHistoryProviderImpl()
val host = ScriptingHostConfiguration(defaultJvmScriptingHostConfiguration) {
    repl {
        firReplHistoryProvider(history)      // 缺了它，历史不接
        isReplSnippetSource { _, _ -> true }
    }
}
val compilation = createJvmCompilationConfigurationFromTemplate<MainKtsScript> {
    jvm { dependenciesFromClassloader(K2Probe::class.java.classLoader, wholeClasspath = true) }
}.with { hostConfiguration(host) }
val state = K2ReplCompiler.createCompilationState(
    ScriptDiagnosticsMessageCollector(null), Disposer.newDisposable("k2-probe"), compilation, host
)
val compiler = K2ReplCompiler(state)
val evaluator = K2ReplEvaluator()
```

每个片段：`compiler.compile(listOf(src.toScriptSource("Line_$n.kts")), cfg.with { repl { currentSnippetNo(n) } })`，再 `evaluator.eval(linked, evaluationConfig)`，全程 `runBlocking`。

## 两处踩空（都记下来，免得下次重踩）

### 1. 没有历史提供者，历史就是断的

只建栈、不设 `firReplHistoryProvider` 时，第一个片段编译成功，但从第二个开始 `x` / `sq` / `P` 全部 `Unresolved reference`；而某些片段干脆抛 `IllegalStateException: Unable to get target class for script: Line_1.main.kts`。接上 `FirReplHistoryProviderImpl()` 之后两者一起消失。

本次是「接历史提供者」与「片段名改用模板的 `fileExtension`」两处同时改的，**没有单独隔离**哪一处治好了 `Unable to get target class`。谁要复现，先只接历史提供者试一次。

### 2. 模板只给编译配置，不给基类

`createJvmCompilationConfigurationFromTemplate<MainKtsScript>()` 的 `fileExtension` 被尊重（片段名必须是 `Line_N.main.kts`），但**生成的片段类 `Line_N_main` 继承 `java.lang.Object`**：

```
[class name] this.javaClass.name        -> Line_8_main
[superclass] this.javaClass.superclass  -> java.lang.Object
```

旧引擎（`JvmReplCompiler`）里片段类继承 `MainKtsScript`，`__FILE__` / `args` 是它父类的构造参数；新栈把这一层拿掉了。Ki 不提供这两个名字，所以它的探针里看不出来——这是 **KTS_IDLE 独有的一笔债**。

补法（实测）：

```
[prelude __FILE__] val __FILE__ = java.io.File("C:/probe/demo.kts") -> Unit
[prelude args]     val args = arrayOf("one", "two")                  -> Unit
[__FILE__.name]    __FILE__.name -> demo.kts
[args.size]        args.size     -> 2
[args[0]]          args[0]       -> one
```

## 2.4.21 能不能先预演

对着发行包 `lib/` 里的 2.4.21 jar 做静态比对：

- `K2ReplCompiler.createCompilationState(collector, Disposable, compilation, host)` **签名完全一致**（只差 embeddable 的重定位）。
- `K2ReplEvaluator` 在 2.4.21 只有 `org.jetbrains.kotlin.scripting.compiler.plugin.impl` 里的那份，`eval(LinkedSnippet, ScriptEvaluationConfiguration)` 签名与 2.5 的公共版一致。
- `firReplHistoryProvider` 在 2.4.21 存在；**`currentSnippetNo` 不存在**（2.5 才加的片段编号配置键）。

结论：**不能**在 2.4.21 上把这条栈预演一遍——API 形状不同，先在 2.4 写一版，到 2.5 还要再改一次。要动就一次动到 2.5。

## 对 ADR-0052 的含义

1. **「跨线 = 重写执行层」的估值要下调，但不是零。** 编译、求值、历史、依赖解析都有现成件；产品自己要补的是 `__FILE__` / `args` 的前导注入、运行上下文与片段历史的对应关系、stdin 握手、诊断映射（`code` 恒为 -1，要靠消息文本与行列）。
2. **`@file:DependsOn` 不再是死结。** 新 API（`kotlin-scripting-dependencies` + Maven resolver）实测可用，代价是发行包要多带两枚 jar（0.06 MB + 6.4 MB），并把 resolver 接进 `refineConfigurationOnAnnotations`。
3. **性能与内存与旧栈同量级**：60–68 ms/eval、200 次 +114 MB。历史泄漏不是引擎选型能解决的，是「每行编一个类」的 REPL 语义本身。
4. **一次动到 2.5**，不能分两步；且 `K2ReplCompiler` 在 `impl` 包，与 Ki 一样得吃内部 API——稳定性风险与现在吃 `jvmhost/repl` 同级，不是更好也不是更坏。

## 复现

```bash
# 编译探针（2.5.0 的编译器，跑在 JDK 21 上）
java -cp "kotlin-compiler-2.5.0.jar;kotlin-stdlib-2.5.0.jar;kotlin-reflect-2.5.0.jar;kotlinx-coroutines-core-jvm.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -classpath "<2.5.0 十个 jar + main-kts + dependencies 两枚 + coroutines + annotations>" \
  -d out -no-stdlib -no-reflect K2Probe.kt

# 运行
java -cp "out;<同样的 classpath>" K2Probe
```

`K2Probe.kt` 是一次性驱动，留在 `%TEMP%\k2-probe\`，没有进仓。

## 未做

- **stdin**：探针里没接 `System.in`，`readln()` 那条路未测；JSR-223 那份验过「换 `System.in` 就够」，K2 栈应当同理，但没有证据。
- **`__FILE__` / `args` 的**换值**语义**：前导片段是 `val`，同一会话里改不了；要跟着文档走，得改成 `var` 并在每次 Run 前重赋值，或每次重建会话。ADR-0024 的「上下文变化 = 重置会话」在新栈上是否还成立，没测。
- **诊断的 `code` 为什么恒为 -1**：没查上游；如果只是没传 `-Xrepl` 标志，值得再试一次。
- **中止 / 超时**：K2 栈没有取消语义，探针没测长片段与 `System.exit`。
- **`main.kts` 的 `@file:Import`、`@file:Repository`**：只验了 `DependsOn` 一条注解。
- **Ki 的补全/类型探针**（`K2ReplIdeServices`）没接；那是另一件事（补全），不在本 spike 范围。

## 参考

- [Ki 0.6.1 源码](https://github.com/Kotlin/kotlin-interactive-shell/releases/tag/v0.6.1)：`Shell.kt` 的 `createReplState` 与 `plugins/DependenciesPlugin.kt` 是本探针的直接蓝本。
- [JSR-223 评估](./2026-12-12-jsr223-repl-spike.md)：候选 A 的否定结论。
- [组件取证](./2026-12-11-repl-component-forensics.md)：2.4.20 / 2.5.0 的两处断点。