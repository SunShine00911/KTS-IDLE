# 04: Shell 正文不能查找，长输出只能肉眼翻

**What to build:** 控制台有焦点时，`Ctrl+F` / `F3` / `Shift+F3` / `Ctrl+F3` 在控制台正文里查找，复用现有查找条。

**Status:** done（2026-12-11，`KtsIdlePanelTest` +7、`ConsoleViewTest` +4 绿；规则固化在 ADR-0047）

**决策（2026-12-10，用户确认，三项均按推荐）：**
1. **复用同一个查找条，按焦点换源**——省一套计数器与历史；替换行按场景禁用。
2. **`F3` 查焦点所在的文本**（焦点在控制台就查控制台）。「F3 跟着我眼前的文本走」是唯一可解释的规则。
3. **控制台不做 `Ctrl+G`**——折叠让「第 N 行」不稳，要做先得定义逻辑行还是可见行。

**决策（2026-12-11，用户确认）：**
4. **折叠区的文字不参与查找**，要先点开再查。与 IDLE 的 Auto-Squeeze 同口径（原文被摘出控件）。因此不需要 full↔shown 双向映射——这是原先卡住本单的地方，取消。
5. **控制台保持不换行**，折叠阈值继续按逻辑行；「按显示行计数」与「超长单行也折」两项已判 `不做`（`docs/idle-parity.md`），ADR-0046 已出局部修订。

## 对标核查（第二版，更正上一条）：IDLE 有折叠，叫 Auto-Squeeze

第一版核查写错了：只搜了 `elide` / `fold`，没搜 `squeeze`，漏掉整个 `idlelib/squeezer.py`。用户的报告成立。

- `squeezer.py:23-82` `count_lines_with_wrapping(s, linewidth)`：**按换行后的显示行**计数。一行 4115 位的 `1500!` 在 80 列宽下算 52 行。
- `squeezer.py:277-288`：`count_lines(s)` → `count_lines_with_wrapping(s, self.editwin.width)`；`width` 由 `editor.py:317-329` 的 `set_width()` 在每次窗口配置事件中按像素重算。**窗口拉宽、显示行变少，就不再触发**——这就是「放大窗口后不 Squeeze」。
- `config-main.def:71`：`auto-squeeze-min-lines= 50`。`squeezer.py:252-258`：先 `len(s) < 50` 快筛，再比显示行数，小于阈值就原样写入；只对 `tags == "stdout"` 自动触发（stderr 不自动折）。
- 触发时 `ExpandingButton` 顶替正文，**原字符串被从 Text 里摘走**，双击才展开重插。所以折叠内容查不到不是「跳过折叠区」，是那串已经不在控件里了。

我们这边的差异：

1. `ConsoleBuffer.folded` 数的是**逻辑行**（`lines.size > foldAfter`）：`1500!` 只有 1 行，我们根本不折；IDLE 折。反过来窄窗口下 40 条短输出摊成 120 显示行时，IDLE 折、我们不折。
2. 我们的折叠同样是从文档 `document.remove` 掉（`FoldedRegions.kt:114`），机制与 IDLE 一致。
3. IDLE 只自动折 stdout；我们对 `Output` 与 `Error` 都折。

结论（改）：按 IDLE 办——**折叠内容不参与查找，要查先展开**。原先「算进计数并自动展开」是我基于「0/0 等于撒谎」推出来的；但提示行本身就写着折了多少行，IDLE 也是这个行为，而那条要价是 full↔shown 双向映射，正是本单卡住的地方。阈值单位（逻辑行 vs 显示行）不另开单：我们不换行，「显示行」这个前提不成立，见下。

## 附：显示行的前提在我们这儿不成立

IDLE 的阈值能按「显示行」算，前提是 Tk 的 `text.configure(wrap="char")`（`pyshell.py:902`）会把它按控件宽度重新折行。我们的控制台没有等价机制：

```kotlin
private val textPane = JTextPane().apply { isEditable = false; font = Font(Font.MONOSPACED, Font.PLAIN, ...) }
private val scrollPane = JScrollPane(textPane)   // ConsoleView.kt:55-64，无换行设置、无横向滚动条策略
```

实测（JDK 21 headless，12pt Monospaced，300 px 宽的 `JScrollPane`，`"0".repeat(500)`）：`getScrollableTracksViewportWidth() == false`，末字符在 `x=3496`、与首字符同一 `y`——**一行就是一行，横向出滚动条，不折行**。所以「当前宽度下的显示行数」在我们这里没有定义，照抄 IDLE 的计数单位会得到一个永远等于逻辑行数的量。

结论：`ConsoleBuffer` 继续按逻辑行计数。可观察差异只剩一种：一条超长单行（`1500!` 这种）IDLE 会折，我们不会——它在我们这里只是一行加个横向滚动条，不占纵向空间，也就没有 IDLE 要解决的那个「Shell 被撑得没法用」的问题。

## 现象

IDLE 的 Shell 不是另写的一套文本控件，它继承了编辑器的全部虚拟事件：

- `pyshell.py:870`：`class PyShell(OutputWindow)`
- `outwin.py:58`：`class OutputWindow(EditorWindow)`
- `editor.py:135-139`：`<<find>>`、`<<find-again>>`、`<<find-in-files>>`、`<<find-selection>>`、`<<replace>>`、`<<goto-line>>` 都绑在同一个 `text` 上

于是 `Ctrl+F` 在 Shell 里弹的是同一个查找对话框，`F3` 在 Shell 里继续找，`Ctrl+F3` 用 Shell 里选中的词去查。这不是额外功能，是继承来的。

我们是两条路：`ConsoleView` 是 `isEditable = false` 的只读 `JTextPane`（`ConsoleView.kt:55-56`），查找条只认 `currentTab().editor`（`KtsIdlePanel.kt:1540-1547` 的 `refreshMatches`）。控制台里没有任何查找入口。

后果：脚本跑出 300 行输出，想找那行 `error:` 或某个变量值，只能拖滚动条，或者全选复制到编辑器里再查。这正是「长输出折叠」之外的另一半问题——折叠解决「看不见尾部」，查找解决「找不着中间」。

## 要做的

- 查找的作用对象按焦点路由：焦点在控制台 → 查控制台正文；焦点在编辑标签 → 查编辑器（现状）。`refreshMatches` / `findNext` / 计数器都要跟着换源。
- 只读正文上的三种结果要定清楚：
  - 命中：把匹配**选中**并滚动到可见（`ConsoleView.selectRange` 已有，`:220`），这会和「复制选中」右键项天然配合。
  - 「全部选中」：`JTextPane` 不支持多选区，改成**高亮全部匹配**（用 `Highlighter` 的 tag）+ 计数显示 `共 N 处`。
  - 替换行：控制台只读，`Ctrl+H` 在控制台里不展开替换行（或展开但整行禁用）。
- 折叠与查找的关系：折叠隐藏的匹配要不要算进计数、`F3` 会不会跳进折叠区——按「算、并且跳过去时自动展开」处理，否则用户会看到「共 3 处」却只能找到 2 处。

## Q1（需要你定）

1. **复用还是另开**：(a) 复用同一个查找条，按焦点换源（省控件、行为一致，但替换行要按场景禁用）；(b) 控制台单独的查找条（互不干扰，但两套计数器、两套历史）。我倾向 (a)。
2. **`F3` 的作用域**：查找条开着、焦点在控制台时按 `F3`，是继续查控制台（推荐），还是永远查最近编辑过的文档？IDLE 因为一个窗口一份文本，不存在这个问题；我们必须选一个。
3. **`Ctrl+G`（转到行）在控制台**：IDLE 也继承了这个绑定。我们控制台没有行号栏，折叠又让「第 N 行」不稳，我倾向不做——若你要，得先定义「行」是逻辑行还是可见行。

## 测试

- `ConsoleViewTest`：`findMatches` 在含折叠区的正文上命中数正确；`selectRange` 能把匹配滚进可见区
- `KtsIdlePanelTest`：
  - 焦点在控制台 → `Ctrl+F` → 查找条出现，计数按控制台算
  - 焦点在控制台 → `F3` → 选中下一处，编辑器的匹配不受影响
  - 焦点在控制台 → `Ctrl+H` → 替换行不展开
- 不打 `@Tag("process")`：全部在 EDT 上，不启动执行进程

## 不做

- 不做控制台正文可编辑（ADR-0019：输入在底栏）。`<<replace>>` 与 `<<goto-line>>` 因此不做，理由记在台账第 2 节对应行。
- 不做「查找历史按作用对象分开」——一套历史够用。

## Comments

**2026-12-11 双轴审查后的修正**（`code-review`，Standards + Spec 两轴）：

- 焦点只认输出本身：REPL 输入行是控制台面板的子组件，原先「descendant of console」会把「正在输入命令」误判成「在读输出」，`F3` 会去搜上面的输出。改为 `ConsoleView.holdsKeyboard(owner)`，只认输出组件。
- `Ctrl+G` 原先会静默跳转背后的编辑器，与决策 3 冲突；现在在控制台里只写状态栏「控制台没有行号，转到行只在编辑器里可用」，不动编辑器。
- `Ctrl+H` 的提示从模态对话框改为状态栏一行：规格只说「不展开替换行」，弹窗比消息本身响。
- 高亮加 `MAX_MARKS = 2000` 上限：8 MB 输出查单字符会加几十万条标记，能把 EDT 冻住；计数器仍报真实总数。
- 用例补齐：`Shift+F3` 反向、`Ctrl+F3` 用控制台选区、`Ctrl+G`/`Ctrl+H` 的拒绝行为、焦点归属、高亮上限；`settle` 提取到 `ConsoleTestSupport.kt`，两个测试类共用。
- 已知未补：折叠展开后计数器不自动重算（再按一次 `F3` 才更新），见 ADR-0047 的已知差额。
