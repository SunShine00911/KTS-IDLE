# Spike：扩展函数补全，能不能只买「类型」这一半

**日期**：2026-12-13
**环境**：JDK 21（`D:/Develop-envs/jdk-21.0.13.1+2`）、Kotlin 2.4.21、随包的 `kotlin-compiler-embeddable`（56 MB，内含 FIR 4657 个类与 shaded ASM）。
**问题**：ADR-0054 把 ki 那条「标记符 + 故意失败 + FIR 插件」的编译探针排除了，理由之一是它绑 FIR 内部 API。那么退一步——**不写插件，只把接收者表达式的静态类型弄到手**，扩展函数这一半买不买得起？买到之后候选是否立刻可用？
**代码**：`core/src/test/kotlin/ktsidle/core/spike/TypeProbeSpike.kt`（一次性，量完即删；产品代码零改动）
**结论**：**类型买得到，但它不是瓶颈；一票否决的是成本。** 维持 ADR-0050 / 0054 的排除，但排除的理由要换一条更准的：

1. 三条取型路线只有一条通：Analysis API 不在中央仓库（五个坐标全 404），REPL 的编译接口不给字节码（`classes=[]`、`type=null`），**只有「编成 `.main.kts` 再读字段 Signature」可行**——泛型完整，可空性丢失。
2. 成本 **300 ms ~ 2.3 s 一次**，随文档行数增长；现有反射是 **0.35 ms**，三个数量级。补全是按键动作，这条不接受。
3. **类型只解决 16% 的错，没解决 84% 的多**：`List<Int>` 的候选 274 → 231，砍掉的确是该砍的（`toCharArray`、`filterIsInstance`、`sumOfShort`），但剩下 231 条仍要靠前缀过滤与排序才像人话。
4. 顺带量到一条**不需要类型**的便宜切片：运行时类型 + 「接收者不带具体类型参数」的扩展，零编译成本（`String` 178 条、`List` 164 条，按定义不会误报）；它漏掉 `sum` / `flatten` 这类带实参的，但**不需要任何推断**。

## 方法

三段，全部进程内，不碰协议、不碰执行进程：

| 段 | 问的是什么 | 做法 |
| --- | --- | --- |
| A | 2.4.21 上到底有哪条路能拿到表达式类型 | 分别试 Analysis API 构件、`JvmReplCompiler.compile` 的返回值、`K2JVMCompiler` 的编译产物 |
| B | 拿到类型要付多少钱 | 同一探针表达式在 40 / 200 / 500 / 1000 行的文档上各编一次，记冷热耗时 |
| C | 知道类型后候选干净多少 | 用 kotlin-reflect 读 stdlib 门面类的接收者泛型形状，比较「擦除匹配」与「实参匹配」的候选数 |

探针形状与 ki 的区别值得先说清：ki 把标记符塞进**REPL 历史的续行**再编译，历史是增量的，所以它便宜；我们的脚本模型里没有增量编译——**每问一次就要整篇重编**。B 段的耗时就是这个差别的代价。

## 实测

### 1. 哪条路能拿到类型

| 路线 | 结果 |
| --- | --- |
| `org.jetbrains.kotlin:analysis-api` / `-standalone` / `-standalone-base` / `-fir` / `-impl-base` | Maven Central **全 404**；`kotlin-compiler-embeddable:2.4.21` 里 `org/jetbrains/kotlin/analysis/` **一个类都没有**。要用就得引 KSP2 的 shaded 包（体积与许可证另算），不是轻量选项 |
| `JvmReplCompiler.compile(state, ReplCodeLine)` | 返回 `CompiledClasses`，但 `getClasses()` **空**、`getType()` **null**；同一个 state 编第二行直接崩 `NoDescriptorForDeclarationException`（`Line_0_main`）。这条 API 不是查询接口 |
| `K2JVMCompiler` 编 `<doc>.main.kts` 到临时目录，再用 ASM 读字段 | **可行**，见下 |

### 2. 类型质量：泛型完整，可空性丢了

探针行写成 `val __probe__ = <表达式>`，编译产物里那个字段带 `Signature` 属性：

| 表达式 | descriptor | Signature | Kotlin 读法 |
| --- | --- | --- | --- |
| `listOf(1)` | `Ljava/util/List;` | `List<Integer>` | `List<Int>` |
| `listOf("a")` | 同上 | `List<String>` | `List<String>` |
| `mapOf(1 to "a")` | `Ljava/util/Map;` | `Map<Integer,String>` | `Map<Int,String>` |
| `listOf(1, 2).map { it * 2 }` | 同上 | `List<Integer>` | `List<Int>`（lambda 参数类型也推断出来了） |
| `listOf(listOf(1))` | 同上 | `List<List<Integer>>` | `List<List<Int>>` |
| `(null as String?)` | `Ljava/lang/String;` | **无** | `String`——**可空性在这里没了** |
| `if (true) 1 else "a"` | `Ljava/lang/Object;` | 无 | `Any`（公共父类型，合理） |
| `1..3` | `Lkotlin/ranges/IntRange;` | 无 | `IntRange` |

三件事要额外记：JVM 名到 Kotlin 名需要一张映射表（`java/lang/Integer` → `Int`、`java/util/List` → `List`、`kotlin/ranges/IntRange` 直接可用）；可空性丢在 JVM 上，所以 ki 那条 `nullableReceiverOnlyOffersApplicableExtensions`（`String?.` 只给能吃 null 的扩展）**这条路买不到**；泛型实参则是真的拿到了，`sum` / `flatten` 的区分在文档代码里可做。

### 3. 成本：300 ms 到 2.3 s

热态编译器（冷启动 4.1 s 是初始化，产品启动已经付过）：

| 文档规模 | 一次探针编译 |
| --- | --- |
| 一个表达式 | **280–360 ms** |
| 40 行 | 628 ms |
| 200 行 | 1.5 s |
| 500 行 | **2.0 s** |
| 1000 行 | 2.3 s |

对照 ADR-0054 已经写下的数字：现有反射补全 **0.35 ms/次**。差 1000–6000 倍。

补全的触发有两个：`Ctrl+Space` 是用户明确等待，300 ms 还能忍；`.` 之后自动弹的那个不是——每输入一个字符都可能重算，而每次重算都要整篇编译。文档越长越糟，而用户写的就是长文档。

### 4. 候选质量：砍掉 16% 的错，剩下 84% 的多

`kotlin.collections.CollectionsKt` 上，接收者按「擦除匹配（只看是不是 List）」与「实参匹配（`Iterable<Int>` 之类也要对）」两种口径数：

| 接收者 | 擦除匹配 | 实参匹配 | 被实参匹配砍掉的 |
| --- | --- | --- | --- |
| `List<Int>` | 274 | **231** | `toCharArray`、`toByteArray`、`filterIsInstance`、`filterIsInstanceTo`、`sumOfShort` |
| `List<String>` | 274 | 228 | `toCharArray`、`toIntArray`、`filterIsInstance` … |
| `List<List<Int>>` | 274 | 229 | 同上 |

砍掉的是真错（`List<String>.sum` 就是这类），但列表仍是 231 条，弹窗上限 100。也就是说 ADR-0050 那句「门面类扫描里 86–93% 是噪音」需要更细的说法：**噪音分两种，一种是错（类型不符，占少数），一种是不相关（数量太多，占多数）**。类型只能治前者。

### 5. 不用类型的那条切片

同一套门面类，换判据：接收者的泛型形状里**不含具体实参**（`Iterable<T>` 可以，`Iterable<Int>` 不行），再按运行时类型判可赋值性。这样不需要任何类型推断，也按定义不会误报：

| 值的运行时类 | 候选 | 去合成项后 |
| --- | --- | --- |
| `String` | 214 | **178** |
| `ArrayList`（`listOf(1)` 的运行时类） | 172 | **164** |
| `Integer` | 2 | 2 |

要付的代价不在编译，在索引：`$default`、`access$`、`$$` 这些合成名要滤掉（214 → 178 就是这一步）；运行时的 `Collections$SingletonList` 要映回 Kotlin 的 `List`；门面类在 Kotlin 升级时会变（`kotlin.collections.CollectionsKt` 这类名字是编译产物的细节，不是 API 承诺）。漏掉的：`sum`、`flatten`、`toCharArray` 这类带实参的扩展——它们恰好是最常用的几个之一。

## 结论与后续

- **No-Go**：维持 ADR-0050 / 0054 的排除，但**把理由换掉**。原理由是「要 K2 分析 API」——实测证明类型能拿到；准的理由是「拿到类型的代价是每个按键一次整篇编译（300 ms–2 s），而它只治 16% 的候选问题」。
- 这条与 ADR-0054 的第 3 条（「超出对标」）不冲突，可以并存：即使不计成本，IDLE 的 `dir()` 也没有扩展函数，买了就是超配。
- **真正缺的是排序与剪枝**，不是类型。IDE 的补全靠 relevance、类型匹配度、使用频率排序；IDLE 靠「字母序 + 前缀」。我们要买的是那套排序，不是那套类型系统。
- 若将来要动，**最小切片是第 5 节**：非泛型运行时类型 + 无实参约束的扩展 + 一棵清洗过的门面索引 + 明确的排序规则。它零编译、零 API 依赖，也能独立验收（`String.` 下出现 `isBlank` / `uppercase`，且不出现 `toCharArray`）。
- 真要重开 ADR，前置问题不是「能不能拿类型」，而是两件可量的事：清洗后的索引多大、按什么规则排序才不淹没有用项。

**清理**：探针测试文件已删除，`git status` 干净；临时编译目录在 `java.io.tmpdir` 下，用例结束即删。
