# Spike：补全与调用提示，到底要不要 K2

**日期**：2026-12-11
**环境**：**JDK 25**（含 Kotlin 2.4 的 REPL）。注意：ADR-0049 之后产品的基线是 **JDK 21**，所以本文的延迟与内存数字**不是**基线环境下的读数，也没有在 21 上重测；它们在 spike 里只回答「两个数量级的差」与「探针不可回滚」这两件事，交付时的行为由 `ScriptNamespaceTest` 在 JDK 21 上重新钉（包私有类拒绝 `setAccessible` 就是 21 的行为）。
**问题**：台账把「Show Completions / Show Call Tip」判为 `延后`，理由是「需要 K2 分析 API 拿符号集」。这个理由成立吗？如果补全照 IDLE 的做法——在活命名空间里反射、不求类型——我们能不能用一条协议请求换来可用的候选表？代价与坑在哪？
**代码**：`build/spike/completion/`（一次性验证，`./gradlew clean` 后即消失；产品源码零改动，临时补丁已回退）
**结论**：**K2 不是这条的入场券，反射能给出一个能用的补全；但它的边界比台账设想的窄，而且比「走 evaluate 探针」便宜两个数量级。** 具体三条：

1. 宿主侧反射 + 一条新请求 = **0.35 ms/次**（200 次 70 ms），不编译、不跑用户代码、不动会话历史。
2. 反过来，用 `Evaluate` 发一条「探测表达式」= **233 ms/次**，且**无法回滚**：每次探测往 REPL 历史里钉一行，200 次之后子进程堆 196 → 801 MB、命名空间多出 252 个 `res*`。这条路要直接否掉。
3. 反射的成员表在**用户自己的类型**上很干净（数据类 5 条），在**库类型**上不合格（`String` 给 111 条，大半是 JDK 内部方法，且 Kotlin 扩展函数一条都没有）。扩展函数要靠泛型边界分析才能过滤干净——那才是 K2 的活。所以补全的「做」应限定为用户命名空间 + 反射可读成员 + 关键字；扩展函数与类型感知留给将来。

## 方法

四段实验，越往后越接近产品：

| 段 | 位置 | 问的是什么 |
| --- | --- | --- |
| A | 进程内，直接持有 `JvmReplCompiler` / `JvmReplEvaluator` 的 state | `dir()` 等价物能看见什么？成员质量如何？历史能不能回滚？ |
| B | 真实 `ProcessSession`，只用**现有**协议 `Evaluate` | 把探测写成一条长表达式发过去，值多少钱、脏到什么程度 |
| C | 真实 `ProcessSession` + 临时加的 `RequestKind.Complete(5)` | 一条新请求 + 宿主侧反射：延迟、稳定性、副作用 |
| D | 进程内 | 用 stdlib 门面类补扩展函数，能不能把质量补回来 |

C 段的补丁只碰五处，量完即回退（`git status` 干净）：`RequestKind.Complete(5)`、请求 payload 复用 `source` 槽、`KtsSession.complete(qualifier)`（带默认实现，测试替身不受影响）、`HostMain` 的应答分支、`ProcessSession.complete` 走 `context = null` 的 `request(...)`（与 Check 同构，结构上保证它不换 run context、不重置会话）。

## 实测

### 1. 一条请求 vs 一条探针

| 做法 | 中位延迟 | 200 次总耗时 | 会话历史 | 子进程堆 | 副作用 |
| --- | --- | --- | --- | --- | --- |
| `complete(qualifier)`（新请求 + 反射） | **0–1 ms** | **70 ms** | 不变 | 81 → 99 MB | 无 |
| `Evaluate(探测表达式)`（现有协议） | **233 ms** | 34 s | +200 行 | 196 → **801 MB** | 探针里的 `println` 直接进控制台 |
| `Evaluate("greeting.length")`（对照组） | 39 ms | — | +1 行 | — | 无 |

同一台机器、同一个子进程、热态。`complete` 的 0.35 ms 里已经包含了协议往返与反射本身（进程内单测同口径反射 < 1 ms），也就是说跨进程这条路径的开销可以忽略：真正贵的是编译，而 `complete` 不编译。

### 2. 命名空间不是继承链

Kotlin 2.4 的 REPL 把每一行编成一个**独立类** `Line_N_main`，直接继承 `MainKtsScript`；前几行的实例挂在合成字段 `$$earlierScripts: Object[]` 里。按 `superclass` 走，只看得到最后一行声明的东西——第一次实验就是这么只捞出 `file` 一个的。这是整个功能的地基，也是 Kotlin 升级最容易碎的地方（见遗留风险）。

能看见的东西（8 行声明之后）：

```
Line_7_main fields=[$$earlierScripts, args, __FILE__, file]
Line_6_main fields=[$$earlierScripts, args, __FILE__, greeting]
…
顶层候选: bump, counter, file, greeting, hits, p, xs
```

`Point` 这类**类声明**不在字段里，在各行实例的 `declaredClasses` 里（已验证可见）；`res0`、`res5` 这类是 REPL 给每条表达式行的返回值找的落脚字段，`getRes*` 是它的 getter——两者都必须滤掉，否则每按一次 F5 就往候选表里加两条垃圾。

### 3. 成员质量：用户类型干净，库类型不合格

| 值 | Java 反射（原始） | 只留 public | kotlin-reflect |
| --- | --- | --- | --- |
| 用户 `data class Point` | 5 | 5 | 8 |
| `List<Int>` | 31 | 22 | 41 |
| `Int` | 51 | 43 | 31 |
| `String` | 111 | 53 | 24 |
| `File` | 57 | 44 | 62 |

- 原始反射的噪音是**JDK 内部**：`String` 里的 `checkBoundsBeginEnd`、`decode2`、`toStringUTF16`、`malformed3`，`Int` 里的 `formatUnsignedIntUTF16`、`digits`，`List` 里的 `outOfBoundsMsg`、`finishToArray`。只留 `public` 能砍掉一半以上（111 → 53），剩下的仍混着 `CASE_INSENSITIVE_ORDER`、`serialVersionUID` 这类静态常量。
- kotlin-reflect 更「Kotlin 味」（`Int` 给的是 `div`/`plus`/`dec` 而不是 `divideUnsigned`），但 `File` 反而更多，且仍然**一条扩展函数都没有**。
- 用户脚本里的 `val`/`var` 是**字段**，不是 `getX()`：所以「字段优先、getter 折叠成属性名」这条规则在用户类型上产出的是 `greeting`，不是 `getGreeting`——质量正好。

**接口回退是必须的**：`listOf(1,2,3)` 的运行时类是包私有的 `java.util.Arrays$ArrayList`，`setAccessible(true)` 会被模块系统拒绝（`InaccessibleObjectException`）。改成「成员所在类不 public 时，去它的接口上找同名无参方法」，`xs.size` 立刻解析成功。不做这一步，`foo.size`、`foo.length` 这类最常见的限定符会全部失手。

**数组是个洞**：`intArrayOf(1,2)` 的 `javaClass` 上 `declaredFields`/`declaredMethods` 都是空的——连 `xs.size` 都只有扩展函数能提供，纯反射下候选表直接是空列表。

### 4. 扩展函数：门面类能补，但补不干净

把 `kotlin.text.StringsKt`、`kotlin.collections.CollectionsKt`、`kotlin.collections.ArraysKt`、`kotlin.io.FilesKt` 等门面类的 public 静态方法扫出来，按「第一个参数类型接受该接收者」过滤：

| 值 | public 成员 | 猜出来的扩展 | 合并 | 扩展占比 |
| --- | --- | --- | --- | --- |
| `String` | 53 | 228 | 263 | 86% |
| `List<Int>` | 22 | 204 | 218 | 93% |
| `File` | 44 | 51 | 95 | 53% |
| `int[]` | 0 | 142 | 142 | 100% |

看着很划算，直到看内容：`String.generateSequence`、`String.listOf`、`String.sequenceOf`、`String.createTempDir`、`String.associateBy$default`、`access$reverseElementIndex` 都在里面。原因是泛型擦除——`generateSequence(seed: T?, …)` 的第一个参数擦成 `Object`，于是接受一切。用 `genericParameterTypes` 的边界也救不回来（`T` 的边界就是 `Any?`），唯一能分辨的办法是看类型参数是否出现在返回类型里——**那就是类型分析**。

所以扩展函数不是「顺手多给一点」，而是「要么不做，要么上 K2」。这也正好把台账那条延后理由放回它该在的位置：**延后的是扩展函数与类型感知，不是补全本身**。

### 5. 「求值限定符」这个坑，和 IDLE 一样真，而且我们这边更贵

IDLE 的 `get_entity` 就是 `eval(what)`，所以 `self.method().` 会把方法再调一遍。这里同样：

| 实验 | 结果 |
| --- | --- |
| 在会话里 `eval("bump()")` | `hits` 0 → 1，探针自己的 `println("SIDE-EFFECT")` 进了控制台 |
| 通过协议 `Evaluate(probe("bump()"))` | 同上，`stdout='SIDE-EFFECT'`，`hits=1` |
| 反射版 `complete("bump()")` | 空列表，不执行任何代码，`hits` 仍是 0 |

差别在于**能不能恢复**。`history.pop()` 看起来能用（peek 掉一行、下一句还能跑），实际已经坏了：

```
pop() success=true size=30
read 'fresh': java.lang.ArrayIndexOutOfBoundsException: Index 32 out of bounds for length 32
read again : Cannot invoke "Line_32_main.getFresh()" because "this.$$earlierScripts[32]" is null
```

编译器记住的行号比历史多一行，下一次生成的代码会去索引一个不存在的槽位。**探针行钉进去就拔不出来**——这一点决定了「用 evaluate 做补全」的方案不能靠「反正显示完就撤掉」来自救。

## 对设计的直接影响

1. **补全做成一条请求，不做成一条表达式。** `Complete(qualifier)`，宿主侧反射，`context = null` 与 Check 同构。响应直接复用 `value`（换行分隔）就够：`String` 那 111 条编码后约 2 KB，离 64 MB 的帧上限差得远。协议版本要不要 +1 是发布纪律问题，不是能力问题。
2. **限定符只解析、不求值。** `p`、`p.x`、`file.name`、`greeting.length` 这类「标识符 + 属性链」全部可反射解析（0 ms）；`bump()`、`xs.filter { … }` 这类调用型限定符**返回空**。IDLE 在这里会 eval，我们选择不跟：代价是 233 ms + 不可回滚的历史污染，换来的只是「调用结果上再补全」这一种边缘场景。这条差异要写进台账，算「对齐（形态差异）」而不是「缺」。
3. **候选表在客户端再过一道。** 服务端只给名字，前缀过滤、大小写、排序、去重、关键字合并都在 `app`——那里已经有 `KotlinSyntax.KEYWORDS`（现在是 private，需要开一个口）。`res\d+` / `getRes\d+` / `$$earlierScripts` / `__FILE__` / `args` / `main` 属于服务端就该滤掉的，别让界面去猜。
4. **扩展函数不做。** 除非有一天上 K2；`String.uppercase()` 不会出现在候选表里，这是这个方案的已知代价，要写在台账那一行的括号里，不能假装没有。
5. **触发方式里，Tab 是唯一需要单独决策的。** Ctrl+Space 强制、`.` 之后 2000 ms 自动弹都是纯新增，不碰任何现有手感。但 Tab 现在有明确语义——填到下一个缩进档（`TabStops`，ADR-0045 量过的三档宽度）；让「Tab 有前缀时先试补全」插进来，等于改写一个已经有测试钉住的按键。建议先只做 Ctrl+Space + 自动弹，Tab 单独开一单、单独定。
6. **调用提示比预想的便宜，而且不用词法解析缓冲区。** 用户自己写的 `fun` 参数名在 **kotlin-reflect** 里有（`name`、`times`、`loud`），Java 反射只有 `arg0/arg1`（`isNamePresent=false`）；JDK 方法两边都没有名字。所以：用户函数用 kotlin-reflect 拿「名字 + 类型 + 有没有默认值」，库函数退化成 `(...)`——和 IDLE 的退路一致，但拿参数的路径比「解析源码里的 fun」更准（不用管多行签名、注释、字符串里的干扰）。注意 `parameters` 的第一个是隐式接收者（脚本实例），要丢掉。

## 建议的下一步

- 立一条 ADR，取代 ADR-0007 里对补全的否决、并把 ADR-0040 结尾那句「补全仍然不做」改掉：定「反射可及」为补全的能力边界，写清三条排除（扩展函数、调用型限定符、数组成员）与理由。
- 台账改两处：`Show Completions` 的延后理由从「需要 K2」改成「扩展函数需 K2；其余本阶段可做」；`Show Call Tip` 同理，并注明参数名走 kotlin-reflect、库函数退化成 `(...)`。
- 实现顺序建议：协议 + 反射 + 关键字（一张工单）→ 弹窗与 Ctrl+Space/自动弹（一张）→ 调用提示（一张）→ Tab 触发（单独决策）。第一张就能用 `complete()` 的进程内单测把「`$$earlierScripts` 链、字段优先、接口回退、`res*` 过滤」四条钉死。

## 遗留风险

1. **`$$earlierScripts` 与 `Pair<KClass, instance>` 都不是公开 API。** 前者是合成字段，后者是 `JvmReplEvaluatorState` 历史项的**运行时**形状（声明类型是 `EvalClassWithInstanceAndLoader`，实际给的是 `Pair`——第一次按声明类型强转直接 `ClassCastException`）。Kotlin 小版本升级就可能变。必须像 ADR-0044 的 tripwire 一样，用一条测试钉住「会话里第 1 行声明的名字能被第 N 行看见」，升级时它先红。
2. **反射在 JDK 类型上是只读的幸运。** 包私有类（`Arrays$ArrayList`）需要接口回退；某些类会直接抛 `InaccessibleObjectException`；数组没有成员。三件事都要在过滤层里当成「返回空」而不是异常。
3. **候选表尺寸。** `String` 111 条、`File` 57 条：弹窗必须能滚动/截断，且服务端应当带上一个上限（IDLE 也有 `maxlines` 的设置）。信号量我自己定不了，实现时按 100 条封顶、前缀匹配优先。
4. **第一次 Ctrl+Space 可能撞上冷启动。** `complete` 走 `request()`，没有子进程时会先 spawn（实测 3.4–3.7 s）。UI 只应在 `SessionState.Ready` 时触发，否则用户会在「补全」这个动作上等四秒。

## 复现

```bash
cd D:/PROJECTS/KTS_IDLE
B=distribution/build/bundle/kts-idle
J="D:/Develop-envs/microsoft-jdk-25.0.5.1-windows-x64/jdk-25.0.5.1+2/bin/java.exe"
CP="$(ls $B/lib/*.jar | sed 's#^#D:/PROJECTS/KTS_IDLE/#' | paste -sd';')"

# A / D / 参数名 / 类声明：进程内，纯 JDK + 包内 jar
"$J" -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -classpath "$CP" \
  -d build/spike/completion/classes build/spike/completion/ProbePartA.kt
"$J" -cp "$CP;build/spike/completion/classes" ProbePartAKt

# B：现有协议，Evaluate 探针（无需改产品代码）
"$J" -cp "$CP;build/spike/completion/classes" ProbePartBKt

# C：需要先打上 RequestKind.Complete 的临时补丁（见上「方法」一节），然后
export JAVA_HOME="D:/Develop-envs/jdk-21.0.13.1+2" && ./gradlew :core:jar -q
"$J" -cp "core/build/classes/kotlin/main;$CP;build/spike/completion/classes" ProbePartCKt
```

两个编译陷阱，别浪费时间：`-cp` 的**第一个**条目不能是 `core/build/classes/...`（编译器自己的启动会因为找不到 `kotlinx.coroutines` 而崩），把 core 放最后、只在 `-classpath`（被分析的代码）里放前面；`$` 在嵌套字符串里要写成 `endsWith("earlierScripts")` 这种后缀匹配，别去转义。
