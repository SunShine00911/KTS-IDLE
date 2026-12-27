# 01 关窗保存不跳过脏标签

**决策：** ADR-0069 决定 1

## 问题

`KtsIdlePanel.closeAll` 用 `tabSet.all().asReversed()` 活视图按下标递归；等待保存期间关掉一个标签会使后面的脏标签落到下标之外，`onClosed(true)` 直接关窗。

## 验收

- `closeLiveTabs` 每轮取活标签的不可变快照，`saveTabsForClose` 跳过已不存在的标签。
- `DISCARD` 记录 `(标签, editRevision)`，同一版本不再询问；版本变化后重新询问。
- 一轮结束后仍有未决定且仍脏的活标签，则同代重跑；全部处理完才置 `closeConfirmed`、释放 scratch、调用 `onCloseReady`。
- 回归用例：`PanelAuditIoTest`「a tab closed while quit waits does not let another dirty tab slip out」。
