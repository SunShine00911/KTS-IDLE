# B2: 运行中 stdin（读请求握手）

**What to build:** 脚本阻塞在 `readLine()` 时，界面把底栏输入当成这一行的回答送进去。对应 [ADR-0046](../../docs/adr/0046-protocol-v6-streaming-and-stdin.md) 第 5 条。

**Blocked by:** B1（帧流与「一次请求多帧」的读循环是同一个地方）

**Status:** done（2026-12-10）

## 现象

标准输入只能在运行前一次性给完：`Ctrl+F5` 里填的那段文本就是脚本能读到的全部内容，中途想要下一行只能拿到文件结束。`while (true) { print("> "); val line = readLine() ?: break; ... }` 这种程序在这里第一行之后就 EOF 了。

## 决策

- **`ReadRequest { requestId, prompt? }`（子 → 父）+ `ReadResponse { requestId, line?, eof }`（父 → 子）**。子进程的 `System.in` 换成一个「发请求、阻塞等回复」的流。
- **同一时刻至多一个未决读请求**。两个未决请求只会让「界面在等谁」变模糊。
- **界面进入「等待输入」状态**：底栏提示、焦点给底栏；回车送一行，`Esc` 送 EOF。
- **不做超时**：脚本等输入是合法的；`Stop` 永远可用。
- **预置 stdin 先被消费**：`Ctrl+F5` 里那段文本读完才开始向界面要，既有行为是它的特例。
- `prompt` 只是提示（脚本打印的 `"> "` 已经在输出流里，界面不必再抄一遍）——这一版**不用**它，字段留着是因为没有它以后加「脚本声明自己的提示」要改协议。**留字段不等于实现**：本工单不读它。

## 任务

- [x] `Frames.kt`：两个新帧 + 编解码。
- [x] 子进程：`StdinChannel`（`InputStream` 实现）→ 发 `ReadRequest`，阻塞读 `ReadResponse`；EOF 返回 -1。
- [x] 父进程：读循环里遇到 `ReadRequest` 就交给回调；`ProcessSession` 暴露「回答这一行 / 结束输入」两个动作，并保证读循环没在等时调用是安全的。
- [x] `KtsIdlePanel`：等待态（底栏提示「脚本正在等待输入」、回车送行、`Esc` 送 EOF、状态栏说明）；脚本结束后自动退出等待态。
- [x] `ReplInput`：等待态下回车不再当 REPL 输入（否则一个回车喂了两处）。
- [x] `--acceptance` 加一步：一个「问名字 → 回一行 → 打印问候」的脚本，全程走底栏。

## 验收

- [x] `StdinChannelTest`（内存管道单测）：读到 EOF、预留文本先消费完再要、未决请求只有一个。
- [x] `ProcessSessionTest`（`@Tag("process")`）：脚本 `readLine()` 阻塞时，界面回答一行后脚本继续并打印它。
- [x] 送 EOF 后脚本的 `readLine()` 返回 null（不是抛异常、不是挂住）。
- [x] 预置 stdin 与运行中输入的交接：预置两行、脚本读三行时，第三行来自界面。
- [x] `Stop` 在等待输入时仍然能停（不是被读循环挡住）。
- [x] REPL 在等待态下回车不会同时喂给脚本。

## 不做

- 不做把输入搬进控制台正文（ADR-0019，那条的风险论证不因流式化改变）。
- 不做多路并发请求（脚本是单线程读的）。
- 不做超时。
- 不读 `prompt` 字段。

## Comments

### 落地形状

- **帧**：`ReadRequest { requestId, prompt? }`（子 → 父，标签 `TAG_READ_REQUEST`）与 `ReadResponse { requestId, line?, eof }`（父 → 子，标签 `TAG_READ_RESPONSE`）。子侧读循环用 `ChildFrame` 三态（`Output`/`Read`/`Answer`）区分，父侧写入口在 `HostFrames`。
- **子进程**：`System.in` 换成 `StdinChannel`（`InputStream`），`read()`/`read(b,off,len)`/`available()` 全部 `@Synchronized`。预置文本由 `ByteArrayInputStream` 先供，读空后才 `fetch()` 一次；`fetch()` 先 `flushOutput()` 再问，所以 `print("> ")` 之后阻塞时提示已经在控制台上。EOF 返回 `-1` 且粘住（`ended`）。
- **父进程**：`ReplyReader.read` 遇到 `ChildFrame.Read` 就 `answer(...)` —— 阻塞在 `source.read(prompt)`，拿到行后 `synchronized(output)` 写 `ReadResponse`。没有输入源时（契约测试、预热）直接答 EOF，等价于 v0.1 的空 stdin。
- **界面**：`SessionController` 给每个任务建一个 `ConsoleInput`（`LinkedBlockingQueue`），`read` 里先 `onWaitingForInput(true)` 再 `take()`；`sendInput(line)` / `endInput()` 往队列里放行或 EOF；`stop()`/`restart()` 先 `currentInput.end()`，因为那时 worker 是在 `take()` 里等，不是在 socket 上等。`KtsIdlePanel` 把等待态变成状态栏文案 + 焦点 + `?` 提示符，`ReplInput.setWaiting` 切提示符与可编辑，`Esc` 绑 `ktsidle.end-input`。

### 与工单的两处出入

1. **「`ProcessSession` 暴露回答/结束两个动作」没有照做**。能回答的人只有一个：正在跑那次请求的输入源。把它挂在 session 上会引入「谁在等」的状态机，而 `RunStreams(input = InputSource)` 已经把这个信息随请求带进来了；`ProcessSession` 因此一行没加。两个动作落在 `SessionController`（`sendInput`/`endInput`），作用域是当前那一轮。
2. **工单要求「保证读循环没在等时调用是安全的」**：`sendInput` 现在确实安全（`currentInput` 为空就丢弃），但代价是「送早了的行不会排队等下一个读请求」。这是有意的：排队会让下一次 `readLine()` 吃到用户以为已经作废的输入。

### 新发现

- **`Esc` 的守卫必须在 `ReplInput` 里**，不能在调用点：面板的 `onEndInput` 常驻非空（`endScriptInput()` 自己再判 `awaitingInput`），只判空会让普通 shell 里的 `Esc` 也走一遍结束流程。测试据此写成「先按一次什么都不该发生」。
- **`ReplInput` 撞到 detekt 的 30 函数预算**：等待态加了 4 个成员后到 31。`currentPrompt()` 改成一个派生属性 getter，`moveCaretUp/Down` 的纯算术提到文件级 `caretUp/caretDown(text, caret): Int?`，类回到 28。
- **`stop` 在等待态的实测**：`ProcessSessionTest` 证明 `stop()` 不等答案（<1 s 返回）且 worker 能回来；`SessionControllerTest` 证明被停掉的那一轮不会把 `got: …` 打进控制台。两条都靠「先 `end()` 再杀进程」的顺序。
- 测试计数：`StdinChannelTest` 7（新）、`ProcessSessionTest` 新增 5（阻塞等待、EOF、预置交接 ×2、等待中 Stop）、`SessionControllerTest` 新增 6（等待态、标志回落、空行、EOF、Stop）、`ReplInputTest` 新增 4、`KtsIdlePanelTest` 新增 3（答案不回喂 REPL、`Esc` 结束输入、等待态文案）。
