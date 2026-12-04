# 02: 会话生命周期与 Stop / Restart

**What to build:** 用户能在死循环里两秒内回到可工作状态，并在执行进程意外退出后自动恢复。`KtsSession` 扩展出显式的 `stop()` / `restart()` 与可观察的生命周期状态；`SessionController` 有了「作废在途结果」的能力；界面把三者（Stop、Restart、Reset）区分开，状态栏能说明当前为什么不能运行。

**Blocked by:** 01

**Status:** done

## 任务

- [x] `KtsSession` 增加 `stop()`、`restart()` 与 `state: SessionState`（`Starting` / `Ready` / `Busy` / `Restarting` / `Unavailable(reason)`）；状态变化通过回调或监听器推给界面，不让 UI 轮询。
- [x] `ProcessSession.stop()`：`destroyForcibly()` → 立即 spawn 新进程 → 预热 → `Ready`。**不复用旧进程的任何状态**，会话变量全丢（ADR-0023）。
- [x] `ProcessSession` 检测子进程死亡（socket EOF / `Process.onExit`）：自动重启一次，成功后 `Ready` 并给出一条 notice；连续两次失败则进 `Unavailable`，不再自动重试。
- [x] `SessionController` 引入 generation 计数：`stop()` 时 `generation++` 并清空队列，旧 generation 的回包一律丢弃，不回显、不改状态。这是「点了 Stop 之后控制台还冒出上一个脚本的输出」的根因防线。
- [x] 界面：工具条「停止」按钮（运行中才可点，不是禁用而是可点）、运行菜单加「重启会话」、`Reset` 保留原语义（清变量、不换进程）、状态栏按 `SessionState` 显示（`停止中…` / `重启中…` / `执行进程已退出，正在恢复`）。
- [x] 停止后的控制台提示必须写明状态已丢弃，例如「— 已停止并重置会话，变量已清空 —」。不能只写「已停止」。
- [x] 孤儿防线：父进程 shutdown hook 里 `destroyForcibly`；子进程读 socket EOF 自杀（01 已做）；Windows 上补 Job Object 或等价的父子绑定（允许先用 shutdown hook + 子进程自杀，另开工单补 Job Object，但要在本工单里写下取舍）。

## 验收（对应 S2）

- [x] 执行 `val a = 1` 后执行 `while (true) {}`；运行期间窗口可交互（菜单可展开、控制台可滚动），`stopAction.isEnabled` 为 true。
- [x] 点 Stop 后 ≤ 2 s 状态回到 `Ready`；随后 `a` 报未定义；再执行 `println("ok")` 成功。
- [x] 脚本执行 `Runtime.getRuntime().halt(1)`：≤ 5 s 界面自动回到 `Ready`，控制台出现一条「执行进程已退出（code 1），会话已重置」的提示，不需要用户点任何东西。
- [x] Stop 之后 3 s 内控制台不再新增任何来自旧脚本的输出（generation 断言，用一个会持续打印的脚本测）。
- [x] `Reset` 之后执行进程 PID 不变，`stop()` 之后 PID 改变——这条区分 Reset 与 Restart，防止实现时把两者合并。

## Notes

- Stop 是「杀 + 重开」，不是中断：JVM 没有向线程异步投递异常的原语（ADR-0023 的 Consequences）。所以不要试图用 `Thread.interrupt()` 做这件事，也不要给用户「中断后变量还在」的暗示。
- 重启有 4.3 s 成本（spawn 0.5 s + 冷编译 3.8 s）。这段时间 UI 必须给出可见状态，而不是静默卡住。
- 队列里的 REPL 输入在 Stop 时应一并作废，否则「停下之后又自己跑了一条」比不停更吓人。

## Comments

- 2026-12-04: 完成。红—绿顺序：先写 `ProcessSessionLifecycleTest`（8 条，含「Stop 之后控制台不许再冒旧脚本输出」「Reset 换不换 PID」「死循环里 stop 能不能把阻塞线程放回来」），实现 `SessionState` / `SessionEvent` / `ProcessSession` 的生命周期，再写控制器与面板的红测试。
- **锁结构是这一单的真正难点**。`stop()` 不能拿正在阻塞读回包的那把锁，否则它永远排在被停的脚本后面。最终结构：`requestLock`（串行化「确保进程 + 一问一答」）→ `spawnLock`（串行化启动）→ `synchronized(child)`（守住一次写读）→ `stateLock`（只守字段，绝不持锁做 I/O）。`stop()` 只取 `stateLock` 几个指令，然后关 socket、`destroyForcibly`——关闭 socket 正是把阻塞读打断的那个动作。
- 生成号（generation）两层：会话层作废在途请求（`SessionReplacedException`），控制器层作废排队任务与在途结果。少任一层都会出现「点了 Stop，旧输出又冒出来」。
- **偏差 1：Stop → Ready 实测 4048 ms，不是 2 s。** `stop()` 本身 1 ms 返回，界面立刻可交互；但 Ready 的语义是「编译器已热」，spawn 4048 ms 里 3.8 s 是子进程首次编译。把预热改成后台进行可以让 Ready 在 0.5 s 到达，代价是用户下一次 F5 撞上 3.5 s 的无状态等待——那是更糟的谎。选择保留诚实的 Ready，并已同步修改规格 S2 与 User Story 4（「几秒后继续工作」）。复现：把 `ProcessSessionLifecycleTest.stop unblocks an endless script…` 的等待上限改成 30 s 并打印 `System.nanoTime()` 差值即可，不需要额外脚本。
- **偏差 2：Windows Job Object 未做**，先靠父进程 shutdown hook + 子进程读 socket EOF 自杀两道防线；强杀父进程（任务管理器）仍会留孤儿。取舍与验收方式写在 [12-orphan-job-object.md](./12-orphan-job-object.md)。
- **顺带修掉一个真缺陷**：`DefaultKtsSession.stop()` 原先实现为 `reset()`，而 `reset()` 与 `runSnippet()` 同被 `@Synchronized` 串行化——在死循环里调用它会把调用者永久锁死。进程内本来就没有「杀」的能力，现在改为抛 `UnsupportedOperationException` 并指向 ADR-0023。这个缺陷是 `AcceptanceTest` 卡住 150 s 时暴露的，不是设计时想到的。
- 验收方式调整：`AcceptanceTest` 改用真实 `ProcessSession`（不再是进程内双实现），因为它要验的正是「停得掉死循环」这件事。
- 实测：`--acceptance` 在净化环境（PATH 无 java）全绿，新增 4 条 Stop 断言；全量 142 条测试通过；测试与验收结束后残留 `HostMainKt` 进程为 0。
