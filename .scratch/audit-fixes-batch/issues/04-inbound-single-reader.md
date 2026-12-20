# 04-inbound-single-reader

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P0-7/P1-8/P2-27：`HostMain` 用 `ParentInbox` 唯一读取父帧（请求/读应答分队列），`StdinChannel` 回答闭包限定 serve 线程，残留线程拿 EOF；`Frames` 增加 `ParentFrame` 分类与 `readParentFrame`；`ProcessSession` 排空子进程 stdout 到 `[host-out]` 日志。

## 验证

`FramesTest`（父帧顺序/未知标签）、`ProcessSessionTest`（残留线程不抢新脚本输入）与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
