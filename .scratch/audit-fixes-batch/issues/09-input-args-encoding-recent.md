# 09-input-args-encoding-recent

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P2-20/P2-23/P2-26：`ConsoleInput.answer` 只在等待一行时入队并返回 true，`submitRepl` 成功才回显；`Arguments` 引号内末尾反斜杠按成对规则处理；`RecentFiles.prune` 不删除父目录暂时不可达的条目。

## 验证

`ArgumentsTest`、`SessionControllerTest`、`RecentFilesTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
