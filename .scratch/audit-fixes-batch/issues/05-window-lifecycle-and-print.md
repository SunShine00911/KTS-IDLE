# 05-window-lifecycle-and-print

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P1-9/P1-13 收尾/P2-28：`CompletionView`/`CallTipView` 隐藏时 dispose `JWindow` 并置空；`confirmQuit` 通过后关闭弹窗；`printDocument` 的 `job.print()` 由 `printRunner`（默认 daemon 线程）执行，失败回 EDT 报告。

## 验证

`PanelMenuTest`（注入同步 `printRunner` 的打印用例）、`PanelViewTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
