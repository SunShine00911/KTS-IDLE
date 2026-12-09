# B1: 输出成块回传（协议 v6 的主体）

**What to build:** 脚本的 `stdout`/`stderr` 在运行过程中按行成块推给界面，控制台边跑边追加；`EvalResponse` 不再携带全文。对应 [ADR-0046](../../docs/adr/0046-protocol-v6-streaming-and-stdin.md) 第 1–4 条。

**Blocked by:** —

**Status:** done（2026-12-10）

## 现象

按一下 F5，等脚本跑完，控制台才一次性出现全部输出。`println("hello"); Thread.sleep(5000); println("bye")` 在五秒里什么都不显示，然后两行一起出现。所以「先打印菜单、等用户敲命令」这类程序看不到菜单，也就没法继续。

根因不是控制台的绘制，是协议：一个请求一次回复，回复里带着全部输出。

## 决策

- **`OutputChunk { requestId, stream, text, seq }`**，方向子 → 父；一次请求的帧序列是「N 个块 + 1 个 `EvalResponse`」，终结帧唯一（ADR-0023 的原子性只在「一次请求一定会结束」这一层保留）。
- **`EvalResponse.stdout/stderr` 删除**（breaking）：两个来源必然有一处开始撒谎。
- **stdout 与 stderr 合成一个有序流**：合并发生在子进程的写入端（两条 `PrintStream` 指向同一个 writer），接收端按到达时间合并只能猜。这顺手修掉 README 已知问题 2。
- **按行 flush，无换行时 100 ms / 8 KB 兜底**。
- `PROTOCOL_VERSION` 升到 6；v5↔v6 混用在握手处拒绝。

## 任务

- [x] `Frames.kt`：`PROTOCOL_VERSION = 6`；新增 `OutputChunk` 的编解码；`EvalResponse` 去掉两个字段。
- [x] 子进程（`HostMain` + `DefaultKtsSession`）：两条标准流指向同一个 writer，产出带标签的块并按行/flush 规则写出。
- [x] 父进程（`ProcessSession`）：读循环里把块交给回调；`executeScript` 的返回类型相应收缩。
- [x] `SessionController`：边收块边追加到控制台，终结帧负责收尾与状态。
- [x] `ConsoleView`：支持「追加一块」而不用整段重设文本（否则每块都触发一次全量重绘）。
- [x] `--acceptance` 加一步：跑一个「先打印、sleep 一秒、再打印」的脚本，在第一行出现时断言第二行还没出现。
- [x] README 已知问题 1（前半条）与 2 移除；发行说明写清顺序变真是改进。

## 验收

- [x] `FramesTest`：`OutputChunk` 往返；`EvalResponse` 的旧字段被拒绝（或按协议错误处理）。
- [x] `ProcessSessionTest`（`@Tag("process")`）：一个慢慢打印三行的脚本，回调在脚本结束前就收到第一块，且顺序与写入顺序一致。
- [x] stdout/stderr 交错输出的顺序可还原：脚本交替打印两路，控制台顺序与脚本写入顺序一致。
- [x] 一秒钟打印十万行的循环不会把界面卡死（块合并生效），且最终文本完整。
- [x] `--acceptance` 的「运行中就能看到输出」这一步绿。

## 不做

- 不做每块一次请求/回复（把原子模型请回来）。
- 不做长度前缀帧（见 ADR-0046 第 1 条）。
- 不改 Stop 语义：仍是杀进程重建（ADR-0023）。
- 不做颜色保留：高亮主题是台账延后项，stderr 仍只是标签。

## Comments

### 落地形状

- **子进程**：`ChunkedStream`（`core/Output.kt`）是唯一的切块器——按行、超 8 KB、超 100 ms 三条规则，加上每路 8 MB 的上限。`DefaultKtsSession` 在有 sink 时把两条 `PrintStream` 指向它、**不**再往 `ByteArrayOutputStream` 里抄一份；没有 sink（契约测试、预热、`Check`）时照旧收集全文。两种模式互斥，所以「同一段字节被打印两遍」在代码里就不可能发生。
- **父进程**：`ReplyReader` 读到 `EvalResponse` 为止，块要么交给 sink、要么拼进返回文本。块自带 `requestId` 与 `seq`：requestId 不符直接报协议错误，seq 断号只记日志（TCP 保序，断号只可能是某一边的 bug，但不该因此丢用户的输出）。
- **帧**：子 → 父帧首字节加类型标签（0 响应 / 1 输出块），父 → 子同理（0 请求）。这是 v6 唯一动到信封的地方。ADR-0046 第 1 条初稿写成「一行一个 JSON」与现状不符，已在该 ADR 顶部更正为「4 字节长度前缀 + 定序载荷」——结论不变，理由按实际写法重述。
- **控制台**：`ConsoleView` 早就是「追加一段」而不是「重设全文」（`append` → `document.insertString`），本工单不需要改它。`SessionController.streamingSink` 在建任务时捕获 generation，Stop 之后到达的块与结果一样被丢弃。

### 与工单的三处出入

1. **100 ms 兜底没有定时器**。它在 `write` 里看时钟：只有当新字节继续到来、且距上次发送超过 100 ms 时才发。没有新字节时，请求结束（或脚本阻塞前的 flush）本来就会把残段送出去；为了一个「不换行地打印」的循环专门起一条定时线程，代价与收益不成比例。
2. **截断从「保留尾部」变成「保留已发送部分」**。流式化之后，已经发出的字节收不回来，`Capture.limit` 的尾保留在流式路径上无法实现。ADR-0042 顶部加了部分修订说明；README 已知问题同步改写。折叠（B3）接管了「看结尾」这个需求。
3. **`ExecutionResult.stdout/stderr` 没有删除**，只是「流式时为空」。它们现在是父进程的本地聚合，不是第二个真相：线上只有块流一份；不流式的调用方（契约测试、`Check`、预热）要的是整段文本，让它们自己拼一遍没有意义。

### 一处新发现的约束

`PrintStream` 在 Windows 上用 `\r\n` 作行尾，块里带着 `\r`。测试断言按平台归一；控制台上这与 v5 一致（v5 的 `stdout` 字符串也是 `\r\n`），不是这一版引入的。B3 按行折叠时要容忍尾部的 `\r`。
