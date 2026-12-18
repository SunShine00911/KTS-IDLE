# KTS IDLE 审查打磨批 07 — 状态位置、栈帧与对话框标题进文案表

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

新增 `panel.position`、`panel.encodingStatus`、`diagnostic.frame*`、`dialog.*Title`、`main.alreadyRunningTitle`，替换硬编码。

## 验证

各诊断/控制台/语言测试与 `--acceptance` 断言更新。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
