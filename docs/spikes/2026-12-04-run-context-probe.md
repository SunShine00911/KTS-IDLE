# 运行上下文探针：`__FILE__` 与 `args` 能否按请求改变

日期：2026-12-04
环境：Kotlin 2.4.21（`kotlin-main-kts` / `kotlin-scripting-jvm-host`）、JDK 21.0.13、Windows 11
目的：为 ADR-0024 取证。spec 的 S5 假设「换真实路径只需换构造参数」，需要先确认这个参数能不能跟着每次 Run 变。

## 结论先行

**不能。** `__FILE__` 与 `args` 是脚本类的 final 成员，只能在 evaluator 构造时设定一次；会话内改不了。三个方向全部实测失败，第四个方向（重建 evaluator）会丢掉全部历史变量。

因此 ADR-0024 只能把运行上下文绑定在**执行进程**上，而不是绑定在运行请求上。

## 事实基线

```
println(__FILE__)          -> session.kts        (类型 java.io.File，相对路径)
println(args.size)         -> 0
val a = 41; println(a + 1) -> 42                 (历史片段正常延续)
```

`__FILE__` 取自 `MainKtsScript` 模板的 `constructorArgs`：

```kotlin
JvmReplEvaluator(
    ScriptEvaluationConfiguration { constructorArgs(emptyArray<String>(), File("session.kts")) },
    BasicJvmScriptEvaluator()
)
```

`javap org.jetbrains.kotlin.mainKts.MainKtsScript` 只暴露 `MainKtsScript(String[])` 与 `getArgs()`；`__FILE__` 是脚本类合成出来的（报错信息里写的是 `defined in Line_0_main`）。

## 实验一：注入 `val __FILE__` 覆盖

```kotlin
val __FILE__ = java.io.File("C:/probe/demo.kts")
println(__FILE__)
```

```
ERROR Platform declaration clash: The following declarations have the same JVM signature (get__FILE__()Ljava/io/File;):
    fun `<get-__FILE__>`(): File defined in Line_0_main
    fun `<get-__FILE__>`(): File defined in Line_0_main (:1:1)
```

脚本类已经为 `__FILE__` 合成了一个 getter，再声明同名顶层 val 就是同一个 JVM 签名。**注入路线死。**

## 实验二：注入 `val args`

```kotlin
val args = arrayOf("a", "b")
println(args.size)
```

编译通过，运行期：

```
java.lang.IncompatibleClassChangeError: class Line_2_main overrides final method org.jetbrains.kotlin.mainKts.MainKtsScript.getArgs()[Ljava/lang/String;
```

`args` 是 `MainKtsScript` 的 final 属性，不能 shadow。**注入路线死。**

## 实验三：`eval(scriptArgs = ...)` 覆盖 base 的构造参数

`ReplEvaluator.eval` 确实收 `ScriptArgsWithTypes`，但它是**追加**在 base 的 `constructorArgs` 之后，不是替换：

| 传入 | 结果 |
| --- | --- |
| base `(emptyArray, File("session.kts"))` | `__FILE__ = session.kts`，`args.size = 0` |
| 再追加 1 个 `File` | `wrong number of arguments: 4 expected: 3` |
| 再追加 `(Array<String>, File)` | `wrong number of arguments: 5 expected: 3` |
| 只追加 `Array<String>` | `wrong number of arguments: 4 expected: 3` |

「expected: 3」里的第三个参数是 REPL 自己加的「前序片段实例数组」，所以这个位置没有留给调用者的空档。

## 实验四：`eval` 层换 configuration

`JvmReplEvaluator.eval` 的签名（javap）：

```
public ReplEvalResult eval(IReplStageState<?>, ReplCompileResult$CompiledClasses,
                           ScriptArgsWithTypes, InvokeWrapper)
```

第四参是 `InvokeWrapper`，不是 `ScriptEvaluationConfiguration`。configuration 在构造时固定，`getBaseScriptEvaluationConfiguration()` 只读。

换 configuration 只能重建 `JvmReplEvaluator`，而 `createState` 同时重建历史——**等于清空会话**。

## 对设计的约束

1. `__FILE__`、`args` 是**进程级常量**：spawn 时给定，之后不可变。
2. 要让它们跟着文档走，只有两条路：换进程，或换设计（自定义脚本模板，但那会丢掉 `MainKtsScript` 的 `@file:DependsOn` 支持）。
3. 因此 ADR-0024 选定「上下文变化 = 重置会话」，并修正 ADR-0023 的 spawn 时机：**从「窗口可见即预热」改为「文档绑定磁盘后预热」**，否则首次 Run 的路径必然与预热进程不符，那 3.8 秒白摊。

## 复现

实验一/二的完整驱动（compiler + evaluator + `ReplCodeLine`）与实验三的四种参数组合，各自是独立的 `core` 测试；代码未留库，因为结论已稳定且实现会随 0024 换形状。需要重跑时按上面代码块重建即可。
