# 01 等输入时子进程退出：Restarting 结束当前输入通道

**决策：** ADR-0071 决定 1

## 问题

脚本停在 `readLine()` 阻塞于 `ConsoleInput.read` 的 `pending.take()`，worker 占着 `ProcessSession.requestLock`。子进程此时退出，`onChildExit` 调 `submitRecovery()`，但 `recover()` 的 `requestLock.withLock` 只能等 worker 离开读取——用户不输入一行或按 Stop，恢复不动，状态停在 `Restarting` 且等待输入提示不消失；敲进去的行先送给已死的连接。

## 验收

- 会话监听器收到 `SessionEvent.StateChanged` 且状态为 `Restarting` 时调用 `currentInput?.end()`；`ConsoleInput.end()` 同时清 `awaitingLine`，使迟到的 `sendInput` 返回 `false`。
- 不改变 Stop／Restart 的既有行为；重复 `end()` 无害。
- 回归用例：`SessionControllerTest`「a restart while the script waits for input releases the read instead of hanging」——转入 Restarting 后不送输入也能读到 EOF 结束、运行归零、等待标记归零、期间 `sendInput("late")` 为 `false`。
