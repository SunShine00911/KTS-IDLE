# 03: 补上状态栏 Ln/Col 那行的台账证据

**What to build:** 「状态栏 Ln/Col」一行目前只写 `对齐`，现状列写「齐」也不指向任何实现。补成「实现指针 + 用例 + 验收步骤」，并把该项里一处与源码不符的括号改正。

**Status:** done（2026-12-12）

## 这一行原来的样子

```
| 状态栏 Ln/Col（随光标、错时显示 Ln/Col 而非行号） | `statusbar.py` | 齐（ADR-0025 修过「关标签后仍显示旧位置」） | 对齐 |
```

三处问题：

1. **证据列指向的文件不含这项逻辑。** `statusbar.py` 全文只有 `MultiStatusBar`（label 容器）和一个 `htest`；`Ln: %s` / `Col: %s` 的文本是 `editor.py:391-404` 写的。
2. **括号里的「错时显示 Ln/Col 而非行号」与源码不符。** `toggle_line_numbers_event`（`editor.py:1599-1610`）只 `show/hide_sidebar()` 行号槽，状态栏两个 label 绑在 `<KeyRelease>` / `<ButtonRelease>` 上，与行号列开关无关；行号列关掉时状态栏照旧显示 Ln/Col。原句应是「行号列关了也一样」的错字，读起来却像「出错时才显示」。
3. **现状列只写「齐」**，读者无从判断是哪个类和哪两个用例在钉。

## 改成什么

| 列 | 新内容 |
| --- | --- |
| 项 | 状态栏 Ln/Col（随光标、与行号列开关无关） |
| IDLE 的证据 | `editor.py:391-404`：两个右侧 label，`<KeyRelease>` / `<ButtonRelease>` 触发 `<<set-line-and-column>>`；`statusbar.py` 只是 label 容器 |
| 我们的现状 | `positionLabel` + `refreshCaret`（切标签重读当前标签；ADR-0025 修过「关标签后仍显示旧位置」）。格式是一个 label 的 `Ln 1, Col 1`，IDLE 是 `Ln: 1` / `Col: 1` 两个靠右 label |
| 判定 | 对齐（S8 绿：`PanelViewTest` 2——光标移动后数字跟着走（`Ln 2, Col 5`）、切回旧标签显示它自己的位置；`--acceptance` 第 12 步实跑 `Ln 3, Col 5`） |

模块表 `statusbar.py` 行同步改成「Ln/Col 的 label 容器（文本在 `editor.py` 里写）| `positionLabel`（`KtsIdlePanel`）| 对齐（含格式差异，见第 1 节该行）」，不再用「齐」盖住。

## 为什么不改判定

`对齐` 成立：两边都是 1-based、都随光标更新、都在切标签后显示前台标签自己的位置。差的是排版（一个 label 还是两个、分隔符是逗号还是冒号），不是行为；ADR-0025 里「窗口标题与状态栏跟随当前标签」也已把这条钉成约束。

## 验收

- 两个用例名逐个 grep 命中：`the status bar follows the caret`、`switching tabs shows the position of the tab that came forward`。
- `--acceptance` 第 12 步（`Acceptance.kt` 的「12. 状态栏与入口（S8，工单 11）」）在真进程里断言 `Ln 3, Col 5`。
- 文档仍是 239 行，该行竖线数与相邻行一致（4 列未变）。
- 只动文档，未跑构建；`:app:fastTest` 705 例在 02 单已复跑且绿。
