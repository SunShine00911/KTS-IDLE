# 03 预热与补全失败留痕

**决策：** ADR-0068 决定 3

## 问题

`SessionController.prepare()` 是 `executor.execute { runCatching { session.prepare(path, args) } }`，`complete()` / `callTip()` 同样是 `runCatching { ... }.getOrDefault(emptyList())` / `.getOrNull()`。异常被吞掉、没有任何日志：预热失败（例如执行进程起不来）只有等下一次 F5 再以别的方式出现；补全与调用提示来自用户每次输入，失败后只是「没弹窗」，日志里查不到原因。

## 验收

- `SessionController` 增加 `internal var reportBackgroundFailure: (String, Throwable) -> Unit`，默认 `AppLog.report`。
- `prepare` 的失败（`SessionReplacedException` 除外）记 `"session warm-up failed"`；`complete` / `callTip` 的失败（同样跳过 `SessionReplacedException`）分别记 `"completion lookup failed"` / `"call tip lookup failed"`；返回值仍为空列表 / null，不改变弹窗、状态栏与门控。
- 回归用例：`SessionControllerTest` 两条（失败被记录且回调得到空结果；被 Stop 取消的预热不记失败），`FakeSession` 增加三个失败注入字段。
