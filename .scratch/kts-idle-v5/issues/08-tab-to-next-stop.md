# 08: 行内按 Tab 插一个固定缩进单位，不是补齐到下一个 tab stop

**What to build:** 光标左侧已有非空白时，`Tab` 补齐到下一个缩进档位（补 `n - 列 % n` 个空格），而不是一律插满一个单位。

**Status:** done（2026-12-10，`TabStopsTest` + `ScriptEditorTest` 绿）
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 只改行内分支**（`TabStops.padTo`）。行首两分支结果本来就一样（2 空格 + Tab = 6 空格），不必绕道 `reindent_to`；真正的差别只在缩进含真实 tab 的外来文件，而那类文件整体已由台账第 58 行判 `不做`（Kotlin 风格禁 tab）。

## 现象

```kotlin
val a = 1|
```

光标在列 9（0 基）。按 `Tab`：

- IDLE：补到列 12（3 个空格）
- 我们：补到列 13（4 个空格）

每按一次差一列，`=` 对齐的续行就一路歪下去。行首缩进不受影响（两边都是「加一级」），所以这个差异只在**行内**出现。

## 证据

IDLE `editor.py:1394` 的 `smart_indent_event`，两条分支：

```python
raw, effective = get_line_indent(prefix, self.tabwidth)
if raw == len(prefix):
    # only whitespace to the left
    self.reindent_to(effective + self.indentwidth)
else:
    # tab to the next 'stop' within or to right of line's text:
    if self.usetabs:
        pad = '\t'
    else:
        effective = len(prefix.expandtabs(self.tabwidth))
        n = self.indentwidth
        pad = ' ' * (n - effective % n)
```

第一条分支（左侧只有空白）：`effective + indentwidth`。我们 `2 空格 + Tab = 6 空格`，一样——**这条是平的**。

第二条分支（左侧有非空白）：按 `effective % n` 补齐。我们 `ScriptEditor.kt:826-831`：

```kotlin
inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "ktsidle.indent")
textPane.actionMap.put("ktsidle.indent", object : AbstractAction() {
    override fun actionPerformed(e: ActionEvent) {
        if (textPane.selectionStart != textPane.selectionEnd) indentSelection()
        else textPane.replaceSelection(indentStyle.unit)
    }
})
```

`replaceSelection(indentStyle.unit)` ——不看当前列。

## 台账为什么判错

第 144 行原写「齐（`TabStops`）」。`TabStops` 这个类**确实存在**（`app/src/main/kotlin/ktsidle/app/editor/TabStops.kt`），但它只被两处用：

- `CaretMotion.kt:56,59` —— Home/End 的列换算
- `IndentationPolicy.kt:106` —— 续行缩进宽度的度量

**Tab 键从来没走过它。** 台账引了一个存在但没被这条路调用的东西当证据，读起来像「已经按档位算了」。

## 要做的

- `TabStops` 加一个 `padTo(prefix: String, stop: Int): String`：返回把 `prefix` 补到下一档所需的空格串，`width(prefix, stop) % stop == 0` 时返回满一个 `stop`。
  - 复用 `TabStops.width`（它已经正确处理前缀里含真实 `\t` 的情况——文件可能来自别处）。
- `ktsidle.indent` 的 `else` 分支改成 `replaceSelection(TabStops.padTo(linePrefix, indentStyle.width))`，`linePrefix` 取光标所在行从行首到光标的文本。
- 行首空白分支保持现在的行为（`replaceSelection(indentStyle.unit)`），它与 IDLE 等价，不必绕道 `reindent_to`。

## Q1（需要你定）：要不要连行首也改成「设置绝对缩进」

IDLE 的行首分支走 `reindent_to(effective + indentwidth)`，即**把整行的缩进重设**成目标列，而不是在光标处追加。当前只在「行首已有空白且光标在空白里」时才与追加有区别——比如行首 2 空格、光标在第 1 个空格后按 Tab：

- IDLE：整行变 6 空格（`reindent_to`）
- 我们：在光标处插 4 个空格 → 6 空格，**结果一样**

真正的差别出现在光标停在行首空白中间而缩进本身含 tab 时（我们从不产生 tab，只有外来文件会有）。差异极小。

- (a) **只改行内分支**（推荐）：一处计算，风险最低，覆盖了实际会碰到的全部情况。
- (b) 两个分支都照 IDLE 走 `reindent_to`：更贴原文，但要新写一个「重设整行缩进」的动作，且它必须是一次可撤销编辑（现在的 `applyLineEdit` 能做，但要接进来）。

我倾向 (a)，并把「外来 tab 缩进文件」整体留给台账第 58 行已判的 `不做`（Kotlin 风格禁 tab）。

## 测试

- `TabStopsTest`：`padTo("", 4)` → 4 空格；`padTo("    ", 4)` → 4 空格（正好在档位上，仍满一个单位，与 IDLE `n - 0 % n == n` 一致）；`padTo("val a = 1", 4)` → 3 空格（列 9）；`padTo("  ab", 4)` → 4 空格（列 4，在档位上）。按**列**算，不按字符数算。
- `TabStopsTest`：前缀含 `\t` 时按展开后的列算（`" \t"` 宽度 4，在档位上 → 补 4）。
- `ScriptEditorTest`：`val a = 1` 末尾按 Tab → 文本变成 `val a = 1   `（3 空格）。
- `ScriptEditorTest`：行首按 Tab → 仍是 4 空格（回归，别把行首分支改坏）。
- `ScriptEditorTest`：有选区按 Tab → 整块缩进（回归）。

## 不做

- 不做 `usetabs`（插真实 `\t`）：台账第 195 行已判不做，Kotlin 风格禁 tab。
- 不改 `Shift+Tab`（反缩进）——IDLE 的 `dedent_region_event` 按档位回退，我们已经是整级回退，两边等价。
