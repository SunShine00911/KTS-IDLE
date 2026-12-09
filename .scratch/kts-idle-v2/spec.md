# KTS IDLE v2 — 规格：从「能演示」到「能每天用」

**Status:** done（2026-12-09 核对：覆盖矩阵 8 行全绿，全量 585 例无失败；范围随 0.1.0-alpha.x 陆续交付，不再是待签字状态）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**前身:** `.scratch/kts-idle-v1/spec.md`（v1 已完成）
**依据:** `KTS_IDLE_vs_Python_IDLE_功能体验评估.docx`（2026-12-02，对照 Python IDLE 3.15.2）、`docs/spikes/2026-12-03-subprocess-execution-spike.md`、ADR-0023

## Problem Statement

v1 的闭环是完整的：双击启动 → 打开 `.kts` → F5 运行 → 控制台看输出 → REPL 复用变量 → Reset → `@file:DependsOn` 解析并缓存。但评估报告用源码对照加实测给出的判断是：**它覆盖了「演示路径」，还没覆盖「日常路径」**。

差距分两类，性质完全不同：

1. **架构上本来就不可能**。v1 把脚本跑在界面进程里，于是 Stop、stdin、崩溃自愈、进程隔离这四项不是「没做」，是「做不到」——JVM 没有向指定线程异步投递异常的原语，`Thread.stop` 在 Java 20 已移除，`Thread.interrupt()` 只置标志位。报告把「Shell 不能中断」列成体验差距，实际是一条架构分叉。
2. **纯工程量，补就完了**。查找替换、区域注释、多标签、外部修改检测、Ln/Col —— 这些不需要决策，只需要工单。

v2 要同时处理这两类，并留下一个能反复量的东西：**一份把「差距」逐行映射到「可断言场景」的覆盖矩阵**。没有它，半年后没人知道补到哪，跟着 Kotlin 升级也只能靠手感。

## Solution

两件事并行，前者解锁后者：

**改执行拓扑。** 每个窗口一个长活执行进程，界面进程不再加载编译器（ADR-0023）。这一改把 Stop、stdin、隔离、崩溃自愈、真实退出码五项一次买断；代价是 Stop 必然丢会话状态、值只能过文本、显式重启要 4.3 秒。

> 2026-12-06 更正：stdin 只买断了一半——请求/响应分家成立，但输入线没接，五种标准读法一律永久挂起。批量输入补在 v0.1.x，交互式 stdin 与输出流式化留待下一个大版本，见 ADR-0037。

**按矩阵补日常路径。** 报告表 1 的八个维度，每行指定一个 v2 判定（覆盖 / 部分覆盖 / 明确不跟）和一条可断言的验收场景。每完成一行，该行的判定改成「已覆盖（Sx 绿）」并附测试名——这份规格因此是活文档，不是一次性评分表。

## 覆盖矩阵

报告表 1 共八个维度。判定一栏是 v2 的承诺边界，写「不跟」的项在 Out of Scope 里有理由。

| # | 维度 | v1 现状（实测/源码） | v2 判定 | 场景 | 依赖 |
| --- | --- | --- | --- | --- | --- |
| 1 | 启动与窗口 | 单窗口单文档；New/Open 会替换当前内容；无 Recent Files | 已覆盖（S7 绿）：`JTabbedPane` 多文档、每标签独立撤销/光标/脏标记、关闭三选一与窗口逐标签询问、扩展名/诊断按 path 路由、Recent Files 挂在文件菜单（2026-12-05，`KtsIdlePanelTest` 13 条）；同一文件的不同拼写（`./`、大小写）只占一个标签、只命中一次跳转（`PathIdentity`，`PathIdentityTest` 5 条）；**不跟多窗口** | S7 | ADR-0025 |
| 2 | Shell 输入 | 底部单行 `JTextField`，历史只上/下翻，无续行 | 已覆盖（S1 绿）：多行与 `...` 续行、前缀历史、旧输入回填、8 行封顶（2026-12-04，`ReplInputTest` 13 条 + `--acceptance` 5 步） | S1 | — |
| 3 | Shell 控制 | 只有 Reset；Reset 排在运行队列后，不能中断在跑的脚本 | 已覆盖（S2 绿）：Stop（杀+重建）、Restart、崩溃自愈（`ProcessSessionLifecycleTest` 10 条）、请求不设读超时且 I/O 失败先杀子进程（ADR-0027，`ProcessSessionLifecycleTest`「a failed exchange kills a child that is still running」）、运行分隔线与耗时（`RunBlocks`，`SessionControllerTest` 6 条，2026-12-05）、强杀父进程不留孤儿（Windows Job Object，`OrphanTest` 双向对照 + `JobObjectTest` 5 条，JNA 5.14.0，软失败，`-Dktsidle.jobObject=false` 可关）；**ticket 37/38（2026-12-07，ADR-0039）**：构造时的会话是 `NotStarted` 而不是 `Starting`，没有子进程在起时状态栏只说「就绪」，4 秒说明只出现在真的 spawn 那一刻（`SessionStateTest` 2 条 + `KtsIdlePanelTest` 1 条）；每次换进程在控制台留一条 `—— 重启 <文档> HH:mm:ss · 变量已清空 ——` 横幅，文档名由核心经 `StateChanged.discarded` 给出（`RunBlocksTest` 3 条 + `SessionControllerTest` 1 条 + `ProcessSessionLifecycleTest` 断言） | S2 | ADR-0023 / ADR-0039 |
| 4 | 编辑效率 | 高亮、行号、回车缩进、Tab/Shift+Tab | 已覆盖（S4 绿）：非模态查找条（全部匹配高亮 + `1/2` 计数，Esc 从输入框可达）、单次/全部替换（整体一次撤销）、区分大小写与整词、Ctrl+G 转到行、Ctrl+/ 整块注释、选区 Tab/Shift+Tab、保存去尾空格可关（2026-12-05，`SearchTest` 6 条 + `LineEditsTest` 9 条 + `KtsIdlePanelTest` 9 条 + `FindBarTest` 2 条 + `--acceptance` 4 步）；**ticket 35/36（2026-12-07）**：缩进改按括号栈计算（多行参数列表续行、行首 `}`/`)`/`]` 对齐到配对行，`IndentationPolicyTest` 18 条 + `ScriptEditorTest` 2 条）、撤销按字符类合并连续键入（`ScriptEditorTest` 6 条）；不跟 Find in Files、补全；**ticket 39（2026-12-07）**：Ctrl+F3 用选区查找并跳到下一处，无选区或跨行给提示而不改查找框（`KtsIdlePanelTest` 3 条 + `MenuBarTest` 1 条）；**ticket 42–45（2026-12-07，ADR-0040）**：Home 在首个非空白列与行首之间切换（Shift 保锚点，Ctrl+Home 不动）、退格退一个缩进档且一次一步撤销、光标旁的括号配对两端高亮（跳过字面量与注释，不匹配不响铃）、`Alt+/` 展开词（只回收缓冲区里已有的词，不是补全）（`CaretMotionTest` 15 条 + `BracketMatchTest` 10 条 + `WordExpanderTest` 9 条 + `ScriptEditorTest` 16 条 + `MenuBarTest` 1 条） | S4 | ADR-0040 |
| 5 | 运行语义 | `args.size` 恒为 0；`__FILE__` 恒为 `session.kts`；无 Check、无参数 | 已覆盖（S5 绿）：真实 `__FILE__` 与 `args`（协议 v3 握手）、Run with Arguments（`ArgumentsTest` 14 条，含 Windows 路径与 UNC 原样保留 + `KtsIdlePanelTest` 8 条 + `--acceptance` 5 步）、**参数属于文档**（ADR-0030：`RunArgumentsTest` 8 条 + `KtsIdlePanelTest` 5 条——两标签各归各、Save As 随迁、关标签再开回来、取消不改写）、Check 只编译不执行（协议 v4 `Request.Check`，每次编译用一次性编译器状态，`SessionContract` 6 条 × 2 实现 + `KtsIdlePanelTest` 4 条 + `SessionControllerTest` 4 条 + `--acceptance` 6 项，2026-12-05）、预热不重置会话（ADR-0026，`SessionContract`「warming another document keeps the session」× 2 实现 + `ProcessSessionLifecycleTest`「preparing another document leaves the running child alone」）；标准输入按文档记忆、每次运行注入子进程、空输入立即 EOF（ADR-0037，工单 31，2026-12-06 完成：协议 v5 请求帧带 `stdin`，`SessionContract` 5 条 × 2 实现，`StandardInputTest` 7 条，`KtsIdlePanelTest` 3 条）；**不跟**交互式 stdin 与输出流式化（下一个 major，ADR-0036）；不承诺 cwd | S5 | ADR-0024 / ADR-0030 / ADR-0037 |
| 6 | 错误与调试 | 编译错误有行列文本；运行异常只有消息，无类型、无帧、无跳转 | 已覆盖（S3 绿）：异常类型 + 过滤后的栈帧 + `file:line`/`行 L, 列 C` 点击跳转 + 编辑器逐行高亮（2026-12-04，`SessionContract` 3 条 + `DiagnosticTextTest` 7 条 + `ScriptEditorTest` 8 条 + `--acceptance` 7 步）；不跟 Debugger | S3 | ADR-0023（协议 v2 带 `frames`/`path`/`severity`） |
| 7 | 文件工作流 | `writeText` 直写；无外部修改检测；无 Save Copy As | 已覆盖（S6 绿）：`(mtime,size)` 外部修改检测（切标签 + 窗口获焦）、临时文件 + 原子改名、失败弹窗不吞、Save Copy As 不改绑定、Recent Files 10 条（2026-12-05，`ScriptFilesTest` 7 条 + `RecentFilesTest` 6 条 + `KtsIdlePanelTest` 8 条）；**ticket 32–34（2026-12-07，ADR-0038）**：非 UTF-8 拒绝打开（严格解码 + BOM 剥离）、行尾按文件原样保留并在保存时补末尾换行、文件被外部删除时三选一提示（`ScriptFilesTest` 7 条 + `KtsIdlePanelTest` 5 条）；**ticket 40（2026-12-07）**：刷新最近菜单时剔除磁盘上已不存在的路径并写回存储，名单不被死条目占位（`RecentFilesTest` 2 条 + `KtsIdlePanelTest` 1 条） | S6 | ADR-0038 |
| 8 | 配置与帮助 | 颜色字体硬编码；状态栏只有「就绪/运行中」；无 Help、无右键 | 已覆盖（S8 绿）：独立位置标签 `Ln L, Col C`（随光标、随标签）、Ctrl+滚轮字号（行号栏跟随；**ticket 52 / ADR-0043 起改为全窗口共享并落盘**）、编辑器右键菜单剪切/复制/粘贴/转到行、Help → Kotlin Docs（无浏览器时给地址而非静默）（2026-12-05，`ScriptEditorTest` 6 条 + `KtsIdlePanelTest` 5 条 + `--acceptance` 5 项）；不跟主题/键位配置；**ticket 41（2026-12-07）**：帮助 → 使用说明（离线 HTML，快捷键表从菜单生成）+ 关于（产品版本读 jar 清单、Kotlin 运行时版本、MIT），补上 ADR-0036 一直没落地的那条（`HelpTextTest` 4 条 + `AboutTest` 3 条 + `KtsIdlePanelTest` 2 条 + `MenuBarTest` 1 条） | S8 | ADR-0036 |

维护方式：一行补完 → 判定改为「已覆盖（Sx 绿）」→ 在行尾追加测试名与日期。若某行改成「不跟」，必须写理由，不能默默降级。

## 验收场景

场景写法沿用 ADR-0012：走真实界面控件，断言用户能看到的结果，不断言像素。`--acceptance` 每条对应一个可命名子命令。

**S1 — Shell 多行与历史。**
输入 `fun f() =` 回车，输入区进入续行状态并显示提示符；再输入 `42` 后按提交键，只发生一次求值。随后输入 `f()` 得到 `42`。输入 `pri` 后连按上箭头，只在以 `pri` 开头的历史条目里循环，且草稿 `pri` 不被吞掉。点击控制台上一条 `>>>` 输入，文本回填到输入区且**不被自动执行**。

> 2026-12-04 实测（工单 03）：`incomplete` 只能由编译器给出，所以提交是两段式——文本在核心回答前**不清空**（冷启动首次编译 3.8 s，先清空再回填看起来像故障），回答为 incomplete 时提示符转 `...` 且不记历史。前缀历史采用「有匹配才过滤」：草稿 `half typed` 匹配不到任何条目时退回全量历史，否则任何非空草稿都会让 ↑ 变成哑键，比 v1 还难用。

**S2 — Stop 与崩溃自愈。**
先执行 `val a = 1`。再执行 `while (true) {}`，运行期间窗口可交互（菜单可展开、控制台可滚动），Stop 可点；点击 Stop 后 `stop()` 在 2 秒内返回、状态栏立刻显示「正在重启执行进程…」，**6 秒内**回到「就绪」，随后 `a` 报未定义（证明是重建而非暂停），再执行 `println("ok")` 成功。另测崩溃：脚本执行 `Runtime.getRuntime().halt(1)`，界面在 8 秒内自动回到「就绪」并提示执行进程已退出、会话已重置，不需要用户点任何东西。

> 2026-12-04 实测（工单 02 的红测试改造）：`stop()` 1 ms 返回，`stop → Ready` 4048 ms，其中 3.8 s 是子进程首次编译。原写「2 秒内回到就绪」是把 spawn 当成唯一成本，漏了预热；报告里 4.3 s 的重启成本早已写明。选择「Ready 必须意味着编译器已热」，而不是把 3.8 s 藏进用户下一次 F5。

**S3 — 错误跳到代码。**
执行 `throw IllegalStateException("kaboom")`：控制台显示 `IllegalStateException: kaboom`，并至少列出一帧 `文件名:行`；点击该帧，编辑器切到对应文件、滚动到该行并选中。制造一个编译错误（如未定义符号）：编辑器把错误区间高亮，控制台同步一条可点的诊断，点击后定位到同一处。

**S4 — 查找、替换、区域操作。**
Ctrl+F 搜索并回车选中首个匹配，F3 到下一个，Alt+Enter 选中全部；Ctrl+H 替换全部后提示替换处数；Ctrl+G 按行号跳转；选中三行按 Ctrl+/ 添加行注释、再按一次移除；Tab / Shift+Tab 对选区整体缩进与反缩进；保存时按开关去除行尾空白（默认开，可关）。

**S5 — 运行上下文。**
打开 `D:\...\demo.kts` 并执行 `println(__FILE__)` 与 `println(args.joinToString())`：`__FILE__` 输出该文件的绝对路径（当前恒为 `session.kts`，故这是回归点），`args` 默认为空数组。用 Run with Arguments 传 `a b` 后，`args.size == 2`，控制台出现「运行上下文已改变，会话已重置」。未保存的文档按 Run 时提示先保存，不执行。Check 只编译不执行：脚本里含 `File("side-effect.txt").writeText("x")` 时，Check 之后文件不存在。**cwd 不做承诺**：JVM 无 `chdir`，规格只要求 `__FILE__.parent` 能推出脚本目录，并在文档里写明这一限制。

**S6 — 文件安全。**
同时打开两个标签。用外部编辑器修改其中一个文件后切回该标签，提示「文件已在外部修改」并给出重新加载 / 保留当前内容。保存时若磁盘文件已被外部改动，询问覆盖 / 放弃 / 另存。保存过程先写临时文件再原子改名；目标不可写时弹窗说明原因，不抛栈也不静默失败。Save Copy As 写副本且不改变当前文件绑定。Recent Files 列出最近至多 10 个可点击路径。

**S7 — 多文档。**
Ctrl+T 开新标签，两个标签各自保留光标位置、undo 历史与「未保存」标记；关闭有未保存内容的标签时提示保存；打开第三个文件不替换前两个。

**S8 — 状态栏与入口。**
状态栏随光标显示 `Ln 12, Col 5`（1 基）；Ctrl+滚轮（或 格式 → 放大/缩小/重置字号，Ctrl+= / Ctrl+- / Ctrl+0）调整字号，**对窗口内所有文本面生效并持久化**（编辑器、行号栏、控制台、REPL 输入，ADR-0043）；编辑器右键菜单含 Cut/Copy/Paste/Go to Line；Help → Kotlin Docs 打开浏览器，无浏览器环境下给出提示而非无反应。

## User Stories

1. 作为用户，我想在 Shell 里输入多行函数或 `when`，按提交键一次求值，这样不必把每段探索都写成文件。
2. 作为用户，我想用前缀过滤历史（输入 `pri` 只翻 `println` 开头的条目），这样长会话里找不回旧命令的问题消失。
3. 作为用户，我想点回上一条输入再改，这样重跑稍作修改的表达式不用重打。
4. 作为用户，我想在死循环跑飞时点 Stop 并在几秒内继续工作，这样一次手误不会毁掉整个会话。
5. 作为用户，我想在脚本 `System.exit` 或 OOM 后自动恢复，这样不必重启应用。
6. 作为用户，我想看到异常类型和调用栈，并且点一下就能跳到出错行。
7. 作为用户，我想在编辑器里直接看到编译错误的区间，而不是在控制台读「行 1, 列 1」。
8. 作为用户，我想在编辑器里查找、替换、按行号跳转、整块注释与缩进，这样超过 50 行的脚本才写得下去。
9. 作为用户，我想让脚本知道自己叫什么、在哪，并能接收命令行参数，这样相对路径读写与日志文件才可靠。
10. 作为用户，我想有 Check 只做编译检查，这样不触发副作用也能确认脚本能过编译。
11. 作为用户，我想同时打开多个文件，各有独立的光标与撤销历史，并在关闭前被提醒保存。
12. 作为用户，我想在文件被外部改动时被告知，这样两边不会互相覆盖。
13. 作为用户，我想看到光标行列与运行分隔线，这样长输出的归属一眼可辨。
14. 作为维护者，我想在每次 Kotlin 升级后跑一套固定的一致性断言，这样升级是半天的事而不是一次冒险。

## Implementation Decisions

- **执行拓扑**：长活执行进程 + loopback TCP 协议 + 启动预热；Stop = `destroyForcibly` + 重建。见 ADR-0023。`ExecutionResult.value` 收窄为 `String?`；`KtsSession` 增加 `stop()` 与可观察的生命周期状态。
- **测试替身**：进程内实现（现 `DefaultKtsSession`）保留为测试替身，不再作为生产路径。所有 core 断言必须对两个实现都成立。
- **运行上下文**：见 ADR-0024。`__FILE__` 与 `args` 是执行进程的 spawn 参数（`constructorArgs(args, path)`），进程内不可变；请求的上下文与进程不符就杀进程重建，控制台明示「会话已重置」。探针（`docs/spikes/2026-12-04-run-context-probe.md`）已否证三条「就地改」路线：注入同名 `val` 触发 `Platform declaration clash`、注入 `val args` 触发 `IncompatibleClassChangeError`、`eval` 的 `scriptArgs` 只能追加构造参数（`4 expected: 3`）。未保存文档不许 Run / Check；预热时机因此从「窗口可见」改为「文档绑定磁盘」。
- **运行时异常可拿到栈**（已实测确认，S3 因此不需要降级）：`JvmReplEvaluator` 返回的 `ReplEvalResult.Error.Runtime(message, cause)` 携带原始 `Throwable`；现状代码命中 `is ReplEvalResult.Error ->` 后只取 `message`，把 `cause` 丢了。帧形如 `Line_0_main.boom(Line_0.main.kts:1)`，文件名匹配 `Line_\d+\.main\.kts` 即为用户帧，行号与编译诊断一样需减去注入行偏移；`java.*`/`kotlin.*`/`jdk.*` 帧过滤掉。
- **多文档**：新增 ADR-0025，模型限定为单窗口多标签，不改 ADR-0015 的单窗口结论。多窗口（IDLE 式每文件一个 JFrame）会立即逼出「会话归属」问题，不做。
- **编辑器能力边界**：ADR-0007 的「第一版只做高亮、缩进、行号、运行入口」由本规格扩展，扩展项以覆盖矩阵第 4 行为准；补全与 Calltip 仍在界外。
- **打包**：执行进程必须能用启动包自带的 jlink 运行时自举（spike 已验证），不允许依赖外部 `java`。见 ADR-0021。

## Testing Decisions

- **两层断言**：core 层走 `KtsSession` 公开接口（ADR-0011），UI 层走 `--acceptance`（ADR-0012）。UI 断言只看控件状态、文本内容与菜单可用性，不看像素。
- **一码两实现**：同一组 core 断言必须同时通过进程内实现与执行进程实现。这是升级 Kotlin 时的第一道网——REPL 行为若变化，先在这里炸，而不是在用户机器上。
- **性能护栏**（数值来自 spike 实测，留一倍余量）：预热完成 ≤ 8 s（实测 4.4 s）；热态单次往返 ≤ 100 ms（实测 47 ms）；`stop()` 返回 ≤ 2 s（实测 1 ms），Stop 或崩溃后回到「就绪」≤ max(8 s, 3 × 本机冷启动)，显式 Restart 走同一预算。超预算按失败处理，防止「功能对、慢十倍」悄悄溜过去。

  > 2026-12-09 收口：原写「Stop → 就绪 ≤ 2 s（重建 0.5 s）」，把 rebuild 当成了只有 kill + spawn。实际 rebuild 还要等编译器预热，单跑实测 4.4 s、core 四 fork 并行 8.7 s、`:core` 与 `:app` 同时跑 10.3 s——写死的秒数在负载下只会变成靠运气的断言（旧的 30 s 预算则什么都拦不住）。现在 `ProcessSessionLifecycleTest` 用「8 s 下限，或该用例自己测到冷启动的 3 倍，取大」作阈值，并行最坏 1.9 倍仍有 58% 余量，2 倍回归必炸。
- **场景即测试名**：S1–S8 的子命令名直接用于 `--acceptance` 的失败信息，便于在覆盖矩阵里互相指认。
- **不测实现细节**：不断言协议帧格式、不断言编译器内部类型、不断言线程数量。

## Out of Scope

- **Debugger / 断点 / Stack Viewer**：完整工程。先把 traceback、跳转、Check 做扎实；真要做应基于 JDI 而非照搬 Python 的 `bdb`。
- **补全与 Calltip**：编译器级补全有机会超过 IDLE，但与本轮「日常手感」目标不同轴，单独立项。
- **多窗口（每文件一个 JFrame）**：见 ADR-0025 的取舍。
- **Find in Files**：v2 没有工程/目录模型，Recent Files 不等于工程。等有「打开文件夹」再谈。
- **主题与键位配置对话框**：字号已经是应用级设置（持久化 + 菜单 + 快捷键，ADR-0043），但仍然没有配置对话框；主题、字体族、键位自定义依旧界外。
- **Print、autosave、编码选择**：低价值或平台相关。
- **Notebook、多光标、LSP 全量补全**：不是 IDLE 的强项，也不是当前缺口。
- **Tk 式内联可编辑 Shell**：保留「只读控制台 + 多行输入区」，用更低成本拿到同样体验。

## Open Decisions

以下两项：第 1 项已定；第 2 项仍开放，不阻塞 01–06，但 07 之后要看结果。

1. ~~**产品版本号是否与 Kotlin 脱钩**~~ → **已定（2026-12-06，ADR-0036）**：脱钩，`v0.1.x` 绑定 Kotlin 2.4 线，0.1.x 期间不做破坏性变更，破坏性改造集中到下一个 major。规格原建议的 `1.0.0 (Kotlin 2.5.0)` 未采纳。
2. **Kotlin 2.5 的切换时机**（2.5.0 已于 2026-12-02 GA，2.5.20 计划 2027-03）。**2026-12-06 定为「先不切」**：v0.1.x 期间在 2.4 线上继续实验，等 2.4 线没有需要规避的问题了再切。已知约束：2.4 线的 JVM 标准库安全窗口到 **2027-12-03**，切换没有当下压力；换线不按补丁处理，需要新 ADR，且必须先过一致性套件。

已定：**多标签落在 v2 内**，见 ADR-0025；运行上下文的形状见 ADR-0024。两项已转成工单 07–10，不再是开放项。

## Further Notes

- 工单目录：`.scratch/kts-idle-v2/issues/`，编号即依赖顺序。
- 已开出的第一批工单（01–06 不依赖任何未决项）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [01 执行进程与协议](./issues/01-execution-process-and-protocol.md) | 全部（基础设施） | — |
| [02 会话生命周期与 Stop / Restart](./issues/02-session-lifecycle-and-stop.md) | S2 | 01 |
| [03 Shell 多行输入、续行与历史](./issues/03-shell-multiline-and-history.md) | S1 | 01 |
| [04 结构化诊断、栈帧与点击跳转](./issues/04-structured-diagnostics-and-navigation.md) | S3 | 01 |
| [05 查找、替换、转到行与区域操作](./issues/05-find-replace-and-region-edits.md) | S4 | — |
| [06 运行分隔线与耗时](./issues/06-run-separator.md) | S2（输出归属） | — |
| [12 孤儿执行进程的父子绑定](./issues/12-orphan-job-object.md) | S2（强杀场景） | — |
| [13 Check：只编译不执行](./issues/13-check-compile-only.md) | S5（最后一个未覆盖断言） | 01, 02 |

第二批（ADR-0024 / 0025 已 accepted，2026-12-04 开出）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [07 运行上下文进握手](./issues/07-run-context.md) | S5 | 01, 02 |
| [08 Run with Arguments](./issues/08-run-with-arguments.md) | S5 | 07 |
| [09 单窗口多标签与未保存保护](./issues/09-multi-tab-and-unsaved-guard.md) | S7 | 07 |
| [10 文件安全：外部修改、原子保存与最近文件](./issues/10-file-safety.md) | S6 | 09 |
| [11 状态栏、缩放、右键菜单与 Help](./issues/11-status-bar-zoom-context-menu-help.md) | S8 | — |

第三批（ADR-0026 / 0027 已 accepted，2026-12-05 由一轮全仓审查开出）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [14 预热不重置会话](./issues/14-prewarm-never-resets.md) | S5（Ctrl+S / 打开文件不再丢变量） | 07, 08 |
| [15 请求不设读超时，I/O 失败必杀](./issues/15-no-request-read-timeout.md) | S2（长时间运行不再被误判为死亡） | 02 |
| [16 查找条 Esc 从输入框可达](./issues/16-find-bar-escape.md) | S4 | 05 |
| [17 bundle 占用时可读诊断](./issues/17-bundle-in-use-diagnostic.md) | 打包（反复验收） | — |

第四批（工程化，ADR-0028 / 0029 已 accepted，2026-12-05 由审查的 P3 开出）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [18 Gradle wrapper 升到 8.14.5](./issues/18-gradle-wrapper-8-14-5.md) | 构建（Kotlin 2.5 的最低要求） | — |
| [19 接 detekt 并清零基线](./issues/19-detekt-baseline.md) | 构建（静态检查进 `build`） | 18 |
| [20 GitHub Actions CI](./issues/20-ci-workflow.md) | 构建（Windows runner） | 18, 19 |
| [21 补 MIT 许可证](./issues/21-mit-license.md) | 仓库元数据 | — |
| [22 acceptance 截图改为可选](./issues/22-acceptance-screenshot-optional.md) | 验收（桌面会话前提） | — |

第五批（2026-12-05 由审查的「小一致性」项开出，无新 ADR）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [23 反斜杠只在能转义时转义](./issues/23-arguments-backslash-literal.md) | S5（Windows 路径作为参数） | 08 |
| [24 路径比较统一走 PathIdentity](./issues/24-path-identity.md) | S7 / S3（同一文件的不同拼写） | 07 |
| [25 运行参数按文档记忆](./issues/25-per-document-run-arguments.md) | S5 | ADR-0030 |

- 25 已交付：参数从「一格全局」变成文档状态（`EditorTab.runArguments`），已保存文档按 `PathIdentity.identity` 派生键持久化（SHA-256 前 16 字节），未保存只在内存，仓库自维护最近 10 个文档、淘汰即删键。实测发现 `Preferences` 的 `/` 在 Unix 上是节点分隔符、Windows 上反斜杠会被转义，路径原文做键跨平台不成立——键因此不可读，`run/args/order` 存路径供排查。旧 `run/args` 键不迁移。

第六批（2026-12-06 界面反馈，ADR-0031 已 accepted）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [26 菜单空项、标签菜单与标签关闭按钮](./issues/26-menu-blank-items-and-tab-strip.md) | S1 / S4（菜单与标签栏） | ADR-0031 |

- 26 已交付：空白菜单项根因是 `menuBar` 在所有 action 属性之前构建（`JMenuItem(null)` 留空文字），改 `by lazy`；`标签` 菜单删除，`Ctrl+Tab`/`Ctrl+1…9` 改绑窗口 input map；每标签加 `TabHeader`（标题 + ×，未保存仍询问）；`帮助 → 快捷键…`（F1）从菜单 accelerator 生成只读表，另补无菜单的标签键。

第七批（2026-12-06 界面反馈，ADR-0032 已 accepted）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [27 无名文档直接运行、会话归属、运行头参数、冷启动提示](./issues/27-untitled-run-session-header-cold-start.md) | S1 / S5 | ADR-0032 |

- 27 已交付：无名文档写入 `~/.kts-idle/temp.kts` 后运行（写盘失败退回另存为），`__FILE__` 指向该文件而标签保持无名；`EditorTab.runPath` 让诊断仍能跳回源标签。状态栏常驻 `会话：<文档> args=[…]`，所属标签带 ▲，reset/stop/关闭该标签清空；运行头第二行列出参数；Starting/Restarting 文案点明「首次约 4 秒」并配不定进度条。验收新增「无名文档不经另存为即出结果」。

第八批（2026-12-06 无名文档身份，ADR-0033 已 accepted）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [28 同时只允许一个无名文档](./issues/28-one-untitled-document.md) | S1 / S5 | ADR-0033 |

- 28 已交付：`newScript` 先找现有无名标签——空白则聚焦并写「已有一个空白文档」，有内容则先另存为（取消则内容不动、状态栏说明）。`addTab` 保持「没有无名标签时」的原语。`EditorTab.scratchPath` 记录借用的临时文件，`closeTab`（空闲时）与关闭窗口各删一次，`Scratch.discard` best effort 且只连带删除空的 `.kts-idle`。不做 untitled0 自动命名。7 处既有用例的 setup 改为先命名第一个文档。验收新增「有内容的无名文档按新建不增标签」。

第九批（2026-12-06 双窗口互相覆盖，ADR-0034 已 accepted）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [29 一个 home 只允许一个实例](./issues/29-one-instance-per-home.md) | 启动（重复启动、文件交接） | ADR-0034 |

- 29 已交付：`Instance` 在 `~/.kts-idle/instance.lock` 上取 `FileLock`（偏移 1024 起 1 字节），前 1KB 写 pid/port/host/since。第二个启动把 `RAISE` / `OPEN <path>` 交给票据里的 loopback 端口，已有窗口 `loadScript` 后置前；转交成功退出码 0（不弹框）、失败 3 并弹一句带持有者 pid 的说明。锁随进程消失，锁文件不删（Unix 上删了重建会换 inode，两把锁同时成立）；`Scratch.discard` 因此只删 `temp.kts`。`--selftest` 不持锁；`--acceptance` 用自己的临时 home（跑完即删）并断言同一 home 的第二实例被拒——最初让它持用户的锁，结果 `AcceptanceTest` 与 `:distribution:acceptance` 并行时互相抢锁。不做每进程一条临时文件、不做命名互斥体、不做 `--new-instance`。

第十批（2026-12-06 测试反馈环，ADR-0035 已 accepted）：

| 工单 | 场景 | 依赖 |
| --- | --- | --- |
| [30 慢测试按「是否需要真进程」分家](./issues/30-slow-tests-by-what-they-need.md) | 开发反馈环（本地与 CI） | ADR-0035 |

- 30 已交付：`SessionContract` 的 23 例搬进 `ProcessSessionContractTest`（`PER_CLASS`，整类共用一个子进程，每例前 `executeScript("Unit", contractPath)` + `reset()` 恢复前提）；`ProcessSessionTest` 只留 13 例身份/生命周期用例，仍每例新起进程。四类真进程测试打 `@Tag("process")`，新增 `fastTest` 任务排除它们；`test` 与 `build` 仍是全量闸门。root 统一 `maxParallelForks = 核数/4`（2–4）。实测全量 3m5s（原 7m30s）、快档 37s、契约类 78.5s（原 23 例各付一次冷启动约 99s）。不做「`test` 只跑快档 + `processTest`」（漏覆盖且更慢）、不做方法级并行（固定临时文件名会互踩）。

- 11 已交付：状态栏位置标签、Ctrl+滚轮字号（行号栏跟随）、编辑器右键菜单、Help → Kotlin Docs。**字号部分已被 52 取代**：改为应用级设置，见 ADR-0043。
- 12 已交付：Windows Job Object（`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`），父进程被强杀时由内核收掉执行进程；唯一新增依赖 JNA 5.14.0（1.8 MB，自动进启动包）。软失败：拿不到 job 只失去强杀保护，不影响启动；`-Dktsidle.jobObject=false` 用于构造对照。`OrphanTest` 两个方向都断言——只证「没有孤儿」的测试在子进程根本没起来时也是绿的。
- 13 已交付：Check 只编译不执行，协议 v4 加 `Request.Check`。工单原设想引 `KJvmCompiler` 拿 `CompilationError`，实际发现会话里 `compile` 与 `eval` 本来就是两次调用，于是直接复用编译路径、跳过求值——见该工单 Comments。**唯一残余**：Check 用一次性编译器状态，所以引用 REPL 变量的文档会被报未解析；那是「作为独立脚本能否编译」的正确答案，不是缺陷。
- 建议顺序：07 先合（08 与 09 都依赖它），09 之后 10；05、06 与 11 随时可动。
- 术语用 `GLOSSARY.md`：本规格新增「执行进程」与「重启」，Reset 与 Restart 不再混用。
- 矩阵的每一行在合入时必须同时更新判定与测试名，否则视为未完成。
