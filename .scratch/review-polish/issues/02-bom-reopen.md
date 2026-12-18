# KTS IDLE 审查打磨批 02 — 以 UTF-8 重开 BOM 文件不留 U+FEFF；菜单补 UTF-8 BOM

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

`ScriptCodec` 显式解码剥离匹配 BOM（纯 UTF-8 也剥 UTF-8 BOM）；`ScriptEncoding.rereadable` 增加 `UTF8_BOM`。

## 验证

`ScriptFilesTest` +2、`PanelFilesTest` +1、`MenuBarTest` 编码项列表更新。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
