# 05 帧长度前缀中途断开报截断

**决策：** ADR-0073 决定 4

## 问题

`Frames.readPayload` 用 `readInt()` 读四字节长度前缀并捕获 `EOFException`：只读到 1–3 字节就断开时被当成干净 EOF 返回 `null`，界面提示成执行进程退出 / 连接关闭，而不是帧截断（README 第 10 节）。

## 验收

- `core/src/main/kotlin/ktsidle/core/protocol/Frames.kt`：
  - 新增 `class FrameTruncatedException(message: String) : ProtocolException(message)`（与 `FrameTooLargeException` 同族）。
  - `readPayload` 先读首字节（`stream.read()`）：`-1` 返回 `null`（干净 EOF）；随后用 `readFully` 读余下 3 字节，不足即抛 `EOFException` 以外的 `FrameTruncatedException(CoreText.format("core.protocol.framePrefixTruncated"))`；四字节齐后 `checkedLength` 不变；载荷不足改抛 `FrameTruncatedException(CoreText.format("core.protocol.frameTruncated", length))`（原为 `EOFException`）。更新 `readPayload` 上方注释。
  - 两个核心文案表加入 `core.protocol.framePrefixTruncated`（中文如「帧长度前缀被截断：不足 4 字节」，英文对应；`AppLanguageTest` 键集一致）。
- `ProcessSession.onExchangeFailure` 的 `ProtocolException` 分支不用改：`FrameTruncatedException` 走该分支，通知与 `SessionCrashedException.message` 为 `core.process.protocolErrorNotice` 格式化出的「协议出错：帧被截断…」，不再报「执行进程已退出」。
- 用例：
  - `FramesTest`：更新既有截断用例，断言抛出 `FrameTruncatedException` / `ProtocolException` 且消息含截断字样；新增参数化 1、2、3 字节前缀后 EOF 三条都抛 `FrameTruncatedException`（不是 `null`），0 字节仍是 `null`；四字节前缀 + 载荷不足仍按 `frameTruncated` 抛出。
  - `ProtocolErrorNoticeTest`（`@Tag("process")`）：新增测试夹具（如 `TruncatedFrameHost.kt`，握手与预热正常，第二次请求只写 2 字节长度前缀后关闭），断言 `SessionCrashedException` 消息与 `Notice` 含「帧被截断 / truncated」且不含「执行进程已退出」；`failure.cause is FrameTruncatedException`。
