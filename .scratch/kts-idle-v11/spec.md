# KTS IDLE v11 — 规格：把账上最便宜的一项收掉

**Status:** 已交付（2026-12-13）：`:app:fastTest` 778、`:core:fastTest` 144（1 跳过）、detekt 零报告。版本落点：`0.2.0-alpha.6`（发行说明 2026-12-15 已写）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** 台账第 2 节 `center-insert` 行（IDLE `config-keys.def:15`、`editor.py:1047-1069`）

## Problem Statement

台账第 5 节的「按需」那一行有四项（Format Paragraph、Toggle Tabs、Ctrl+C 中断、字体粗体），加上第 2 节的 `center-insert`，共五项是「成本都不大、不值得排期」的。用户点掉其中这一项：一行代码的事，先收掉，账上少一项。

这个批次只有一张票，存在的理由是 ADR-0044 §2——`补` 必须挂在某个版本或批次上，不能凭空把 `延后` 改成 `对齐`。

## Solution

`Ctrl+L` 把光标所在行滚到视口中间，行为照抄 IDLE：行粒度、`newtop = max(1, lineno - height//2)`、视口自己夹边界。

三层分别是纯算术（`CenterInsert`）、视口协作对象（`ViewportScroll`）、接线与登记（`ScriptEditor.bindKeys` + `Shortcuts.windowShortcuts`），细节与三条决策见 [01-center-insert](./issues/01-center-insert.md)。

## 范围之外

- **其余四项「按需」**：不动。它们要么要改存档格式（字体粗体）、要么要改折行策略（Format Paragraph）、要么要抢复制键（Ctrl+C），都不是一行。
- **发版**：本批不单独发；发行说明在发版那一轮合并写（同 v10 的做法）。
- **菜单与帮助正文**：IDLE 也没有菜单项，帮助正文（`HelpText`）里不单列按键，键位由快捷键表回答。

## 完成标准

- [x] `CenterInsertTest` 5 条、`ScriptEditorTest` +2、`MenuBarTest` +1 全绿，全部在快档内（不起子进程，**不打** `@Tag("process")`）。
- [x] detekt 零报告；为此把视口逻辑拆出 `ViewportScroll`，而不是把 `ScriptEditor` 加进 `LargeClass.excludes`。
- [x] 台账第 2 节 `center-insert` 行改判 `对齐`，写测试名与日期；第 5 节「按需」行删掉它（它不再是延后项）。
- [x] 交付前跑一次 `./gradlew build`。
