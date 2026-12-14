# KTS IDLE v11 — 规格：`center-insert`（Ctrl+L）

**Status:** 已交付（2026-12-13）：`CenterInsertTest` 5 条、`ScriptEditorTest` +2、`MenuBarTest` +1；`:app:fastTest` 778、`:core:fastTest` 144（1 跳过）、detekt 零报告。版本落点：`0.2.0-alpha.6`。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** 台账第 2 节 `center-insert` 行；IDLE `config-keys.def:15`、`editor.py:1047-1069`

## Problem Statement

台账上这项的判定是 `延后（按需）：一行 scrollRectToVisible，不值得排期`。用户点掉它——既然是一行代码，就先收掉，账上少一项。

IDLE 的形态值得照抄，因为它的「居中」不是把光标像素挪到中间，而是**按行**：`top, bot = getwindowlines()` 取窗口首末行号，`newtop = max(1, lineno - height//2)`，再 `yview(newtop)`。所以行数不是偶数时，光标行落在正中偏下一行，且滚动单位是整行——不出现「光标停在半个字高」的视觉抖动。

## Solution

一层纯算术 + 一层视口协作对象 + 一个绑定，不改文档、不进撤销历史：

| 层 | 落点 | 职责 |
| --- | --- | --- |
| 规则 | `editor/CenterInsert.kt` | `topLine(caretLine, firstVisible, lastVisible)`：`max(1, caret - span/2)`，`span` 至少 0 |
| 视口 | `editor/ViewportScroll.kt` | 读可见带（视口两条边各探一次 `viewToModel2D`）、把某行滚到顶端 |
| 接线 | `ScriptEditor.centerInsert()` + `bindKeys` | `Ctrl+L`（`menuShortcut`，macOS 上是 Cmd+L） |
| 登记 | `Shortcuts.windowShortcuts()` | 快捷键表加一行「编辑 · Ctrl+L · 当前行居中」 |

三条决策，都按「贴 IDLE 优先」定的：

1. **行粒度，不做像素居中。** 像素居中要算视口中心与行矩形中心的差，多一层算术，且与 IDLE 的观感不一致（偶数行时它偏下）。照抄 `height//2`。
2. **不新增菜单项。** IDLE 的 `menudefs` 里没有它，五套键位集都只有键。ADR-0031 要求「无菜单的键也要在快捷键表里能查到」，所以登记走 `windowShortcuts()` 而不是菜单加速器。
3. **键位走 `menuShortcut`，不写死 Ctrl。** 同一 `bindKeys` 里的 Ctrl+Space、Ctrl+\ 都是这样，macOS 上才是原生手势；快捷键表也读同一个掩码，否则文档会在 macOS 上说谎。

## 不做

- **不滚到「视口中心 ± 半行」的像素级位置**：见决策 1。
- **不动 `reveal()` 与诊断跳转的滚动**：它们只需要「看得见」，居中会改掉既有手感（`PanelFindTest` 的四条断言按「滚入视口」写）。
- **不做水平方向**：IDLE 的 `yview` 只管纵向；长行不折行，横向位置本就由光标决定。
- **不加菜单项、不改帮助正文**：见决策 2。

## 用例

- `CenterInsertTest` 5 条：正中（span 19 → 91）、奇数跨度截断（span 20 → 90）、靠近顶部不低于第 1 行、跨度为一（视口高 1 像素）时退回光标行、文档短于视口时按规则算出的行交给视口去夹。
- `ScriptEditorTest` +2：`Ctrl+L` 经真实视口把光标行滚到中间且仍在可见带内；未布局时（视口高 0）按下是空操作而不抛。
- `MenuBarTest` +1：快捷键表里有「Ctrl+L / 当前行居中 / 编辑」。

## Comments

- **`LargeClass` 逼出了 `ViewportScroll`。** 第一版把 `visibleLines()` 与 `scrollLineToTop()` 直接写进 `ScriptEditor`，detekt 立刻报 `LargeClass`——那个类本来就贴着阈值（配置注释里记着「95 个函数」）。选择拆协作对象而不是往 `LargeClass.excludes` 里加一行：既然居中这件事是**视口**的属性、不是文档的属性，拆出去比豁免更诚实（同 ADR-0051 的理由）。
- **`ReturnCount` 又拦了一次**：`visibleLines()` 先写成 `a ?: return null` 两次，加上高度检查与末尾返回共 4 个返回点。改成「两次映射都拿到再判」，降到 3。
- **无头布局要一层层 `doLayout()`。** 测试里 `setSize(400, 200)` 之后 `validate()` 不起作用（容器不在可显示层级里，`isValid` 始终 false）：必须先 `editor.doLayout()` 给滚动面板定尺寸，再 `scroll.doLayout()` 给视口定尺寸，最后 `viewport.doLayout()` 才让文本面板有尺寸、`modelToView2D` 才不返回 null。三步的顺序写在测试的辅助函数注释里，免得下一个人以为是多余的。
- **为什么不用 `viewToModel2D(0, 0)` 读可见带**：文本面板的坐标原点在**文档**顶部，第 0 行的 y 是文件第一行，不是用户看到的第一行。要先取 `viewport.viewPosition.y` 再加高度。这条在探针里实测过（滚动前 `visibleLines=1..10`，与 197 像素视口一致）。
- **`topLine` 的「文档短于视口」不自己夹。** 规则算出 16 就是 16，夹的动作由 `JViewport.setViewPosition` 做（对应 Tk 的 `yview` 自己夹）。用例把这条钉住，防的是有人日后在纯函数里加个「更聪明」的夹取，从此与 IDLE 分叉。
- **用例写错的是我，不是实现。** 「文档短于视口」那条我第一版断言 11，实际规则给 16（span 29、半 14），红了一次；改的是断言，因为 IDLE 的算式就是 16。
- **`EditorPreferences` 不沾**：这不是持久化开关，是命令。窗口关闭再开，滚动位置本来就不保存。
