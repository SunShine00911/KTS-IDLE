# 34: 文件被外部删除时给出提示

**What to build:** 切标签/窗口获焦时的外部修改检测，在文件**已不存在**时不再静默返回，而是三选一：关闭标签 / 另存为 / 保留内容。

**Blocked by:** —

**Status:** done

## 现象

`checkExternalChange` 里 `val now = ScriptFiles.stamp(file) ?: return`——文件被删或改名后什么也不发生。用户继续编辑、按 Ctrl+S，`writeAtomically` 会把文件**静默重建**成当前缓冲区。

保存那一刻其实有兜底（`confirmOverwrite` 的 `deleted` 分支会问「已不存在，是否另存为」），但发现阶段没有任何反馈。

## 决策

对齐 IDLE 的 `deleted_file_event`（`editorlib/editor.py:1147-1166`）三选一。不新增对话框类型：复用「另存为」流程与标签关闭流程。

## 任务

- [ ] `checkExternalChange`：`stamp == null` 且 `lastKnown != null` → `fileDeletedPrompt(tab)`。
- [ ] 新增注入点 `fileDeletedPrompt: (EditorTab) -> DeletedChoice`，默认用 `JOptionPane.showOptionDialog`，三项：关闭 / 另存为 / 保留。
- [ ] 三个分支：关闭 → `closeTab(tab)`（脏则照常询问保存）；另存为 → 先 `select(tab)` 再 `saveDocumentAs(tab)`；保留 → `tab.lastKnown = null`，不再重复提示。
- [ ] 提示只针对当前标签；其它标签在切换到时各自检测（现有行为）。

## 验收

- [ ] `KtsIdlePanelTest`：删掉文件 → `checkExternalChanges()` → `fileDeletedPrompt` 收到该标签；选「保留」→ 标签还在、内容不变、再触发一次不再询问。
- [ ] `KtsIdlePanelTest`：选「关闭」→ 标签数减一（干净文档不弹保存）。
- [ ] 既有外部修改用例全绿（`stamp == null` 的分支不再与「文件未变」混在一起）。

## 不做

- 不做「文件被替换成不同 inode」的检测：mtime + size 已经能覆盖真实场景（ADR-0025 的理由不变）。
- 不做自动重新加载：删掉的文件重新加载只会失败。

## Comments

实现与验收完成（2026-12-07）。`checkExternalChange` 在 `stamp == null` 且 `lastKnown != null` 时走 `fileDeletedPrompt`（关闭 / 另存为 / 保留）。

保留分支把 `lastKnown` 置空：删除已被告知过一次，重复弹窗比不再提示更烦；此后保存会落到 `confirmOverwrite` 的 deleted 分支（「已不存在，是否另存为」），重新建文件不会悄悄发生。
