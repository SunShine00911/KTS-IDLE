---
status: accepted
---

# 执行拓扑：脚本在长活执行进程中运行，界面进程只持有协议客户端

每个窗口对应一个**长活执行进程**（独立 JVM），启动时即拉起并预热，脚本与 REPL 求值都发往该进程；界面进程不加载编译器，只持有协议客户端。两进程之间走 **loopback TCP**，不走 stdio。

具体约束：

- **长活，不按次重启。** 执行进程伴随窗口存在，Run/Evaluate 只是请求-应答。仅三种情况重启：显式 Restart、Stop、执行进程死亡。
- **启动即预热。** 窗口可见后在后台线程 spawn 并送一句 `1 + 1`，把编译器类加载的 3.8 秒摊到用户读编辑器的时间里。`--selftest` 走同一路径，因此自检同时验证了 spawn、协议与 jlink 运行时自举。
- **传输走 loopback TCP。** 绑定 `127.0.0.1` 临时端口，握手交换协议版本。理由见下方 options：用户脚本可以直接写 fd 1/2，stdio 会被冲烂。
- **用户输出与协议分离。** 脚本的 stdout/stderr 在执行进程内被捕获，作为结构化输出字段随应答帧回传，不占用协议通道。
- **Stop 是"杀 + 重开"。** `destroyForcibly()` 后立即 spawn 新进程；会话状态丢弃，界面上这一项必须叫「停止并重置会话」。
- **值只以文本跨进程。** 回传 `toString` 结果与类型名；`ExecutionResult.value` 的类型由 `Any?` 收窄为 `String?`。

理由：v2 目标里的 Stop、stdin、进程隔离、崩溃自愈、真实退出码，只有进程边界能兑现；而实测显示跨进程在稳态几乎不收费（热态 47 ms vs 进程内 46 ms）。数据与复现见 `docs/spikes/2026-12-03-subprocess-execution-spike.md`。

**Considered options**:

- **留在进程内**（放弃硬停）：JVM 没有向指定线程异步投递异常的原语——`Thread.stop` 在 Java 20 已移除，`Thread.interrupt()` 只置标志位，`while (true) {}` 停不下来。这样 Stop 会退化成"有时能停"，比没有更糟。
- **JVMTI agent 实现异步 StopThread**：理论可行，但要向启动包里塞跨平台 native agent，维护成本与"开箱即用"直接冲突，v2 不做。
- **子进程 + stdio**：实现最省事，但脚本写 fd 1/2 会污染帧边界。IDLE 同样避开这一点（`pyshell.py` 的 `HOST = '127.0.0.1'`）。
- **子进程 + loopback TCP**：选定。

**Consequences**:

- **Stop 必然丢状态，这是本决策最实的损失。** IDLE 的 Ctrl+C 是向子进程主线程投 SIGINT，解释器把它变成 `KeyboardInterrupt`，进程和命名空间都活着；JVM 没有等价物，所以本项目只能杀进程。因此 v2 不承诺"中断并保留变量"，只承诺"2 秒内回到可运行状态"。将来若要两者兼得，唯一路径是在执行进程内做协作式取消（脚本主动检查标志），那是另一份 ADR。
- **重启成本 4.3 秒**（spawn 0.5 s + 冷编译 3.8 s），只在显式 Restart 与崩溃恢复时支付；正常 Run 不付。界面必须有"重启中"状态，期间禁用运行入口并说明原因，不允许静默卡住。
- **孤儿子进程**：父进程被强杀时子进程会存活。两道防线都要有——父进程侧 shutdown hook + `Process.onExit` 收尸，子进程侧探测父进程存活后自杀；Windows 上再补 Job Object。只做一侧会在任务管理器强杀的场景下漏。
- **接缝变化**：`KtsSession` 增加 `stop()` 与可观察的生命周期状态（就绪 / 运行中 / 重启中 / 不可用）；`executeScript` 与 `evaluate` 是长耗时阻塞调用，必须在后台线程调用（ADR-0018 的结论不变，只是执行体从本进程线程换成了跨进程往返）。`core` 的既有测试、`--selftest`、`--acceptance` 都要能跑在子进程实现上；进程内实现降级为测试替身（fake），不再作为生产路径。
- **协议必须能携带结构化诊断**，而不是父进程解析拼好的文本：错误消息、行、列、严重级别是独立字段，并预留 `frames` 字段给栈帧。当前实现靠正则从 `(Line_0.main.kts:2:14)` 里抠位置，这个做法要么搬进执行进程、要么在协议层淘汰——但不能两边各写一套。
- **ADR-0005 的决策不变**（脚本与 REPL 共享同一会话），但它的理由段有事实错误：原文说"这比 Python IDLE 默认隔离脚本进程更贴近 Kotlin Script 的使用场景"，而 IDLE 的脚本本来就跑在子进程里，命名空间照样延续。共享会话与进程边界是两个正交的轴。
- **不在本 ADR 范围内**：`__file__`、`sys.argv`、cwd 的注入（只需在求值前前置一段代码，与进程边界无关）；完整栈帧渲染（属错误呈现路径，只需协议留位）。
- **验收门槛**：ADR-0012 的闭环场景在子进程实现上全绿；另加一条——`while (true) {}` 运行期间界面可交互，Stop 后 2 秒内回到可运行状态。

> 2026-12-04 附注（ADR-0024）：上面「不在本 ADR 范围内」那条里的括号是错的——`__FILE__` / `args` **不能**靠前置注入解决（探针实测：`Platform declaration clash` 与 `IncompatibleClassChangeError`），只能作为 spawn 参数。同一条附注也修正了预热时机：由「窗口可见后」改为「文档绑定磁盘后」，否则首次 Run 的上下文必然与预热进程不符。长活进程、loopback TCP、Stop = 杀 + 重建三条结论不变。

> 2026-12-05 附注（工单 12）：上面「Windows 上再补 Job Object」已经落地。采用的是 `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` + `AssignProcessToJobObject`，走 JNA 5.14.0（JDK 21 的 `java.lang.foreign` 仍是 preview，要用它就得给启动脚本加 `--enable-preview`，比重一个依赖更难解释）。句柄由操作系统在父进程死亡时关闭，因此不需要任何清理代码——这正是「强杀也要生效」的前提。拿不到 job 时软失败，退回原来的两道防线。
>
> 记两个会反复咬人的细节：`SIZE_T` / `ULONG_PTR` **不能**用 JNA 的 `NativeLong`（Win64 的 C `long` 仍是 4 字节），以及内核校验的 `JOBOBJECT_EXTENDED_LIMIT_INFORMATION` 是 **144** 字节——比现代文档多出 `IO_COUNTERS` 之后那 4 个遗留的 `SIZE_T`，按文档算成 112 会被 `ERROR_BAD_LENGTH` 顶回来。实现里干脆按偏移写 `Memory`，并让测试钉住这两个数字。
>
> 平台边界没有变：macOS 没有等价机制（`PDEATHSIG` 是 Linux 的），那边强杀父进程仍可能留孤儿。
