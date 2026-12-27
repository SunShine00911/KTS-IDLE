# 05 保存交付与关闭后的状态

**决策：** ADR-0069 决定 5

## 问题

一个保存续接抛异常会中断其余等待者；标签在写盘期间关闭后，失败被跳过、状态停在「正在保存」；scratch 提前返回同样跳过失败收尾。

## 验收

- `PendingWrite` 保存写入前状态与本次保存文案；标签已关闭时成功恢复旧状态，失败 `AppLog.report` 并把状态写成失败。
- 成功分支副作用放 `try`、`deliverSave` 放 `finally`；失败提示也保证交付。
- `deliverSave` 逐个 `runCatching` 并记录 `save continuation failed`。
- `ScratchKeeper.write` 提前返回前检查失败并恢复/写失败状态，再清理 scratch。
- 回归用例：`PanelAuditIoTest` 三个关闭/失败状态用例、`SaveControllerTest` 一个坏续接不阻断其余续接。
