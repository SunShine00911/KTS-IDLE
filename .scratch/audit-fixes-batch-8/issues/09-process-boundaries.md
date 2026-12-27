# 09 进程边界的关闭与降级

**决策：** ADR-0069 决定 9

## 问题

`ParentInbox.pump` 只捕获 Exception，Error 后 `events.take()` 永久阻塞；`recover` 可穿过 close 启动新子进程；`ChildJob.isolate` 失败无痕。

## 验收

- `pump` 捕获 Throwable，`Event.Failure` 持有 Throwable，任何退出都投递事件。
- `recover` 在锁内再查 `closed`，`openChild` 在 connect 前再查；`submitRecovery` 的非关闭拒绝写日志。
- `ChildJob.isolate(process, log)` 在 assign 失败/抛异常时记录 pid 与原因后关闭句柄；`ProcessSession.connect` 传入日志。
