# KTS IDLE 审计修复批（第九组）— 规格

**Status:** 已交付（2026-12-27）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）
**Decision:** [ADR-0070](../../docs/adr/0070-audit-fixes-batch-9.md)

## Problem Statement

面向 `0.2.0-rc` 的只读审查（第八组提交后）按「不存在未捕获、静默、状态卡死」核对全部 `app`/`core` 主源码，确认：

1. `ScriptEditor` 的按键动作与闭合符绑定直接 `actionMap.put(AbstractAction)`，绕过 `ui.action()`，动作体失败时日志没有动作名。
2. 控制台右键菜单（含折叠开关）、编辑器右键菜单与面板三个勾选菜单项仍是裸 `addActionListener`，同样缺动作名。
3. 转发式动作（编辑器右键剪切/复制/粘贴、智能退格回退、`runClipboardAction`、REPL 私有 `runAction`）在目标缺失时静默空操作，界面与日志都没有痕迹。
4. scratch 清理失败双层无痕：`Scratch.discard` 吞掉 `runCatching` 且忽略 `delete()` 布尔；`ScratchKeeper.discardNow` 用空回调丢弃 `DocumentIo` 结果。
5. `FindInFilesPanel.startSearch` 的 `worker().execute` 未接 `RuntimeException`，被拒后 `searching` 永真、按钮停在「取消」、状态停在「正在搜索…」。
6. `ProcessSession` 的 `onExit` 回调在 `thenAccept` 里直接调用 `onChildExit`，处理器自身抛出会被 `CompletableFuture` 静默吞掉。

## Solution

按 ADR-0070 的决定 1–6 逐项修复并补回归用例；不改协议字节布局、文件格式、菜单结构与既有快捷键。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-editor-key-actions.md) | `ScriptEditor`、`ScriptEditorTest` | 编辑器按键动作全部走 `ui.action()`，失败带动作名 |
| [02](./issues/02-menu-actions.md) | `ConsoleMenu`、`ScriptEditor`、`KtsIdlePanel`、`ConsoleViewTest`、`PanelMenuTest`、`ScriptEditorTest` | 右键菜单与勾选菜单项失败带标签入日志 |
| [03](./issues/03-forwarded-action-missing.md) | `ui/Actions`、`ScriptEditor`、`ui/ClipboardActions`、`ReplInput`、`ActionsTest`、`ScriptEditorTest`、`ClipboardActionsTest` | 转发动作缺失/抛错都经 `actionFailed` 留痕，不静默空操作 |
| [04](./issues/04-scratch-cleanup-trace.md) | `Scratch`、`ScratchKeeper`、`ScratchTest`、`PanelScratchCleanupTest` | scratch 删不掉或清理任务被拒有日志 |
| [05](./issues/05-find-schedule-rejection.md) | `FindInFilesPanel`、`FindInFilesPanelTest` | 搜索执行器拒绝后按钮/状态复位并留痕 |
| [06](./issues/06-exit-handler-guard.md) | `ProcessSession`、`ProcessSessionExitHandlerTest` | 退出回调自身抛错（含 Error）也写日志 |

## Out of scope / Known Issues

写入 `README.md` 已知问题第 9、10 节：`PrefsSettings.get` 读失败静默回落默认值；`ScriptNamespace` 全部 `runCatching` 属设计性 best-effort；`DocumentIo.submit` 仅接 `RuntimeException`（执行器抛 `Error` 时 `inFlight` 不回落）；`ScriptFiles.writeAtomically` 的临时文件删除与 `sweepTemps` 计数忽略失败；`ConsoleView.appendNextChunk` 中途抛错后已出队片段的剩余部分不会重排；`AppLog.install` 失败后运行期所有日志静默为空。

## 验证（2026-12-27，JDK 21）

- `./gradlew detekt :core:fastTest :app:fastTest`：通过；`:core:fastTest` 158 条（2 跳过）、`:app:fastTest` 982 条，均 0 失败。
- `./gradlew build`：通过（4m 52s）；`:core:test` 235 条（2 跳过）、`:app:test` 988 条，均 0 失败；`:core:detekt` / `:app:detekt` 通过。
- 新增用例 13 条，全部通过：`ScriptEditorTest` 3 条、`ConsoleMenuActionsTest` 1 条、`PanelMenuTest` 1 条、`ActionsTest` 2 条、`ClipboardActionsTest` 1 条、`ScratchTest` 1 条、`PanelScratchCleanupTest` 1 条、`FindInFilesPanelTest` 1 条、`ProcessSessionExitHandlerTest` 2 条。
