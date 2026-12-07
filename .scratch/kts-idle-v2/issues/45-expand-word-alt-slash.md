# 45: Alt+/ 展开词（不是补全）

**What to build:** 把光标前的词换成缓冲区里已经出现过的同前缀词，每按一次换下一个，转一圈回到原来那个。

**Blocked by:** —

**Status:** done

## 现象

长脚本里同一个名字要打十几遍（`diagnostics`、`builder`、`readText`）。没有补全，也没有任何一个「把刚才写过的再吐一次」的键。

IDLE 有 `autoexpand.py`（60 行）：取光标前的词前缀，在缓冲区里找同前缀、且前缀之后还有别的字符的词，先向前、再向后，每次换下一个，绕一圈响铃。

## 决策

**这不是补全，所以不受 ADR-0007 约束。** 补全要类型信息、要弹窗、要打断输入；展开词三样都没有——只做字符串前缀匹配、只按键循环、只替换已经打完的前缀。ADR-0007 否决的是前者（见 ADR-0040）。

**候选集包含原前缀本身，放在最后**，所以转一圈能回到「什么都没展开」。这是从 IDLE 抄的：没有这一步，循环就没有出口。

**不打铃。** 一圈的边界靠「回到原词」提示，够了；响铃在无头测试里也测不了。

**状态在「光标偏移 + 当前行文本」都没变时才有效**，与 IDLE 相同。改别的行不会打断循环，改本行或移动光标会——因为候选集的前提就是那两样。

**只认 `[A-Za-z0-9_]`**（IDLE 的 `wordchars`）。不认 `$`、不认 Unicode 标识符：Kotlin 允许后者，但把它算进来会让「向前找词」在中文注释里咬出整段。

## 任务

- [ ] 新增 `app/src/main/kotlin/ktsidle/app/editor/WordExpander.kt`：`expand(text, caret, previous: Cycle?): Expansion?`，`Cycle(words, index, caret, line)`，`Expansion(from, to, word, next)`。
- [ ] `ScriptEditor.expandWord(): Boolean`：`select(from, to)` → `replaceSelection(word)` → 放好光标 → 记住 `next`。
- [ ] 绑 `Alt+/`（`VK_SLASH + ALT_DOWN_MASK`），并在「编辑」菜单加入口（`展开词`），快捷键由菜单读出（`shortcutEntries()` 因此自动收录）。
- [ ] 无候选时返回 false 且不修改文档；`Cycle` 置空。

## 验收

- [ ] `WordExpanderTest`：`"counter count"` 光标在行尾 → 第一个候选是 `counter`，第二个是 `count`（原前缀本身）。
- [ ] `WordExpanderTest`：前缀为空（光标前是空格或行首）→ null。
- [ ] `WordExpanderTest`：候选为空（全文只有一个 `pri`）→ null。
- [ ] `WordExpanderTest`：候选按「向前由近及远、再向后」排序，重复词只出现一次。
- [ ] `WordExpanderTest`：带 `previous` 且光标与行都没变时，接着上次的 index 走；光标变了则重新算。
- [ ] `ScriptEditorTest`：输入 `pri` 后连按两次 Alt+/，文本变成 `print`，再按一次回到 `pri`，且三步都只替换前缀、不动后面的内容。
- [ ] `ScriptEditorTest`：一次展开是一步撤销。
- [ ] `MenuBarTest`：`Alt+/` 出现在快捷键表里。

## Comments

实现与验收完成（2026-12-07，ADR-0040）。`WordExpander` 纯函数，状态由调用方持有；`ScriptEditor.expandWord()` 负责应用、放光标、记住 `Cycle`。

**不能走 `replaceSelection`。** 实测（JDK 21）：把 3 个字符换成 5 个字符时 `replaceSelection` 会产生 **remove + insert 两条**撤销记录，撤销一次只回退一半（`"counter "`）。空替换才是一条（退格能用它，见工单 43）。这里改走 `applyTextEdit` 的整文替换，一次 Alt+/ 一步撤销。

**只认 ASCII 词字符**，与 `\w` 和 IDLE 的 `wordchars` 一致。用 `Char.isLetterOrDigit` 会把一整段中文当成一个词，展开时走进注释中间。

**光标偏移与行文本同时匹配才算续上次的循环**（IDLE 的判定）。实测覆盖了「光标一移就重算」：`"counter counter"` 光标停在词中间时，前后都没有别的同前缀词，于是返回 null 而不是接着上次的 index。
