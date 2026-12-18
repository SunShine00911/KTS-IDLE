# KTS IDLE 审查打磨批 04 — Find in Files 与帮助窗口复用，搜索线程懒创建

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

面板持有窗口并在重开时 `reseed`（代际丢弃在途搜索）；关闭改为隐藏；`FindInFilesPanel` 首次搜索才创建 worker；`HelpWindow` 更新同一对话框。

## 验证

`FindInFilesPanelTest` +1 断言重设字段不启动线程。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
