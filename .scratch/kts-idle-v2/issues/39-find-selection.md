# 39: 用选中的文本查找（Ctrl+F3）

**What to build:** 选中一个词按 `Ctrl+F3`，直接以它为查询往下找一处，不必复制到查找框里。

**Blocked by:** —

**Status:** done

## 现象

查找框只能手打查询。要看「这个词在别处还有没有」，得先 `Ctrl+C`、`Ctrl+F`、`Ctrl+V`——三个动作换一次「下一个」。

IDLE 的 `<<find-selection>>` 绑在 `Ctrl+F3`（`config.py:674`），把选区塞进查找框并搜下一处。

## 决策

行为对齐 IDLE，落点在面板（查找的所有判断都在面板，`FindBar` 只管收输入）：

- 有选区 → 写进查询框、打开查找条（保持替换行当前可见性）、重新统计、跳到下一处；
- 没选区 → 状态栏提示「先选中要查找的文本」，不动查找条；
- 选区跨行 → 同样提示：单行查询框装不下多行文本，硬塞会把换行吃掉，让用户以为找的是两段拼起来的串。

## 任务

- [ ] `FindBar.replacingVisible(): Boolean`（只读），`findSelection()` 用它决定替换行是否保留。
- [ ] `KtsIdlePanel.findSelection()`：读 `currentTab().editor.selectedText()`，空白 → `reportNotice`；否则 `findBar.setQuery(text)` → `showFind(findBar.replacingVisible())` → `findNext(forward = true)`（`showFind` 已经统计过，`findNext` 从光标位置续上）。
- [ ] 菜单：编辑 → 「查找选中文本」`Ctrl+F3`，放在「查找上一个」后面。
- [ ] 快捷键对话框自动带上它（从菜单读，`Shortcuts.kt`）。

## 验收

- [ ] `KtsIdlePanelTest`：文本 `alpha beta alpha`，选中第一处 → `findSelection()` → 查询框是 `alpha`、查找条可见、选区落在第二处。
- [ ] `KtsIdlePanelTest`：无选区 → 查询框不变、`reportNotice` 收到提示、查找条仍隐藏。
- [ ] `MenuBarTest`：编辑菜单里有这一项且加速键是 `Ctrl+F3`。

## 不做

- 不做「双击选词自动填充查找框」：那会改变编辑器的鼠标语义，且与 `Ctrl+F3` 重复。
- 不把选区写进查找历史：历史是「我搜过什么」，不是「我选中过什么」。

## Comments

实现与验收完成（2026-12-07）。`findSelection()` 在面板里：写查询框、按当前替换行可见性重开查找条、重新统计、跳到下一处。

**故意没走 `showFind()`**：那个方法会把焦点放进查询框，而按 Ctrl+F3 的人刚在编辑器里选完词，焦点被抢走意味着下一次击键进的是输入框。

跨行选区单独给提示而不是截断或转义：单行框里的换行只能被丢掉或换成别的字符，两种结果都是「搜了一个你没选的串」。
