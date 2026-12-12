---
status: accepted
---

# Kotlin 2.4 是唯一合理的 K2 线，产品版本不再绑线

[ADR-0010](./0010-pin-kotlin-2421.md) 锁了 2.4.21，[ADR-0036](./0036-product-versioning-decoupled-from-kotlin.md) 说「`v0.1.x` 绑定 Kotlin 2.4 线」，[ADR-0049](./0049-lock-jdk-21-and-kotlin-24.md) 又顺手把 Kotlin 线一起锁死。三处各说了一遍，但都没回答一个问题：**「绑线」这个动作预设了有多条线可选，真的有吗？**

没有。2026-12 的事实是：2.4 是**唯一**同时满足两个条件的 K2 线——嵌入 REPL 的 API 还在（2.5 起删除），且仍在安全支持窗口内（到 2027-12-03）。更早的线都已出窗口，2.5 断了 API。首与尾重合，所以这不是「我们选了一条线」，是「只剩这一条线」。

## 事实

- **2.4.20 断 CLI**：`-Xrepl` 报 `no scripting plugin loaded`。根因不是缺 jar——`ScriptingCompilerConfigurationComponentRegistrar` 被删，`META-INF/services` 指向它的那行没删，`ServiceLoader` 找不到实现。同一枚 2.4.10 编译器只换这一个依赖，REPL 就从能跑变成报错。
- **2.5.0 断库 API**：`kotlin-scripting-jvm-host` 从 71 个条目降到 38 个，`jvmhost/repl/` 整包消失；KTS_IDLE 的执行核心用的正是这一包。
- **JSR-223 接不住**：2.5 上唯一还留着的交互入口，实测能跑，但 `@file:DependsOn` 不支持、`args` 只能绑成 `List`、诊断退化成一段文本（无行号、无栈帧）；每次求值 73 ms，200 次堆涨 115 MB。保住 `@file:DependsOn` 的 `main.kts` 组合要换非 embeddable 编译器，并处理两个 jar 里同名引擎类的冲突。

每一条的复现与失败模式（A/B 换 jar、服务清单、发行包 classpath、绑定毒化）记在两份 spike 里，链接见文末「参考」。下次有人问「为什么不升 2.5」，先读那两份，不要再拆一遍 jar。

**2026-12-12 补**：本文写定当天发现一处事实错误——**2.5 不是「没有 REPL」，是旧兼容层退役、新栈上位**。JetBrains 自己的 `kotlin-interactive-shell`（Ki）在 v0.6.0（2026-10-23）完成了「Port to Kotlin 2.5」，用的是 `K2ReplCompiler`（`kotlin-scripting-compiler` 的 `impl` 包）+ `K2ReplEvaluator`（`kotlin-scripting-jvm`，2.5.0 才成为公共 API）+ 新增的 `kotlin-scripting-dependencies` / `-maven-all`（2.5.0-Beta1 起才有）做 `@file:DependsOn`。据此更正三处：

- 「JSR-223 是 2.5 上唯一还留着的交互入口」不成立——它是旧门，K2 栈才是新门。JSR-223 那节的评估仍然有效（它确实接不住），但不再是唯一候选。
- 「跨线只能重写」仍成立，但重写有了官方参考实现与官方依赖解析 API，成本从「自造一条 REPL」降为「移植到 K2 栈」。
- 文末「复核」第一条（K2 上跑、带 `@file:DependsOn` 的嵌入 REPL 实现）**已触发**。

决定不变：alpha 期不动执行层。是否移植另立 ADR-0053 的前置 spike 再议；上面两处表述的更正不改变「2.4.21 是当前唯一可用的线」这个结论。

**2026-12-12 补（同日稍晚）**：前置 spike 已做，见 [K2 栈迁移评估](../spikes/2026-12-12-k2-repl-stack-spike.md)。结论：K2 栈在 2.5 上跑通（变量延续、stdout、`@file:DependsOn`、60–68 ms/eval），但**REPL 片段不再继承脚本模板的基类**，`__FILE__` / `args` 要用前导片段注入；且 `currentSnippetNo` 2.5 才有，**不能先在 2.4 预演**。移植是可行的一次性工程，不是拖到 2027 再说的事，但仍不在 alpha.5 的范围。

## 决定

- **「绑线」这个说法退役。** 产品版本号只描述功能与兼容承诺（0036 的主体仍然有效：版本号不复刻 Kotlin、`1.0.0` 表示不再破坏），不再宣告「这一版绑哪条 Kotlin 线」。没有第二条线可绑，这句话每发一版就要解释一遍，解释的成本比它承载的信息多。
- **Kotlin 固定在 2.4.21。** 线内补丁（将来若出 2.4.22）照 0010 的规矩单独开工单，不改变产品版本号；它们不删 API，与 2.5 不是一回事。
- **发行包自包含 2.4.21 与 JRE 21。** 这是既有形态（ADR-0004/0009），本 ADR 把它升格为存活条件：哪天镜像取不到 2.4.21，发行包就是唯一还能跑的东西。
- **不换引擎。** 理由见上；把 `args` 从 `Array<String>` 改成 `List<String>`、把 `__FILE__` 从属性改成绑定，改的是用户脚本的可见契约，冻结的代价更小。
- **2.5 之后没有「升级」这个选项，只有「重写」。** 2.5 的 `kotlin-scripting-compiler` 里有 `K2ReplCompiler` 这套新件，但嵌入侧被删；要接只能自建 `ScriptDefinition` / `ScriptEngineFactory`，把 `@file:DependsOn`、运行上下文、stdin/stdout 逐项接回来。那是产品级立项，需要新 ADR，不继承这份。

## 不做

- **不删 REPL。** 冻结的是版本线，不是交互式会话这个功能。
- **不在 alpha 期动执行层。** `0.2.x` 只增不改（0036）。
- **不再为「锁 2.4」写第四遍。** 0010 管具体版本，0049 管 JDK，本 ADR 管「为什么只有这一条」——三件事各归各，互相引用即可。

## Considered options

- **升 2.5，换 `.kts` JSR-223 引擎。** 最小改动，保留 embeddable 编译器。代价是三项缺口与 73 ms，`@file:DependsOn` 还得另起一套自研解析。排除。
- **升 2.5，换 `main.kts` 引擎 + 非 embeddable 编译器。** 唯一保住 `@file:DependsOn` 的组合，实测可用；但整条编译链换一侧，发行包、CI、`checkBundle` 全部重验。排除，将来非升不可时它是起点。
- **自建 `ScriptDefinition` / `ScriptEngineFactory`。** 可能拿回 `@file:DependsOn` 与显式 classpath，但等于自己维护一条 REPL，成本未估。不在 2.4 线内做。
- **保留「绑线」叙事，只是把有效期写长。** 成本最低，但每发一版仍要解释，且暗示存在可换的线。排除。

## Consequences

- **0036 标题里的「`v0.1.x` 绑定 Kotlin 2.4 线」作废**（已在该 ADR 加补注）；0010 的「线」从可选集合变成唯一集合；0049 的 Kotlin 半由本 ADR 收敛，JDK 21 半继续生效。
- **2.5 及之后的语言与库特性不可用**：伴生块与伴生扩展、完整 value class、`TAU` / `allDistinct` 一族、Unicode code point API。措辞写进 README 的「已知问题」——「不会跟着 Kotlin 升级」，不是「暂时落后」。
- **2027-12-03 之后 2.4 不再有安全补丁。** 届时只有两条路：继续自包含，或重写执行层；这条写在这里，避免把「到 2027」当成「到 2027 再想」。
- **判题机口径不变**：字节码目标 21，`--release 21` 能编的脚本就是全部能写的脚本。
- **版本叙事简化**：`0.2.x` 之后照样可以 `0.3` / `1.0`，它们表示功能与兼容承诺，不表示换了一条 Kotlin 线。
- **发版动作**：README 的「平台与版本」去掉「绑定 2.4 线」的说法，改成「Kotlin 固定在 2.4（2.4 是唯一保留 REPL 嵌入 API 的 K2 线）」；下一次预发布（`0.2.0-alpha.5`）的发行说明写明这条；把 2.4.21 的 12 个构件坐标整理成清单入仓。

## 复核

任一出现就重评：上游出现一个**在 K2 上跑、且带 `@file:DependsOn` 的嵌入 REPL 实现**（2026-12-12 已触发：Ki 0.6.x，见上文补注）；2.4 线停止发补丁而产品仍在维护（即 2027-12 前后）；`jvmhost/repl` 在某个新版本里恢复（可能性低，但要有人盯）。

## 参考

- [2026-12-11-repl-component-forensics.md](../spikes/2026-12-11-repl-component-forensics.md)：2.4.20 CLI 断点与 2.5.0 库断点的 jar 级取证（A/B 只换一枚 jar、悬空的服务声明、发行包 classpath 只挂 `kotlin-compiler.jar`）。
- [2026-12-12-jsr223-repl-spike.md](../spikes/2026-12-12-jsr223-repl-spike.md)：JSR-223 在 2.4.21 / 2.5.0 上的能力矩阵、绑定毒化、`main-kts` 自带的同名引擎类、73 ms/eval 与 200 次 +115 MB 的读数。
- <https://kotlinlang.org/docs/compatibility-guide-22.html>：2.1 警告、2.2 opt-in、2.4 移除的弃用周期。