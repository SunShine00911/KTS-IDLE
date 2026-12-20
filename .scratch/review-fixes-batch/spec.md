# KTS IDLE 审查修复批 — 规格

**Status:** 已交付（2026-12-20）；版本落点：`0.2.0-beta.3`（发行说明 2026-12-20 已写）
**Decision:** [ADR-0060](../../docs/adr/0060-review-fixes-batch.md)

## Problem Statement

2026-12-20 对 core 与 app 成品代码的审查确认了 11 组现有测试覆盖不到的缺陷：查找截断末批不进列表、查找栏历史方向相反、异步打开命中不跳转、被覆盖保存续接挂死、`İ` 折叠偏移错位、并发打印损坏缓冲、宿主输入通道跨请求串扰、整段替换未清输入 run、诊断插队、共享 scratch 清理误删、握手无读超时，以及协议错误分类与三处清理缺口。

## Solution

按 ADR-0060 的 11 条决定逐项修复，并为每条补回归用例；不改协议布局、版本、文件格式与菜单。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-find-truncation-batch.md) | `SearchInFiles` | 截断末批也 `onBatch` |
| [02](./issues/02-history-direction.md) | `FindBar` | ↑ 到最新、↓ 回草稿 |
| [03](./issues/03-open-hit-continuation.md) | `KtsIdlePanel` | 打开完成后再 select/reveal |
| [04](./issues/04-save-callback-chaining.md) | `KtsIdlePanel` | 保存续接跟随最新请求交付 |
| [05](./issues/05-literal-search-offsets.md) | `Search` | 原文上做不区分大小写匹配 |
| [06](./issues/06-chunked-stream-lock.md) | `ChunkedStream` | write/flush/finish 同锁 |
| [07](./issues/07-parent-link-isolation.md) | `HostMain`、`ProcessSession` | 请求号固化、读写同锁、旧请求 EOF |
| [08](./issues/08-typing-run-boundary.md) | `ScriptEditor` | 整段替换清空 `typingRun` |
| [09](./issues/09-diagnostic-queue.md) | `ConsoleView` | 诊断进同一队列 |
| [10](./issues/10-scratch-cleanup-guard.md) | `KtsIdlePanel`、`EditorTab` | scratch 请求号与共享路径守卫 |
| [11](./issues/11-timeout-protocol-cleanup.md) | `ProcessSession`、`Frames`、`KtsIdlePanel`、`Instance` | 握手超时、协议错误分类、占位复用、编码快照、句柄清理 |
