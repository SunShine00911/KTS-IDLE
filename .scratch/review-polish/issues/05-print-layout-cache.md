# KTS IDLE 审查打磨批 05 — 打印按版面输入缓存分页

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

`PrintDocument.pagesOf` 缓存分页，键为字体、可打印区与字体度量；换版面重算。

## 验证

`PrintingTest` 新增多页只构建一次用例。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
