---
status: accepted
---

# 审查修复批：查找截断交付、历史方向、异步续接、输入通道隔离、锁与超时

2026-12-20 的成品代码审查回报了一批只在真实异步 IO、跨线程打印、跨请求残留线程与特殊字符下才现形的缺陷。它们都已确认且现有用例覆盖不到，本决定把它们收成一批：不改协议布局、不改文件格式、不改菜单结构；只修正状态机续接、线程边界、匹配下标与错误分类。

## 决定 1：查找截断的末批命中也要交给 `onBatch`

`SearchInFiles.collect` 在 `batch.size > room` 时先 `hits += batch.take(room)`，随后把这份截断结果通过 `onBatch` 交给列表，再返回 `truncated = true`。结果列表与 `SearchOutcome.hits` 因而始终一致，单文件超过上限不再出现「状态栏说找到 2000 处、列表为空」。

## 决定 2：查找栏历史 ↑ 向最新、↓ 向草稿

历史是头插（`history[0]` 最新），`historyIndex = -1` 表示当前输入。`↑` 调用 `walkHistory(1)`，`↓` 调用 `walkHistory(-1)`；到达两端时 `coerceIn` 停在最新/最旧，继续按 `↓` 从最新回到空草稿。

## 决定 3：`openHit` 的跳转挂在打开完成之后

`loadScript(file, onOpened)` 在读取完成、`applyOpened` 建好（或复用）标签后把该标签交给回调；打不开或取消编码询问时交 `null`。`openHit` 在回调里 `select` + `reveal`，因此未打开文件的双击命中在真实 `kts-io` 线程上也会落点；`direct` 执行器下仍是同步完成，既有用例口径不变。

## 决定 4：保存续接跟随标签最新一次写请求

- `beginWrite` 把本次 `onDone` 记入该标签的待交付表；被后来请求覆盖的旧写入完成时只静默丢弃界面状态（ADR-0058 决定 3 不变），但**不调用**旧回调。
- 最新请求完成（成功、失败或标签已关闭）时，一次性把该标签所有等待中的回调以同一结果交付：成功为 `WRITTEN`，失败/取消/已关闭为 `CANCELLED`。
- 关闭、退出、F5/Check/新建等等待保存的动作因此不会挂死；连续保存时动作在最新的那次落盘后继续。这一条修订 ADR-0058 决定 3「过期完成不调用 onDone」。

## 决定 5：非正则不区分大小写按原文匹配

`Search.literalMatches` 不再对 `text`/`query` 各自 `lowercase()` 后取下标，而是用 `Pattern.quote(query)` + `CASE_INSENSITIVE | UNICODE_CASE` 在原文上扫描。`İ` 这类折叠后长度变化的字符不再使后续偏移错位、整词判断读错位置或高亮越界。

## 决定 6：`ChunkedStream` 自己加锁

`write(ByteArray, Int, Int)`、`flush()`、`finish()` 共用对象监视器（`@Synchronized`）。脚本主线程阻塞在 `readLine()` 时 `StdinChannel.fetch` 触发的 `flushOutput` 与后台线程的 `println` 不再并发改同一个 `pending` 缓冲与 `emitted`/`truncated` 状态。

## 决定 7：宿主输入通道按请求号隔离

- `HostMain.ParentLink.read(requestId, prompt)` 把请求号固化进每个 `StdinChannel` 的闭包；`beginRequest`/`endRequest` 维护活动请求号，旧请求号或已结束请求的读取立即得到 `InputLine.EOF`。
- 一次读取（写 `ReadRequest` + 读应答）持同一把锁，读取时不再让两个线程并发读同一个 `DataInputStream`；写帧仍与输出块共享输出监视器。
- 父进程 `ReplyReader.answer` 同时校验帧内 `requestId` 是否等于当前 exchange 的请求号，残留线程抢发旧帧时直接回 EOF，不再占用新脚本的输入源。

## 决定 8：整段替换清空输入合并游标

`ScriptEditor.replaceSilently`、`ensureTrailingNewline` 与 `setText` 在改动文档前把 `typingRun = null`。程序化整段替换（trim-on-save、末尾换行、格式化）之后的输入开启新的撤销步，不会并入旧 run 的偏移区间导致撤销多删字符或 `BadLocationException`；光标仍夹在新文本长度内。

## 决定 9：结构化诊断进同一追加队列

`ConsoleView.appendDiagnostic` 把渲染后的 `DiagnosticLine` 作为 `PendingAppend`（携带 `diagnostic` 字段）入队，由 `appendNextChunk` 与普通文本、流输出同一 FIFO 排空；超长输出的剩余分片不会再被诊断插到中间（ADR-0042 的到达顺序）。

## 决定 10：scratch 写带请求号，共享路径只在无人使用时清理

- 面板为每次 `runScratch` 分配递增请求号记在 `EditorTab.scratchRequest`，并统计在途 scratch 写数量。旧请求完成不覆盖新状态、不触发旧 run。
- 标签关闭时仅当没有在途 scratch 写、运行未忙、且没有其他存活标签引用同一路径，才提交 `Scratch.discard`；新未命名标签共用 `temp.kts` 时旧清理任务不会删掉新运行正依赖的文件。

## 决定 11：握手读超时、协议错误分类与两处清理

- `ProcessSession.connect` 在 `accept()` 后立即设置 `connection.soTimeout = startupTimeoutMs`，再写 Hello 并读 ack；接受却不回答的宿主按启动预算超时失败，不会在持有 `requestLock`/`spawnLock` 时无限阻塞。
- `Frames` 新增 `FrameTooLargeException : ProtocolException`，仅长度超上限走它；`ProcessSession.onExchangeFailure` 据此分别给「单次响应超过协议上限」与新增的 `core.process.protocolErrorNotice`（帧标签错误、未知类型等按真实原因报告并重置会话）。
- `KtsIdlePanel.applyOpened` 直接按 `file == null && !isDirty && text.isEmpty()` 找占位标签，不再要求它是唯一标签；`reload` 在提交前捕获 `tab.encoding`。
- `Instance.open` 把 `ServerSocket` 创建移进带 `note.close()` 的私有 `listen`，bind 失败不再泄漏锁文件句柄。

## Consequences

- 新增/更新用例：`SearchInFilesTest`（截断批次交付）、`FindBarTest`（历史方向）、`SearchTest`（`İ` 偏移）、`ScriptEditorTest`（替换后撤销两步）、`ConsoleViewTest`（诊断排队）、`PanelAsyncIoTest`（异步 `openHit`、被覆盖保存续接、reload 编码快照、共享 scratch 清理）、`ChunkedStreamTest`（并发写/冲刷）、`FramesTest`（超大帧类型与错误标签区分）、`ProcessSessionTest`（残留线程不抢下一次输入）、`HandshakeTimeoutTest`、`ProtocolErrorNoticeTest`。
- 协议字节布局、版本号、文件编码与设置格式不变；新增两条 core 文案（`core.process.protocolErrorNotice` 中英各一）。
- ADR-0058 决定 3 的「过期完成直接丢弃」修订为「丢弃界面状态但把回调转交最新请求统一交付」；ADR-0042 的「上限」提示只用于真正的帧超限。
