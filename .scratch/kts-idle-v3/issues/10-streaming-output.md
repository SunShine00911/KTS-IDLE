# B1: 输出成块回传（协议 v6 的主体）

**What to build:** 脚本的 `stdout`/`stderr` 在运行过程中按行成块推给界面，控制台边跑边追加；`EvalResponse` 不再携带全文。对应 [ADR-0046](../../docs/adr/0046-protocol-v6-streaming-and-stdin.md) 第 1–4 条。

**Blocked by:** —

**Status:** ready-for-agent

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

- [ ] `Frames.kt`：`PROTOCOL_VERSION = 6`；新增 `OutputChunk` 的编解码；`EvalResponse` 去掉两个字段。
- [ ] 子进程（`HostMain` + `DefaultKtsSession`）：两条标准流指向同一个 writer，产出带标签的块并按行/flush 规则写出。
- [ ] 父进程（`ProcessSession`）：读循环里把块交给回调；`executeScript` 的返回类型相应收缩。
- [ ] `SessionController`：边收块边追加到控制台，终结帧负责收尾与状态。
- [ ] `ConsoleView`：支持「追加一块」而不用整段重设文本（否则每块都触发一次全量重绘）。
- [ ] `--acceptance` 加一步：跑一个「先打印、sleep 一秒、再打印」的脚本，在第一行出现时断言第二行还没出现。
- [ ] README 已知问题 1（前半条）与 2 移除；发行说明写清顺序变真是改进。

## 验收

- [ ] `FramesTest`：`OutputChunk` 往返；`EvalResponse` 的旧字段被拒绝（或按协议错误处理）。
- [ ] `ProcessSessionTest`（`@Tag("process")`）：一个慢慢打印三行的脚本，回调在脚本结束前就收到第一块，且顺序与写入顺序一致。
- [ ] stdout/stderr 交错输出的顺序可还原：脚本交替打印两路，控制台顺序与脚本写入顺序一致。
- [ ] 一秒钟打印十万行的循环不会把界面卡死（块合并生效），且最终文本完整。
- [ ] `--acceptance` 的「运行中就能看到输出」这一步绿。

## 不做

- 不做每块一次请求/回复（把原子模型请回来）。
- 不做长度前缀帧（见 ADR-0046 第 1 条）。
- 不改 Stop 语义：仍是杀进程重建（ADR-0023）。
- 不做颜色保留：高亮主题是台账延后项，stderr 仍只是标签。
