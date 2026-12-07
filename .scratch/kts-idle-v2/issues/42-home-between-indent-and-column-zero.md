# 42: Home 键在缩进处与行首之间切换

**What to build:** 按 Home 落到本行第一个非空白字符；已经在那个位置再按一次才回第 0 列。Shift+Home 按同一规则扩展选区，锚点不动。

**Blocked by:** —

**Status:** done

## 现象

`ScriptEditor.bindKeys()` 没有绑 Home，走 Swing 默认 = 跳到第 0 列（`ScriptEditor.kt:662` 起的绑定表里只有 Enter、Tab、Shift+Tab、`}`/`)`/`]`）。

缩进两级的一行（8 个空格）上按 Home，光标落在缩进**左边**；接着打字就把这行的缩进顶开了。要改缩进里第一个词，只能再按右方向键 8 次，或者拿鼠标点。

IDLE 的 `home_callback`（`editor.py:341-382`）在「首个非空白字符」与「第 0 列」之间**切换**：第一次落到缩进右边，第二次才是行首。

## 决策

- 只接管 `VK_HOME`（无修饰）与 `VK_HOME + SHIFT`。**Ctrl+Home 不碰**：那是文档开头，Swing 的默认绑定是对的，IDLE 也把 Ctrl+Home 交回 Tk（`editor.py:341-344` 显式 `return None`）。
- 判据用**偏移量**比较而不是列号：`caret == 首个非空白字符的偏移` 才算「已经在缩进处」。这样光标停在缩进中间（第 3 列）时按 Home 是往右走到首个非空白，与 IDLE 的 `lineat != insertpt` 同义。
- 空白行：首个非空白字符 = 行尾，于是「光标在行尾 → 回行首」。行尾的空白**不删**——这是光标动作，不是格式命令。
- 纯逻辑放 `CaretMotion.homeTarget(text, caret)`，返回目标偏移；编辑器只负责移动光标。

## 任务

- [ ] 新增 `app/src/main/kotlin/ktsidle/app/editor/CaretMotion.kt`，`homeTarget(text, caret): Int`。
- [ ] `ScriptEditor.bindKeys()` 绑 `ktsidle.home` 与 `ktsidle.homeExtend`。
- [ ] 扩展选区时用「先把光标放到锚点、再 `moveCaretPosition(目标)`」，保住方向；不在扩展时用 `setCaretPosition` 清掉选区。
- [ ] 目标位置滚动进视野。

## 验收

- [ ] `CaretMotionTest`：`"        val x"` 光标在行尾 → `homeTarget` 是 8；光标在 8 → 0；光标在 3（缩进中间）→ 8。
- [ ] `CaretMotionTest`：空白行 `"        \nnext"` 光标在 8 → 0；行尾之后的一行不受影响。
- [ ] `ScriptEditorTest`：连按两次 Home 得到「首个非空白 → 行首」，文本一字未变。
- [ ] `ScriptEditorTest`：Shift+Home 从行尾扩展选中缩进后的内容，`selectedText()` 不含前导空格；选区反向时（dot 在左）再按 Shift+Home 是往回缩而不是跳边。
- [ ] `ScriptEditorTest`：Ctrl+Home 仍然到文档开头（证明没顺手接管）。

## 不做

- 不做「Home 落到行首时顺手删行尾空格」：那是 `trimTrailingWhitespace`（保存时那一条）的活。
- 不做 IDLE 那条「Shell 输入行落到提示符之后」：我们的 REPL 输入是独立的输入框，不在编辑器里。

## Comments

实现与验收完成（2026-12-07，ADR-0040）。`CaretMotion.homeTarget` 做纯计算，编辑器只移动光标；绑 `VK_HOME` 与 `VK_HOME+SHIFT`，`Ctrl+Home` 没碰。

**Shift 的方向问题**：先把光标放回锚点、再 `moveCaretPosition(目标)`，`mark` 留在锚点上，选区方向自然正确。若改成「算起点终点再两次 `setCaretPosition`」，方向会丢，下一次 Shift+Home 会跳错边——这条是写代码时最想省、但省了就不对的一步。

**第一版测试有两处算错偏移**：`"        val x = 1\n"` 的长度是 18 不是 20，光标「在行尾」实际落在末尾那个空行上，于是 Home 正确地什么都不做，测试却期望它跳到 8。顺带确认了一个真实行为：以换行结尾的文档，光标可以停在最后一个空行上，那里 Home 不动是对的。
