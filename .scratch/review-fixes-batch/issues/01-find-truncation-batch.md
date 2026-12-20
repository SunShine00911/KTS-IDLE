# 01-find-truncation-batch

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

SearchInFiles.collect 截断时把 kept 先 onBatch 再计入 hits

## 验证

对应回归用例与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0060 交付。
