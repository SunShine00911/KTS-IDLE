---
status: accepted
---

# 补全与调用提示：边界是「反射可及」，不是类型系统

[ADR-0007](./0007-editor-capability-boundary.md) 在第一版就否决了补全，[ADR-0040](./0040-editor-typing-aids.md) 结尾又重申了一次，台账把 `Show Completions` 与 `Show Call Tip` 两行都记成「延后：需要 K2 分析 API」。这个理由只对了一半。

2026-12-11 的 spike（[补全与调用提示，到底要不要 K2](../spikes/2026-12-11-completion-and-calltip-spike.md)）把 IDLE 的实现和我们的会话都量了一遍，三件事被推翻或坐实：

- **IDLE 的补全不做类型分析。** 它在用户子进程里对活命名空间反射：`eval("dir()", namespace)` 取顶层名字，`get_entity(what)` 就是 `eval(what)` 再 `dir(entity)`（`idlelib/autocomplete.py:165-189, 223`）。`HyperParser` 只负责找出光标前那截表达式。所以「IDLE 有补全」与「我们需要类型系统」之间没有必然关系——我们缺的是一个能问「这个命名空间里有什么」的通道，不是一张类型图。
- **用 `Evaluate` 探针换候选表是死路。** 实测 233 ms/次、200 次之后子进程堆 196 → 801 MB、命名空间多出 252 个 `res*`；更糟的是拔不回来：`history.pop()` 之后编译器记住的行号比历史多一行，下一次读变量直接 `ArrayIndexOutOfBoundsException` / `$$earlierScripts[32] is null`。探针钉进去就拔不出来。
- **一条新请求 + 宿主侧反射是 0.35 ms/次**，不编译、不执行用户代码、不动会话历史，200 次堆只从 81 MB 长到 99 MB。真正贵的是编译，而补全不编译。

（上面两组数字是在 **JDK 25** 上量的；ADR-0049 之后基线是 **JDK 21**，没有在 21 上重测。它们在本 ADR 里的作用是「两个数量级的差」与「探针拔不回来」，不是基线性能背书。JDK 21 下真正会变的行为——包私有类拒绝 `setAccessible`、数组无成员——由 `ScriptNamespaceTest` 在 21 上钉住。）

所以补全可以做，但它的边界不是「类型感知」，是**反射可及**。这条线要写死，因为越过它的每一寸都通向 K2，也通向「宁可没有，也不要给一张假候选表」。

## 决定

- **补全与调用提示进入范围**，能力边界是「反射可及」：活会话的脚本命名空间（含 `$$earlierScripts` 链上的前几行声明）＋ 能把限定符解析到某个值之后、该值 `javaClass` 上可读的 public 成员 ＋ Kotlin 关键字。
- **做协议请求，不做表达式探针。** 新增 `Complete(qualifier)` 与 `CallTip(callee)` 两条请求，宿主侧反射；`context = null`，与 `Check` 同构——结构上保证它们不换 run context、不重置会话。响应复用 `value`（`Complete` 换行分隔，`CallTip` 一行签名），`String` 那 111 条约 2 KB，离 64 MB 的帧上限很远。
- **限定符只解析、不求值。** `p`、`p.x`、`file.name`、`greeting.length` 这类「标识符 + 属性链」全部走反射（0 ms）；`bump()`、`xs.filter { … }` 这类调用型限定符**返回空**。IDLE 在这里会 `eval`，我们选择不跟：代价是 233 ms 与不可回滚的历史污染，换来的只是「调用结果上再补全」这一种边缘场景。这条差异记台账，算`对齐（形态差异）`，不算缺。
- **服务端只给名字，并滤掉机器字段。** `$$earlierScripts`、`res\d+`、`getRes\d+` 是 REPL 的合成物，不该进候选表；服务端硬上限 500 条（防失控），显示层再按前缀截到 100（v6-02）。名字表本身很小，响应里不另带总数。
- **客户端负责语言层的事。** 前缀过滤、大小写、排序、去重、关键字合并都在 `app`（`KotlinSyntax.KEYWORDS` 现在是 private，需要开口）。服务端不知道用户在打什么前缀，也不该知道。
- **调用提示走同一条反射通道，参数名用 kotlin-reflect。** 用户自己写的 `fun` 参数名在 kotlin-reflect 里有（`name`、`times`、`loud`），Java 反射只有 `arg0/arg1`（`isNamePresent=false`）；`parameters` 的第一个是隐式接收者（脚本实例），要丢掉。库函数两边都拿不到名字，退化成 `(...)`——与 IDLE 的退路一致。
- **协议升到 v7。** v6 的子进程不认识新请求类型，混用必须在握手时失败，而不是等用户第一次按 `Ctrl+Space` 才炸。

## 不做

- **扩展函数**（`String.uppercase()`、`xs.filter` 这些）。spike 试过「扫 `kotlin.text.StringsKt` 等门面类、按第一个参数类型过滤」，拿到的 86%–93% 是噪音：`generateSequence` 的第一个参数擦成 `Object`，于是「接受一切」；`String.listOf`、`String.createTempDir`、`associateBy$default` 全在里面。要过滤干净必须知道类型参数出现在哪，那就是类型分析。**要么不做，要么上 K2**——这也是台账那条延后理由唯一还成立的地方。
- **类型感知**（K2 分析 API 给出的候选符号）。留给将来，不以本 ADR 为入口。
- **数组的成员**。`intArrayOf(1,2).javaClass` 上 `declaredFields`/`declaredMethods` 都是空的，纯反射下连 `size` 都给不出；返回空列表，不猜。
- **Tab 触发**。IDLE 把 Tab 绑到 `<<autocomplete>>`，没有候选时返回 `None` 落回 `smart-indent`（`idlelib/editor.py:267-283`）。我们的 Tab 有明确语义——补到下一个缩进档（`TabStops`，ADR-0045 量过的三档宽度，v5-08 用测试钉住）。改写一个有测试钉住的按键要单独决策，见 v6-04。

  **2026-12-12 补**：v6-04 已决算，取 (c)——Tab 只在弹窗打开时提交，其余时刻仍是缩进；实现见 v7-01，决策在 [ADR-0053](./0053-tab-commits-an-open-completion.md)。本条关于「不在本批改写按键」仍成立，改写已经作为独立一批发生。
- **求值限定符**。见上；由此产生的「`foo().` 补不出来」是已知代价，写进台账括号里，不假装没有。

## Considered options

- **继续用 `Evaluate` 发探测表达式**：不用改协议，看起来最省。实测 233 ms/次、不可回滚、探针里的 `println` 会进控制台；用户按一次 `Ctrl+Space` 就在会话历史里留一条垃圾。排除。
- **先上 K2，一次做到位**：能力上限最高，但它同时是「能不能做」与「值不值得现在做」两个问题。IDLE 自己都不做类型分析，先扛 K2 等于为了对齐一个不存在的功能付双倍成本。排除；真要做类型感知时另立 ADR。
- **用门面类猜扩展函数**：见上，噪音占九成，候选表越长越难用。排除。
- **Tab 一起做**：会让本批同时改「新增」与「改写既有手感」，出错时说不清是哪边坏的。拆成 v6-04 单独定。排除。

## Consequences

- 台账两行改判：`Show Completions` 从「延后（需要 K2）」改成`补`，并写清三条排除（扩展函数、调用型限定符、数组成员）；`Show Call Tip` 同理，注明参数名走 kotlin-reflect、库函数退化成 `(...)`。模块表 `autocomplete.py` / `calltip.py` 两行同步。另加一行 `Tab 补全` 记「延后（v6-04 只做决策）」。
- ADR-0007 的「不做智能补全」与「补全能力后续加入时不需要改动执行层」两条由本条取代（部分取代，ADR-0007 其余仍生效）；ADR-0040 末句「补全、Calltip、参数提示仍然不做」指向本条。
- **`$$earlierScripts` 与 `Pair<KClass, instance>` 都不是公开 API。** 前者是合成字段，后者是 `JvmReplEvaluatorState` 历史项的运行时形状（声明类型是 `EvalClassWithInstanceAndLoader`）。Kotlin 小版本升级就可能变，所以必须有一条 tripwire 测试钉住「会话里第 1 行声明的名字能被第 N 行看见」——与 ADR-0044 的枚举一样，升级时它先红。
- **反射的失败一律当空，不当异常。** 包私有类（`Arrays$ArrayList`）要回退到接口上找同名无参方法；`InaccessibleObjectException`、数组、没有成员的值，统统返回空列表。补全弹不出来是小事，为它抛一个异常是大事。
- **首次触发要门控 `Ready`。** `complete` 走 `request()`，没有子进程时会先 spawn（实测 3.4–3.7 s）；UI 只在 `SessionState.Ready` 且没有运行在飞时触发，否则用户会在「补全」这个动作上等四秒。

**2026-12-13 补**：[ADR-0054](./0054-highlight-granularity-and-probe-forms.md) 把本条里的「探针」拆成两种形态——**求值探针**（`Evaluate` 发 `dir()`，本条实测否决的那种）与**编译探针**（`kotlin-interactive-shell` 0.6.1 的做法：标记符 + 故意失败 + 独立文件名，只编译不求值，靠「失败编译不进 REPL 历史」回滚）。后者也被排除，但**理由不是污染**，而是：它要求跟 FIR 内部 API 绑死（我们锁 2.4，ki 用 2.5）、编译只发生在执行进程里于是补全变成「跨进程 + 一次编译」、以及它买到的扩展函数与类型感知在 IDLE 那边根本不是缺口。原文的实测数字与三条边界（扩展函数、调用型限定符、数组成员）不变。
