# 11-timeout-protocol-cleanup

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

accept 后立即设 soTimeout；FrameTooLargeException 与协议错误分别提示；占位按条件复用；reload 捕获编码；ServerSocket 失败关 note

## 验证

对应回归用例与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0060 交付。
