---
status: accepted
---

# 文件读写离开 EDT：快照在事件线程，IO 在单线程 kts-io，结果回 EDT 提交

0.2.0-beta.2 的审查把一条缺陷留在排期里：打开、保存、重载与 F5 写 scratch 都在 EDT 上同步做文件 IO。本地盘上一次 `.kts` 读写快到看不出问题，慢盘或漫游配置上一次 `Files.readAllBytes` / 原子改名可以卡住事件线程数秒，窗口整段不重绘，连「正在保存」都画不出来。本决定把这四类正文 IO 移到后台，同时不改变编辑器的操作顺序语义，也不推翻既有同步用例的测试口径。

## 事实

- 面板在 EDT 上直接做的**正文 IO**：
  - 读：`loadScript`、`openWithAskedEncoding`、`reload`、`reopenAs` → `ScriptFiles.load`（`ScriptCodec.load` 读整份字节）。
  - 写：`writeTo`、`saveCopyAs`、`saveConsoleAs`（`ScriptFiles.writeAtomically`：写临时文件 + 改名）、`runScratch` → `Scratch.write`。
  - 删：`discardScratch` → `Scratch.discard`。
- 仍在 EDT 上的**元数据 IO**：`checkExternalChange` / `confirmOverwrite` 里的 `ScriptFiles.stamp`、`confirmReplace` 里的 `target.exists()`、`refreshRecentMenu` 里的 `RecentFiles.prune`。它们只读属性或做存在性检查，不在本次范围内（见决定 6）。
- 运行执行器 `kts-run`（`defaultRunExecutor`）是单线程。`SessionController.submit` 在它上面跑 `session.executeScript`，脚本运行期间该线程被占住；脚本停在 `readLine()` 时，`ConsoleInput.read` 又在 `pending.take()` 上阻塞。把文件 IO 排到这条线程上，保存会一直等到脚本结束或用户回答输入。
- 测试统一给面板传 `direct = Executor { it.run() }`（`PanelFixture.kt`）。在这个执行器上，任何「提交后台任务、完成回调回 EDT」的实现都会在当前 EDT 上内联跑完，既有断言「调用返回后状态已更新」天然保持。
- 真实窗口走 `IdleFrame` 的默认执行器，`Acceptance` 也走这条路径；异步化后它不能在 `onEdt { panel.loadScript(file) }` 返回后立刻读 `scriptText()`。
- 当前 `writeTo` 在同步写完成后做三件事：若快照与缓冲区不同就 `ensureTrailingNewline()`，把 `savedText` 设为**当前** `editor.text()`，并重置 `lastKnown`。异步化后「当前」可能已包含写入期间用户新敲的字，必须改为按快照提交。
- `KtsIdlePanel` 已有 2270 余行，并处在 detekt 豁免线上（ADR-0051）。调度、令牌与交付应落成独立协作对象，而不是继续堆在面板里。
- `IdleFrame` 关窗是 `if (panel.confirmQuit()) dispose()`；`closeTab` / `confirmCloseAll` 返回 `Boolean` 供调用方与测试判断「是否真的关了 / 是否被取消」。

## 决定 1：独立单线程 `kts-io` 执行器，不与 `kts-run` 共用

- 新增 `DocumentIo`（`app/src/main/kotlin/ktsidle/app/DocumentIo.kt`）持有自己的单线程 daemon 执行器，线程名 `kts-io`；默认实现与 `defaultRunExecutor()` 同形，但独立实例。
- 原因：`kts-run` 会被长脚本或等待 `readLine()` 的脚本阻塞，文件保存不能排在它后面。共用执行器虽然让「保存完再运行」免费获得队列顺序，但代价是「脚本等输入时 Ctrl+S 永远停在正在保存」，不可接受。
- 顺序不靠同队列获得，而靠**显式续接**：F5 / 检查 / 新建 / 关闭 / 退出在需要先保存时，把后续动作挂在保存的完成回调里（决定 4）。保存完成后在 EDT 上先调 `controller.prepare`，再提交 `controller.runScript`——两者仍按现有顺序进入 `kts-run`。
- `DocumentIo` 只负责三件事：接收一个 `() -> T` 工作、在 `kts-io` 上按提交顺序 FIFO 执行、把结果经 `runOnEdt` 交付给 `onDone: (Result<T>) -> Unit`。它不认识 `EditorTab`、不碰 Swing 控件、不吞异常。

## 决定 2：回调式交付，一律回 EDT 提交；不引入 Future / 协程

- 异步操作沿用现有回调风格：EDT 上先完成所有需要询问用户与读取控件状态的前置步骤并截取**不可变快照**，把纯 IO 工作提交给 `DocumentIo`，完成回调一律经 `runOnEdt` 回到 EDT 后再读写 `EditorTab` / 状态栏 / 菜单。
- 后台工作体只读快照、只写磁盘、返回结果数据（如 `LoadedScript`、`SaveOutcome`、写完后的 `FileStamp`），不引用任何 Swing 组件，也不调用面板方法。
- 不引入 `CompletableFuture` 组合链或协程：项目没有协程依赖；`runOnEdt` 已是跨线程回 Swing 的唯一入口（ADR-0018）。回调式在 `direct` 执行器下内联执行，既有 `PanelFilesTest` / `PanelDocumentsTest` / `PanelSessionTest` 的同步断言口径保持不变。
- 新增文案键（`messages_zh-CN.properties` / `messages_en-US.properties`）：
  - `panel.opening=正在打开 {0}…` / `Opening {0}…`（打开、重载、重开共用）
  - `panel.saving=正在保存 {0}…` / `Saving {0}…`（保存、另存、副本、控制台另存、转存输出、F5 scratch 写入共用）
  - 中间态只进状态栏；不禁用编辑器和菜单，不弹模态框，不加进度条。

## 决定 3：快照提交与令牌守卫

- **保存**：EDT 上完成覆盖确认、替换确认、`trimTrailingWhitespace`、文本截取与 `diskText` 计算，记录 `Snapshot(target, originalText, diskText, eol, encoding)`。后台只写 `diskText`。回到 EDT 提交时：
  - `savedText = snapshot.diskText`，**不是**当前 `editor.text()`；用户写入期间新敲的内容因此自然保持未保存（仍脏）。
  - 只有当前缓冲区仍等于 `originalText` 时才把补末尾换行的变更落到编辑器（`ensureTrailingNewline()`）；写入期间已编辑就不碰缓冲区，避免把用户的新文本覆盖掉。
  - 每个标签维护递增的保存请求号；只有仍是该标签最新请求的完成结果才提交界面状态（绑定、`savedText`、`lastKnown`、状态栏、最近文件、`prepare`）。被后来请求覆盖的写入仍按 FIFO 落盘，但它的完成不提交界面状态。失败同理：只有最新请求的失败才按既有 `reportWriteFailure` 报出并保持原绑定。
- **读**：`reload` / `reopenAs` 在请求时记录 `EditorTab.editRevision`（`tabEdited` 每次编辑自增）。完成回到 EDT 时，标签已关闭、或 `editRevision` 已变（读取期间用户又改了文档）、或请求号已过期，都丢弃结果不改界面，只把状态栏从「正在打开」恢复为既有文案/提示未重新加载。`loadScript` 完成时重新检查「是否已有标签绑定该文件」（在途重复打开合并：选中已绑定标签，丢弃后到结果）与「占位空白标签是否仍可用」（脏了或已有文字就新建标签），与现有同步逻辑同义。
- **scratch**：`runScratch` 的写与 `discardScratch` 的删都提交到同一个 `kts-io`，因此同一路径上的写与删保持提交顺序；`isBusy` 判断仍在 EDT 上做。写成功后才在 EDT 上记录 `scratchPath`、打印首次通知并继续运行；失败走既有回退（问另存为）。

## 决定 4：需要保存的动作改为续接

- `writeTo` 增加 `onDone: (WriteResult) -> Unit` 回调（在 EDT 交付），不再同步返回 `WriteResult`；`saveDocument` / `saveDocumentAs` 同样续接。`saveScript(): Boolean` 保持「保存被接受而非在询问阶段取消」的既有含义（`direct` 下即最终结果；真实执行器下在排队成功时即返回 true，最终成败由状态栏与弹窗表达）。
- 关闭类动作在保存未落盘时先返回「尚未关闭」，保存成功回调回 EDT 后继续关闭，失败或取消则停下：
  - `closeTab` / `closeCurrentTab`：保留 `Boolean` 返回，含义为「已同步关闭」；真实执行器下走续接时返回 `false`，完成后再关。
  - `confirmCloseAll`：同样续接；全部已清洁则仍同步返回 `true`。
  - `confirmQuit`：`IdleFrame` 的关窗入口改为「`confirmQuit()` 返回 true 就 `dispose()`；返回 false 但存在挂起的关闭时，等面板调用 `onCloseReady` 再 `dispose()`」。取消与清理规则不变。`IdleFrame` 退出前仍靠 shutdown hook 关闭执行进程（ADR-0023），不新增第二条停止路径。
- `newScript`、`runCurrentScript`、`runWithArguments`、`checkCurrentScript`、`convertToUtf8`：先保存再继续的动作全部改成「保存完成回调里继续」。特别地，`runWithArguments` 的参数对话框必须在保存完成后再弹（现有注释承诺「取消保存取消整个动作」，顺序不能反）。
- 同一标签上已有保存进行中又发起第二次保存：允许，FIFO 写盘，按决定 3 只提交最新请求。

## 决定 5：release 不变、依赖不变

- 不增第三方依赖、不改协议版本、不改 `.kts` 与设置文件格式。
- `ScriptFiles` / `ScriptCodec` / `Scratch` 的纯 IO 函数保持原样（仍可无界面测试）；被搬走的只是它们在面板里的**调用位置**。

## 决定 6：本轮只搬正文 IO，元数据留待下一票

- 本次范围是读、写、删正文的调用点（含 `ScriptCodec.load` 的探测与解码在后台线程完成，`UndecodableException` 随 `Result` 回 EDT 后再弹编码询问）。
- `ScriptFiles.stamp`、`target.exists()`、`RecentFiles.prune` 等元数据调用仍留在 EDT，并写入 README「已知问题」：慢盘上切标签、切窗口与刷新最近文件菜单仍可能被一次属性查询拖住。它们会引出第二套异步流程与询问链（外部修改 / 删除 / 覆盖确认），单独设计以避免这批改动翻倍。
- 台账（`docs/idle-parity.md`）不变：这是实现质量问题，不是与 IDLE 的能力差异。

## Considered options

- **共用 `kts-run` 执行器**：省掉 F5 的续接，但保存会阻塞在运行中或等待 `readLine()` 的脚本后面，否决。
- **`Future.get()` 在 EDT 上等**：等于没搬走，只是把阻塞点换了个名字，否决。
- **引入 `CompletableFuture` / 协程组合链**：增加依赖与一套新的切线程纪律，且 `direct` 测试口径不再天然成立，否决。
- **保存期间锁定编辑器、禁用菜单**：接口改了但体验更差，慢盘上用户除了看锁什么也做不了，否决。
- **元数据一起搬**：更彻底，但本轮风险翻倍；拆票并在已知问题里写清，保留后续升级路径。

## Consequences

- `KtsIdlePanel` 里所有文件操作的调用点改为续接式，读路径依赖 `editRevision` / 请求号，写路径依赖保存快照与请求号；新增协作对象 `DocumentIo` 承接执行器与 EDT 交付，面板不再直接 `execute`。
- 被后来请求覆盖的保存仍会写盘但不提交界面状态：快速连续两次另存为时，第一次的目标文件确实写入了，标签最终绑定与状态只反映第二次的结果。
- 读路径失败（含编码拒绝、写失败回滚）之后标签仍保持原样；读取期间用户关闭了标签则不弹错、不改任何状态。
- 现有异步能力（执行控制器的运行 / 补全 / 调用提示）仍走 `kts-run` 各自的回调，不动。
- `Acceptance` 需要等待异步文件步骤完成的辅助；`IdleFrame` 的关窗入口多一个延迟关闭回调。
- 发行说明与 README 的「文件读写仍在界面线程」条目需改写为「元数据查询仍在界面线程」。
