# 47: 超出上限的输出被截断，不再报成「通信中断」

**What to build:** host 在组帧前把 stdout / stderr 各截到 8 MB（返回值 1 MB），保留尾部并加一行说明；父进程把 `ProtocolException` 与 I/O 失败分开报。

**Blocked by:** —

**Status:** done

## 现象

脚本打印超过 64 MB 时，子进程在 `Frames.writeFrame` 抛 `ProtocolException`，父进程按 I/O 失败处理：杀掉进程、控制台写「执行进程通信中断，已终止该进程」。结果是整次输出丢失，且原因说错了。

## 决策

见 **ADR-0042**：截断在 host 侧、帧形成之前；保留尾部（循环的最后几行、栈的 cause 都在尾部）；提示写进文本本身，不改协议。父进程仍把 `ProtocolException` 视为需要换进程的协议错位，但文案改为「本次结果超过协议单帧上限（64 MB）」。

## 任务

- [x] `Capture.limit`：按 UTF-8 字节限制，按码点退让，保留尾部，前置省略说明。
- [x] `HostMain.answer` 对 stdout / stderr / value 使用它。
- [x] `ProcessSession.onExchangeFailure` 先判 `ProtocolException`，给出准确文案。

## 验收

- [x] `CaptureTest`：短文本原样；长文本保留尾部且有说明；代理对不被切开。
- [x] 既有 `ProcessSession` 用例全绿（截断只影响超限响应）。

## 不做

- 不调大 `MAX_FRAME_BYTES`：那是防 OOM 的线，挪远不解决「撞上就丢全部」。
- 不做输出流式化：ADR-0036 已排到下一个大版本。
