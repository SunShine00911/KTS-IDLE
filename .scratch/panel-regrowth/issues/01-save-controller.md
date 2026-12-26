# 01: 把保存与外部变更搬进 SaveController

**Status:** ready-for-agent（已交付 2026-12-27）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0067](../../../docs/adr/0067-panel-growth-goes-to-collaborators.md) 决定 3（`SaveController`）、决定 5

## 结果

- 新增 `app/src/main/kotlin/ktsidle/app/SaveController.kt`（507 行，含文档）：构造参数 `tabs` / `documentIo` / `currentTab` / `status` / `statusNow` / `prompts: SavePrompts` 必填，其余（`labels`、`trimOnSave`、`refreshChrome`、`rememberRecent`、`armSession`、`closeTab`、`select`、`consoleText`）带默认值；不持有 `KtsIdlePanel`。
- `saveCallbacks`、`writesInFlight` 与 `saveDocument` / `saveDocumentAs` / `writeTo` / `beginWrite` / `commitWrite` / `endWrite` / `deliverSave` / `asFailure` / `confirmOverwrite` / `confirmReplace` / `wrote` / `reportWriteFailure` / `saveCopyAs` / `saveConsoleAs` / `checkExternalChanges` / `checkExternalChange` / `nextReadRequest` / `nextWriteRequest` / `reload` / `restoreIfStill` / `applyReloaded` / `reopen` 全部落在控制器。`reopenAs` 的未命名提示与 dirty 确认留在面板，IO 与代际判定转调 `save.reopen(tab, encoding)`；`convertToUtf8` 留面板门面、复用 `save.writeTo`。
- `WriteResult`、`ExternalChangeChoice`、`DeletedChoice`、`PendingWrite`、`SaveDelivery` 迁到 `SaveController.kt`；其中 `SaveDelivery` 从 `private` 升为 `internal`（控制器方法签名要暴露它）。`SavePrompts` 接口的 8 个方法在面板用匿名对象逐条现读 `internal var` 接缝（`this@KtsIdlePanel.chooseSaveTarget(current)`），测试在构造后改写的接缝仍然生效。
- 面板保留 `saveScript` / `saveScriptTo` / `saveCopyAs` / `saveConsoleAs` / `checkExternalChanges` / `reopenAs` / `convertToUtf8` / `ioPending` 与全部 9 个接缝；`openedStatus` 的纯格式化抽成 `SaveController.kt` 的 `internal fun openStatusLine(file, loaded, labels)`，面板旧方法改为一行转调。`restoreIfStill` 面板暂时留一份给 `runScratch` 用（工单 02 再合并）。
- 面板 2,884 → 2,514 行（-370）。`./gradlew detekt :app:compileKotlin` 零报告；`./gradlew :core:fastTest :app:fastTest` 绿，用例与基线一致（`:core` 156 / 2 skipped，`:app` 951 / 0 failures）。测试文件一行未改。


## What to build

`KtsIdlePanel` 里异步保存与外部变更一簇搬进自持的 `SaveController`（落 `app/src/main/kotlin/ktsidle/app/SaveController.kt`），面板保留同名公开方法、动作与全部测试接缝，函数体改为转调。字段 `saveCallbacks`、`writesInFlight` 离开面板；顶层的 `WriteResult`、`ExternalChangeChoice`、`DeletedChoice`、`PendingWrite`、`SaveDelivery` 随簇移到 `SaveController.kt`（名字与 `internal` 级别不变，测试与 `Acceptance` 按包名引用不受影响）。

## 现象

面板里这簇有两个跨调用字段（保存续接表、在途写计数）和两条代际序列（每标签 `writeRequest` / `readRequest`），却直接读写 `statusLabel`、`recentFiles`、`tabSet`、`controller.prepare`：

- 字段：`saveCallbacks`（KtsIdlePanel.kt:190）、`writesInFlight`（:198）。
- 写路径：`saveDocument` / `saveDocumentAs` / `writeTo` / `beginWrite` / `commitWrite` / `endWrite` / `deliverSave` / `asFailure` / `confirmOverwrite` / `confirmReplace` / `wrote` / `reportWriteFailure`（:1003–1222）、`saveCopyAs` / `saveConsoleAs`（:1225–1264）、`convertToUtf8`（:1424–1437）。
- 外部变更与重读：`checkExternalChanges` / `checkExternalChange`（:1269–1299）、`nextReadRequest` / `nextWriteRequest`（:1301–1309）、`reload` / `restoreIfStill` / `applyReloaded`（:1311–1365）、`reopenAs`（:1372–1417）。
- 门面：`saveScript`（:993）、`saveScriptTo`（:999）。

三条路径共用 `writesInFlight` 与请求序号：`confirmOverwrite`、`confirmReplace` 的自家写不误报、`checkExternalChange` 的在途跳过、`reload` / `reopenAs` 的代际与 `editRevision` 守卫、关闭窗口前等待保存完成（`saveTabsForClose` 调 `saveDocument`）。

## 要做的

- 新增 `app/src/main/kotlin/ktsidle/app/SaveController.kt`，形状参考 `FindController`（ADR-0051）：构造拿依赖，不持有面板引用。大致：

```kotlin
internal class SaveController(
    private val tabs: TabSet,
    private val documentIo: DocumentIo,
    private val labels: AppText,
    private val currentTab: () -> EditorTab,
    private val status: (String) -> Unit,          // 写状态栏；需要读回旧值时用 statusNow
    private val statusNow: () -> String,
    private val prompts: SavePrompts,              // 对话框接缝（见下）
    private val trimOnSave: () -> Boolean,
    private val afterWrite: (EditorTab, File, Boolean) -> Unit, // 提交后的窗口投影：标题、最近文件、参数、prepare
    private val closeTab: (EditorTab) -> Unit,
    private val select: (EditorTab) -> Unit
)
```

  名字与分组可按实现调整，硬约束只有三条：不持有 `KtsIdlePanel`；所有面板上的 `internal var` 接缝**以 lambda 每次现读**（`{ chooseSaveTarget(it) }`、`{ overwritePrompt(tab, deleted) }` …），不能在构造时求值或捕获值——测试是在构造之后重新赋值接缝的；`statusNow` 是为 `restoreIfStill` 与 `asFailure` 的默认文案读回服务的。

- 搬走：`saveCallbacks`、`writesInFlight`；`saveDocument`、`saveDocumentAs`、`writeTo`、`beginWrite`、`commitWrite`、`endWrite`、`deliverSave`、`asFailure`、`confirmOverwrite`、`confirmReplace`、`wrote`、`reportWriteFailure`、`saveCopyAs`、`saveConsoleAs`、`checkExternalChange`、`nextReadRequest`、`nextWriteRequest`、`reload`、`restoreIfStill`、`applyReloaded`；`PendingWrite`、`SaveDelivery`、`WriteResult`、`ExternalChangeChoice`、`DeletedChoice` 两个枚举与两个私 data class 一并迁到新文件（保持 `internal` / `private` 不变）。`reopenAs` 的 IO 与代际判定搬进控制器（`reopen(tab, encoding)`），面板 `fun reopenAs(encoding)` 只做当前标签取用、未命名标签的状态栏提示、dirty 确认，然后转调。
- 面板保留（不搬）：`saveScript(): Boolean`、`saveScriptTo(file)`、`saveCopyAs()`、`saveConsoleAs()`、`checkExternalChanges()`、`reopenAs(encoding)`、`convertToUtf8()` 这些公开方法与同名调用点（`closeAll` / `saveTabsForClose` / `newScript` 里对 `saveDocument` 的调用改为 `save.saveDocument(...)` 或等价转调）；`ioPending()` 留在面板（`!documentIo.isIdle()`）。
- 面板保留全部测试接缝且不改名：`chooseSaveTarget`、`chooseConsoleTarget`、`overwritePrompt`、`replacePrompt`、`externalChangePrompt`、`fileDeletedPrompt`、`confirmDiscardPrompt`、`reportError`、`trimOnSave`。它们作为构造回调（或一个 `SavePrompts` 小接口）注入控制器。
- 成功写之后的窗口投影（`refreshTabTitles`、`notifyTitle`、`statusLabel = wrote(...)`、`recentFiles.remember` + `refreshRecentMenu`、仅重新绑定时 `runArguments.remember` / `standardInput.remember`、`controller.prepare`）通过 `afterWrite` 一类回调回到面板，或在控制器里经注入协作者完成；状态栏文案必须与今天逐字相同。
- `saveScript(): Boolean` 的同步语义不变：`direct` 执行器下完成回调内联，返回「是否被接受（未取消）」；慢执行器下仍为「已接受即 true」。`writeTo` / `saveDocument(As)` 的续接类型与调用时机不变（最新请求落盘时一次性交付所有等待回调，过期完成不碰界面也不调 `onDone`）。
- 顶层枚举/数据类迁移后，`KtsIdlePanel.kt` 文件末尾与顶部的对应声明删掉，避免同名重复声明。

## 不做

- 不动 `DocumentIo`、`ScriptFiles`、`ScriptDialogs`、`DocumentIo` 的执行器模型与请求号字段归属（`EditorTab.writeRequest` / `readRequest` 留在 `EditorTab`，只是推进它们的方法搬进控制器）。
- 不改任何提示框文案与选项顺序、不改 `WriteResult` 三个值的语义。
- 不把 `loadScript` / `applyOpened` / `reportOpenFailure` / `withAskedEncoding` 的「打开」路径搬进来——那是打开路径，不在本簇；`openWithAskedEncoding` 里读文件仍留面板。
- 不新增用例；既有 `PanelFilesTest`、`PanelAsyncIoTest`、`PanelRunSnapshotTest` 是守门人。

## 验收

`./gradlew detekt :app:fastTest` 通过，用例数与基线一致（`PanelFilesTest`、`PanelAsyncIoTest`、`PanelRunSnapshotTest`、`PanelScratchCleanupTest` 逐条仍绿）。`KtsIdlePanel` 不再声明 `saveCallbacks` / `writesInFlight`，`SaveController` 的构造参数里没有 `KtsIdlePanel`。测试文件一行不改（若确实需要改，只允许改 import，并在结果里列出）。
