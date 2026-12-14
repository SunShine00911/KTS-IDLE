# KTS IDLE v12-02 — 打开时问一次，保存按标签的编码

**Status:** 已交付（2026-12-13）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0055](../../../docs/adr/0055-open-and-save-in-the-files-own-encoding.md) 决定 1 与决定 2 的界面侧

## Problem Statement

`KtsIdlePanel.loadScript` 现在把 `NotUtf8Exception` 变成一句「先用别的工具转成 UTF-8，再打开」。ADR-0055 要求：UTF-8 解不开时用 GB18030 试一次，解得开就**问一次**；写回用标签记住的编码；状态栏能查到当前编码。

## Solution

- `EditorTab.encoding`（默认 `UTF8`），与 `eol` 并列。
- `loadScript`：捕获 `UndecodableException`，`fallback != null` 时弹一次确认（默认「按 GB18030 打开」），确认后按 GB18030 重读；`fallback == null` 仍是拒绝 + 报错。确认走可注入的钩子，测试不弹窗。
- `openedStatus`：`已打开 x.kts · GB18030`，混合行尾并进同一句。
- `writeTo` 传 `tab.encoding`；`reload` 按 `tab.encoding` 重读（不然 GB18030 的标签在一次外部修改后打不开自己）。

## 不做

- 不在保存时再问一次编码。
- 不给未命名文档编造编码（它就是 UTF-8）。

## 用例

- GBK 文件：确认后开得出来、状态栏含 GB18030、保存后字节不变；取消则不建标签、状态栏说明。
- 已有的「非 UTF-8 一律拒绝」用例改判为「取消时拒绝」。
- 状态栏那条精确断言 `已打开 lf.kts` 改成带编码的形式。

## Comments

- **`reload` 必须按 `tab.encoding` 重读。** 它原来走探测；一个 GB18030 标签只要经历一次「文件在外部被改动 → 重新加载」，就会重新撞上「需要用户确认」的那条路，而重新加载没有问卷。现在它按标签记住的编码硬解，探测只发生在打开与「以编码重新打开」两处。
- **`writeTo` 的 `encoding` 默认值写成 `tab.encoding`**（Kotlin 允许默认值引用前面的参数），于是「保存」与「另存为」都自动沿用标签的编码，「转存为 UTF-8」只是显式传 `UTF8` 的那一次。
- **状态栏加了编码，`PanelFilesTest` 里那条精确断言跟着变**：`已打开 lf.kts` → `已打开 lf.kts · UTF-8`。混合行尾的提示并进同一句，两段拼在一个 `buildString` 里。
- **用例数据踩过一次坑：** 「带编码的菜单项启用条件」那条第一版用 `val a = 1` 写成 GBK 文件——那串字节既是 GBK 也是合法 UTF-8，文件会按 UTF-8 静默打开，断言「转存可用」红了。改成 `val 名字 = 1` 才真正走到 GB18030 那条路。注释写在用例里，免得下一个人再写一遍纯 ASCII 的「GBK 文件」。
- **取消不是失败。** 选「取消」不走 `reportError`，只在状态栏写「未打开 x.kts」：用户刚刚表过态，再弹一个框是在追问他自己的答案。
