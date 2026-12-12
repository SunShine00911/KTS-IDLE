# KTS IDLE v7 — 规格：Tab 提交补全

**Status:** 01 已交付（2026-12-12：`./gradlew build` 绿，5m14s——含 `:core:test` 与 `:app:test`；`:app:fastTest` 705 例、`:core:fastTest` 132 例、detekt 零报告）。版本落点：`0.2.0-alpha.5`（发行说明 2026-12-13 已写，尚未发标签）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0044](../../docs/adr/0044-idle-source-is-the-scope-oracle.md)（IDLE 源码是范围上限）+ [ADR-0053](../../docs/adr/0053-tab-commits-an-open-completion.md)（本批的唯一决策）
**前身:** v6（补全与调用提示，反射可及）；本批是 v6-04 决策落地的那一张单。
**编号说明:** 这里的 `v7` 是**批次号**，与协议版本无关——协议 `v7` 已随 v6-01 升过（`Complete` / `CallTip` 两条请求），本批一行协议都没动。

## Problem Statement

v6-04 只做决策：IDLE 的 Tab 先试补全、无候选再落回缩进（`editor.py:267-283`），而我们的 Tab 被 v5-08 钉成「补到下一档」。两边语义差一条键，而改写它会碰用户每个回车都要用的动作。

2026-12-12 定案取选项 (c)：**弹窗打开时 Tab 提交高亮项；没有弹窗时 Tab 仍是缩进**。理由写在 ADR-0053：失败方向比入口数量更重要——判定失误时宁可「没补上」，不要「没缩进」。

## Solution

一张单，只做实现，不再讨论选项。

| # | 工单 | 现象 | 状态 |
| --- | --- | --- | --- |
| 01 | [Tab 在弹窗打开时提交补全](./issues/01-tab-commits-open-completion.md) | 列表开着时按 Tab 会把候选词后面插一串空格，看起来像「补全被吃了」 | `done` |

## 完成标准

- 弹窗开着时 Tab 提交当前高亮项，且不触发原绑定；关窗后同一个键回到原来的动作。
- `TabStopsTest` / `ScriptEditorTest` 现有关于 Tab 的用例一条不改（不变量没动）。
- 台账 `Tab 补全` 行从 `延后` 改判 `对齐`，第 5 节对应行的触发条件改写为「已决策、已交付」。
- detekt 零报告；`:core:fastTest` + `:app:fastTest` 全绿。
