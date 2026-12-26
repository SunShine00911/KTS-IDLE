# 02: 把 scratch 生命周期搬进 ScratchKeeper

**Status:** ready-for-agent（已交付 2026-12-27）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0067](../../../docs/adr/0067-panel-growth-goes-to-collaborators.md) 决定 3（`ScratchKeeper`）、决定 5

## 结果

- 新增 `app/src/main/kotlin/ktsidle/app/ScratchKeeper.kt`（159 行，含文档）：`scratchDiscards` / `scratchNoticeShown` / `scratchSequence` / `scratchPending` 四个字段与 `write` / `discard` / `releaseAll` / `drain` 四个入口搬走；`discardFile`、`heldBy`、`discardNow`、`restoreIfStill` 为私有。面板只留 `scratchProvider` 接缝（`writeScratch = { source -> scratchProvider(source) }` 现读）与构造接线。
- 面板删掉 `runScratch` / `discardScratch` / `discardScratchFile` / `drainScratchDiscards` / `scratchHeldBy` / `discardScratchNow` / `restoreIfStill` 与四个字段；`closeAll` 的「入队 + 清空 `scratchPath` + drain」收成 `releaseAll()`。面板 `controller` 显式标注 `: SessionController`，打破 `controller` ↔ `scratchKeeper` 的推断环（`onRunningChanged` 回调里调 `scratchKeeper.drain()`）。
- 面板 2,514 → 2,415 行。`./gradlew detekt :core:fastTest :app:fastTest` 绿，`:core` 156 / 2 skipped、`:app` 951 / 0 failures，与基线一致；测试文件未改。


## What to build

`KtsIdlePanel` 里无名文档的 scratch 一簇（4 个字段 + 6 个方法，约 1636–1750 行）搬进自持的 `ScratchKeeper`（落 `app/src/main/kotlin/ktsidle/app/ScratchKeeper.kt`）；`Scratch` 对象（路径、单次写入、清扫）不动。面板保留调用点与 `scratchProvider` 测试接缝，函数体改为转调。

## 现象

scratch 路径是全局共享的一条路径（ADR-0032 / 0033 / 0063），所以围绕它攒出了一整套跨调用状态，却直接躺在面板里：

- 字段：`scratchDiscards: MutableSet<File>`、`scratchNoticeShown: Boolean`、`scratchSequence: Long`、`scratchPending: Int`（KtsIdlePanel.kt:1741–1748）。
- 方法：`runScratch`（:1644）、`discardScratch`（:1697）、`discardScratchFile`（:1708）、`drainScratchDiscards`（:1721）、`scratchHeldBy`（:1733）、`discardScratchNow`（:1736）。
- 调用点：`SessionController` 的 `onRunningChanged` 回调里 `if (!running) drainScratchDiscards()`（:147）；`finishCloseTab` 里 `discardScratch(tab)`（:666）；`closeAll` 里直接 `tab.scratchPath?.let { scratchDiscards += it }; tab.scratchPath = null; drainScratchDiscards()`（:735–738）；`documentForUntitled` 里 `runScratch(tab) { scratch, source -> ... }`（:1619）。

## 要做的

- 新增 `app/src/main/kotlin/ktsidle/app/ScratchKeeper.kt`，形状参考 `FindController`：构造拿依赖，不持有 `KtsIdlePanel`。需要的东西以 lambda 注入，**每次现读**（尤其是测试接缝与可能变化的面板标志）：
  - `documentIo`、`labels`；
  - `writeScratch: (String) -> File`——由面板的 `internal var scratchProvider` 包一层 `{ source -> scratchProvider(source) }`，不要在构造时捕获其当前值；
  - `isBusy: () -> Boolean`（`controller.isBusy`）、`closeConfirmed: () -> Boolean`（面板字段）、`liveTabs: () -> List<EditorTab>`（`tabSet.all()`）；
  - `status: (String) -> Unit`、`statusNow: () -> String`；
  - `consoleNotice: (String) -> Unit`（`console.appendNotice`）、`reportNotice: (String) -> Unit`。
- 搬走四个字段与六个方法。对外的入口收敛成四个（名字可调，语义不变）：
  - `write(tab, onDone: (File?, String?) -> Unit)`＝原 `runScratch`；
  - `discard(tab)`＝原 `discardScratch`，`finishCloseTab` 改调它；
  - `releaseAll(tabs)`＝原 `closeAll` 里「把每个标签的 `scratchPath` 入队 + 清空 `tab.scratchPath` + drain」三步，面板不再直接碰 `scratchDiscards`；
  - `drain()`＝原 `drainScratchDiscards`，`onRunningChanged` 回调改调它。
- `tab.scratchPath`、`tab.scratchRequest` 仍留在 `EditorTab`（每标签状态），只是读写者变成 `ScratchKeeper`（`releaseAll` 时由它清空 `scratchPath`）。
- 失败分支里的「状态栏还是 `panel.saving` 那句才恢复成旧值」与工单 01 搬进 `SaveController` 的 `restoreIfStill` 是同一个三行判断：用注入的 `statusNow` / `status` 在 `ScratchKeeper` 内做同样判断，或把它抽成文件级 `internal` 小函数两边共用——不要从一个控制器调另一个控制器。
- `runScratch` 的完成逻辑逐行保持：请求号过期直接返回；标签已不在 `tabSet` 或 `closeConfirmed` 时只做 `discardScratchFile` 不当新运行开始；`target == null` 时恢复状态栏、报 `panel.scratchWriteFailed`、`onDone(null, null)`；成功才设 `tab.scratchPath`、首次 `console.appendNotice(panel.scratchRunNotice)`；`finally` 里 `scratchPending == 0` 时 `drain()`。顺序与回调线程（`documentIo` 回 EDT）都不变。
- `discardScratchFile` 的「忙 / 有在途写 / 有别的标签指着这条路径 → 入队，否则删」与 `drain` 的遍历规则保持原样。

## 不做

- 不动 `Scratch` 对象的文件布局、目录清扫与 `sweepLeftovers`。
- 不动 `closeTab` / `closeAll` 的关闭代际（`closeGeneration`、`closeConfirmed` 的标志归属仍在面板）、`saveTabsForClose` 的询问流程。
- 不改任何状态栏/控制台/对话框文案。
- 不新增用例；`PanelScratchCleanupTest`、`ScratchTest`、`PanelRunSnapshotTest`、`PanelDocumentsTest` 是守门人。

## 验收

`./gradlew detekt :app:fastTest` 通过，用例数与基线一致；`KtsIdlePanel` 不再声明 `scratchDiscards` / `scratchNoticeShown` / `scratchSequence` / `scratchPending` 与上述六个方法（或只剩转调的一行门面）；`scratchProvider` 仍是面板上的 `internal var` 且测试仍可改写它。测试文件一行不改（若确实需要改，只允许改 import，并在结果里列出）。
