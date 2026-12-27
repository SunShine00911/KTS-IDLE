# 已知问题第 10 节复核（§10 follow-up）— 规格

**Status:** 已交付（2026-12-27）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）
**Decision:** [ADR-0071](../../docs/adr/0071-known-issues-followup.md)

## Problem Statement

复核 `README.md` 第 10 节 10 条「RC 前仍接受的边界」是否确实没必要修，对照代码确认其中两条属于漏修而非取舍：

1. 子进程在等待输入时退出：worker 阻塞在 `ConsoleInput.read` 的 `pending.take()` 仍占着 `ProcessSession.requestLock`，`recover()` 卡在 `requestLock.withLock`；状态停在 `Restarting`、等待输入标记不清，用户敲的行送给死连接后才恢复，除非按 Stop（ADR-0069 遗留）。
2. `ScriptFiles.writeAtomically` 的兜底删除与 `sweepTemps` 丢弃 `delete()` 布尔值，删不掉的 `*.tmp-*` 既留盘又无日志（ADR-0070 遗留）。

其余 8 条复核成立：3、6、7 是设计取舍；2、4、5、9、10 代价高于当前阶段收益，留在第 10 节。

## Solution

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-crash-while-waiting-input.md) | `SessionController`、`SessionControllerTest` | 会话转入 `Restarting` 时结束当前输入通道并拒绝迟到回答，恢复不再等输入或 Stop |
| [02](./issues/02-temp-cleanup-log.md) | `ScriptFiles`、`ScriptFilesTest` | 临时文件删不掉写 `[files]` 日志，`sweepTemps` 不再吞掉失败 |

## Out of scope

不改协议、文件格式、菜单与快捷键；第 10 节其余 8 条不动，只在 README 节首标出两类性质。

## 验证（2026-12-27，JDK 21）

- 红→绿：新增两条用例先失败后通过（`SessionControllerTest`、`ScriptFilesTest`）。
- `./gradlew detekt :core:fastTest :app:fastTest`：通过；`:core:fastTest` 158 条（2 跳过）、`:app:fastTest` 984 条，0 失败。
- `./gradlew build`：通过（`:core:test` 235 条、2 跳过，`:app:test` 990 条，0 失败；`detekt` 零报告）。
