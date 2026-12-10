# 07: 编辑器里 Esc 什么都不做，取消选区只能点别处

**What to build:** 编辑器有选区时按 `Esc`，取消选区，光标留在原处。

**Status:** done（2026-12-10，`ScriptEditorTest` 绿）
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 只取消选区**，不做通用「取消当前动作」。「谁先拿到 Esc」是键位分层的规则（全局 / 面板），该跟设置对话框（已记 `延后`）一起做，不在这单里临时发明。

## 现象

选中几行，按 `Esc`。什么都不发生。

IDLE 里同一个动作是 `remove-selection`，默认键就是 `Escape`。

## 证据

IDLE：`config-keys.def:34`（另在 `:94`、`:154`、`:214`、`:254` 的其它键位方案里重复）——`remove-selection=<Key-Escape>`。

我们：**没有**。

- `JTextPane` 的默认输入表里没有 Esc。实测（JDK 21.0.13.1，`WHEN_FOCUSED` 整条父链遍历）：

  ```
  total ESC bindings: 0
  ```

- 编辑器 `bindKeys()`（`ScriptEditor.kt:815-870`）绑了 `Enter` / `Tab` / `Shift+Tab` / 三种闭括号 / `Home` / `Backspace`，没有 Esc。
- 全项目里绑 Esc 的只有三处，都在自己的控件上：`FindBar.kt:114`（关查找条）、`FindInFilesWindow.kt:219`（关窗口）、`ReplInput.kt:99`（结束输入）。

所以焦点在编辑器时，`Esc` 落到默认输入表 → 没有映射 → 无动作。

台账第 148 行原判 `对齐`，理由写的是「Swing 默认」——**这个前提是错的**，Swing 从来没绑过 Esc。

## 要做的

- `bindKeys()` 里加一条：`VK_ESCAPE` → `"ktsidle.clear-selection"`，动作体把 `selectionStart` / `selectionEnd` 都设成 `caretPosition`。
- **不改光标位置**。IDLE 的 `remove_selection` 只是去掉 `sel` 标签，`insert` 标记不动；这里同样让光标停在原处，而不是跳到选区起点——跳起点会让「选中一段、看清了、按 Esc、继续打字」落到错误位置。

## Q1（需要你定）：Esc 只管选区，还是做成通用「取消」

- (a) **只取消选区**（推荐）：一个键一个动作，与 IDLE 一致。编辑器里的 Esc 现在是空的，没有冲突可言。
- (b) 做成「取消当前动作」的总出口：先清选区，没有选区就关查找条 / 取消正在拖拽的多选区 / 退出补全弹窗。更像现代编辑器，但要先定义「什么算当前动作」，且我们这个键位表还没有分层（全局 / 面板）的概念。

我倾向 (a)。(b) 需要一个「谁先拿到 Esc」的路由规则，那是键位分层的事，跟设置对话框（已记 `延后`）该一起做。

## 测试

- `ScriptEditorTest`：
  - 选中第 2–4 行 → 按 `Esc` → `selectionStart == selectionEnd`，且等于按键前的 `caretPosition`。
  - 没有选区时按 `Esc` → 无副作用（光标不动、不报错、文档不脏）。

  落地时删掉了原计划的第三条「只读文档上按 Esc 照样能清选区」：编辑器没有只读态（`ScriptEditor.kt:74` 的 `isEditable = false` 是块头上那条 `contextStrip`），这条断言没有可测的对象。选中区是用 `Shift+Home` 造的，不是 `Shift+End`——无窗口的 EDT 上 `EndLineAction` 算不出行尾，`moveCaretPosition` 收 `-1`。
- `MenuBarTest` 不涉及（不是菜单项）。
- `--acceptance`：不开。

## 不做

- 不在控制台里绑 Esc 清选区（控制台的 Esc 归「结束输入」，`ReplInput.kt:99` 已经占了）。
- 不做「Esc 连按两次关窗口」这类习惯。
