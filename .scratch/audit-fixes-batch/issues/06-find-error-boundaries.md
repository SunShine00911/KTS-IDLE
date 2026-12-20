# 06-find-error-boundaries

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P1-10/P1-11/P2-24/P2-25/P2-31：`SearchInFiles.prepare` 报告坏 glob/空 glob，`collect` 用 `Scan` 结果不堆返回，单文件内轮询取消；`FindInFilesPanel` 兜 `Throwable` 保证结束；`Search.find` 捕获 `StackOverflowError` 报 `search.tooComplex`；`FindController.refresh` 一次性提交状态；`FindBar` 只监听 query；目录遍历用 canonical 路径防 junction 成环并跳过不可读/过大文件。

## 验证

`SearchInFilesTest`、`SearchTest`、`FindBarTest`、`FindInFilesPanelTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
