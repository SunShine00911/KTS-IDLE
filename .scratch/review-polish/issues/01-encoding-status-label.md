# KTS IDLE 审查打磨批 01 — 状态栏常显编码改为独立 label

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

`KtsIdlePanel` 增加 `encodingLabel`，`showState` 覆盖 `statusLabel` 后编码仍可见；切换/打开/重载/重开/保存改变编码时刷新。

## 验证

`PanelSessionTest` 新增会话状态变化与切换标签用例。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
