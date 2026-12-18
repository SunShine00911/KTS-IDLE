# 03: 写路径搬离 EDT（保存 / 另存 / 副本 / 控制台 / 转存 / scratch）

**Status:** done（2026-12-18）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../../docs/adr/0058-file-io-off-the-edt.md) 决定 2、3、6

## What to build

把面板里所有 `ScriptFiles.writeAtomically`、`Scratch.write`、`Scratch.discard` 调用移到 `DocumentIo`，按快照与请求号在 EDT 提交。新增状态栏中间态文案 `panel.saving`。

## 要做的

1. 文案表两份加 `panel.saving=正在保存 {0}…` / `Saving {0}…`（与工单 02 的 `panel.opening` 同批保证键集相等）。
2. `writeTo(tab, target, encoding = tab.encoding, onDone: (WriteResult) -> Unit)`：
   - EDT 上：`confirmOverwrite`（含其 SAVE_AS 分支，续接）、`confirmReplace`、`trimTrailingWhitespace`、截文本、算 `diskText`（末尾无 `\n` 则补），记录 `tab.nextRequest()` 与快照；状态栏 `panel.saving`（`target.name`）；提交后台。
   - 后台：`ScriptFiles.writeAtomically(target, diskText, eol, encoding, labels)`，成功同时取 `ScriptFiles.stamp(target)` 一起回传；失败回传异常。
   - 回 EDT：只提交最新请求号的结果。成功且为最新：若缓冲区仍等于截取的原始文本则 `ensureTrailingNewline()`；`tab.file = target`、`tab.encoding = encoding`、`tab.savedText = snapshot.diskText`、`tab.lastKnown = 回传的 stamp`、`refreshTabTitles`、`notifyTitle`、`statusLabel = wrote(...)`、`recentFiles.remember`、`refreshRecentMenu`、仅在重新绑定时 `runArguments.remember` / `standardInput.remember`、`controller.prepare(target.absolutePath)`、`onDone(WRITTEN)`。失败且为最新：`reportWriteFailure(...)`、不改绑定与 `savedText`、`onDone(CANCELLED)`。过期完成：不碰界面、不调 `onDone`（或调一个不影响后续的结论——以不触发后续动作为准，并在 KDoc 写明）。
   - `onDone` 在 EDT 调用；`direct` 执行器下内联，既有 `writeTo` 调用方因此保持同步可断言。
3. `saveDocument` / `saveDocumentAs` 改为续接（`onDone: (WriteResult) -> Unit`），`chooseSaveTarget` 仍在 EDT 先问；`saveScript()` 保留 `Boolean` 返回（保存被接受即为 true，`direct` 下是最终结果）。
4. `saveCopyAs`：询问与替换确认后在后台写；完成回 EDT 更新 `statusLabel = wrote`、`recentFiles.remember`；失败 `reportWriteFailure`；中间态 `panel.saving`。`saveConsoleAs` 同形（`console.fullText()` 在 EDT 截取快照）。
5. `runScratch(tab, onDone: (File?) -> Unit)`：`scratchProvider` 的调用移到 `kts-io`；成功回 EDT 才设 `tab.scratchPath`、首次 `scratchNoticeShown` 通知、回传 target；失败回 EDT `reportNotice(panel.scratchWriteFailed)` 后回传 null（调用方走原「回退问另存为」）。状态栏用 `panel.saving` 显示目标名（`Scratch.FILE_NAME` 或实际文件名）。
6. `discardScratch(tab)`：`isBusy` 仍在 EDT 判断；`tab.scratchPath?.let { path -> documentIo.submit({ Scratch.discard(path) }, ...) }`，不再在 EDT 删除。保证与 scratch 写同队列顺序。
7. `convertToUtf8` 改为在 `writeTo` 完成回调里设置 `panel.convertedUtf8` / 保持既有文案行为。

## 用例（可控执行器）

- 慢写：保存调用返回后状态栏是「正在保存 …」，标签仍脏，磁盘未变；推进执行器后才落盘并变干净。
- 写入期间继续编辑：完成后 `savedText` 是快照，编辑器保留新输入且仍脏；写入期间编辑后不会对当前文本强加末尾换行。
- 连续两次保存：旧完成不提交界面状态，最终绑定 / 状态以最新请求为准；磁盘按 FIFO 写完两次。
- 写失败（只读目录 / 锁定目标）：状态栏与错误弹窗同现有文案，`tab.file` / `savedText` / dirty 状态不变。
- 写成功后才调 `controller.prepare`；`direct` 下既有 `PanelFilesTest` 全部原样通过。
- `saveCopyAs`、`saveConsoleAs`、`runScratch`（成功与失败回退）、`discardScratch`（忙时不删）、`convertToUtf8` 各一条异步用例。
- 编码编不出（`UnencodableException`）仍在后台抛出、回 EDT 走既有失败路径，不产生临时文件。

## 验收

`./gradlew detekt :app:fastTest` 通过；`PanelFilesTest`、`ScratchTest` 既有断言不变全绿；新用例覆盖上列竞态。
