# 02 临时文件清理失败留痕

**决策：** ADR-0071 决定 2

## 问题

`ScriptFiles.writeAtomically` 的 `finally` 丢弃 `temp.delete()` 的布尔结果，`sweepTemps` 的 `it.delete()` 结果只进计数。删不掉的 `*.tmp-*` 残留到下次清扫，没有日志，与「失败要么留下名字要么写进已知问题」的口径矛盾。

## 验收

- `writeAtomically` 的 `finally`：临时文件仍存在且 `delete()` 返回 `false` 时写 `AppLog.write("[files] could not delete temp file ${temp.path}")`。
- `sweepTemps`：逐个删除，失败且文件仍在时写同一行日志、不计入删除数；文件自行消失不算失败、不写日志；返回值语义不变。
- 回归用例：`ScriptFilesTest`「a stale temp that cannot be deleted leaves a log line」——打开句柄阻止删除，`sweepTemps` 返回 0，日志含 `[files]` 与文件名。
