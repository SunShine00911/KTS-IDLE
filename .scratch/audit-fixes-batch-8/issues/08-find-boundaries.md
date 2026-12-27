# 08 查找与搜索的失败边界

**决策：** ADR-0069 决定 8

## 问题

`FindController.refresh` 把非模式异常显示成「模式错误」且不留日志；worker 读非 volatile 的 `searchGeneration`；不可列目录被当空目录，不计 skippedFiles。

## 验收

- `FindController.refresh` 兜底记 `AppLog.report("find refresh failed", …)` 并显示 `files.searchFailed`。
- `FindInFilesPanel.searchGeneration` 加 `@Volatile`。
- `SearchInFiles.candidates` 接受 `onUnreadable`，不可列根目录/子目录记录并计数进 `skippedFiles`。
- 回归用例：`SearchInFilesTest`「a directory that vanished before listing is counted as skipped」。
