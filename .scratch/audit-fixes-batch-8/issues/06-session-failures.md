# 06 会话失败不因停止或拒绝消失

**决策：** ADR-0069 决定 6

## 问题

Stop/Restart 使 generation 变化后，真实执行异常被静默吞掉；`prepare/complete/callTip` 的执行器拒绝会让调用抛出或让补全 pending 悬空。

## 验收

- `submit` 在 generation 已变化时用 `reportBackgroundFailure("execution failed after stop", …)` 记录真实异常。
- `prepare/complete/callTip` 捕获 `RuntimeException` 拒绝，记录对应上下文；两个查询仍以空结果/null 调用 `onResult`。
- `prepare/complete/callTip` 共用 `submitLookup` 的「任务已启动」标记区分执行器拒绝与内联执行时任务体自身抛出的异常，后者继续向外抛，不重复调用回调。
- 回归用例：`SessionControllerTest`「an execution failure that races a stop is still logged」「rejected warm-up and lookup submissions are reported and still settle their callbacks」「a callback that throws is not mistaken for a rejected lookup」。
