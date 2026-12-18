# 04: 动作续接与延迟关闭（F5 / 检查 / 新建 / 关闭 / 退出 / 关窗）

**Status:** done（2026-12-18）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../../docs/adr/0058-file-io-off-the-edt.md) 决定 1、4

## What to build

把「先保存、再继续」的所有动作改成保存完成回调里的续接；窗口关闭入口支持延迟 `dispose()`。

## 要做的

1. `KtsIdlePanel` 新增 `var onCloseReady: () -> Unit = {}`（或等价命名）与内部挂起关闭标记：`confirmQuit()` 需要保存时先返回 `false`，保存成功且关闭流程走完后调用 `onCloseReady`；取消、保存失败或关闭流程被后续取消时清掉标记且不回调。
2. `IdleFrame` 关窗监听改成：`if (panel.confirmQuit()) dispose()`，否则在面板回调 `onCloseReady` 时执行 `dispose()`；`confirmQuit()` 显式取消（用户点「取消」）时不注册回调。清理逻辑（`discardScratch` 等）位置不变。
3. `confirmCloseAll` 改成逐标签续接：按原顺序（倒序）处理脏标签，每次 `SAVE` 等保存完成再处理下一个；全部通过后清理 scratch 并返回/回调「可关闭」。`direct` 下仍同步走完。
4. `closeTab(tab)` / `closeCurrentTab()`：脏标签选 `SAVE` 时等保存完成后再执行 `forget` 等收尾；`direct` 下返回值与现有用例完全一致；真实异步下返回 `false` 表示「尚未关闭」，完成后再关。
5. `newScript()`：占位 / 已有未命名脏标签的「先保存再新建」改为保存成功后继续；取消或失败停在原文档。
6. `documentForRun(actionLabel, onReady: (tab: EditorTab, target: File) -> Unit)`（或等价）：
   - 已绑定且不脏 → 立即 `onReady`（保持同步）。
   - 已绑定且脏 → 保存完成后成功才 `onReady`；取消 / 失败不运行。
   - 未命名 → `runScratch` 成功后回 EDT `onReady(tab, scratchPath)`；scratch 失败回退 `saveDocumentAs`，成功才运行。
   - `runCurrentScript`、`checkCurrentScript`、`runWithArguments` 全部经此续接；`runWithArguments` 的参数对话框必须在保存成功之后才弹，取消对话框不改 `runArguments` / `standardInput` / 不运行。
   - 运行前在 EDT 先 `rememberSession` 再 `controller.runScript`，保持现有顺序与「保存完成后才入 kts-run 队列」。
7. `convertToUtf8()` 已完成于工单 03；本票检查其与菜单启用状态的交互不阻止异步期间再次点击（第二次以请求号守卫即可）。

## 用例

- F5 脏文档：推进执行器前 `controller` 没有任务、控制台无运行头；保存完成后才入运行队列且 `__FILE__` 路径为新绑定路径。
- 未命名 F5：scratch 写与运行顺序在可控执行器 + `FakeSession` 下可断言（用记录调用顺序的假执行器/假 session）。
- 保存失败或另存取消：F5 不运行；已绑定脏文档保持脏。
- Ctrl+F5：参数对话框在保存完成之后才出现（测试缝断言调用时机），取消不改参数记忆。
- Ctrl+F9 同样先保存再检查。
- 关闭脏标签选保存、关闭全部、退出、关窗：保存完成前标签仍在 / 窗口未 `dispose`；成功后关闭并触发 `onCloseReady`；保存失败或取消时保持打开且 `onCloseReady` 不被调用。
- 未命名脏标签上 `newScript` 等待保存完成后才新建。
- `direct` 下 `PanelDocumentsTest`、`PanelSessionTest`、`PanelFilesTest` 的 `closeTab` / `confirmCloseAll` / `confirmQuit` / `newScript` / F5 断言全部保持原样通过。

## 验收

`./gradlew detekt :app:fastTest` 通过；`PanelDocumentsTest`、`PanelSessionTest`、`MenuBarTest` 既有断言不变全绿；`IdleFrame` 编译并通过 `AcceptanceTest` 相关用例。
