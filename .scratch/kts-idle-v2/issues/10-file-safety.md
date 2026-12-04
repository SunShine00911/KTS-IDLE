# 10: 文件安全：外部修改、原子保存与最近文件

**What to build:** 文件不再被静默覆盖。切回标签或窗口获焦时发现磁盘被外部改过就提示；保存走「临时文件 + 原子改名」；保存前发现磁盘已变则问覆盖/放弃/另存；`Save Copy As` 只写副本；`Recent Files` 列出最近 10 个可点击路径。

**Blocked by:** 09（需要标签作为文件绑定的载体）

**Status:** ready-for-agent

## 任务

- [ ] `ScriptFiles` 增加：
  - `stamp(file): FileStamp`（`lastModified` + `size`），读不到时返回 `null`；
  - `writeAtomically(file, source)`：同目录 `file.name + ".tmp-" + 随机后缀` → 写入 → `Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING)`；`AtomicMoveNotSupportedException` 时退回普通写入并通过返回值告知「未能原子保存」；任何失败都要删掉临时文件。
  - `writeCopy(file, source)`：`Save Copy As`，不碰绑定。
- [ ] `EditorTab` 记录 `lastKnown: FileStamp?`（保存、加载、用户选「保留当前内容」时更新）。
- [ ] 外部修改检测：`JTabbedPane` 的 `ChangeListener` 切到某标签时、以及主窗口 `WindowFocusListener.windowGainedFocus` 时，对当前标签比较 `stamp` 与 `lastKnown`；不同则弹「文件已在外部修改」：重新加载（丢弃编辑器内容，`savedText` 与 `lastKnown` 一起更新）/ 保留当前内容（只更新 `lastKnown`，`savedText` 不动）。只对已保存标签做。
- [ ] 保存前检查：`stamp != lastKnown` 时问「覆盖 / 放弃（放弃本次保存）/ 另存为」。`stamp == null`（文件被删）时给「另存为 / 放弃」，不要静默重建文件。
- [ ] `saveScriptTo` 成功后把新路径写入 `Recent Files`；`loadScript` 同样。
- [ ] `RecentFiles`（`:app`，`Preferences` 存储，最多 10 条，去重、最新的在前）：`Menu > File > Recent Files` 子菜单；条目被点击时文件不存在则提示「文件已不存在」并把它移除，不静默失败。
- [ ] `Save Copy As…` 菜单项（`Ctrl+Shift+S` 之外另设，例如 `Ctrl+Alt+S`）：写副本、提示「已复制到 X」、当前标签的 `file` 与 `lastKnown` **不变**。
- [ ] 保存失败（不可写、磁盘满、路径无效）弹对话框说明原因；状态栏不显示「已保存」。`ScriptFiles.writeAtomically` 的失败不能被吞。

## 验收（对应 S6）

- [ ] 打开 `a.kts`，用外部编辑器改它的内容并保存，切回 KTS IDLE 的标签：出现「文件已在外部修改」；选「重新加载」后编辑器是外部内容。
- [ ] 同一场景选「保留当前内容」：编辑器内容不变；再次切走切回不再弹窗。
- [ ] 编辑器里有未保存改动，磁盘同时被外部改过，按保存：出现「覆盖 / 放弃 / 另存为」；选「另存为」后原文件不变、新文件有当前内容。
- [ ] 保存过程中目标文件被设为只读：出现说明原因的错误对话框，原文件保持旧内容（临时文件不残留）。
- [ ] 保存后立刻断电式检查可省——改为断言目录里没有遗留 `.tmp-*` 文件。
- [ ] `Save Copy As` 到 `b.kts`：`b.kts` 内容是当前文本；再编辑并保存，写入的仍是原来的 `a.kts`。
- [ ] 连续打开 12 个文件后，`Recent Files` 只有 10 条且最新的在最前；删掉其中一个文件再点它，提示文件不存在并从列表移除。

## Notes

- **比较用 `(lastModified, size)` 不用内容 hash**：hash 每次获焦都要读整个文件，脚本通常很小但目录在网络盘上时会卡界面。已知代价是「同毫秒内改回同样大小」检测不到——概率极低，且不影响正确性（用户仍可手动重新加载）。
- 原子改名在 Windows 上对「被其他进程打开」的目标会失败；捕获 `IOException` 后**不要**自动退回普通写入，先弹「无法保存」比静默写坏更安全。退回普通写入只用于「文件系统不支持原子改名」这一种情况。
- 重新加载是破坏性操作，若标签当时是脏的，要先单独确认一次（「有未保存的修改，重新加载会丢弃」），不要复用外部修改对话框的三选一。
- `Recent Files` 的路径按 `File.absolutePath` 去重；不要用 `toRealPath`（文件可能已删除）。
- 这条工单不动控制台与执行核心；`stamp`、`writeAtomically` 都可以在无头测试里直接断言。
