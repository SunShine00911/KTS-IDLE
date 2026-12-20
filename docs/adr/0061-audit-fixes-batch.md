---
status: accepted
---

# 审查修复批（审计第二组）：编辑器撤销、保存状态机、反射边界、单读者入站与流式折叠

2026-12-20 的成品代码审计又确认了一批在撤销偏移、异步保存续接、反射调用用户代码、跨线程读同一输入流、窗口关闭链与超长输出下才出现的缺陷。本决定把它们收成一批：不改协议字节布局、不改文件格式、不改菜单；核心是让每个异步请求有独立身份、让线程与窗口有明确边界、让失败成为可报告的结果而不是逃逸的异常。

## 决定 1：补全括号与 Shift+Tab 只经过可撤销的精确编辑

- `ScriptEditor.insertCloser` 不再先用 `withoutRecording` 改缩进再单独插括号：一次 `replaceRangeRecorded(lineStart, current.length, indent + closer, …)` 把“回缩 + 插入”记为同一个 `RangeEdit`（记录改前/改后区间与长度），撤销时偏移不会错位。
- 无选区 Shift+Tab 只删行首真实的空格，数量为 `line.takeWhile { it == ' ' }.length.coerceAtMost(indentStyle.width)`，不再把标识符当成缩进。

## 决定 2：读请求与写请求各有令牌，保存状态机按令牌续接

- `EditorTab.readRequest`（`nextReadRequest`）与 `EditorTab.writeRequest`（`nextWriteRequest`）拆分：读完成只校验读令牌，写完成只校验写令牌。打开/重载/重开编码不会再顶掉在途保存的令牌。
- `writesInFlight` 记录每标签在途写数量：写开始加一、`commitWrite` 首行减一。`checkExternalChange` 在写期间直接返回，自己的写入落地不再被当成外部修改；`confirmOverwrite` 在写期间直接放行，避免自己刚写的 stamp 触发覆盖询问。
- 关闭脏标签选择保存后，写盘完成时若 `tab.isDirty` 仍为真（写期间又输入了内容），重新进入 `closeTab` 询问而不是无条件关闭；`saveTabsForClose` 对脏标签从当前下标重问，只有干净才前进。
- `closeAll` 用 `closeGeneration` 代际：每次窗口关闭流程开启新一代，旧链的保存续接发现代际过期即静默退出；第二次关窗选取消真正取消第一次的延迟关闭，`confirmQuit` 只在真正通过后 `closeTypingAids()` + `onCloseReady()`。

## 决定 3：`LoadedScript` 自带读取前后的 stamp

`ScriptCodec.load` 在读取前取 `before`、读取后取 `after`，只有两者相等才接受解码结果并把 `after` 放进 `LoadedScript.stamp`；不等则重试（最多 3 次），仍不行报 `files.changedWhileReading`。读取超过 `MAX_SCRIPT_BYTES`（32 MB）报 `files.tooLarge`。`applyOpened`/`applyReloaded`/`reopenAs` 用 `loaded.stamp` 作为 `lastKnown`，读到与落盘之间的第三方写入会在下一次检查或保存时被看见。

## 决定 4：补全反射只调用属性 getter，不调用裸名无参方法

`ScriptNamespace` 解析成员时的回退只保留 `getX`、`isX`、显式映射属性（`size`/`length` 与枚举 `name`/`ordinal`），删除 `listOf("getX", "isX", name)` 里的裸名项；`isZeroArgGetter` 要求方法名匹配且零参非静态。`t.join.`、`f.delete.` 这类段名不会再调用恰好同名的零参方法。反射辅助拆到 `ScriptNamespaceSupport` 对象，字节预算不挤在一个对象/文件里。

## 决定 5：宿主入站单读者，`System.in` 绑定到服务线程

- `HostMain` 用 `ParentInbox` 作为父帧的唯一读者：daemon 线程 `kts-host-reader` 循环 `Frames.readParentFrame`，把 `ParentFrame.Request` 放进事件队列，把 `ParentFrame.ReadReply` 投给等待者邮箱；主循环从队列取请求，`StdinChannel` 的应答等待改为向邮箱取而不是自己读流。EOF/异常同时结束事件队列与等待者。
- `StdinChannel` 的回答闭包只有 `Thread.currentThread() === serveThread` 时才读；请求结束后的残留线程即使再触发 `System.in.read()` 也立刻得到 `InputLine.EOF`，拿不到下一次请求的通道。
- `Frames` 新增 `ParentFrame.Request/ReadReply` 与 `readParentFrame`，抽出 `readRequestFrom`/`readReadResponseFrom`/`readPayload`/`checkedLength` 到文件层。

## 决定 6：补全/调用提示窗在关闭时 dispose

`CompletionView.hide()` 与 `CallTipView.hide()` 释放 `JWindow`（`dispose()` 并把引用置空，下次显示重建）。原生 peer 不再阻止 JVM 在关窗后退出；`confirmQuit` 的关闭路径调用 `closeTypingAids()` 关闭两类弹窗。

## 决定 7：查找与正则的失败全部成为报告结果

- `SearchInFiles.run` 先 `prepare` 两个模式：glob 语法错误报 `files.badGlob`，空 glob 报 `files.emptyGlob`，正则错误按原 `Search.errorText` 返回；`collect` 的取消/截断改为 `Scan` 结果，返回点不堆叠。单文件内每 256 行轮询一次取消；读取失败（`Exception`）或过大（`OutOfMemoryError`）跳过并记日志。
- `FindInFilesPanel` worker 兜 `Throwable` 保证 `finish`；`Search.find` 捕获 `PatternSyntaxException`、`SearchTimeout` 与 `StackOverflowError`，复杂/回溯爆栈报 `search.tooComplex`；`FindController.refresh` 先算完再一次性提交 query/matches/compiled/error/foundIn，失败不会留下半更新状态。
- `FindBar` 只监听 query 字段，修改替换文本不会提前触发查找；`FindController` 的 `refresh` 重置与 `ensureMatches` 口径对齐。
- 文件遍历用 `canonicalPath` 集合防 Windows junction 成环；`SearchInFiles` 跳过不可读/过大文件与空 glob 搜全目录。

## 决定 8：流式输出分片、折叠增量与安全裁剪

- `FoldedRegions.sync` 对 pending 文本做增量：内容以旧值开头时只插入新增后缀，只有真正缩回才删旧插新；`close()` 给未换行结尾补 `\n`，页脚/诊断不会粘在上一行。
- `ConsoleView` 的流分支与普通分支共用 `CHUNK_CHARS`（32K，不拆代理对）分片，`SwingUtilities.invokeLater` 让出事件循环；流分片保留 `PendingAppend(..., stream)`。
- 输出追加只在“没有选区且光标在文档末尾”时把光标跟到末尾（`followingTail`/`restoreTail`）；读者选中文本或把光标移上去阅读时，新输出不动选区/光标。
- `FoldedRegions.safeCut` 在裁剪点落在某个 region 内部时回退到该 region 起点；`trimRuns` 先 `safeCut` 再 `document.remove` + `cutPrefix`，`cutPrefix` 丢弃跨 cut 的 region 并把其余起点左移，避免越界后下一次 sync 从 EDT 抛出使 `draining` 卡死。

## 决定 9：进程树按运行隔离，子进程输出持续排空

- `ChildJob.isolate(process)` 为每次启动建独立 Job Object，`Child` 持有 `treeJob`；`closeTree()` 先 `TerminateJobObject` 再关闭句柄（幂等），用它自己的锁而不是 `Child` 监视器（校验交换会在阻塞于 `readLine()` 时持有该监视器，Stop 不能等它），`kill()` 与 `onChildExit` 都走它，脚本起的孙进程随宿主一起结束。`ChildJob.assign` 失败记日志而不是静默吞掉。
- `drainChildOutput` 以 daemon 线程持续读子进程 fd1 并记 `[host-out]` 日志，残留 `println` 不会填满管道阻塞线程，也不会冒充下一轮协议输出。

## 决定 10：参数、编码、输入与最近文件的边界

- `Arguments.parse` 的引号内末尾反斜杠按成对规则：偶数个关闭引号并留下半数反斜杠，奇数个转义引号；解析器改为 `ArgumentScanner` 状态类，循环不用 `continue`。
- `ScriptCodec.decode` 对 UTF-16 校验 BOM 与所选端序：不匹配时报 `codec.bomMismatch`，不再静默解成乱码。
- `SessionController.sendInput` 仅在 `ConsoleInput.awaitingLine` 时入队并返回 true；`submitRepl` 只有发送成功才回显，等待输入时连按两次 Enter 多出的行不会被下一次 `readLine` 吞掉。
- `RecentFiles.prune` 只把“父目录存在但文件不在”的条目视为已删除并持久化；暂时不可达的目录/网络位置保留在列表里。
- `KtsIdlePanel` 编辑菜单按焦点路由：焦点在 REPL 或查找框的文本组件时，撤销/重做/剪切/复制/粘贴/全选作用于该组件而不是编辑器；REPL 的撤销/重做走自己的 `UndoManager`。
- `applyOpened` 与 `commitWrite` 的 `controller.prepare` 传入 `Arguments.parse(tab.runArguments)`，带保存参数首次运行不再多预热一次或打印假“会话已重置”。
- `KtsIdlePanel.printDocument` 的 `job.print()` 移到 `printRunner`（默认 `kts-print` daemon 线程），确认对话框仍在 EDT，失败回调回 EDT 报告。

## 决定 11：P3 清理与构建工具链

- 原子写临时文件可按目标清扫：`ScriptFiles.sweepTemps(directory, minAgeMs, targetName)` 在每次 `writeAtomically` 前清扫该目标超过 60 秒的 `<name>.tmp-xxxxxxxx` 兄弟文件；`Main` 在单实例锁到手后清扫 `.kts-idle` 内全部临时形状文件（锁保证没有并发写入）。`.kts-idle` 本身仍随锁保留：`instance.lock` 是单实例守卫的凭据，活锁期间删目录/锁文件会破坏守卫（ADR-0034，测试 `InstanceTest` 钉住）。
- `PathIdentity.identity` 对存在的路径先 `toRealPath`（折叠符号链接、Windows junction 与 8.3 短名），删除/不可达路径回退到规范化拼写，保留 `toRealPath` 失败不抛的行为。
- `ScriptEditor.showMatches` 高亮上限 2000；`updateBracketMatch` 只看光标旁的括号而不全文词法；`refreshCodeContext` 只取光标前的前缀。
- `CodeContext.enclosingBlocks` 跳过字面量时统计内部换行（多行注释/原始字符串后提示不错行）。
- `ConsoleView`/`ReplInput`/`ScriptNamespace`/`Frames`/`ProcessSession` 的辅助函数移到文件级或协作对象，满足 detekt 函数预算；`ScriptEditorTest` 拆出 `ScriptEditorEditingTest`。
- 构建脚本为 `java` 插件固定 Java 21 toolchain（Kotlin 2.4 的 `JavaVersion` 解析拒绝 JDK 25），KB 编译与测试 JVM 不再取决于启动 Gradle 的 `JAVA_HOME`。

## Consequences

- 新增/更新用例：`ScriptEditorTest`/`ScriptEditorEditingTest`（两次撤销还原、Shift+Tab 空格、匹配上限、CodeContext 行号）、`ArgumentsTest`（引号末尾反斜杠）、`ScriptNamespaceTest`（不调用裸名零参方法）、`ScriptFilesTest`（UTF-16 端序不匹配、临时文件清扫）、`RecentFilesTest`（不可达目录保留）、`SessionControllerTest`（第二次 Enter 拒绝）、`SearchInFilesTest`（坏 glob/空 glob/单文件内取消）、`SearchTest`（深嵌套正则栈溢出）、`ConsoleViewTest`（未换行结尾、长行整行、选区/光标不被流输出抢走）、`FramesTest`（父帧多态）、`PathIdentityTest`（符号链接）、`PanelAsyncIoTest`（读写令牌分离、写期间键入重问、二次关窗取消、读取 stamp 基线、自身写入不算外部修改、UTF-8 另存为、打开带参数预热）、`PanelMenuTest`（打印检查）。
- 新增文案：`files.changedWhileReading`、`codec.bomMismatch`、`files.tooLarge`、`files.emptyGlob`、`files.badGlob`、`files.searchFailed`、`search.tooComplex`（中英各一份）。
- 协议字节布局与版本不变；`Frames` 父帧新增 `ParentFrame.Request/ReadReply` 的分类只用于宿主入站单读者。ADR-0058 的读/写请求模型细化为独立令牌与 `writesInFlight` 计数。
