---
status: accepted
---

# 审查修复批（审计第九组）：动作兜底全覆盖、转发缺失留痕、清理与调度失败有收尾

2026-12-27 面向 `0.2.0-rc` 的只读审查沿「未捕获的静默错误、状态卡死」复核了全部 `app`/`core` 主源码与 71 处 `catch`、全部 `runCatching`、事件线程与后台执行器边界。第八组（ADR-0069）已提交后，仍确认一批诊断缺口与三个真正的静默/状态残留边界：

1. `ScriptEditor` 的按键动作与三个闭合符绑定直接 `actionMap.put(AbstractAction)`，绕过 `ui.action()`——动作体抛异常仍有全局日志，但没有动作名，README §9 对 `action()` 覆盖面的描述与实际不符。
2. 控制台右键菜单（含折叠开关）、编辑器右键菜单与面板的三个勾选菜单项仍用裸 `addActionListener`，同样没有动作名。
3. 转发式动作（编辑器右键剪切/复制/粘贴、智能退格回退到 Swing 删除、`ui.ClipboardActions.runClipboardAction`、REPL 的私有 `runAction`）在 `actionMap` 查不到目标时静默空操作，点击后界面无变化、日志也无一行。
4. scratch 清理失败双层无痕：`Scratch.discard` 的 `runCatching` 无回调且忽略 `delete()` 的布尔结果，`ScratchKeeper.discardNow` 用空回调丢弃 `DocumentIo` 交回的结果。关标签/关窗后残留 `temp.kts` 或 `.kts-idle` 没有任何记录。
5. `FindInFilesPanel.startSearch` 的 `worker().execute { … }` 未接 `RuntimeException`：一旦与 `close()` 竞争而被拒绝，`searching` 永真，按钮停在「取消」、状态停在「正在搜索…」。
6. `ProcessSession` 的 `onExit` 回调在 `thenAccept` 里直接调用 `onChildExit`：处理器自身抛出时异常被 `CompletableFuture` 静默吞掉，恢复不启动、状态停在重启中且无日志。

本批修这六项，并把本批不修的边界写入 README 已知问题第 9、10 节。不改协议字节布局、文件格式、菜单结构和既有快捷键。

## 决定 1：编辑器按键动作统一经 `ui.action()` 绑定

- `ScriptEditor.bindKeys` 与 `bindCloser` 改用 `JComponent.bindKey(key, name, body)`：输入映射、动作映射与 ADR-0068 的 `action()` 包装一次装好，动作名沿用既有 `ktsidle.newline` / `ktsidle.indent` / `ktsidle.close}` 等键名。
- 键位、动作体与撤销语义保持不变。

## 决定 2：右键菜单与勾选菜单项走同一道动作兜底

- `ConsoleMenu.item` 改为直接用 `JMenuItem(action(label, body = body))`；折叠开关 `foldItem` 的监听改用 `addActionListener(action(label, …))`。
- `ScriptEditor.installContextMenu` 的「转到行…」改用 `JMenuItem(action(label) { onGoToLine() })`；转发项经决定 3 的调度器。
- `KtsIdlePanel.viewCheckBox` 与 `trimOnSave` 勾选项的监听改用 `action(label) { … }`，菜单文案与勾选行为不变。
- 按钮、列表、输入框上的普通 `addActionListener` 维持 ADR-0068 的边界（不做统一包装），README 措辞与这一边界对齐。

## 决定 3：转发动作缺失或失败时带标签留痕

- `ktsidle.app.ui.Actions` 新增 `dispatchAction(map: ActionMap, name: String, label: String, event: ActionEvent)`：目标动作缺失时以 `actionFailed(label, IllegalStateException("no action named '<name>'"))` 记一行并返回；目标动作抛出 `Exception` 时以同一 `label` 记录；不向外抛，保持事件线程继续。
- `ScriptEditor` 右键转发项、智能退格的默认删除回退、`ui.ClipboardActions.runClipboardAction` 与 `ReplInput` 私有 `runAction` 都改走 `dispatchAction`。编辑器 `pressKey` / `pressKeyCode` 测试缝保持原样。

## 决定 4：scratch 清理失败留痕

- `Scratch.discard` 的删除结果显式检查：文件存在却删不掉、清理目录删不掉或清理过程抛异常时，用 `AppLog.write` / `AppLog.report` 记录路径与原因；仍不弹窗、仍返回 `Unit`。
- `ScratchKeeper.discardNow` 把 `documentIo.submit` 的结果回调改为记录 `onFailure`（如执行器拒绝），上下文记为 `scratch cleanup failed`。

## 决定 5：查找在文件里的调度拒绝复位界面

- `FindInFilesPanel.startSearch` 用 `try/catch (rejected: RuntimeException)` 包住 `worker().execute { … }`：拒绝时写 `[find] search could not be scheduled: <类名>: <消息>`（经可替换的 `log` 构造参数，默认 `Log.write`），并以 `SearchOutcome(error = labels.format("files.searchFailed", …))` 调用 `finish`，让按钮回到「搜索」、状态显示失败而不是一直「正在搜索…」。
- 构造函数新增两个带默认值的内部参数：`workerFactory: () -> ExecutorService`（默认创建 `kts-find-in-files` 守护线程执行器）与 `log: (String) -> Unit`（默认 `Log.write`），供用例确定性地模拟被拒绝的执行器并观察日志。既有 `hasSearchWorker()` 语义不变。

## 决定 6：子进程退出回调的最后一道兜底

- `ProcessSession.kt` 新增 `internal fun guardExitCallback(log: (String) -> Unit, body: () -> Unit)`：以 `try/catch (Throwable)` 执行回调，失败时按 `[session] child exit handler failed: <类名>: <消息>` 记首行并附最多 12 帧栈。
- `openChild` 的 `onExit().thenAccept { … }` 改经 `guardExitCallback` 调用 `onChildExit`，保证处理器自身抛出（含 Error）也有日志，不被 `CompletableFuture` 静默吞掉。

## Consequences

- 回归用例：`ScriptEditorTest`（按键动作体抛异常带键名走 `actionFailed`、右键「转到行…」抛出被兜住、右键转发缺失留痕）、`ConsoleMenuActionsTest`（右键菜单项抛异常带标签入失败接缝）、`PanelMenuTest`（勾选菜单项抛异常带标签入失败接缝）、`ActionsTest`（`dispatchAction` 缺失/抛错都记入失败接缝）、`ClipboardActionsTest`（缺失剪贴板动作不抛且留痕）、`ScratchTest`（删不掉时 `AppLog` 有记录）、`PanelScratchCleanupTest`（清理任务被拒时 `AppLog` 有记录）、`FindInFilesPanelTest`（执行器拒绝后按钮/状态复位且日志有行）、`ProcessSessionExitHandlerTest`（退出处理抛 Error 仍写日志）。
- 不新增界面文案键，复用 `files.searchFailed`；日志格式沿用 `action '…' failed` 与 `[find]` / `[session]` 前缀。
- 明确写入 README「已知问题与局限」第 9、10 节的边界：`PrefsSettings.get` 读失败静默回落默认值；`ScriptNamespace` 全部 `runCatching` 属设计性 best-effort（补全/调用提示静默给空）；`DocumentIo.submit` 仅接 `RuntimeException`（执行器抛 `Error` 时 `inFlight` 不回落）；`ScriptFiles.writeAtomically` 的临时文件删除与 `sweepTemps` 计数忽略失败；`ConsoleView.appendNextChunk` 中途抛错后已出队片段的剩余部分不会重排；`AppLog.install` 失败后运行期所有日志静默为空（`javaw` 下只剩启动弹窗）。
- 验证（2026-12-27，JDK 21）：`./gradlew detekt :core:fastTest :app:fastTest` 通过；`./gradlew build` 通过（`:core:test` 235 条、2 跳过，`:app:test` 988 条，均 0 失败）；新增 13 条回归用例全部通过，详见 `.scratch/audit-fixes-batch-9/spec.md`。
