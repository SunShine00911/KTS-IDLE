# 04 `DocumentIo.submit` 兜住 `Throwable`

**决策：** ADR-0073 决定 3

## 问题

`DocumentIo.submit` 只在 `try/catch` 里接执行器的 `RuntimeException`：执行器抛 `Error` 时 `inFlight` 不回落，`ioPending()` / `isIdle()` 永假（README 第 10 节）。

## 验收

- `app/src/main/kotlin/ktsidle/app/DocumentIo.kt`：调度失败的 `catch` 从 `RuntimeException` 放宽为 `Throwable`，按原路径把失败作为 `Result.failure` 投递回事件线程（在事件线程上直接投递，否则 `runOnEdt`），`deliver` 的 `finally` 仍负责 `inFlight` 回落；工作体内的 `runCatching` 不变。
- 用例（`DocumentIoTest`）：新增「an executor that throws an error still releases the in flight count」——注入抛 `AssertionError` 的自定义 `Executor`，断言回调收到失败结果、异常是该 `AssertionError`、`isIdle()` 在交付后为真；既有「rejected submission still reports a failure」保持通过。
