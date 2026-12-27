---
status: accepted
---

# 运行上下文绑定执行进程：路径与参数变化即重置会话

`__FILE__` 与 `args` 在执行进程 spawn 时确定，**进程内不可变**。执行核心的运行请求带上 `(path, args)`（API 层，不是线协议），与执行进程当前上下文比对；一致就直接发，不一致就杀掉重建，而不是试图就地修改。未保存的文档不允许 Run 与 Check，先保存。

具体约束：

- **上下文是进程级的。** 一个执行进程只服务一份 `(path: File, args: Array<String>)`。spawn 时通过握手帧把两者交给执行进程，它建 engine 时填进 `MainKtsScript` 模板的 `constructorArgs(args, File(path))`；`__FILE__` 与 `args` 由此派生。注意 `args` 是**整个数组作为一个构造参数**，不是 `*args` 展开——展开会变成 N 个构造参数，直接撞上 `wrong number of arguments`。
- **一致就不重建。** 上下文相符时直接发请求，进程一次都不换——这是日常「改代码再 Run」零成本的来源，也是这个设计成立的前提。
- **不一致走 Restart，不走报错。** 父进程发现请求的上下文与当前进程不符，就复用 ADR-0023 的杀进程 + 重建路径，重建完自动重发这一次请求。用户看到的是"多等几秒 + 会话被重置"，不是"运行失败"。
- **重置必须可见。** 控制台打印一行「运行上下文已改变，会话已重置（文件：`xxx.kts`）」，与 Stop 的语义提示同级。静默丢变量是最难排查的一种行为。
- **预热时机后移。** ADR-0023 说"窗口可见后在后台 spawn 并送 `1 + 1`"；本 ADR 改为**文档绑定磁盘之后**（打开文件、或首次保存）再 spawn。理由是预热进程的上下文必须等于用户接下来要 Run 的那个，否则首次 Run 必然触发重建，那 3.8 秒冷编译就白摊了。空文档启动时不起进程，用户不会为此等待。
- **未保存不可运行。** Run 与 Check 都要求文档已绑定磁盘（IDLE 的 "Source Must Be Saved" 是同一规则）。这条同时消灭了"`__FILE__` 指向一个不存在的文件"这一类错误。
- **Shell 求值不改上下文。** 片段没有文档身份，`__FILE__` / `args` 保持上次 Run 留下的值；没 Run 过就保持预热时的初始值。这是可观察的，写进用户文档，不假装它随 REPL 变。
- **上下文随进程存活。** Stop / Restart / 崩溃恢复后，新进程沿用最后一次成功的上下文，不需要用户重新 Run 一次来"校准"。

理由：探针实测三条改法全部失败（见 `docs/spikes/2026-12-04-run-context-probe.md`）。`__FILE__` 是脚本类合成的 final getter，注入同名 `val` 直接 `Platform declaration clash`；`args` 是 `MainKtsScript` 的 final 属性，注入得到 `IncompatibleClassChangeError`；`eval` 的 `scriptArgs` 只能向后追加构造参数（`4 expected: 3`），而 configuration 在 evaluator 构造时固定。剩下唯一"就地改"的路是重建 evaluator，那会连历史变量一起丢——等于每次 Run 清空会话，比"换文档才重置"差得多。

**Considered options**:

- **每文档一个执行进程**（切标签不丢变量）：`__FILE__` 天然正确，但每个进程一份 JVM 与编译器，预热 4.3 秒、常驻内存百 MB 级；标签一多就要 LRU 回收，而被回收的标签会静默丢变量——比明确重置更难解释。v2 不做，若将来做，它必须跟「标签被回收时明确告知」一起设计。
- **放弃真实 `__FILE__`**（恒为占位值，另给 `scriptFile` 变量）：共享会话完全不动，但用户写 `__FILE__` 会拿到错路径，而这正是 S5 要修的缺陷。排除。
- **每次 Run 重建 evaluator**：能改 `__FILE__`，但会话每次都清空。它与 ADR-0005 的"状态延续"直接冲突，且热态 47 ms 的优势消失（每次付 3.8 秒冷编译）。排除。

**Consequences**:

- **代价一：换文档运行会丢变量。** 多标签场景下，A 标签跑出 `data`，切到 B 跑，再回 A 就没了。这是本决策最实的损失，必须在用户文档里写明，并在控制台提示里说清「重置」二字。
- **代价二：改参数要重启。** Run with Arguments 改一次参数就是一次 4.3 秒重建。比起"参数静默不生效"，这个代价可以接受。
- **代价三：未保存不能跑。** v1 允许直接运行未保存内容，这是行为回退。IDE 惯例如此（IDLE 也如此），并且它换掉了"相对路径写到意外位置"这一整类问题。
- **协议要升到 v3**：握手帧现在是 `(token, version)`，扩为 `(token, version, path, args)`；`path` 走长度前缀字符串而不是 `writeUTF`，免得长路径或非 ASCII 目录名撞上 64 KB 上限。请求帧保留 `path`（用于诊断归属），`args` 不必逐请求携带——它在握手时已定，父进程自己记住并比对。
- **`ProcessSession` 增加 `RunContext(path, args)` 与 `contextMismatch(request)` 判定**；比对用规范化绝对路径（Windows 不区分大小写）加逐项参数比较，不做内容比较。
- **`--selftest` 需要一个真实上下文**：用临时目录里的脚本文件，跑完删除。它因此顺带验证了"上下文进握手、`__FILE__` 落在正确路径"。
- **ADR-0023 的"窗口可见即预热"被本 ADR 修正**，其余结论（长活进程、loopback TCP、Stop = 杀 + 重建）不变。
- **不承诺 cwd**（理由于 2026-12-07 更正，决定暂不变）：原文写「JVM 没有 `chdir`」，**这条不成立**——执行进程由我们自己 spawn，`ProcessBuilder.directory(dir)` 直接决定子进程的初始工作目录，既不需要 JVM 提供 `chdir`，也不是本 ADR 反对的 `System.setProperty("user.dir")` 那种假装；IDLE 走的正是 `os.chdir`（`idlelib/runscript.py:172-183`）。真正的约束是三条：① cwd 与 `__FILE__`/`args` 同级，只能在 spawn 时确定，因此它属于运行上下文而不是请求；② 无名文档的 `runPath` 是 `~/.kts-idle/temp.kts`（ADR-0032），照搬「脚本目录」会把 cwd 变成 `~/.kts-idle`；③ `java.class.path` 里的 `lib/*` 通配符由子 JVM **相对它自己的 cwd** 展开，改 cwd 之前必须先把 classpath 绝对化。本版仍不设 cwd，改成待新 ADR 决策。**2026-12-28 修订**：该待决项由 [ADR-0072](./0072-working-directory-follows-the-document.md) 决定——已保存脚本的 cwd 是脚本所在目录（进 `RunContext`，随 spawn 确定），无名文档按第 ② 条的担心以「显式传启动器目录」处理。

**后续修订**：ADR-0026 把「预热」与「切换上下文」拆开——预热只填空闲会话，不再退役活着的执行进程。本 ADR 其余结论（进程不可变、不符即重建、重置必须可见）不变。
