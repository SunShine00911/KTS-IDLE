# 04: Tab 是否触发补全（只决策，不实现）

**Type:** grilling
**Status:** resolved（2026-12-12：选 (c)，实现见 [v7-01](../../kts-idle-v7/issues/01-tab-commits-open-completion.md)，决策固化在 [ADR-0053](../../../docs/adr/0053-tab-commits-an-open-completion.md)）

**What to decide:** 在补全已经能通过 `Ctrl+Space` 与 `.` 后自动弹打开之后，**Tab 要不要也参与补全**？本单不写产品代码；结论写进台账那一行，再决定要不要开工单。

## 现状（两边都已被钉住）

- **IDLE**：Tab 绑到 `<<autocomplete>>`（`editor.py:267-283`）。`autocomplete_event` 在「光标左侧只有空白」或「没有候选」时返回 `None`，落回 `smart-indent`；有候选时补全列表接管，Tab 在列表内是「补到底」。所以 IDLE 的 Tab 是「先试补全，再缩进」。
- **我们**：Tab 的语义是缩进——行首加一级，行内补到下一个 tab stop（`TabStops`，ADR-0045 的三档；v5-08 用 `TabStopsTest` 3 例 + `ScriptEditorTest` 3 例钉住）。**没有候选的时候，Tab 必须仍然是缩进**，这条不能动；争的只是「有候选的时候谁先拿」。

## 选项

- **(a) 照 IDLE**：Tab 先试补全；有候选时打开/提交列表，没有时缩进。
  - 好处：与对标一致，`Tab` 一个键完成「打完前缀 → 选中」。
  - 代价：改写一个有六条测试钉住的按键；Kotlin 用户的肌肉记忆普遍是「Tab = 缩进」；补全弹窗若判定出错，用户会得到「按 Tab 没缩进」而不是「按 Tab 多补了一个词」——**失败方向更坏**（缩进是每次回车都要用的动作，补全不是）。
- **(b) Tab 永不参与**：补全只走 `Ctrl+Space` 与 `.` 自动弹；Tab 保持 v5-08 的语义。
  - 好处：零风险，现有测试与手感一行不改。
  - 代价：与 IDLE 的键位差一条，台账记 `不做` 并写理由。
- **(c) 折中**：Tab 只在**弹窗已经打开**时提交选中项；从不主动打开弹窗。
  - 好处：弹窗开着时 Tab 提交符合直觉（列表就在眼前），而「没有弹窗时 Tab 永远是缩进」这条不变量保住；失败方向是「没补上」，不是「没缩进」。
  - 代价：比 IDLE 少一个「按 Tab 直接补」的入口，但那个入口本来就要先有候选集，而候选集只有 `Ctrl+Space`/自动弹能给。

## 建议

**(c)**。理由：这一单争的不是「能不能用 Tab 补全」，而是「Tab 的默认语义能不能被改写」。IDLE 的 Tab 补全是 Python 交互式输入的产物（解释器里 Tab 本来是缩进/补全二义），Kotlin 编辑器里没有这个传统；而 ADR-0045 与 v5-08 刚刚把「Tab 补到下一档」当成一个交付过的行为，回头再改，用户看到的是「上次修好的东西又变回去了」。

**(a)** 不是不能做，但要单独量一轮手指记忆（至少一条 Robot 用例加一条手测记录），并且要先回答「弹窗判定失误时，怎么让用户知道 Tab 这次没缩进」。

## 如果选了 (a) 或 (c)，要改的地方

- `ScriptEditor.bindKeys` 的 Tab 动作分叉：先问 `CompletionController.isVisible()`（(c)）或先问候选（(a)）。
- `TabStopsTest` / `ScriptEditorTest` 的六条用例加前置条件（「无弹窗时」），不是删掉。
- `ReplInput` 的 Tab：底栏现在是 Swing 默认（插入制表符？实际上 `JTextArea` 的 Tab 默认是焦点遍历键），要先确认，再统一。
- 台账第 1 节 `Tab 补全` 行的判定与括号里的理由。

## 决策

**2026-12-12，用户确认，按建议取 (c)：Tab 只在弹窗已经打开时提交选中项，从不主动打开弹窗。**

- 「没有弹窗时 Tab 永远是缩进」这条不变量保住，`TabStopsTest` / `ScriptEditorTest` 六条用例一条不改。
- 失败方向是「没补上」，不是「没缩进」——这是 (a) 与 (c) 的分水岭，也是选 (c) 的唯一理由。
- 实现见 [v7-01](../../kts-idle-v7/issues/01-tab-commits-open-completion.md)；决策固化在 [ADR-0053](../../../docs/adr/0053-tab-commits-an-open-completion.md)。

## 实现备注（2026-12-12 收口）

- **没有按上面第一条做「动作分叉」。** 更省的做法是给 `CompletionController.bindings` 加一条 `VK_TAB → commit`：控制器开窗时本来就会保存每个键原有的 `inputMap` 条目、关窗时逐条还原，所以「Tab 只在弹窗打开时提交」是借出/归还的自然结果，不需要第三条 if。`ScriptEditor` 一行没改。
- **`TabStopsTest` / `ScriptEditorTest` 一条没动**——不变量没变，那六条用例仍然描述「没有弹窗时」的唯一行为。
- **`ReplInput` 的 Tab 关窗时未动**：仍是 Swing 默认（焦点遍历）。本单只定义「弹窗开着」这一种状态；弹窗开着时底栏与编辑器共用同一个控制器，Tab 同样提交。
- **Shift+Tab 未拦**：弹窗开着时仍是反缩进，详见 ADR-0053 的 Consequences。
