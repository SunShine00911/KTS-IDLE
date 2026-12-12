# 01: Tab 在补全弹窗打开时提交选中项

**Status:** done（2026-12-12，`CompletionControllerTest` +1、`PanelViewTest` +1；`./gradlew build` 绿 5m14s，`:app:fastTest` 705 例、`:core:fastTest` 132 例、detekt 零报告）
**决策：** v6-04 选项 (c)，依据 [ADR-0053](../../../docs/adr/0053-tab-commits-an-open-completion.md)
**Blocked by:** 无（v6-01/02 已交付，弹窗与「开窗借键」机制都在）

## 现象

补全列表开着时按 Tab，走的是 `ScriptEditor` 的缩进动作：候选词没被接受，光标处的 `gre` 后面被补上空格，列表被文档变更关掉。用户看到的不是「补了」或「没补」，而是「冒出一串空格」。

IDLE 的 Tab 绑在 `<<autocomplete>>` 上（`editor.py:267-283`），有候选时列表接管。我们只取其中「列表已经开着」的那一段。

## 做法

`CompletionController.bindings` 增加 `VK_TAB → ktsidle.completion.commit`。

不开新的分支：控制器开窗时 `installKeys` 会把每个键原有的 `inputMap` 条目存进 `savedKeys`，关窗时 `restoreKeys` 逐条放回。Tab 加进这张表后，「借出 / 归还」自动成立——关窗后回到的是编辑器/底栏各自的 Tab 动作，不是控制器假定的某个默认值。

`handle(COMMIT)` 已有「提交后不再重绘」的分支，Tab 与 Enter 共用，不需要改动作体。

## 不做

- **Shift+Tab 不拦**：弹窗开着时仍是反缩进；列表内上下已有方向键，不值得再定义「往回选」。
- **底栏关窗时的 Tab 不变**：`ReplInput` 仍是 Swing 默认（焦点遍历）。本单只管「弹窗开着」这一种状态。
- **不改 `ScriptEditor` 的 Tab 动作**：行首加一级、行内补到下一档（ADR-0045）原样保留。

## 用例

- `CompletionControllerTest.Tab commits the open list and hands the key back to indentation`：给字段装一条自造的 Tab 动作，开窗 → Tab 插入 `x` 且自造动作没被调用 → 关窗 → 再按 Tab，自造动作被调用一次、文本不变。这条钉的是「还原成原来的绑定」而不是「还原成默认」。
- `PanelViewTest.Tab commits an open completion and indents again once it closes`：端到端，`gre` + 列表 → Tab 得 `greeting`；紧接着再按 Tab 得 `greeting    `（停在档位上仍补满一个单位）。这条钉的是 v5-08 的不变量：Tab 不能因为补全而静默失去缩进。
