# 07 单实例监听与转交留痕

**决策：** ADR-0069 决定 7

## 问题

监听线程把任何 `SocketException` 当主动关闭，瞬时 accept 失败后无声死亡；`answer`/`handOver`/`readNote` 的失败没有任何日志。

## 验收

- `listen` 仅在 `!open || server.isClosed` 时退出，其他 `IOException` 记录后继续；`peer.use` 关闭异常单独记录。
- `answer`、`handOver`、`readNote` 的 `runCatching` 失败补 `AppLog.report`，返回值语义不变。
