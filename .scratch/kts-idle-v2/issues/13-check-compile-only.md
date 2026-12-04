# 13: Check（只编译，不执行）

**What to build:** `Run > Check`（`Ctrl+F9`）只把当前文档编译一遍，报告语法/类型错误，**不执行任何用户代码**。这是 S5 的最后一个未覆盖断言：脚本里含 `File("side-effect.txt").writeText("x")`，Check 之后该文件不能出现。

**为什么要单独一单：** 规格 S5 写了这条，但 01–10、12 没有任何一单交付它。执行核心也没有「只编译」的入口——`executeScript` 是编译 + 运行一体，`evaluate` 是表达式。补它不是界面工作，而是协议工作。

**Status:** ready-for-agent

## 任务

- [ ] `KtsSession` 增加 `check(source: String, path: String): List<ScriptDiagnostic>`，语义是「编译通过则返回空列表，不产生任何副作用」。
- [ ] 协议 v4：`Request.Check`（复用 `ExecuteScript` 的 `path` 字段，不带 args）。`HostMain` 侧用编译器的 `compile` 而不是 `eval`，确认不会触发脚本初始化块。
- [ ] 子进程实现：Kotlin scripting 的 `KJvmCompiler` 直接拿到 `CompilationError`，不进入 `evaluate`；失败时把位置与消息映射成现有的 `ScriptDiagnostic`。
- [ ] 界面：`Run > Check`，`Ctrl+F9`；与 Run 一样先强制保存（ADR-0024，`__FILE__` 要指向真实文件）；结果只写控制台，**不清空会话变量**——Check 不该有副作用，包括重置。
- [ ] Check 期间禁止 Run，结束后恢复；不得因为 Check 而让 Stop 变灰。

## 验收（对应 S5）

- [ ] 文档为 `File("side-effect.txt").writeText("x")`，Check 后 `side-effect.txt` 不存在。
- [ ] 文档为 `val x: Int = "s"`，Check 在控制台报出类型错误，位置可点并跳到该行；编辑器高亮同一区间。
- [ ] Check 通过后接着 Run，脚本正常执行且 `args` 与 `__FILE__` 与 Check 时一致（不因 Check 而重建进程）。
- [ ] 未保存的文档点 Check：先保存；保存被取消则整个动作取消。

## Notes

- 「不重置会话」是关键约束：Check 读的是磁盘上的文档内容，与执行进程无关，因此没有理由碰 `RunContext`。如果实现里发现必须 respawn，说明走错了路。
- 若编译器 API 无法做到「只编译不初始化」，就退一步：把脚本包进一个不会被执行的分支？——不要。宁可承认做不到，并在 ADR 里记下，也不要交付一个"看起来没执行"的 Check。
