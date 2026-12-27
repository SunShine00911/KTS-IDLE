# 04 scratch 清理失败留痕

**决策：** ADR-0070 决定 4

## 问题

`Scratch.discard` 的 `runCatching` 没有失败回调且忽略 `delete()` 的布尔结果；`ScratchKeeper.discardNow` 用空回调丢弃 `DocumentIo` 的结果，清理任务被拒或删不掉时没有任何记录。

## 验收

- `Scratch.discard` 检查删除结果与异常：文件/目录删不掉或抛异常时用 `AppLog.write` / `AppLog.report` 记录路径与原因，仍不弹窗。
- `ScratchKeeper.discardNow` 的结果回调记录 `onFailure`（上下文 `scratch cleanup failed`）。
- 回归用例：`ScratchTest`「a scratch file that cannot be deleted leaves a log line」、`PanelScratchCleanupTest`「a rejected cleanup job is logged instead of disappearing」。
