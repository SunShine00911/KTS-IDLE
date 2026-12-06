---
status: accepted
---

# 慢测试按「是否需要真进程」分家，默认任务仍跑全量

P3 反馈：`--rerun-tasks` 跑 core+app 要 7m30s，其中 `ProcessSessionTest` 一个类 310.5s（36 个用例）。本地改一行、CI 等结果，两头都是这个数字。

诊断先于方案。36 个用例的耗时分布是双峰的：

- 4.28–4.36s：`child is a separate process`、`reset keeps the same child`、`a second start is a no-op`… 这些用例体内几乎不做事，全部时间就是 `@BeforeEach start()` 的冷启动（JVM 0.3s + 编译器预热 3.8s）+ `close()`。
- 9.2–13.6s：冷启动之外还做了实际工作，其中 4.3s 量级的差额来自用例自己再换一次上下文（换文档就是换进程，ADR-0024）。

也就是说 **310.5s 里约 155s 是 36 次各自付的冷启动**，而这些用例里只有 13 个真的在考察进程身份或生命周期。剩下 23 个是 `SessionContract`——它们考察的是「会话跨请求的行为」，一个子进程完全够用，`reset()` 本来就是契约里写明的隔离点。

**决定：按「用例在考察什么」分家，不按快慢分家。**

- **`ProcessSessionContractTest`**（新）：实现 `SessionContract` 的 23 个用例，`@TestInstance(PER_CLASS)` + `@BeforeAll` 起**一个**子进程供整类复用，`@AfterAll` 关掉。这 23 个用例原来各付一次冷启动（4.3s × 23 ≈ 99s），现在整类只付一次，实测整类 78.5s——比它们原来的启动开销还短。
- **`ProcessSessionTest`**（保留）：只留 13 个考察进程身份与生命周期的用例——冷启动预算、`close()` 确实杀掉子进程、换文档确实换进程、两个子进程不共享输出。这些用例**继续每例新起一个进程**，因为进程本身就是它们的考察对象；那 162s 是题目，不是开销。
- **`@Tag("process")`** 打在四类上：`ProcessSessionTest`、`ProcessSessionContractTest`、`ProcessSessionLifecycleTest`、`OrphanTest`（`:app` 侧是 `AcceptanceTest`）。
- **`test` 不做任何过滤**，仍然跑全量。新增 `fastTest` 任务排除该 tag：本地 37s（含 `--rerun-tasks` 全量重编译），`./gradlew :core:test :app:test --rerun-tasks` 从 7m30s 降到 **3m5s**。
- **进程级并行**：`maxParallelForks = (核数/4).coerceIn(2, 4)`，本机 16 核取 4，CI 的 4 核取 2。类才是分配单位，四个大类的墙钟互相重叠；`--parallel` 只在项目之间生效，`core` 的 35 个类在一个 fork 里是排队的，这一条补上了那一层。
- **每例前恢复前提**：`@BeforeEach` 先执行一次 `executeScript("Unit", contractPath)` 再 `reset()`。理由是实测出来的一条：`reset()` 按 ADR-0024 刻意**保留运行上下文**，只用 `reset()` 清理时，一个换过文档的用例会把下一个用例留给「不是我引起的重置通知」，`contract - warming another document keeps the session` 因此红过一次。恢复前提比加宽断言诚实。

**为什么不是「`test` 只跑快档 + `processTest` 跑慢档」**（第一版就是这么写的，已放弃）：

1. 默认任务悄悄漏掉覆盖，比慢更贵。`build` → `check` → `test` 是唯一的闸门（ADR-0028），闸门不该有第二种含义。现在只有 `fastTest` 是「 knowingly 少跑」的那一个，名字就说明了它是本地用的。
2. 量出来也没有更快：拆两档时快档 37s、慢档 `:core:processTest` 3m16s（各自都要过一次重编译），合成一个 `test` 任务、四个 fork 一起排队实测 3m5s。差别落在噪声里，于是取舍点只剩「默认任务的含义」，选了含义不变的那一边。

**为什么不是只加 fork、不拆类**：单个类不可再分，`ProcessSessionTest` 就是墙钟下限。只调 `maxParallelForks` 最好情况仍是 310s。拆类那条改动把下限从 310s 降到 162s（`ProcessSessionTest` 在四 fork 下的实测值；独占时 125s）。

**Considered options**:

- **给慢测试打 tag、`test` 只跑快档**：见上，默认任务漏覆盖 + 串行两遍并不更快。排除（`fastTest` 反向保留）。
- **JUnit 方法级并行**（`junit.jupiter.execution.parallel.enabled`）：这些用例共用 `java.io.tmpdir` 下的固定文件名（`ktsidle-contract.kts`、`ktsidle-ctx-*.kts`），且 `SessionContract` 的 `session` 是实例字段但共享子进程时会互相踩。要做到安全得给每个用例一条路径与一套会话，改动比拆类大，收益不比类级 fork 多。排除。
- **减少 `repeated open and close` 的重复次数**（31s，本类最慢）：它断言的是「反复开合不留活进程」，减次数等于削弱断言。排除。
- **让 13 个身份用例也共用子进程**：它们考察的就是「新进程」「进程被杀」「两进程不共享输出」，共用即失去主题。排除。
- **把冷启动预算调宽以容忍更高并行度**：预算（8s）本来就是测量结果，实测四 fork 下冷启动 4.548s，余量近一倍，没有理由动。排除。

**Consequences**:

- `:core:test` 现在仍要 3m 量级（全量）。要快档得敲 `:core:fastTest` / `:app:fastTest`，README 的命令表已列出。快档**不覆盖进程边界**，推之前不要只看它。
- 类级耗时不再是可加的账：四 fork 并行后 `InProcessSessionTest` 从 5.3s 变成 21.5s（CPU 争用），`ProcessSessionTest` 从 125s 变成 162s。只有墙钟可比，ADR 里也只记墙钟。
- 内存峰值随 fork 数上升：4 个测试 JVM + 最多 4 个执行子进程同时在跑。本机 27.7 GB 内存、13.9 GB 空闲，实测无压力；CI 的 4 核取 2 fork。
- 「共用子进程」是有代价的模式：任何将来共用子进程的类都必须在 `@BeforeEach` 恢复上下文，否则会重演这次那条假通知。ADR 里写明，而不是留给下一个人去踩。
- `SessionContract.contractPath` 从私有函数变成属性：共用子进程的实现需要它来恢复前提。两个实现都读同一处，`__FILE__` 断言的字面量没有搬家。
