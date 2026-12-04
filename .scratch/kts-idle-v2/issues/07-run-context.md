# 07: 运行上下文进握手，路径与参数变化触发重置

**What to build:** 执行核心接受一份运行上下文 `(path, args)`，在 spawn 时交给执行进程，由它派生出 `__FILE__` 与 `args`。上下文与现有进程不符就杀进程重建并重发本次请求；未保存的文档不允许运行。预热时机从「应用启动」改为「文档绑定磁盘」。

**Blocked by:** 01（协议与执行进程）、02（生命周期与 Restart）

**Status:** done

## 任务

- [x] `RunContext(path: Path, args: List<String>)` 加进 `:core`；路径在构造时规范化（`toAbsolutePath().normalize()`），比较时 Windows 不区分大小写、其他平台区分。参数逐项比较，顺序敏感。
- [x] 协议升到 v3：握手帧从 `(token, version)` 改为 `(token, version, path, args)`。`path` 与每个 `arg` 都用现有的长度前缀字符串（`Frames` 里的 `writeString`/`readString`），**不要**用 `writeUTF`——长路径与非 ASCII 目录名会撞 64 KB 上限。两端版本不符时启动即报错，错误消息要指出是哪一端旧。
- [x] `KtsSession` 的运行入口带上参数：`executeScript(source: String, path: String?, args: List<String> = emptyList())`。`evaluate` 不变（片段没有上下文）。
- [x] `ProcessSession` 记住本次 spawn 用的 `RunContext`；请求前比对：
  - 一致 → 直接发，**不重启**（这是日常「改代码再 Run」的零成本路径，必须有测试守住：两次同上下文运行之间 `generation` 不变）。
  - 不一致 → `restart()` 到新上下文，重发这一次请求（只重试一次，第二次失败按失败报）。
  - 没有任何上下文（首次）→ 用请求的上下文 spawn。
- [x] `path == null` 的运行请求在核心层就拒绝：抛 `MissingRunContextException`，消息是「文档尚未保存」。UI 会先拦截，但核心不能靠 UI 守规矩。
- [x] 新增 `KtsSession.prepare(path: String, args: List<String>)`：按给定上下文 spawn 并预热（送 `1 + 1`），不发用户请求。进程内实现是空操作。`--selftest` 与面板都走它。
- [x] 预热时机后移：删掉 `Main` 里「窗口可见即预热」的调用，改为 `KtsIdlePanel` 在 `loadScript` / 首次 `saveScriptTo` 之后异步 `prepare`。空文档启动时不起执行进程。
- [x] 上下文变化时控制台打印一行提示：「运行上下文已改变，会话已重置（文件：`demo.kts`）」。走 `appendNotice`，不用红色。
- [x] `--selftest` 改用临时目录里的脚本文件作为上下文，退出前删除；同时断言 `__FILE__` 的绝对路径与 `args` 的条数，把「上下文进握手」纳入自检。

## 验收（对应 S5）

- [x] 打开 `demo.kts`（绝对路径已知），Run `println(__FILE__)`：输出等于该文件的绝对路径（大小写与分隔符按 `File.absolutePath` 归一后的形式）。
- [x] 同一次运行里 `println(args.size)` 输出 `0`；`System.getProperty("user.dir")` 不被改动（不承诺 cwd）。
- [x] 连续两次 Run 同一文件：第二次不出现「会话已重置」，变量延续（`val a = 1` 之后 `println(a)` 能取到）。
- [x] 打开第二个文件并 Run：控制台出现「运行上下文已改变，会话已重置」，随后 `println(a)` 报未定义。
- [x] 未保存的新文档按 Run：不执行，弹「请先保存」；`--selftest` 之外没有执行进程被拉起。
- [x] `--selftest` 退出码 0，输出里含 `__FILE__` 的绝对路径。
- [x] 契约测试两条实现都跑：`__FILE__` 正确、`args` 正确、上下文变化后变量消失。

## Notes

- **上下文是进程级常量**，别试图在会话内改 `__FILE__`。探针记录见 `docs/spikes/2026-12-04-run-context-probe.md`：注入同名 `val` 触发 `Platform declaration clash`，`val args` 触发 `IncompatibleClassChangeError`，`eval(scriptArgs)` 只能追加构造参数。
- 构造参数形状是 `constructorArgs(argsArray, File(path))`，`argsArray` 必须**整体**作为一个参数传，展开成 `*args` 会变成 N 个构造参数并报 `wrong number of arguments`。
- 重建走 `stop()` + `prepare()` 的既有路径，不要另写一套 spawn。重建要复用 `SessionState.Restarting`，界面在此期间禁用运行入口。
- 上下文比较只比路径字符串与参数列表，不读文件内容、不做 `toRealPath`（文件可能刚被删除，`toRealPath` 会抛）。
- 这条改动会让「切标签运行丢变量」成为正式行为，控制台提示文案要固定，不要在不同分支里写成两种说法（`S5` 的验收按字符串匹配）。

## Comments

- 2026-12-04: 完成。core 90 / app 125 全绿，`--selftest` 退出码 0。
- **三条注入路线全被探针否证**，所以方案从「注入 `__FILE__`/`args`」改成「上下文绑定进程」：`val __FILE__` 撞 `Platform declaration clash: get__FILE__()Ljava/io/File`；`val args` 撞 `IncompatibleClassChangeError: overrides final method MainKtsScript.getArgs()`；`eval(scriptArgs)` 只能追加，报 `wrong number of arguments: 4 expected: 3`。记录在 `docs/spikes/2026-12-04-run-context-probe.md`，ADR-0024 由它支撑。
- **协议 v3 的握手是唯一入口**：`Hello(token, version, path, args)` 在 `connect()` 时先发，`HostMain.handshake` 读完才建 `DefaultKtsSession(hello.path?.let { RunContext.of(it, hello.args) })`。`args` 走长度前缀字符串，`MAX_ARGS = 4096` 兜住异常帧。
- **服务端曾经每次都重建引擎**：`HostMain` 的 ExecuteScript 分支漏传 `hello.args`，服务端据此判为「参数变了」，于是每个请求都重建编译器（表现为冷启动永远热不起来）。用临时 `println` 双向打印握手内容定位，修完删掉调试输出。
- **诊断路径必须用调用方的拼写**：`request(..., documentPath = 原始 path)`。第一版传 `context.path.toString()`（已规范化），与编辑器里保存的字符串不一致，点帧跳转匹配不上。
- **本轮抓到的产品缺陷：重建期间 Stop 是灰的**。`showState` 原来写 `state != Restarting && (state == Busy || isBusy)`，而换文档触发的重建会进入 `Restarting` 8–12 秒（冷启动），这段时间里排队的脚本**可以取消却按不了**，直接违反 ADR-0023「Stop 必须随时可用」。改为 `isBusy || state == Busy`：只有「纯粹的重启、队列为空」才禁用。`AcceptanceTest` 的 runaway 场景 2 秒后检查 Stop，正是被这个窗口挡住的。
- **ADR-0024 让所有无文件的 `runCurrentScript()` 变成模态框**。`documentForRun()` 在 `currentFile == null` 时走 `saveScriptAs()`，于是 `KtsIdlePanelTest` 里 11 处「设文本 → 按 Run」全部弹出另存为、锁死 EDT，测试表现为**挂住而不是失败**（日志停在 `> Task :app:test`，20 分钟无输出，还留下持有 `test-results/test/binary/output.bin` 的 JVM，导致下一轮 Gradle 报 `Unable to delete directory`）。统一加 `withFile(panel)` 先把编辑器文本写到 `@TempDir` 再加载。教训：模态对话框在测试里不产生失败信号，只产生超时。
- **未保存的运行走另存为，不是纯提示**。ADR-0024 的决策是「先保存再运行」，所以按钮触发的是保存对话框；只有用户取消时才在状态栏留「请先保存后再运行」。这一条无法自动化（模态框点不了），靠人工确认；「`--selftest` 之外不会拉起执行进程」由 `documentForRun` 的早退保证。
- **`--selftest` 现在顺带守住三件事**：`__FILE__` 等于临时文件绝对路径、`args.size == 0`、子进程 `user.dir` 与宿主一致（构造 `ProcessBuilder` 时没设 directory，这条断言把「将来谁加了个 `directory(...)`」变成红灯）。
- 质量门：core 90（新增 16 条上下文/握手/Notice 用例）、app 125（新增 2 条 Stop 回归 + 1 条脏文档先落盘）。`--selftest` 输出 `stdout=KTS-IDLE, __FILE__=…, args=0, cwd=D:\PROJECTS\KTS_IDLE\app, value=42`。`--acceptance` 由 `AcceptanceTest` 覆盖同一份 `Acceptance.run`（真 `ProcessSession` + 真面板），本轮未跑 `bin/kts-idle.bat --acceptance`（需先打包 jlink 镜像）。
