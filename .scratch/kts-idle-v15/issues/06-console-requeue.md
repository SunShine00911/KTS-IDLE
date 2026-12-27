# 06 控制台追加抛错后余量重排队

**决策：** ADR-0073 决定 5

## 问题

`ConsoleView.appendNextChunk` 把队首项 `removeFirstOrNull()` 出队后，若文档 / 折叠操作抛异常，当前项的剩余文本与已截取的片段都不会排回队列，要等下一次输出唤醒排水（README 第 10 节）。

## 验收

- `app/src/main/kotlin/ktsidle/app/ConsoleView.kt`：`appendNextChunk` 记录当前出队项及其未消费位置；在 `insertString` / 折叠追加 / 诊断行插入任一环节抛异常时，把未消费的余量放回 `pendingAppends` 队首（普通与流式项为从当前 `from` 起的剩余文本；诊断项原样重排），不重复放回已入队的后续项或已排回的余量；`draining` 由既有 `finally` 复位 `false`；异常照旧向外抛给事件线程日志，不吞。不自动立即重试。
- 用例（`ConsoleViewTest`；若需测试注入点可加仅测试用的 internal 文档替换缝）：
  - 自定义 `StyledDocument` 在首次 `insertString` 时抛一次 `IllegalStateException`：先 `appendOutput("alpha\n")` 再 `appendOutput("beta\n")`，异常被事件线程记录后下一次排水里 `alpha\n` 与 `beta\n` 各出现一次且顺序正确——不丢字、不重复，`draining` 没卡死（后续追加照常可见）。
  - 大段文本分块时第二块插入失败：已插入的第一块保留，余下部分从断点续上，不重复第一块。
  - 既有折叠、分块与积压排水用例保持通过。
