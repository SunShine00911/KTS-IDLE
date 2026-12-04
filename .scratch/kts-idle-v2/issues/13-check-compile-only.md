# 13: Check（只编译，不执行）

**What to build:** `Run > Check`（`Ctrl+F9`）只把当前文档编译一遍，报告语法/类型错误，**不执行任何用户代码**。这是 S5 的最后一个未覆盖断言：脚本里含 `File("side-effect.txt").writeText("x")`，Check 之后该文件不能出现。

**为什么要单独一单：** 规格 S5 写了这条，但 01–10、12 没有任何一单交付它。执行核心也没有「只编译」的入口——`executeScript` 是编译 + 运行一体，`evaluate` 是表达式。补它不是界面工作，而是协议工作。

**Status:** done

## 任务

- [x] `KtsSession` 增加 `check(source: String, path: String?)`，语义是「编译通过则返回空列表，不产生任何副作用」。
- [x] 协议 v4：`Request.Check`（复用 `ExecuteScript` 的 `path` 字段，不带 args）。`HostMain` 侧用编译器的 `compile` 而不是 `eval`，确认不会触发脚本初始化块。
- [x] 子进程实现：编译不进入 `evaluate`；失败时把位置与消息映射成现有的 `ScriptDiagnostic`。
- [x] 界面：`Run > Check`，`Ctrl+F9`；与 Run 一样先强制保存（ADR-0024，`__FILE__` 要指向真实文件）；结果只写控制台，**不清空会话变量**——Check 不该有副作用，包括重置。
- [x] Check 期间禁止 Run，结束后恢复；不得因为 Check 而让 Stop 变灰。

## 验收（对应 S5）

- [x] 文档为 `File("side-effect.txt").writeText("x")`，Check 后 `side-effect.txt` 不存在。
- [x] 文档为 `val x: Int = "s"`，Check 在控制台报出类型错误，位置可点并跳到该行；编辑器高亮同一区间。
- [x] Check 通过后接着 Run，脚本正常执行且 `args` 与 `__FILE__` 与 Check 时一致（不因 Check 而重建进程）。
- [x] 未保存的文档点 Check：先保存；保存被取消则整个动作取消。

## Comments

**「只编译不执行」不需要新机制。** 工单原本设想引 `KJvmCompiler` 直接拿 `CompilationError`；读代码后发现 `DefaultKtsSession.runSnippet` 里 `compiler.compile(...)` 与 `evaluator.eval(...)` 本来就是两次独立调用——「不执行」只是不调第二次。于是 Check 走的是会话已有的那条编译路径，没有引入任何内部 API。这比设想的实现简单，也意味着行为与 Run 的编译阶段逐字一致（同样的 `@file:Repository` 注入、同样的坐标校验、同样的位置映射），不会有「Check 说能过、Run 说不能」的第二套语义。

**代价在编译器状态，这一条是设计决定的。** 编译一行会把它追加进 REPL 历史。若 Check 用会话自己的 `compilerState`，被检查的文档就成了一条历史记录，下一次 Run 会撞上同一批声明的旧副本——Check 就悄悄改变了 Run 的含义。所以 Check 每次新建一个一次性 `compilerState`，编译完 `dispose()`。`SessionContract` 里 `checking a document does not change what running it means` 是这条的回归点：先 Check 再 Run，必须只打印一次 `42`，不能报重复声明。

代价的另半面：文档若引用 REPL 里的变量，Check 会报未解析。这是诚实的——Check 检查的是「这份文档作为一个独立脚本能不能编译」，不是「它接到谁的临时会话后面能不能编译」。后者不可重现，也不该被一个叫 Check 的按钮背书。

**`path` 收 `String?`，不是工单写的 `String`。** 与 `executeScript(source, path: String?)` 对称：Host 侧 `request.path ?: hello.path` 可能都为空，此时诊断只是一条没有位置的消息。`ProcessSession.check` 传 `context = null` 是关键——`ensureChild(null)` 接受任何活着的子进程，不触发上下文切换，所以 Check 不会 `retireChild`，`__FILE__` 与 `args` 原样保留。

**协议 v4 没有增加任何一个帧字段。** `RequestKind.Check(4)` 复用 `ExecuteScript` 的 source + path 布局，响应仍是 `diagnostics` 那一栏，`stdout`/`stderr` 恒空、`status` 由 errors 决定（空 → `Ok`）。版本号仍然要动：旧子进程收到 code 4 会抛「未知的请求类型」，那种失败发生在握手里更好。

**控制台也有「块」。** Check 不是运行，但它同样可能很长（一次依赖解析就是几十行），所以 `RunBlocks` 加了 `Action` 区分措辞（`检查通过` / `检查失败（N 个错误）`），而 `trimRuns` 的边界正则改成同时认 `—— 运行 ` 与 `—— 检查 `。不这样做的话，Check 块永远不会被裁剪——只裁整块的策略会把它一直留在最前面。

**快捷键是 `Ctrl+F9`。** 与 JetBrains 系列一致，也是用户手已经在的地方。业务键位不受 `\`Shift+F5`（Stop）`影响。

测试：`SessionContract` 6 条（两个实现各跑一遍）、`FramesTest` +2（Check 往返、版本号与 code 唯一性）、`SessionControllerTest` +4、`KtsIdlePanelTest` +4、`ConsoleViewTest` +2、`--acceptance` 第 11 步（6 条断言，其中「Check compiled without running the document」与「Check left the session variables alone」在 `AcceptanceTest` 里也做成了硬断言，避免验收静默通过）。
