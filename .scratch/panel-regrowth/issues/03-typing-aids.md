# 03: 把补全与调用提示的接线搬进 TypingAids

**Status:** ready-for-agent（已交付 2026-12-27）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0067](../../../docs/adr/0067-panel-growth-goes-to-collaborators.md) 决定 3（`TypingAids`）、决定 5

## 结果

- 新增 `app/src/main/kotlin/ktsidle/app/TypingAids.kt`（117 行，含文档）：`replCompletion` / `replCallTip` 两个 `lazy`、`replAidsReady` 与 `attach`（原 `attachTypingAids`）/ `enableRepl`（原 init 三行）/ `completionFor` / `callTipFor` / `activeCompletion` / `activeCallTip` / `focusIsInRepl` / `closeCompletions` / `closeCallTips` / `closeTypingAids` 以及 REPL 可见性判断全部搬走；`canRequest`、`complete`、`callTip` 以 lambda 注入（面板里包 `runOnEdt`）。
- 面板删掉 9 个方法与 3 个字段，保留六个可见性测试接缝并转调 `typing.*`，`completionAction` / `callTipAction` 改用 `typing.activeCompletion()` / `typing.activeCallTip()`，`addTab` 与三处关闭调用点改为 `typing.attach(tab)` / `typing.closeTypingAids()`。
- 面板 2,415 → 2,356 行。`./gradlew detekt :core:fastTest :app:fastTest` 绿，`:core` 156 / 2 skipped、`:app` 951 / 0 failures，与基线一致；测试文件未改。


## What to build

`KtsIdlePanel` 里补全与调用提示的构造/关闭一簇（REPL 侧两个 `lazy` + 一个就绪标志、`attachTypingAids` 与 8 个私有方法，约 60 行）搬进 `TypingAids`（落 `app/src/main/kotlin/ktsidle/app/TypingAids.kt`）。每个标签自己的 aids 仍归 `TabSet`（`tabSet.attachAids` / `completionOf` / `callTipOf` / `closeAids` 不动）；面板保留六个可见性测试接缝与动作侧的入口，函数体转调。

## 现象

- 字段：`replCompletion by lazy { completionFor(replInput.textComponent()) }`（KtsIdlePanel.kt:177）、`replCallTip by lazy { ... }`（:178）、`replAidsReady`（:179）。
- 方法：`attachTypingAids(tab)`（:427）、`completionFor`（:439）、`callTipFor`（:453）、`activeCompletion`（:463）、`activeCallTip`（:466）、`focusIsInRepl`（:469）、`closeCompletions`（:474）、`closeCallTips`（:479）、`closeTypingAids`（:485）。
- 调用点：`addTab()` 末尾 `attachTypingAids(tab)`（:426）；`init` 里 `replInput.onCompleteRequested = { replCompletion.forceOpen() }`、`onCallTipRequested`、`replAidsReady = true`（:389–391）；`closeTypingAids()` 三处（:364 构造装配、:696 退出流程、:2816 `setRunning`）；`activeCompletion()` / `activeCallTip()` 用于 `completeAction` / `callTipAction` 的 body（:2154、:2159）。
- 依赖的窗口状态：`controller.sessionState`、`controller.isBusy`、`controller.complete`、`controller.callTip`、`labels`、`replInput`、`tabSet`、`currentTab()`、`runOnEdt`。

## 要做的

- 新增 `app/src/main/kotlin/ktsidle/app/TypingAids.kt`，不持有 `KtsIdlePanel`。建议构造：

```kotlin
internal class TypingAids(
    private val replInput: ReplInput,
    private val tabSet: TabSet,
    private val currentTab: () -> EditorTab,
    private val canRequest: () -> Boolean,                 // controller.sessionState == Ready && !controller.isBusy
    private val complete: (String, (List<String>) -> Unit) -> Unit, // controller.complete + runOnEdt 包装
    private val callTip: (String, (String?) -> Unit) -> Unit,       // controller.callTip + runOnEdt 包装
    private val labels: AppText
)
```

- 方法（语义逐行照搬）：
  - `attach(tab: EditorTab)`＝原 `attachTypingAids`：用 `completionFor(tab.editor.textComponent()) { start, length, replacement -> tab.editor.replaceCompletion(start, length, replacement) }` 与 `callTipFor(...)` 构造，`tabSet.attachAids(tab, completion, callTip)`，挂 `tab.editor.onCompleteRequested` / `onCallTipRequested`。
  - `enableRepl()`＝原 `init` 里 389–391 三行（挂 `replInput` 两个回调、置 `replAidsReady = true`），替换面板 `init` 的对应行。
  - `activeCompletion(): CompletionController?` / `activeCallTip(): CallTipController?`：REPL 就绪且焦点在 REPL 时给 REPL 的那对，否则给 `tabSet` 当前标签的那对；`focusIsInRepl()` 跟着搬走（判据仍是 `focusOwner` 是 `replInput` 的后代）。
  - `closeCompletions()` / `closeCallTips()` / `closeTypingAids()`：`tabSet.closeAids()` 与 REPL 那对的关闭、以及两者互相关（`onOpen` 互斥）保持原样。
- 面板保留并转调：`completionVisible()`、`completionShown()`、`callTipVisible()`、`callTipShown()`、`replCompletionVisible()`、`replCallTipVisible()` 六个 `internal` 测试接缝（后两个的「REPL aids 已就绪」判断也走控制器，不要在面板另存一份标志）；`completeAction` / `callTipAction` 的 body 改调 `typing.activeCompletion()` / `typing.activeCallTip()`；`addTab()` 改调 `typing.attach(tab)`；三处 `closeTypingAids()` 改调 `typing.closeTypingAids()`。
- `completionFor` / `callTipFor` 的 `onOpen = ::closeCallTips` / `::closeCompletions` 互斥关系与 `canRequest` 判据不变；`completionFor` 的可选 `replaceRange` 参数保留（REPL 侧不传）。

## 不做

- 不动 `CompletionController`、`CallTipController`、`CompletionView`、`CallTipView` 的算法、弹窗、撤销（`replaceCompletion` / `RangeEdit`）逻辑。
- 不动 `TabSet.attachAids` / `completionOf` / `callTipOf` / `closeAids` 的接口。
- 不改快捷键（补全、调用提示的触发键）与任何文案。
- 不新增用例；`CompletionControllerTest`、`CallTipControllerTest`、`PanelViewTest`、`PanelMenuTest`、`PanelSessionTest` 是守门人。

## 验收

`./gradlew detekt :app:fastTest` 通过，用例数与基线一致；`KtsIdlePanel` 不再声明 `replCompletion` / `replCallTip` / `replAidsReady` 与上述九个方法（或只剩一行转调）；六个可见性测试接缝签名不变。测试文件一行不改（若确实需要改，只允许改 import，并在结果里列出）。
