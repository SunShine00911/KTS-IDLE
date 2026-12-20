# 05-literal-search-offsets

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

literalMatches 改用 Pattern.quote + CASE_INSENSITIVE + UNICODE_CASE 在原文扫描

## 验证

对应回归用例与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0060 交付。
