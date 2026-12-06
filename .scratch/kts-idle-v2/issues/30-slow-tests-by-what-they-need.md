# 30: 慢测试按「是否需要真进程」分家，默认任务仍跑全量

**What to build:** 把 `ProcessSessionTest` 里 23 个契约用例搬进共用单个子进程的新类；四类真进程测试打 `@Tag("process")`；新增 `fastTest` 任务；`test` 用并行 fork 重叠大类。

**Blocked by:** —

**Status:** done

## 为什么单独一单

P3 反馈：`--rerun-tasks` 跑 core+app 要 7m30s，其中 `ProcessSessionTest` 一个类 310.5s（36 个用例，每个都起 JVM）。本地改一行、CI 等结果，两头都是这个数字。

诊断先于方案。36 个用例的耗时是双峰的：4.28–4.36s 的那一批体内几乎不做事，全部时间就是 `@BeforeEach start()` 的冷启动（JVM 0.3s + 编译器预热 3.8s）与 `close()`；9.2–13.6s 的那一批额外做了工作，其中 4.3s 量级的差额来自用例自己再换一次运行上下文（ADR-0024：换文档就是换进程）。

**310.5s 里约 155s 是 36 次各付一次冷启动**，而其中只有 13 个用例真的在考察进程身份或生命周期。剩下 23 个是 `SessionContract`——考察「会话跨请求的行为」，一个子进程完全够用，`reset()` 本来就是契约写明的隔离点。

## 任务

- [x] ADR-0035：按「用例在考察什么」分家，不按快慢分家。
- [x] `ProcessSessionContractTest`（新）：实现 `SessionContract`，`@TestInstance(PER_CLASS)` + `@BeforeAll` 起一个子进程给整类用，`@AfterAll` 关掉。
- [x] `@BeforeEach` 恢复前提：`executeScript("Unit", contractPath)` 后 `reset()`。`reset()` 按 ADR-0024 刻意保留上下文，只用它清理会让上个用例换过的文档留给下一个（实测弄红过 `contract - warming another document keeps the session`）。
- [x] `SessionContract.contractPath` 从私有函数改为属性，让共用子进程的实现能读同一处路径。
- [x] `ProcessSessionTest` 只留 13 个身份/生命周期用例，继续每例新起进程——进程本身就是这些用例的考察对象。
- [x] 四类打 `@Tag("process")`：`ProcessSessionTest`、`ProcessSessionContractTest`、`ProcessSessionLifecycleTest`、`OrphanTest`；`:app` 侧是 `AcceptanceTest`。
- [x] `fastTest` 任务（`:core` 与 `:app` 各一）排除该 tag；`test` **不做任何过滤**，`build` 仍是全量闸门。
- [x] root `subprojects { tasks.withType<Test> { maxParallelForks = (核数/4).coerceIn(2,4) } }`，线程超时模式统一上移。
- [x] 不做「`test` 只跑快档 + `processTest` 跑慢档」（第一版，已弃）；不做 JUnit 方法级并行；不减少 `repeated open and close` 的重复次数；不动冷启动预算。

## 验收

- [x] 全量 422 用例 0 失败（core 121 + app 301，1 跳过）；detekt 绿。
- [x] `:core:test :app:test --rerun-tasks` 从 7m30s 降到 **3m5s**（含全部重编译）。
- [x] `:core:fastTest :app:fastTest --rerun-tasks` **37s**。
- [x] `ProcessSessionContractTest` 23 例整类 **78.5s**（原来 23 例各付一次冷启动，约 99s 的启动开销）。
- [x] `ProcessSessionTest` 13 例独占 **125s**、四 fork 下 162s。
- [x] 冷启动预算在四 fork 争用下实测 4.548s，仍在 8s 内。

## Comments

**为什么不是「`test` 只跑快档」。** 默认任务悄悄漏掉覆盖比慢更贵：`build` → `check` → `test` 是唯一闸门（ADR-0028），闸门不该有第二种含义。而且量出来也不更快——拆两档是快档 37s + 慢档 3m16s（各自过一次重编译），合并成一个任务四 fork 排队是 3m5s，差别落在噪声里。于是 `fastTest` 是那个「knowingly 少跑」的任务，名字就说明它是本地用的。

**为什么分家而不是并行。** 单个类不可再分，`ProcessSessionTest` 就是墙钟下限；只调 `maxParallelForks` 最好情况仍是 310s。拆类把下限降到 162s，fork 再把四个大类重叠起来。

**类级耗时不再可加。** 四 fork 并行后 `InProcessSessionTest` 从 5.3s 变 21.5s（CPU 争用），`ProcessSessionTest` 从 125s 变 162s。只有墙钟可比，ADR 与工单里都只记墙钟。

**共用子进程是有代价的模式。** 上下文不属于 `reset()` 的清理范围，任何将来共用子进程的类都必须在 `@BeforeEach` 恢复它；这一条写进 ADR-0035 而不是留给下一个人去踩。
