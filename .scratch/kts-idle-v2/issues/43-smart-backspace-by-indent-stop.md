# 43: 退格退一个缩进档，一次一步撤销

**What to build:** 光标到行首之间全是空白时，退格退到上一个 4 列档位（跨 tab 时补空格）。其余情况交回 Swing 默认的删一个字符。

**Blocked by:** —

**Status:** done

## 现象

Tab 插入 4 个空格，退格删 1 个，剩 3 个——缩进退了一半，文件里多出一行「3 个空格」。要么连按 4 次退格，要么 Shift+Tab（那是另一个键，用户不会想到）。

IDLE 的 `smart_backspace_event`（`editor.py:1351-1393`）：计算光标前空白的显示宽度，退到 `((have - 1) // indentwidth) * indentwidth`，必要时**补**空格（因为可能跨过的是一个 tab 字符）。

## 决策

- **只在「行首到光标全是空白」时接管。** 有选区、前一字符不是空白、光标在行首——这三种一律转回 `DefaultEditorKit.deletePrevCharAction`，不在这里重写「删一个字」「并上一行」这些默认行为。
- 公式照抄 IDLE：`want = ((have - 1) / 4) * 4`。所以 4 个空格 → 0（不是 3），5 个 → 4，8 个 → 4，`"\t  "` → `"\t"`。
- **一次退格必须是一步撤销。** 实测（JDK 21）：`JTextPane.replaceSelection` 走 `Document.replace`，一次调用产生**一个** `remove` 事件、一条撤销记录，撤销一次就全回来——包括「删一个字符再插回两个空格」那种跨 tab 的情况。用 `remove` + `insertString` 两条语句会变成两步撤销。
- 纯逻辑放 `CaretMotion.backspacePlan(text, caret)`，返回 `(from, to, replacement)` 或 null（null = 交回默认）。

## 任务

- [ ] `CaretMotion.backspacePlan`，宽度计算与 `IndentationPolicy` 的 `width` 同规则（tab 按 4 列对齐）。
- [ ] `ScriptEditor` 绑 `VK_BACK_SPACE` → `ktsidle.backspace`；拿到 plan 就 `select(from, to)` + `replaceSelection(replacement)` + 放好光标，拿不到就调默认动作。
- [ ] 把 `IndentationPolicy` 的宽度函数提取成共用（或让 `CaretMotion` 持有一份并加注释说明为什么重复），避免两处对 tab 的算法漂移。

## 验收

- [ ] `CaretMotionTest`：`"        x"` 光标在 8 → 删 4 个空格（from 4, to 8, 补 0）；在 4 → 删到 0；在 5 → 删到 4；在 6 → 删到 4。
- [ ] `CaretMotionTest`：`"\t  x"` 光标在 3 → 删 1 个空格（宽度 6→5）；光标在 1 → 删掉 tab（宽度 4→0）。
- [ ] `CaretMotionTest`：`"text"` 光标在 2 → null；光标在 0 → null；有选区 → null（由调用方判断，或 plan 里带 `hasSelection` 参数）。
- [ ] `ScriptEditorTest`：8 个空格的行尾按一次退格 → 剩 4 个；再按一次 → 0；两次之后文本与 4 个空格的中间态都符合预期。
- [ ] `ScriptEditorTest`：`"val a = 1"` 行尾按退格只删一个字符（默认动作仍然有效，没被遮蔽）。
- [ ] `ScriptEditorTest`：跨 tab 的退格撤销一次就回到原样。

## 不做

- 不做「连续退格合并成一步撤销」：与工单 36 的删除不合并同一个理由——要在字符消失前抓到它，得装 `DocumentFilter`。
- 不改 Shift+Tab、Tab 的现有行为。

## Comments

实现与验收完成（2026-12-07，ADR-0040）。`CaretMotion.backspacePlan` 返回要删的区间，编辑器一次 `document.remove` 删完——一个 remove 事件就是一条撤销记录，Ctrl+Z 一次全回来。拿不到 plan 就转回 `DefaultEditorKit.deletePrevCharAction`，有选区、前一字符不是空白、行首这三种都走默认。

**落地时删掉了「补空格」那一支。** IDLE 之所以要插空格，是因为它的 tab 宽 8、缩进宽 4，退格可能落在一个 tab 中间；我们的 `TabStops.WIDTH` 同时定义 tab 与缩进，tab 永远止于档位，退到目标档永远不用补。原来为此写了一条测试，算完发现那条路径不可达，就一起删了，而不是留一段永远不会执行的代码。

**顺带修掉一个一直存在的 bug。** 为了让「非空白处退格」转回默认动作，才发现 `ScriptEditor.event()` 把 `ActionEvent` 的 source 设成了编辑器面板本身。Swing 的 `TextAction.getTextComponent` 先看 source、再回退到「当前获焦组件」——窗口没焦点时两者都拿不到，于是转发的动作静默变成空操作。这不只影响退格：**剪切/复制/粘贴的转发一直是靠焦点侥幸工作的**，无焦点（包括所有无头测试）时是空转。改成 `ActionEvent(textPane, ...)` 后，转发不依赖焦点。
