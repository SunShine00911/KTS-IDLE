# B2: 运行中 stdin（读请求握手）

**What to build:** 脚本阻塞在 `readLine()` 时，界面把底栏输入当成这一行的回答送进去。对应 [ADR-0046](../../docs/adr/0046-protocol-v6-streaming-and-stdin.md) 第 5 条。

**Blocked by:** B1（帧流与「一次请求多帧」的读循环是同一个地方）

**Status:** ready-for-agent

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

- [ ] `Frames.kt`：两个新帧 + 编解码。
- [ ] 子进程：`StdinChannel`（`InputStream` 实现）→ 发 `ReadRequest`，阻塞读 `ReadResponse`；EOF 返回 -1。
- [ ] 父进程：读循环里遇到 `ReadRequest` 就交给回调；`ProcessSession` 暴露「回答这一行 / 结束输入」两个动作，并保证读循环没在等时调用是安全的。
- [ ] `KtsIdlePanel`：等待态（底栏提示「脚本正在等待输入」、回车送行、`Esc` 送 EOF、状态栏说明）；脚本结束后自动退出等待态。
- [ ] `ReplInput`：等待态下回车不再当 REPL 输入（否则一个回车喂了两处）。
- [ ] `--acceptance` 加一步：一个「问名字 → 回一行 → 打印问候」的脚本，全程走底栏。

## 验收

- [ ] `StdinChannelTest`（内存管道单测）：读到 EOF、预留文本先消费完再要、未决请求只有一个。
- [ ] `ProcessSessionTest`（`@Tag("process")`）：脚本 `readLine()` 阻塞时，界面回答一行后脚本继续并打印它。
- [ ] 送 EOF 后脚本的 `readLine()` 返回 null（不是抛异常、不是挂住）。
- [ ] 预置 stdin 与运行中输入的交接：预置两行、脚本读三行时，第三行来自界面。
- [ ] `Stop` 在等待输入时仍然能停（不是被读循环挡住）。
- [ ] REPL 在等待态下回车不会同时喂给脚本。

## 不做

- 不做把输入搬进控制台正文（ADR-0019，那条的风险论证不因流式化改变）。
- 不做多路并发请求（脚本是单线程读的）。
- 不做超时。
- 不读 `prompt` 字段。
