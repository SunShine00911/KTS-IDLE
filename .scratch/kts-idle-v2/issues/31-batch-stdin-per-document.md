# 31: 标准输入按文档记忆，随请求注入执行进程

**What to build:** 给脚本一份「标准输入」，跟着文档走；每次运行把它注入子进程的 `System.in`，空输入立即 EOF。不做交互式。

**Blocked by:** —

**Status:** done

## 现象

子进程的 stdin 是一条无人写、永不关闭的管道，任何等输入的脚本都永久挂起（实测五种写法全部如此）。界面没有输入入口，`Run with Arguments` 只能传 argv。详见 ADR-0037。

## 决策

见 **ADR-0037**：只做批量注入；交互式 stdin 与输出流式化留待下一个 major（ADR-0036）。

## 任务

**协议（v4 → v5）**

- [ ] `Frames` 的 `PROTOCOL_VERSION` 改为 5；请求帧在 `source` 之后新增一个长度前缀字符串 `stdin`（UTF-8 文本）。
- [ ] `RequestKind.Check` 保持与 `ExecuteScript` 同布局，同样带 `stdin` 字段但执行侧忽略其内容——两段式复用同一编解码，不让布局分叉（ADR-0023 的老规矩）。
- [ ] `FramesTest`：编码再解码相等；空串、含换行、含非 ASCII（中文、emoji）三种载荷；旧版本号被 `readHelloAck` / 握手检查拒绝。

**执行侧**

- [ ] `HostMain` 处理请求时，**每个请求都** `System.setIn(ByteArrayInputStream(stdin.toByteArray(UTF_8)))`，包括 `stdin` 为空的请求。这不是可省的优化：REPL 的 `Evaluate` 若不重设，第二个请求会读到第一个请求残留的流。
- [ ] `HostMain` 里加注释说明「空串 = 空流 = 立即 EOF」是刻意行为，不是漏判。
- [ ] 确认 `Evaluation`（REPL）路径同样走这一步，否则 REPL 里 `readln()` 仍挂死。

**核心接口**

- [ ] `SessionContract` 的 `executeScript` / `evaluate` 增加 `stdin: String = ""` 参数（默认值保证既有调用方与 350+ 条用例不用改）。
- [ ] `ProcessSession` 把 `stdin` 写进请求；`InProcessSession` 同样 `setIn`（测试替身要与真实现同语义，否则契约测试会漏）。
- [ ] `prepare(path, args)` 不带 stdin——预热只关心 `__FILE__` 与 `args`，输入是每次运行的事，不该因为换输入而重启进程（ADR-0024 的上下文身份不含 stdin）。

**文档模型（与 ADR-0030 同构）**

- [ ] `EditorTab` 加 `stdin: String = ""`。
- [ ] `RunArguments` 那套按文档持久化复制一份为 `StandardInput`：键前缀 `run/stdin/`，`identity` 哈希相同，`order` LRU 上限 10（两个仓库各自维护，不共用 order）。
- [ ] `loadScript` 读入、`addTab` 为空串、`writeTo` 首次保存/另存后迁移到新路径键下。
- [ ] `remember(file, "")` 删键并从 order 移除。

**界面**

- [ ] 「运行参数」对话框加「标准输入」多行文本区（保留换行，`\n` 原样送过去，不转 CRLF）。参数那一行保持原样。
- [ ] 对话框宽度按多行区调整，避免把参数行挤成一行窄条；取消不改标签。
- [ ] 未保存文档不持久化（`file == null`），与 ADR-0030 一致。

**文档**

- [ ] `README.md` 的运行入口说明补一句：「运行参数」里可给标准输入；空则脚本读到 EOF。
- [ ] 同一处写明**不要混用 `Scanner` 与 `readln` 读同一份输入**：`Scanner.nextInt()` 会预读 8192 字节（`InputStreamReader` 解码缓冲，边界不看行），之后 `readln` 拿到错位数据且不报错。这是用户代码行为，不做 shim。

## 验收

- [ ] `SessionContract` 新增：`readln()` ＋ 有输入 → 得到那一行；`readlnOrNull()` ＋ 空输入 → `null`（**不挂起**，超时上限 8s 断言）。
- [ ] `SessionContract` 新增：`readln()` ＋ 空输入 → `ReadAfterEOFException`，错误能回报且会话仍可用（下一次执行照常）。
- [ ] `SessionContract` 新增：`Scanner(System.in)` + `IntArray(n){ sc.nextInt() }` ＋ `"3\n1 2 3\n"` → `1 2 3`。
- [ ] `SessionContract` 新增：连续两次执行，第一次给 `"a\n"`、第二次给空——第二次读到的必须是 `null`，证明没有残留。
- [ ] `SessionContract` 新增：中文与 emoji 输入逐字节保真。
- [ ] `KtsIdlePanelTest`：两个标签各存各的输入，来回切换互不影响；未保存文档不写键。
- [ ] `StandardInputTest`：键形态是 32 hex、`remember(file, "")` 删键、第 11 个文档淘汰第 1 个。
- [ ] 既有 365 条用例全绿（默认参数保证不改调用点）；`--acceptance` 通过。
- [ ] 用例全部打 `@Tag("process")`（会起真进程，ADR-0035）。

## 不做

- 交互式 stdin、控制台「等待输入」行、输出分块推送——ADR-0037 明确留待下一个大版本。
- 不接裸管道（`readln` 逐字节读，1.2 MB 文件流实测 1736 ms，内存流 37 ms）。
- 不跟随平台 `file.encoding`，输入输出都固定 UTF-8。

## Comments

实现与验收完成。全量 `:core:test :app:test` 3m5s 全绿，`detekt` 无报告。

**落地时的两处判断：**

- 注入点放在 `DefaultKtsSession` 而不是 `HostMain`。`HostMain` 用的就是 `DefaultKtsSession`，放在会话层让进程内实现与执行进程同一套语义，契约测试就不会出现「实现 A 有、实现 B 没有」。`withStdin` 用 `finally` 把原流放回去——在子进程里无所谓，在测试 JVM 里不放回就会永久换掉测试自己的 stdin。
- `RunArguments` 没有复制粘贴一份，抽出 `PerDocumentText(prefix, orderKey, settings, limit)`，参数与输入各持一个实例（`run/args/` 与 `run/stdin/`，order 也各一份）。规则只有一份，避免两套 LRU 各自漂移。

**一个没料到的坑（差点让契约测试变成假红）：**

Kotlin REPL 的引擎状态是**线程亲和**的。契约里最初给每个调用起一个 worker 线程（为了超时不挂死），结果第二个请求换到新线程后编译器直接崩在 `psi2ir` / `SymbolTableSlice$Scoped.noScope`，报「Backend Internal error」，看起来像 stdin 的 bug，实际是跨线程复用 REPL 状态。改成**整个用例一个 worker 线程**后全绿。产品里不会遇到（`HostMain` 是单线程循环），但契约测试必须知道这条。

**行为变化：**

- 以前任何读 stdin 的脚本永久挂起、只能 Stop；现在空输入立即 EOF（`readlnOrNull()` 为 null，`readln()` 抛 `ReadAfterEOFException` 并作为诊断显示），会话继续可用。
- 输入是**每次运行**的，不是每次会话：连续两次运行各读各的，不会串。
- 换输入不重建执行进程（输入不属于运行上下文，ADR-0024 的身份仍只有 path + args）。

**未做：** 对话框是模态的，`ScriptDialogs.askRunInputs` 用 JOptionPane 返回 `RunInputs(arguments, stdin)`；交互式 stdin 仍按 ADR-0037 留给下一个大版本。
