# 04: 结构化诊断、栈帧与点击跳转

**What to build:** 错误从「一行消息」变成可导航的结构：运行时异常给出类型与用户帧，编译错误给出区间，控制台里的 `文件:行` 可点击跳到编辑器对应位置，编辑器里同步高亮出错片段。

**Blocked by:** 01（帧字段走协议）

**Status:** done

## 已确认的事实（不要重新猜）

- `JvmReplEvaluator` 返回的 `ReplEvalResult.Error.Runtime(message, cause)` **携带原始 `Throwable`**。当前 `KtsSession.kt` 的 `is ReplEvalResult.Error ->` 分支把 `cause` 丢了，只留 `message`——这就是「只有 kaboom」的全部原因。
- 用户帧形如 `Line_0_main.boom(Line_0.main.kts:1)`；`Line_0_main.<init>(Line_0.main.kts:3)` 是脚本主体。文件名匹配 `Line_\d+\.main\.kts` 即用户帧，行号与编译诊断一样要减去注入行偏移（`injectedLines`）。
- 内部帧来自 `java.*`、`kotlin.*`、`jdk.*`、`com.intellij.*`，过滤掉；保留其余（含用户自己引入的库帧），但要在 UI 上标出「库」与「脚本」的差别，避免一屏全是内部帧。

## 任务

- [x] `ScriptDiagnostic` 扩展为 `(message, severity, path?, line?, column?, frames: List<ScriptFrame>)`；`ScriptFrame(className, fileName, line, isUserCode)`。`ExecutionResult` 保持 `errors: List<ScriptDiagnostic>`，`value` 为 `String?`。
- [x] 运行时异常：从 `Error.Runtime.cause` 取 `exception::class.qualifiedName` 拼成 `IllegalStateException: kaboom` 的首行诊断，其余帧作为该诊断的 `frames`。无 `cause` 的 `Error`（编译期/历史不匹配）保持只有 message。
- [x] 协议带 `frames`（01 的帧结构里预留；若 01 未留，本工单扩展版本号并同步两端）。
- [x] 控制台渲染：异常首行用红色，帧缩进一格；`file:line` 片段可点击（`JTextPane` 用带自定义属性的 `AttributeSet` + `MouseListener`，不要把所有文本变超链接）。
- [x] 点击帧 → `ScriptEditor.reveal(line, column)`：滚动到该行、选中该行、临时加一条错误行背景（不写入文档，用 `Highlighter` 的临时 painter，鼠标移动或下一次编辑后清除）。
- [x] 编译错误在编辑器里高亮：`line` 已知、`column` 已知，长度未知时高亮「从该列到行尾」；多个诊断同时高亮不叠加成一块。
- [x] `ScriptDiagnostic.path` 在本工单只需携带当前文档路径（可能为 `null`，未保存的新脚本）。跨文档跳转留给 09。

## 验收（对应 S3）

- [x] 执行 `fun boom(): Int { throw IllegalStateException("kaboom") }; boom()`：控制台首行是 `IllegalStateException: kaboom`（含类型），下面至少一帧指向脚本行，且**没有** `kotlin.script.*` 帧。
- [x] 点击该帧：编辑器光标到该行，选中整行，背景高亮；控制台没有新增输出。
- [x] 制造编译错误（如 `val x: Int = "s"`）：编辑器把出错行高亮，控制台一条可点诊断，点击后定位到同一行同一列。
- [x] 一个抛在库函数里的异常（如 `listOf(1).get(3)`）：首行类型正确，用户帧里能看到调用点行号。
- [x] 没有 `cause` 的失败路径（例如 `HistoryMismatch`）不崩溃，仍显示一条消息。

## Notes

- 不要为了拿栈帧去自己实现求值器：`Error.Runtime.cause` 已经够了，自己实现会把 REPL 片段链的复杂度引进来（见 `KtsSession.kt` 里关于 2.4 注入行为的注释）。
- 帧过滤规则写在 `:core`，不要写在 UI：否则 `--selftest` 与单元测试看不到同一份结果。
- 首行拼 `类型: 消息` 时，`cause.message` 为 null 的情况（如 NPE）只输出类型名，不要输出 `null`。

## Comments

- 2026-12-04: 完成。红—绿顺序：先在 `SessionContract` 加 3 条（类型+用户帧、库异常仍指调用点、`path` 跟着诊断走）→ 实现 `Diagnostics.kt` 与 `KtsSession` 的运行时分支；再 `DiagnosticTextTest` / `ConsoleViewTest` / `ScriptEditorTest` / `KtsIdlePanelTest` → UI 渲染、跳转与高亮。协议改动由 `FramesTest` 的往返用例兜住。
- **协议升到 v2**：请求多一个 `path`（文档身份），应答诊断多 `severity/path/line/column/frames`。两端同包发布，握手比版本号，所以字段对不上会在启动时报错，而不是悄悄错位。`severity` 用显式 code 而不是 ordinal，避免枚举重排后静默改变含义。
- **帧来自 `Throwable.stackTrace`，不解析文本**。过滤规则在 `ktsidle.core.StackFrames`（`internal`），UI 不做任何判断；`--selftest` 因此和单测看到同一份结果。
- **截图抓出一条漏网的过滤规则**：第一版只过滤 `java./javax./jdk./sun./kotlin./org.jetbrains.kotlin./com.intellij.`，验收截图里赫然出现 `[库] at ktsidle.core.DefaultKtsSession.runSnippet (KtsSession.kt:180)` 和 `ktsidle.core.host.HostMainKt.serve`——我们自己的运行时。补上 `ktsidle.` 前缀后控制台只剩两帧：`Line_N_main.xxx` 与 `<init>`。这条是「看截图」抓到的，不是测试抓到的。
- **Shell 片段不带位置、也不带帧**（`Scope.Shell`）：片段的第 1 行不是编辑器的第 1 行，保留位置会让控制台给出一次错误跳转（点「行 1」跳到脚本第 1 行）。代价是 REPL 里的编译错误不再显示行列——v1 会显示，但那个位置本来就指不到界面上的任何地方。这是本工单唯一的行为回退，写进 `Scope` 的注释里。
- **只有位置是链接**：`file:line` 与 `行 L, 列 C` 用自定义 `Attribute`（`ConsoleView.JUMP`）挂跳转目标，其余文字保持普通文本；悬停换手型光标。`jumpTargetAt(offset)` 是测试接缝，和 `inputLineAt` 同级。
- **`reveal` 的选择区间**：有列时从该列选到行尾（编译错误，光标落在出错处），无列时选整行（栈帧）。临时背景用 `Highlighter` 的 painter，编辑或鼠标移入即清除，永不进 undo（`colouring never enters the undo history` 那条测试继续守着）。
- **错误高亮一条诊断一个 mark**，从列到行尾；同区间去重。刻意不做「首末行包成一块」——那会把两处无关错误画成一整片。
- **`path` 为 null 表示未保存**；面板只对「当前文档」的帧跳转，来自别的文档的帧直接忽略，留给 09 做跨标签路由。
- 视觉核对（`distribution/build/acceptance/acceptance.png`）：首行 `IllegalStateException: kaboom` 红色、帧缩进两格且只有位置带下划线、`[库]` 帧浅灰不可点、编辑器整行粉底且选区停在出错列。
- 质量门（功能面）：195 条全绿——core 73 / app 122，含 4 条新增契约（两实现各跑一遍）、11 条帧往返、7 条诊断渲染、8 条编辑器、5 条控制台、3 条面板接线。`--acceptance` 25 项全绿（新增 7 项 S3），净化环境里 `where java` 仍失败；`--selftest` 退出码 0，并打印 `failure reported as 'IllegalStateException: selftest-kaboom' with a frame at line 1`。
- **性能护栏会被宿主负载带偏，记录在此不掩盖**：本轮先后测到 `cold start` 8.1 / 8.6 / 9.3 / 10.0 / 12.9 s（预算 8 s）、`warm round trip` 108–110 ms（预算 100 ms）、`ProcessSessionLifecycleTest` 3 条「10 s 内回到 Ready」间歇失败；负载回落后同一份代码 `:core:test` 全绿（3m51s），单跑这 9 条也全绿（1m40s）。本机 JVM 启动 0.33 s、单核整数基准 361 ms 都正常，但 5 秒采样里 WorkBuddy / DeepSeek harness / node 共吃掉约 9 核·秒——编译这种吃内存带宽的负载被压慢约 2 倍。**没有改预算**（改了等于把「慢十倍」的口子放回来）。另：`org.gradle.parallel=true` 下 `:core:test` 与含 ProcessSession 的 `:app:test` 会并行，计时用例必然互拖，验证时要分开跑。
