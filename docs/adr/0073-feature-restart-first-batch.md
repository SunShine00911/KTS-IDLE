---
status: accepted
---

# feature 重启第一批（v15）：Find Again 从选区重锚、正文粗体开关与三处失败边界

2026-12-28，0.2.0 收尾后重启 feature 演进的第一批。本 ADR 记下除运行目录（[ADR-0072](./0072-working-directory-follows-the-document.md)）之外的四个决定：一条延后的手感缺口（Find Again 的第二个起点）、一条按需的字体偏好（粗体），以及从已知问题第 10 节里挑出的三条低代价边界（`DocumentIo.submit` 的 `Throwable`、帧长度前缀中途断开、控制台分块追加抛错后的重排队）。协议、文件格式、菜单结构与既有快捷键都不变；`Toggle Tabs` 仍留延后，并在台账里改对它被写错的事实（见 Consequences）。

## 决定 1：Find Again 的 `index` 只在「当前匹配仍是选区」时算数

- 台账第 1 节「Find Again 的第二个起点问题」按 2026-12-12 记下的改法收掉：`FindController` 的「当前匹配」判定改为 `index in matches.indices && surface().selectionRange() == matches[index]`；不成立就视作没有当前匹配，`F3` / `Shift+F3` 从当前光标按 `Search.indexAfter` / `Search.indexBefore` 起算，与首次按下的分支完全相同。
- 连续 F3 的手感不变：上一处 F3 选中了匹配，选区仍等于 `matches[index]`，下一次照旧 `Search.nextIndex` 顺序推进（环绕设置原样生效）。
- `FindSurface` 增加 `selectionRange(): IntRange?`（编辑器取 `textPane` 选区、控制台委托 `ConsoleFind.selectionRange()`），编辑器与控制台走同一判定。`FindController.replaceOne` 用同一「当前匹配」判定：失效时走既有的「先跳到下一处」路径，不替换旧索引处。
- 只做这一层：不把 IDLE 的「每次 F3 从插入点重算」整套搬过来，也不改 `ensureMatches` 的文本/查询失效规则。

## 决定 2：粗体是共享的正文开关，默认关

- 新增 `ktsidle.app.ui.TextBold`，形状与 `TextSize` / `TextFace` 相同：`Settings` 键 `text.bold`，默认 `false`；`set` 持久化并通知订阅者，单个监听器失败只记 `[text-bold] a listener failed: …` 不连坐。
- `EditorSettings` 增加 `fontBold: Boolean = false`；设置表单加「粗体」勾选（`settings.fontBold`，中英两表同键），`KtsIdlePanel.applySettings` 经 `textBold.set` 写入——即时生效、新标签继承、重启记住，与字号 / 字体面同一条路径；不加快捷键、不加菜单项（IDLE 也没有）。
- 作用面：编辑器正文、控制台正文、REPL 输入框正文（三处共享 `TextBold`）。行号栏、代码上下文条、补全 / 调用提示弹窗保持常规，打印文稿也不随之变粗（打印取常规体）；REPL 提示符本来就固定粗体，不随开关变。粗体不改等宽字体的 `charWidth` / 行高（ADR-0054 附注已量过），排版不变。
- `IdleFrame` 传 `TextBold(settings)`；`KtsIdlePanel` 默认 `TextBold()`（内存），测试与 `--acceptance` 不碰真实注册表。

## 决定 3：`DocumentIo.submit` 兜住执行器抛出的 `Throwable`

- `DocumentIo.submit` 的调度失败分支从 `catch (rejected: RuntimeException)` 改为 `catch (failed: Throwable)`：执行器抛 `Error`（如自定义执行器的 `AssertionError`）也按同一投递路径把失败以 `Result.failure` 交回事件线程，`inFlight` 在 `finally` 里回落，`isIdle()` 不会永假。工作体自身抛 `Throwable` 本来就被 `runCatching` 接住，不变。

## 决定 4：帧长度前缀中途断开按「帧被截断」处理

- `Frames.readPayload` 先读长度前缀的首字节：读到 `-1` 才是干净 EOF（返回 `null`，走既有的连接关闭路径）；读完首字节后余下 3 字节不足即抛新的 `FrameTruncatedException`（`ProtocolException` 子类，与单帧上限异常同族），文案键 `core.protocol.framePrefixTruncated`（中英两表）。
- 载荷不足的既有截断也改用同一个 `FrameTruncatedException`（文案仍是 `core.protocol.frameTruncated`）。两者都走 `ProcessSession.onExchangeFailure` 的 `ProtocolException` 分支，界面与控制台里出现「协议出错：帧被截断…」而不是误报成「执行进程已退出」。`Frames.readPayload` 的文档注释、`FramesTest` 中断言 `EOFException` 的旧用例同步改为断言新异常。
- 不在本 ADR 扩大范围去改「超 64 MB 单帧 / 请求」的提示（留在 README 第 9 节原样）。

## 决定 5：控制台分块追加抛错后，未消费的余量放回队首

- `ConsoleView.appendNextChunk` 在出队后记录当前项：插入（普通文本、折叠流或诊断行分段）抛异常时，把尚未消费的余量放回 `pendingAppends` 队首（诊断项从下一个未写入的段起；普通项从当前 `head.from` 起，因为尚未写入文档；流式项已被折叠模型吸收，从本次片段末尾 `end` 起，下一次同步再把模型补写到文档），不重复入队已经在队列里的后续项，`draining` 仍按既有 `finally` 复位为 `false`。异常继续向上交给事件线程日志，不吞。
- `FoldedRegions.sync` 与 `updatePending` 每成功执行一次文档编辑就推进 `region.rendered` / `pendingShown` 并平移后续区域，中途（含多行流式输出插到第 N 行或 pending 插入时）抛错后，下一次同步从实际已写入处续写，不重复已写入的行；诊断行分段落盘也按已写段数记录进度。
- 下一次 `enqueue` 唤醒排水时从被放回的那段文本继续，不丢字、不重复；不自动立即重试，避免文档持续失败时形成死循环。

## Consequences

- 回归用例：`PanelFindTest`（编辑器点别处后 F3 / Shift+F3 从新光标起算、控制台同样跟光标、连续 F3 仍顺序推进、失效后替换先跳下一处）；`TextBoldTest`、`SettingsFormTest`、`PanelViewTest`（三处正文随开关变粗/变回常规、新标签继承、默认关、勾选往返）、`LanguageTest` 英文表单无障碍名同步；`DocumentIoTest`（执行器抛 `Error` 仍交付失败并释放 `inFlight`）；`FramesTest`（1–3 字节前缀截断抛 `FrameTruncatedException`、0 字节仍是干净 EOF）、`ProtocolErrorNoticeTest`（新测试夹具截断前缀后断开，失败与通知写「帧被截断」而不是执行进程退出）；`ConsoleViewTest`（文档首次插入抛错后下一次排水补回该段且不重复、不卡死 `draining`）。
- 文档：README 原第 2 节（工作目录）删除并顺移小节号、「能做什么」补上工作目录 / 粗体 / F3 锚点规则；第 10 节删去本批修掉的三条（帧长度前缀、控制台重排队、`DocumentIo.submit`）并同步节首两类划分；台账 Find Again 与粗体两行由 `补（v15-02/03）` 翻 `对齐` 并附用例名；`Toggle Tabs` 行的描述改对（真实语义是「缩进改用字面 tab、宽度固定 8」，不是画箭头）并留在延后。
- 验证（2026-12-28 实测，含审阅复核后补的修）：`./gradlew detekt`、`:core:fastTest`、`:app:fastTest` 通过；`./gradlew build` 通过（含 `@Tag("process")` 全量测试）；`:distribution:checkBundle` 末行 `SELFTEST OK`。本批新增用例 28 条（26 个方法，`FramesTest` 参数化 3 取值）：`PanelFindTest` 6、`TextBoldTest` 5、`SettingsFormTest` 1、`PanelViewTest` 5、`DocumentIoTest` 2（执行器抛 `Error` 与回调自身抛错只重抛一次）、`FramesTest` 参数化 1（3 条）、`ProtocolErrorNoticeTest` 1、`ConsoleAppendQueueTest` 4（失败重排队 2 条 + 流式多行 / 诊断分段中途失败续写 2 条；`ConsoleViewTest` 原有的分块 / 清空 / 折叠用例整组迁入）、`PanelMenuTest` 1（粗体下打印仍为常规体）；`HelpTextTest` 增加帮助文案的工作目录事实断言。`detekt` 配置因 `ConsoleView`（35）与 `ReplInput`（31）越过类函数上限而加入豁免，`ConsoleViewTest` 拆分后回到 `LargeClass` 阈值内。
