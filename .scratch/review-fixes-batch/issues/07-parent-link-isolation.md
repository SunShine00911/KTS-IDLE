# 07-parent-link-isolation

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

ParentLink.read(requestId,prompt) 同锁读写，结束请求后旧通道 EOF；父进程丢弃过期 requestId 读请求

## 验证

对应回归用例与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0060 交付。
