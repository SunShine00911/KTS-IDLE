# Spike：`kotlin-scripting-jsr223` 能不能接住 KTS_IDLE 的会话

**日期**：2026-12-12（实测 00:40–01:20，Asia/Shanghai）
**环境**：Temurin 21.0.13.1+2、Windows 10。构件走阿里云镜像（repo1 在这台机器上约 60 KB/s，阿里云 20 MB/s）。全部实验在一个独立 JVM 里跑，产品源码零改动、`git status` 干净。
**问题**：2.5.0 删掉了 `jvmhost/repl`（见 [上一份 spike](./2026-12-11-repl-component-forensics.md)），`kotlin-scripting-jsr223` 是唯一还留着的交互入口。它能撑起 KTS_IDLE 的会话吗——变量延续、`__FILE__`、`args`、标准输入、`@file:DependsOn`、诊断、输出捕获，各缺几分？

**2026-12-12 补（当日证伪）**：上面那句「唯一还留着的交互入口」不成立。2.5.0 同时带上了 K2 新栈——`K2ReplCompiler`（`kotlin-scripting-compiler` 的 `impl` 包）+ `K2ReplEvaluator`（`kotlin-scripting-jvm`，2.5.0 才成为公共 API），外加新构件 `kotlin-scripting-dependencies` / `-maven-all`（2.5.0-Beta1 起）承担 `@file:DependsOn`。JetBrains 的 Ki 0.6.0（2026-10-23）就是照这套完成 Kotlin 2.5 移植的。本文对 JSR-223 的评估仍然有效（它确实接不住那三项），但它不再是唯一候选；候选 B 的实测见 [K2 栈那份](./2026-12-12-k2-repl-stack-spike.md)，后续见 ADR-0052 的补注。

**结论**：**能跑，但不是等价替代。** 在 2.5.0 上用「embeddable 编译器 + `.kts` 引擎」这套最小改动就能起来，变量延续、`__FILE__`、stdin、stdout 捕获、宿主对象注入全部成立；**三处硬缺口**是 `@file:DependsOn` 不支持、`args` 只能是 `List` 不能是 `Array`、诊断没有 `getFileName()`/行号（只能解析文本）。两处软代价：每次求值 73 ms（现引擎约 39 ms），200 次求值堆涨 115 MB——历史泄漏与探针路径同量级，JSR-223 并没有把它修好。

另一条腿更贵：`main.kts` 引擎**支持** `@file:DependsOn`，但它要求把编译器从 `kotlin-compiler-embeddable` 换成 `kotlin-compiler`——因为 `kotlin-main-kts.jar` 自带一份照非 embeddable 编译器编的引擎拷贝（见「方法」里的对照），和产品现在这套 embeddable 类路径对不上。这是换一条构建线，不是加一个依赖。

## 结论先行

| 能力 | `.kts` 引擎（embeddable） | `main.kts` 引擎（需非 embeddable 编译器） |
| --- | --- | --- |
| 变量 / 函数 / 类延续 | ✅ | ✅ |
| `__FILE__` | ❌ 缺省不存在，但 `engine.put("__FILE__", File)` 后可用 | 同左 |
| `args` | ❌ 缺省不存在；`Array` 绑定直接编译失败，`ArrayList` 可用 | 同左 |
| 标准输入 | ✅ 换 `System.in` 后 `readln()` 读到 | ✅ |
| stdout / stderr 捕获 | ✅ 换 `System.out/err` 即可 | ✅ |
| `@file:DependsOn` | ❌ `Unresolved reference 'DependsOn'` | ✅ 实测解析 gson 9.3 s，后续片段可用 |
| 编译诊断 | 文本 `ERROR … (snippet_N.repl.kts:1:12)`，`getFileName()` 为 null | 同左（文件名换成 `snippet_N.repl.main.kts`） |
| 运行期异常 | `ScriptException`，message 是异常 `toString()`，无栈帧 | 同左 |
| 宿主对象注入 `engine.put` | ✅ `host.name`、`host.shout()` | ✅ |
| 冷启动 / 稳态 | 5.0 s / **73 ms** per eval | 5.4 s / 79 ms |
| 200 次求值的历史成本 | +115 MB、+216 类 | +117 MB、+212 类 |

表中能力与数字默认取 **2.5.0 + `.kts` + embeddable** 那一组（第 5 组）；`main.kts` 一列的 `@file:DependsOn` 取自第 4 组实测，其余项两侧观察一致但没有逐条重跑。2.4.21 只验了「`1 + 1` 能跑」和「坏绑定之后引擎报废」，没量延续与延迟。

## 方法

五组 classpath × 两个引擎，用三个探针（`Jsr223Probe` 主路径、`Jsr223Probe2` 绑定/stdin/imports/DependsOn、`GrowthProbe` 延迟与堆）跑：

| 组 | classpath | 结果 |
| --- | --- | --- |
| 1 | 2.4.21 全 embeddable + `main-kts` | 抛 `NoClassDefFoundError: com/intellij/openapi/util/Disposer`（非重定位名；拿的是 `main-kts` 自带的引擎拷贝） |
| 2 | 2.4.21 全非 embeddable + `main-kts` | 抛 `NoClassDefFoundError: org/jetbrains/kotlin/com/intellij/…Disposer`（重定位名；`jvm-host` 的拷贝排在前面） |
| 3 | **2.4.21 全 embeddable，去掉 `main-kts`** | ✅ `.kts` 引擎可用（只验了 `1 + 1`） |
| 4 | 2.5.0 全非 embeddable + `main-kts` | ✅ `main.kts` 引擎可用，`@file:DependsOn` 可用 |
| 5 | **2.5.0 全 embeddable，去掉 `main-kts`** | ✅ `.kts` 引擎可用（本 spike 的主读数） |

第 1、2 组不是配置写错，是同一个类在 classpath 上有**两份**：

```
kotlin-scripting-jvm-host.jar : kotlin/script/experimental/jvmhost/jsr223/KotlinJsr223ScriptEngineImpl.class
                                  → 引用 org/jetbrains/kotlin/com/intellij/…Disposer（配 embeddable）
kotlin-main-kts.jar           : kotlin/script/experimental/jvmhost/jsr223/KotlinJsr223ScriptEngineImpl.class
                                  → 引用 com/intellij/…Disposer（配非 embeddable）
```

`kotlin-main-kts` 不只提供 `MainKtsScript`，还**自带一整份引擎类**（连 `K2ReplState`、`base/` 都在），且那份是照非 embeddable 编译器编的。同包同名，先出现的那个赢；`main-kts` 按字母序通常排在 `kotlin-scripting-jvm-host` 前面，所以「带上 main-kts」几乎总是拿到非 embeddable 那份。这也解释了第 4 组为什么在非 embeddable 下能跑、而第 2 组换个顺序就死——**成败取决于 jar 顺序，不是配置对不对**。

## 四个坑（按会咬人的顺序）

### 1. `main-kts` 在 classpath 上会把 `kts` 引擎挤掉

```
# 有 main-kts：
factory=org.jetbrains.kotlin.mainKts.jsr223.KotlinJsr223MainKtsScriptEngineFactory ext=[main.kts]
getEngineByExtension("kts") -> null

# 无 main-kts：
factory=kotlin.script.experimental.jsr223.KotlinJsr223DefaultScriptEngineFactory ext=[kts]
```

`ScriptEngineManager` 只登记成功初始化的工厂；两个工厂都声明 `name=kotlin`，但扩展名一个 `kts` 一个 `main.kts`。产品发行包里现在就有 `kotlin-main-kts.jar`（`__FILE__`/`args` 靠它），所以**直接加个 jsr223 依赖会拿到 `null`**，要先把它从执行进程的 classpath 里摘出去。文章里 `getEngineByExtension("kts")` 那套例子能跑，前提正是 classpath 上没有 `main-kts`。

### 2. 同一个引擎类有两份拷贝，jar 顺序决定你要哪一半

`kotlin-scripting-jvm-host.jar` 与 `kotlin-main-kts.jar` 都含 `kotlin/script/experimental/jvmhost/jsr223/KotlinJsr223ScriptEngineImpl.class`，前者照 embeddable 编译、后者照非 embeddable 编译。谁先在 classpath 上谁赢，输的那份的 `Disposer` 引用无处可寻，报的正是上面第 1、2 组那两条 `NoClassDefFoundError`。**这条能吃掉一整天**：症状是「类明明在，却说找不到」，而两个 jar 单独看都没毛病。

### 3. 绑定一旦把合成声明写坏，整个会话连坐

`engine.put("args", new String[]{...})` 会让引擎在片段前面合成 `val args: <类型>`，而它不会渲染 Java 数组：

```
ERROR One type argument expected for 'class Array<T> : Any, Cloneable, Serializable'.
  ($$synthetic_jsr223_snippet_24.repl.kts:5:18)
ERROR One type argument expected. Use 'Array<*>' if you do not intend to pass type arguments.
  ($$synthetic_jsr223_snippet_24.repl.kts:6:77)
```

此后**每一条**片段都带着这两行一起失败，直到把绑定从 `ENGINE_SCOPE` 里移除。`List.of(...)` 同样炸，但理由更阴：引擎按运行时类声明类型，`List12` 是 `java.util.ImmutableCollections` 的包私有类，片段编译时报「exposes its package-private type」。

移除绑定后 2.5.0 能恢复（`1 + 1` 回到 2）；**2.4.21 恢复不了**，之后所有求值都抛 `RuntimeException: NoClassDefFoundError: ReplState`，引擎实际已废。若做这条路，绑定必须只用公开类（实测 `ArrayList` 可用：`args.size`=2、`args[1]`=`two`、`joinToString` 正常）。

还有一个隐蔽后果：某条片段**成功用过了**某个绑定之后，再把绑定移除，历史片段里的字段仍在，访问时抛 `java.util.NoSuchElementException: JSR-223 binding "args" is no longer available`——不是编译错，是运行时错。这决定了 `__FILE__` / `args` 只能「一次放好、全程不动」，不能按 Run 改。

### 4. `__FILE__` 只有绑定一条路，且它是「会的」

`__FILE__` 在 `.kts` 引擎里压根不是合成属性（`Unresolved reference '__FILE__'`），`engine.put("__FILE__", new File("C:/probe/demo.kts"))` 之后 `__FILE__` 是 `C:\probe\demo.kts`、`__FILE__.name` 是 `demo.kts`。也就是说 ADR-0024 那条「上下文变化 = 重置会话」在 JSR-223 上可以不成立——但代价是上面那条：绑定变更会让历史片段看到新值或直接抛错，语义比现在更不可控。

## 其余实测

- **编译错**：`ScriptException`，`getFileName()` 为 `null`、`getLineNumber()` 为 `-1`、`cause` 为 `null`；全部信息在 message 的 `ERROR … (snippet_13.repl.kts:1:12)` 里。2.4.21 的引导句是 `Error evaluation thhe snippet:`（上游拼写错误），2.5.0 改成 `Error compiling snippet:`。
- **运行错**：`ScriptException` 的 message 就是 `java.lang.ArithmeticException: / by zero`，cause 是原始异常；**没有** KTS_IDLE 现在那份过滤后的栈帧，`file:line` 得另找。
- **stdout/stderr**：换 `System.out/err` 就能按 Run 捕获，`println` 与 `System.err.println` 分别落在两个缓冲里。
- **stdin**：换 `System.in` 后 `readln()` 读到 `hello stdin`，`Ctrl+F5` 的预置文本那条路可以照搬。
- **import 与多行**：`import java.time.LocalDate` + 两行片段一次 `eval` → `SATURDAY`，可用。
- **引擎隔离**：第二个 engine 看不到第一个的 `x`（编译期 `Unresolved reference`），符合「一窗口一会话」。
- **冷启动 5.0 s**：与现在执行进程预热同量级，不是新问题。

## 对 ADR-0052 的含义

1. **「留后门」这条路是真的通的**，但只有一条腿便宜：`.kts` + embeddable，加 `kotlin-scripting-jsr223`、保留现有编译器，**丢掉 `@file:DependsOn`**。丢掉的这项产品有替代零件（`DependencyCache` / `MavenCoordinate` 已经在仓里），可以自己解析完把 classpath 交给引擎——但默认工厂没有现成的「追加 classpath」开关，得先看 `ScriptContext` 上的配置键或自定义 `ScriptEngineFactory` 能不能接，这一层未验。
2. **「留着 DependsOn」要换编译器变体**：`main.kts` + 非 embeddable。这不是换依赖，是把执行进程的整套 jar 换一条线，还要处理它和现有 `kotlin-scripting-jvm-host` 的 Disposer 命名冲突。代价远超「加一个依赖」。
3. **两条腿都比现在的引擎慢一倍、内存一个量级**：73 ms/eval vs 现引擎 39 ms 的同类读数（[2026-12-11 补全 spike](./2026-12-11-completion-and-calltip-spike.md) 的对照组），200 次 +115 MB。历史泄漏不是 JSR-223 引入的，是「每行编成一个类」的 REPL 语义本身；换引擎不解决它。
4. 综合看，**冻结仍是更便宜的选择**：JSR-223 换来的是「能编译上 2.5」，付出的是 DependsOn、args 类型、诊断/栈帧三项能力，以及一次执行进程的 classpath 手术。

## 复现

```bash
# 2.5.0 最小可用 classpath（注意：不要放 kotlin-main-kts）
kotlin-compiler-embeddable-2.5.0.jar
kotlin-scripting-compiler-embeddable-2.5.0.jar
kotlin-scripting-compiler-impl-embeddable-2.5.0.jar
kotlin-scripting-jsr223-2.5.0.jar
kotlin-scripting-common-2.5.0.jar
kotlin-scripting-jvm-2.5.0.jar
kotlin-scripting-jvm-host-2.5.0.jar
kotlin-stdlib-2.5.0.jar
kotlin-reflect-2.5.0.jar
kotlin-script-runtime-2.5.0.jar
kotlinx-coroutines-core-jvm.jar      # 编译器内部要，POM 不声明
annotations-13.0.jar                 # 生成字节码的 @NotNull，POM 不声明

java -cp "out;上述全部" Jsr223Probe
```

`Jsr223Probe` / `Jsr223Probe2` / `GrowthProbe` 是这次写的一次性驱动，留在 `%TEMP%\jsr223-spike\`，没有进仓：结论已稳定，且实现形状会随 ADR-0052 变。

## 未做的事

- **没在 2.4.21 上量稳态延迟与堆增长**：2.4.21 的引擎在第一个坏绑定之后就废了（`NoClassDefFoundError: ReplState`），只能确认「`1 + 1` 能跑」，变量延续按文章的记录算。
- **没验 `main.kts` 引擎在 2.5.0 非 embeddable 下的 `__FILE__` / `args` 绑定**：主路径（state、DependsOn）已经跑通，绑定行为在 `.kts` 与 `main.kts` 两侧观察一致，但没有逐项重跑。
- **没做自定义 `ScriptDefinition` / `ScriptEngineFactory`**：要让 `.kts` 引擎拿回 `@file:DependsOn` 与显式 classpath，这是唯一可能的入口，要单独一份 spike。
- **没测并发与取消**：JSR-223 没有超时/中断语义，靠杀进程，和现在一样；没做压力验证。
- **没测 `System.exit` / 死循环**：行为应与现在一致（进程被杀/退出），未验。

## 参考

- <https://programming-books.arslexis.io/essential/kotlin/interactive-shell-vy99mw>：`kotlin-scripting-jsr223` 的入门示例；本文第 3 组复现了它的 `kts` 扩展，并定位到「classpath 上有 `main-kts` 时扩展名会变」这个它没写的前提。
- [2026-12-11-repl-component-forensics.md](./2026-12-11-repl-component-forensics.md)：2.4.20 / 2.5.0 两处断点的取证。
- <https://kotlinlang.org/docs/compatibility-guide-22.html>：JSR-223 与 REPL 同批进入弃用周期。