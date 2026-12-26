---
status: accepted
---

# 审查修复批（审计第六组）：单行正则预算、控制台迭代排水、补全原子撤销、握手失败清树、空值遮蔽、会话回调代际守卫与编码行尾往返

2026-12-24 对成品代码的只读审查确认了 7 个现有测试体系覆盖不到的缺陷：Find in Files 的正则回溯可永久占住唯一搜索 worker，控制台积压数万短项时会递归耗尽 EDT 栈，编辑器补全绕过 ScriptEditor 的撤销记录，握手失败时未回收子进程树与句柄，同名 null 字段遮蔽后仍解析到旧值，SessionController 的交付窗口漏了 generation 守卫，以及 UTF-16 无 BOM 与裸 CR 违背 ADR-0055 的字节往返承诺。本批只修这些行为边界与资源清理，不改协议、文件格式与 ADR-0050 的「反射可及」补全边界。

## 决定 1：正则匹配的 DeadlineText 下沉共享，Find in Files 按行设预算

- 将 `Search` 内的 `DeadlineText` / `SearchTimeout` 提为 `editor/Search.kt` 的 internal 顶层类型，`DeadlineText` 的采样点同时检查截止时间与取消回调。
- `SearchInFiles` 构造参数增加 `matchBudgetMs`（默认 750 ms）；`hitsIn` 为每一行包一层 `DeadlineText`，匹配超时或 `StackOverflowError` 记为该文件匹配失败（计入 `skippedFiles` 并写日志），继续走下一个文件；取消仍返回 `Scan.Cancelled`。
- 每行匹配在采样点同时观察 `cancel`，所以单行内也能响应取消，不再等 `CANCEL_CHECK_LINES` 整行轮询。

## 决定 2：控制台 `appendNextChunk` 改为迭代，异常时在 finally 复位 `draining`

- 用 `while` 循环和显式状态消费 `pendingAppends`，删除诊断分支与普通短项分支的两处同步递归；分块未写完时仍靠 `invokeLater` 让出本轮。
- 用 `try/finally` 保证异常退出时 `draining = false`；未消费的队列原样保留，下一次 `enqueue` 会继续排空，不会永久卡死控制台。只有成功安排下一轮分块才保持 `draining = true`。

## 决定 3：编辑器补全统一走 `RangeEdit` 记录

- `ScriptEditor.replaceRangeRecorded` 改为 internal，并新增 `replaceCompletion(start, length, replacement)` 包装；`CompletionController` 增加可选 `replaceRange` 回调。
- `KtsIdlePanel.attachTypingAids` 为脚本编辑器传入该回调；REPL 输入等普通文本组件仍走原直接文档路径。补全替换清空 `typingRun` 并记成一步 `RangeEdit`，候选长度为 1 时也不会被后续输入吸收进同一个撤销记录。
- 新增 `editor.completeLabel` 文案集中英文资源表。

## 决定 4：`ProcessSession.connect` 将树 Job 与连接提到 try 外，失败时清理完整

- `treeJob` 与 `connection` 改为在 `try` 外声明；握手或 accept 失败时依次关闭连接、`destroyForcibly()` 直接子进程、`treeJob.terminate()` 并 `treeJob.close()`，不再只杀直接子进程。
- 失败路径释放 per-child Job 句柄，孙进程随 `KILL_ON_JOB_CLOSE` 一起回收；成功路径仍把同一 Job 交给 `Child`，后续 `kill()/closeTree()` 行为不变。

## 决定 5：空值字段在同一实例处截断解析

- `ScriptNamespace.lookupRoot` 找到声明该名字的字段即返回其值（即使为 null），不再继续向更早的历史实例回退；较新的 `val x: String? = null` 因此遮蔽旧的同名字段，补全返回空。
- `readMember` 先判断字段是否存在：存在即以字段值为准（null 就不可解析），只有字段不存在时才回退到属性 getter。

## 决定 6：SessionController 的交付窗口也查 generation

- `submit` 在 `closeBlock` 与 `onResult` 之前复核 generation：Stop 落在 work 返回之后、交付期间时，既不再补完成行，也不回调 `onResult`，避免 REPL 输入被清空或 Check 把旧错误重新画回编辑器。
- `deliver` 在每个输出段之间（stdout、stderr、逐条诊断、返回值）复查 generation，Stop 落在两段之间时后续段不再写入控制台。

## 决定 7：UTF-16 只接受带 BOM；行尾归一连裸 CR 一起处理

- `ScriptCodec.decode` 对显式选择的 `UTF16LE` / `UTF16BE` 要求文件带同序 BOM：没有 BOM 时以 `codec.utf16NoBom` 拒绝，而不是打开后保存时悄悄补 BOM 或把反序字节写成乱码。这与 `ScriptEncoding` 的「UTF-16 仅支持带 BOM」相符，保住 ADR-0055 决定 2 的字节 round-trip。
- `checked` 在去掉 `\r\n` 后也把裸 `\r` 归一为 `\n`，保证缓冲区内部只有 `\n`；混合 CRLF + 裸 CR 的文件因此保存时所有换行统一为 CRLF。
- 新增 `codec.utf16NoBom` 中英文文案。

## Consequences

- 新增回归用例：`SearchInFilesTest`（灾难正则按行超时跳过该文件且继续、单行内取消生效）、`ConsoleViewTest`（5 万条短通知积压一次迭代排空且之后仍可输出）、`CompletionControllerTest`（编辑器补全一步撤销并保留前缀、单字符候选不被后续输入吸收）、`HandshakeTimeoutTest`（握手失败后孙进程被终止）、`ScriptNamespaceTest`（null 遮蔽旧 val、null 字段不回退 getter）、`SessionControllerTest`（交付期间 Stop 后续输出与 `onResult` 都被丢弃）、`ScriptFilesTest`（显式 UTF-16 无 BOM 仍拒绝、裸 CR 归一并在 CRLF 保存时统一）。
- 本轮未改 `FindInFilesPanel` 的单 worker 模型；单行预算保证 worker 最坏在每行预算内离开当前任务，后续搜索不再被一条正则永久饿死。
