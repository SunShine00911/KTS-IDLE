# 05 查找调度拒绝复位界面

**决策：** ADR-0070 决定 5

## 问题

`FindInFilesPanel.startSearch` 的 `worker().execute { … }` 未接 `RuntimeException`：执行器被拒后 `searching` 永真，按钮停在「取消」、状态停在「正在搜索…」。

## 验收

- `startSearch` 捕获 `worker().execute` 的 `RuntimeException`：写 `[find] search could not be scheduled: …`，以 `SearchOutcome(error = labels.format("files.searchFailed", …))` 走 `finish`，按钮回到「搜索」、状态显示失败。
- 构造函数新增带默认值的 `workerFactory` 与 `log` 内部参数，默认行为与现有 `hasSearchWorker()` 不变。
- 回归用例：`FindInFilesPanelTest`「a rejected search worker resets the button and status and logs」。
