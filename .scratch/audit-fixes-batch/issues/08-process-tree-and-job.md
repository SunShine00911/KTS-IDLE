# 08-process-tree-and-job

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P1-16/P3：`ChildJob.isolate` 为每次运行创建独立 Job Object，`Child.closeTree()` 用 `TerminateJobObject` 结束整棵进程树；`kill`/`onChildExit` 都关闭树；`ChildJob.assign` 失败写日志。

## 验证

`JobObject`/`ProcessSession` 用例（子进程 stop/close 后不残留）与快档、完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
