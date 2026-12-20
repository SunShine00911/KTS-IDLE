# 10-menu-focus-and-prewarm

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P2-22/P2-30：编辑菜单动作按焦点路由到 REPL/查找框文本组件；`applyOpened` 与 `commitWrite` 调 `controller.prepare(path, Arguments.parse(tab.runArguments))`。

## 验证

`PanelAsyncIoTest`（打开带参数预热）、`PanelViewTest`、`PanelMenuTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
