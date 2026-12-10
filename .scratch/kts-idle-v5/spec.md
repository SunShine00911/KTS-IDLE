# KTS IDLE v5 — 规格：台账判错收口批次

**Status:** 就绪（2026-12-10）。条目已列完：**7 处判错，拆出 10 单**，九项 Q1 全部定案，全部 `ready-for-agent`。其中第 7 项（上下文帮助出处）只需改台账、不产生工单。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0044](../../docs/adr/0044-idle-source-is-the-scope-oracle.md)（IDLE 源码是范围上限）+ 各条现有 ADR
**前身:** v4（实测修复批次，六项全 `done`，已发版为 `0.2.0-alpha.2`——不是 `0.2.1`）

## Problem Statement

台账（`docs/idle-parity.md`）有若干行把「IDLE 有、我们没有」判成了 `对齐`。这不是记账细节：台账是范围的唯一依据（ADR-0044 §1、§3），一行 `对齐` 直接让「还差什么」的答案失准——读表的人会以为已经与 IDLE 平齐，而实际少的是一个勾选、一条分支或一次正确的起点计算。

根因是判定列同时承担了两个问句（「现在落在哪」与「接下来做什么」）。做了一半的行没有落点，只能用 `对齐（…）` 加括号糊过去。2026-12-10 已把两条规则写进台账维护方式：

- `对齐` 是结论，不是目标；「我们」列写着「无」的行不许判 `对齐`。
- 一行只落一个值，缺一个选项就拆一行。

本批次就是按拆出来的缺口逐条修，并把台账行从 `补` 改成带测试名的 `对齐`（ADR-0044 §5）。

## Solution

一个补丁批次，口径同 v4：只增不改——不动协议、不动磁盘格式、最多加配置键。除 01 外都不需要 ADR。

| # | 工单 | 现象 | 决策 | 状态 |
| --- | --- | --- | --- | --- |
| 01 | [查找/替换缺正则](./issues/01-regex-in-find.md) | 三个勾选只做了两个；`\1` 组展开、编译错误定位一并没有 | Q1 三项已定 | `ready-for-agent` |
| 02 | [环绕没有开关](./issues/02-wrap-around-toggle.md) | `nextIndex` 取模，永远绕回 | 无 | `ready-for-agent` |
| 03 | [反向查找忽略光标](./issues/03-find-previous-from-caret.md) | 首次 Shift+F3 跳到文件最后一个匹配 | Q1 已定 | `ready-for-agent` |
| 04 | [Shell 正文不能查找](./issues/04-find-in-shell-text.md) | 只读面板没有查找入口，长输出只能肉眼翻 | Q1 三项已定 | `ready-for-agent` |
| 05 | [两流没在写入端合并](./issues/05-interleaved-output-at-write-end.md) | `print("loading")` 后紧跟 stderr 整行，错误先出现 | Q1 已定；**Q2 待定**（文档，不阻塞） | `ready-for-agent` |
| 06 | [残行兜底不是定时器](./issues/06-partial-line-timer.md) | 只写一次的半行，静默期间一直不可见 | Q1 已定 | `ready-for-agent` |
| 07 | [Esc 不取消选区](./issues/07-escape-clears-selection.md) | 编辑器里 Esc 无动作；台账以为「Swing 默认」有绑 | Q1 已定 | `ready-for-agent` |
| 08 | [Tab 不补齐到档位](./issues/08-tab-to-next-stop.md) | 行内按 Tab 插固定单位，每按一次偏一列 | Q1 已定 | `ready-for-agent` |
| 09 | [最近打开只留 10 条](./issues/09-recent-files-limit.md) | IDLE 21 条，我们 10 条；台账把我们的数字写成了 IDLE 的 | Q1 已定 | `ready-for-agent` |
| 10 | [最近打开不显示路径](./issues/10-recent-files-show-path.md) | 菜单只有纯文件名，同名文件分不出来 | Q1 已定；mnemonic 待验证 | `ready-for-agent` |

九项推荐答案已于 2026-12-10 全部确认，逐单写进「决策」段（含为什么否决另一条路）。开工顺序见「依赖关系」。

## 依赖关系

**02 → 03**：两单都改 `Search.nextIndex` 附近的边界行为。03 需要「没有上方匹配时怎么办」，02 决定「关掉环绕时停在边界」。**先做 02 再做 03**，否则 03 的边界语义要写两遍。

**05 → 06**：两单都动 `pending` 的排空时机。05 把「发之前先排空对方」放进 `emit`，06 的定时器因此不必自己管顺序。反过来做的话，定时器要额外处理跨流顺序，写完还得再改一遍。

## 与台账判错的关系

05、06 与 01–04 不同：01–04 是台账把「没有」写成「有」，05、06 是**实现没照 ADR 做**（ADR-0046 §3 要求写入端合并，§4 写着 100 ms 兜底），台账照 ADR 抄了措辞，于是跟着一起错。

这意味着 05 还牵动两句已发布的话（`0.2.0-alpha.1.md:31` 的「一个有序流」、README 已知问题 2 的删除），处理方式见 05 的 Q2。

## 范围之外

- 不做 IDLE 的 Up/Down 单选（台账第 37 行已判「形态差异」，F3/Shift+F3 表达了方向）。
- 本批次只修台账已判错的条目；顺带发现的新缺口先记台账，不塞进 v5，避免批次膨胀。

## 完成标准

每张工单都带用例（`fastTest` 里跑，不起进程的不打 `@Tag("process")`），并把台账对应行改成 `对齐（<批次绿>，日期）` 附测试名。
