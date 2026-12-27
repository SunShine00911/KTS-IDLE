---
status: accepted
---

# 审查修复批（审计第八组）：关窗快照、输入线程归属、剪贴板兜底、补全/提示接线、保存交付、单实例监听与查找边界

2026-12-27 面向 `0.2.0-rc` 的只读审查把四个分组（核心进程/协议、主窗口/输入、异步 IO/查找、编辑器/补全/设置）逐条核对到当前提交，确认了一批现有快档没有覆盖的静默失败、状态卡住与交互错误。本批优先修：关窗保存期间标签集合变化会跳过脏标签；残留线程读 stdin 会把本次运行误判成 EOF；编辑器/REPL/查找框的剪贴板动作失败仍直接抛到 EDT；补全弹窗在分隔符后重新弹出根命名空间；调用提示的逗号刷新被自己的 `onOpen` 清空；保存续接与关闭后的状态收尾；单实例监听线程把瞬时 `SocketException` 当成主动关闭；查找在文件里把不可列目录当空目录。

本批不改协议字节布局、文件格式、菜单结构和既有快捷键；保留的边界写入 README「已知问题与局限」第 10 节。

## 决定 1：关窗保存按当轮活标签和已丢弃版本推进

- `KtsIdlePanel.closeAll` 不再把 `tabSet.all().asReversed()` 这个活视图按下标递归保存。`closeLiveTabs` 每轮取 `toList().asReversed()` 的不可变快照，交给 `saveTabsForClose`。
- 已经不在 `tabSet` 的标签直接跳过（用户已从另一个入口处理过它）。`CloseChoice.DISCARD` 把该标签的 `editRevision` 记进本代 `discarded` 表；同一版本不再询问，同一标签之后又被编辑则重新询问。
- 一轮快照结束后，如果仍有「脏且未在本代明确丢弃」的活标签（例如等待保存期间新开的标签或又被输入的内容），用同一代 `closeGeneration` 再跑一轮；只有全部处理完才置 `closeConfirmed`、释放 scratch 并 `onCloseReady`。

## 决定 2：标准输入通道只服务创建它的线程

- `StdinChannel` 在构造时记下 owner 线程。`read()` / `read(off, len)` 在非 owner 线程上直接返回 `-1`，不调用 `answer`、不改变 `ended` 或缓冲区；`available()` 对非 owner 返回 0。
- 这样残留线程即使动态解析到下一次运行新装的 `System.in`，也拿不到旧请求的输入通道，更不会把当前通道标记成 EOF；`HostMain` 现有 `serveThread` 闸门保留作第二道防线。
- 这是明确行为：脚本自己另起的线程读 `System.in` 得 EOF，只有执行请求的服务线程能等待窗口输入（写入 README）。

## 决定 3：所有可编辑文本面的剪贴板动作统一兜底

- 新增 `ktsidle.app.ui.ClipboardActions`：`JTextComponent.guardClipboardActions(onFailure)` 包装 action map 里的 `cut-to-clipboard` / `copy-to-clipboard` / `paste-from-clipboard`；`runClipboardAction(name)` 供编辑菜单在辅助文本组件上按名字调用被包装的动作，避免 `JTextComponent.copy()` 绕过 action map。
- `ScriptEditor`、`ReplInput`、`FindBar` 的查询/替换框在构造时安装包装，各自提供 `internal var onClipboardFailed` 默认写日志；`KtsIdlePanel` 统一接到 `Log.write("[clipboard] …")` + `reportNotice(labels["console.copyFailed"])`。控制台原有的 `onCopyFailed` 也走同一方法。
- 编辑菜单对 REPL/查找框的剪切、复制、粘贴改走 `runClipboardAction`；对编辑器仍调用 `editor.cut()/copy()/paste()`，它们本来就查包装后的 action map。

## 决定 4：补全/调用提示只关闭对方，不再关闭自己

- `CompletionController.onInserted` 在列表打开时只有在本次键入全部是标识符字符（字母/数字/下划线）时才立即重问；空格、括号、逗号等分隔符只关闭列表，不会把空 qualifier 当成根命名空间查询而弹回全部关键字。Ctrl+Space 强制打开空查询的能力不变。
- `TabSet` 的 `closeAids()` 拆成 `closeCompletions()` 与 `closeCallTips()`；`TypingAids.closeCompletions()` 只关补全，`closeCallTips()` 只关调用提示。调用提示的 `onOpen` 因此不再关闭正在接受的那个提示本身，`pending` 保留，`onInserted` 的逗号 `refresh` 才能工作。

## 决定 5：保存交付与关闭期间的状态收尾

- `PendingWrite` 记下写入前的状态和本次「正在保存」文案。`commitWrite` 发现标签已关闭时：成功则仅在状态仍是本次保存文案时恢复旧状态；失败则 `AppLog.report("save failed after tab closed", …)` 并把状态写成保存失败（不再弹窗），然后交付 `CANCELLED`。
- 成功分支的状态/标题/最近文件/预热等副作用放入 `try`，`deliverSave` 放在 `finally`；最新写入失败时先取结果，`reportWriteFailure` 也放入 `try/finally`，保证等待续接一定收到结果。
- `deliverSave` 逐个 `runCatching` 调用续接，失败记 `AppLog.report("save continuation failed", …)` 后继续运行其余回调。
- `ScratchKeeper.write` 在标签已关闭/窗口正在关闭的提前返回前仍检查写入失败：失败记 `AppLog` 并写失败状态，成功恢复旧状态；随后才清理共享 scratch。

## 决定 6：会话控制器的失败不因停止或执行器拒绝而消失

- `SessionController.submit` 的 `catch (Exception)` 中，若 `generation` 已改变且不是 `SessionReplacedException`，调用 `reportBackgroundFailure("execution failed after stop", exception)`，只跳过界面写入；正常代际仍按原样报告控制台。
- `prepare`、`complete`、`callTip` 捕获 `executor.execute` 抛出的 `RuntimeException`：分别以 `session warm-up failed` / `completion lookup failed` / `call tip lookup failed` 记录；两个查询仍以空结果/ `null` 调用 `onResult`，让补全和调用提示的 pending 状态结算。查询共用一个 `submitLookup`，用任务已开始的标记区分“执行器拒绝”和“内联执行时任务体自身抛异常”，后者继续向外抛，不再被误判为第二次拒绝并重复回调。

## 决定 7：单实例监听只把主动关闭当退出

- `Instance.listen` 捕获 `IOException` 后仅当 `!open || server.isClosed` 才退出；其它 accept 失败经 `AppLog.report("instance listener failed", …)` 留痕并继续循环。`peer.use` 的关闭异常单独捕获并记录，不再杀死监听线程。
- `answer`、`handOver`、`readNote` 的 `runCatching` 失败补 `AppLog.report`（分别带请求/转交/读票据上下文），返回值语义不变（仍回 `NO`、`false`、`null`），现有通用对话框保留。

## 决定 8：查找与搜索的失败边界

- `FindController.refresh` 的兜底 `catch (Throwable)` 记 `AppLog.report("find refresh failed", …)`，查找条显示 `files.searchFailed` 而不是伪装成用户的正则「模式错误」。
- `FindInFilesPanel.searchGeneration` 加 `@Volatile`，让 worker 的取消谓词看到 EDT 写入的新代际。
- `SearchInFiles` 的目录遍历接受 `onUnreadable` 回调：非递归模式 `listFiles() == null` 时回调根目录，递归模式由 `walkTopDown().onFail` 回调不可列目录；每个目录写 `[find] skipped directory …` 日志，并把数量加到返回结果的 `skippedFiles`，不再把列不出的目录当成空目录。

## 决定 9：进程边界的关闭与降级留痕

- `HostMain.ParentInbox.pump` 捕获 `Throwable`，把 Error（最现实的是超大帧分配失败）也投进请求事件队列，保证 `events.take()` 被 `Failure`/`End` 唤醒；`Event.Failure` 改为持有 `Throwable`。
- `ProcessSession.recover` 在拿到 `requestLock` 后再检查 `closed`；`openChild` 在 `connect` 前再检查；`submitRecovery` 的非关闭拒绝写 `[session] recovery could not be scheduled` 日志。
- `ChildJob.isolate` 增加可选的 `log` 参数：独立 Job 创建成功但 assign 返回 false/抛异常时，关闭句柄并记录 pid 与原因，不再无痕退化为只使用进程级 Job。

## Consequences

- 回归用例：`StdinChannelTest`（外来线程 EOF 不消耗 owner 下一行）、`CompletionControllerTest`（分隔符不重开根补全）、`PanelViewTest`（编辑器调用提示逗号刷新）、`ClipboardActionsTest`（动作抛异常交失败接缝）、`PanelMenuTest`（编辑器剪贴板失败进窗口提示）、`PanelAuditIoTest`（关窗期间关标签不跳过脏标签、关闭后保存成功/失败的状态收尾、scratch 失败状态）、`SaveControllerTest`（一个坏续接不阻断其余续接）、`SessionControllerTest`（Stop 后真实失败仍记录、执行器拒绝仍结算回调）、`SearchInFilesTest`（消失的目录计入 skippedFiles）。
- 新增 `ClipboardActions.kt`；没有新增文案键，复用 `console.copyFailed` 与 `files.searchFailed`。
- 已知但本批未修的边界（子进程在等待输入时退出、超 64 MB 单帧/请求的提示、日志写失败、已提交保存不撤销、帧长度前缀中途断开、单实例转交失败只在日志给原因）以及 stdin 只服务主线程的限制，写入 README「已知问题与局限」第 10 节，供 RC 之后按优先级继续。
- 验证（2026-12-27，JDK 21）：`:core:test` 233 条（2 跳过）、`:core:fastTest` 156 条（2 跳过）、`:app:test` 977 条，均 0 失败；`:core:detekt` / `:app:detekt` 通过。
