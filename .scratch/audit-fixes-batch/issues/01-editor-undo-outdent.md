# 01-editor-undo-outdent

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P0-1/P0-2/P3：`insertCloser` 用 `replaceRangeRecorded` 把回缩与插入记为同一 `RangeEdit`；无选区 Shift+Tab 只删行首空格并夹到缩进宽度；`showMatches` 上限 2000；`updateBracketMatch` 与 `refreshCodeContext` 不做全文工作；`CodeContext` 跳过多行字面量时计换行。

## 验证

`ScriptEditorTest`、`ScriptEditorEditingTest`、`CodeContextTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
