# 06 子进程退出回调兜底

**决策：** ADR-0070 决定 6

## 问题

`ProcessSession.openChild` 的 `onExit().thenAccept { … }` 直接调用 `onChildExit`，处理器自身抛出时异常被 `CompletableFuture` 吞掉，恢复不启动、状态停在重启中且无日志。

## 验收

- 新增 `internal fun guardExitCallback(log: (String) -> Unit, body: () -> Unit)`：`try/catch (Throwable)`，失败写 `[session] child exit handler failed: <类名>: <消息>` 并附最多 12 帧栈。
- `onExit` 回调经 `guardExitCallback` 调用 `onChildExit`。
- 回归用例：`ProcessSessionExitHandlerTest`「a throwing exit handler is logged instead of swallowed」。
