---
status: accepted
---

# 已知问题复核（ADR-0071）：等输入时子进程退出要释放读取，临时文件清理失败要留痕

2026-12-27 对 README「已知问题与局限」第 10 节逐条复核「确实是当前阶段没必要修吗」，对照代码发现 10 条里 8 条成立（3、6、7 是设计取舍；2、4、5、9、10 是修得起的代价高于当前阶段收益），两条不成立，本批修掉：

1. **子进程在等待输入时退出**：`SessionController.ConsoleInput.read` 阻塞在 `pending.take()`，worker 因此在 `ProcessSession.requestLock` 上占着锁；子进程退出 → `onChildExit` → `submitRecovery`，而 `recover()` 第一步就是 `requestLock.withLock`，只能等 worker 离开读取。状态停在 `Restarting`、窗口仍显示等待输入，用户敲的那一行送给已死的连接，然后才恢复；要么按 Stop。这不是取舍，是漏修，且修法很小。
2. **临时文件清理失败无痕**：`ScriptFiles.writeAtomically` 的 `finally` 丢掉 `temp.delete()` 的布尔结果，`sweepTemps` 的 `it.delete()` 结果也只进计数。删不掉的 `*.tmp-*` 残留到下次清扫且没有一行日志，与本版「失败要么被接住并留下名字，要么写进已知问题」的口径冲突，修复代价是一行日志。

本批不改协议、文件格式、菜单与快捷键；其余 8 条留在第 10 节，按性质标注为设计取舍与代价高于当前阶段收益两类。

## 决定 1：会话转入 `Restarting` 时结束当前输入通道

- `SessionController` 的会话监听器在 `SessionEvent.StateChanged` 且 `state == SessionState.Restarting` 时调用 `currentInput?.end()`，与 `stop()` / `restart()` 已做的释放一致。Stop、Restart 与 `replace()` 路径重复调用无害（`end()` 只往队列放一个 EOF，每次运行有自己的 `ConsoleInput`）。
- `ConsoleInput.end()` 在放 EOF 前清掉 `awaitingLine`：已经结束的读取不再接受迟到的回答，`sendInput` 返回 `false`，不会有行排在 EOF 后面。
- 效果：worker 从 `readLine()` 的等待中以 EOF 返回、释放 `requestLock`，恢复线程的 `recover()` 随即继续拉起新子进程；窗口的等待输入标记随该运行的 `finally` 关掉。不改核心进程、协议与超时。

## 决定 2：临时文件删除失败写 `[files]` 日志

- `ScriptFiles.writeAtomically` 的 `finally` 改为：临时文件仍存在且 `delete()` 返回 `false` 时 `AppLog.write("[files] could not delete temp file ${temp.path}")`。
- `ScriptFiles.sweepTemps` 的计数改为逐个判断 `delete()`：失败且文件仍在时写同一行日志，不计入删除数；文件在这期间自己消失不算失败、不写日志。返回值语义不变（删掉的条数）。

## Consequences

- 回归用例：`SessionControllerTest`「a restart while the script waits for input releases the read instead of hanging」（转入 Restarting 后不送输入也能结束读取、等待标记归零、迟到的 `sendInput` 被拒绝）；`ScriptFilesTest`「a stale temp that cannot be deleted leaves a log line」（Windows 上打开句柄让删除失败，`sweepTemps` 返回 0 且日志含 `[files]` 与文件名）。
- `README.md` 第 10 节删去这两条，剩 8 条并在节首标出两类性质；`0.2.0-rc.1` 发行说明草稿同步为「修掉 39 组、留档 8 条」。
- 验证（2026-12-27，JDK 21）：`./gradlew detekt :core:fastTest :app:fastTest` 通过（`:core:fastTest` 158 条、2 跳过，`:app:fastTest` 984 条，0 失败）；`./gradlew build` 通过（`:core:test` 235 条、2 跳过，`:app:test` 990 条，均 0 失败；`detekt` 零报告）。
