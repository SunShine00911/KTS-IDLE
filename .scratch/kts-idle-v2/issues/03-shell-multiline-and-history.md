# 03: Shell 多行输入、续行与历史

**What to build:** 控制台底部的单行输入框换成可增长的多行输入区：能输入函数、`when`、多语句块；未写完时自动进入续行而不是报语法错；历史按前缀过滤，旧输入可点回填。

**Blocked by:** 01（续行依赖 `status=incomplete` 这一帧字段）

**Status:** done

## 任务

- [x] `ReplInput` 从 `JTextField` 换成 `JTextArea`（或等价的单文档组件）：默认 1 行高，随内容增长，上限 8 行后内部滚动；`Shift+Enter` 插入换行，`Enter` 提交；`↑`/`↓` 仅在单行或光标处于首/末行边界时切换历史，多行时优先移动光标。
- [x] 续行状态：提交后若核心返回 `incomplete`，**保留原文与光标**、提示符从 `>>>` 变为 `...`、不再把文本记入历史；下一次提交把两段拼成一次求值（用换行连接）。判据来自核心的编译结果，不做括号配对的本地猜测。
- [x] 历史：`SubmissionHistory` 改为前缀匹配——输入 `pri` 后 `↑` 只在以 `pri` 开头的条目里循环；当前草稿在开始浏览时暂存，`↓` 越过末端后还原草稿，退出前缀浏览也一样。
- [x] 控制台点击回填：点击以 `>>> ` 开头的行，把该行内容放回输入区，**不执行**；输入区已有未提交内容时追加在末尾还是替换，由 `Enter` 前的提示决定——本工单取替换并保留撤销（`Ctrl+Z` 可回退）。
- [x] 输入区高度变化时，控制台可视区域不得跳动（输入区在 `BorderLayout.SOUTH`，需要 `revalidate` 后把滚动条保持在底部）。

## 验收（对应 S1）

- [x] 输入 `fun f() =` 回车 → 进入续行（提示符变 `...`，文本保留）；再输入 `42` 提交 → 一次求值成功；接着 `f()` 得到 `42`。
- [x] 多行提交只产生一次求值（用一个 `println` 计数脚本断言，控制台只出现一次）。
- [x] 输入 `pri` 后 `↑` 只命中以 `pri` 开头的历史；`↓` 回到草稿 `pri`。
- [x] 点控制台上一条 `>>>` 行：输入区文本等于该行内容，且控制台没有新增输出（未执行）。
- [x] 输入 10 行内容后输入区内部滚动，控制台最后一行仍可见。

## Notes

- 续行不要用「数括号」实现：Kotlin 的 `when`、lambda、字符串模板都会骗过静态计数，而编译器已经知道答案。
- 历史仍是内存态即可（v1 就是），持久化不在本工单。
- `ReplInput.pressEnter()` 这类测试接缝要保留并适配新组件；现有 `KtsIdlePanelTest` 的断言要一起更新。

## Comments

- 2026-12-04: 完成。红—绿顺序：`SubmissionHistoryTest`（新增 4 条前缀用例）→ `SubmissionHistory` 的 `matches` 过滤；`ReplInputTest`（13 条，含 Shift+Enter、8 行封顶、多行光标边界）→ `ReplInput` 换成 `JTextArea`；`ConsoleViewTest`（3 条）→ 点击回填；最后 `KtsIdlePanelTest` 3 条把「续行 / 一次求值 / 点击不执行」串到面板上。
- **提交只能是两段式**：`incomplete` 只有编译器知道，且答案随求值回包异步到达。所以 `ReplInput.submit()` 只上交文本、**不清空**，由 `settle(submitted, incomplete)` 决定清空还是转 `...`。先清空再回填在冷启动首次编译（3.8 s）时看起来像故障，这也是它不用「提交即清空」的原因。`SessionController.evaluate` 增加 `onResult` 回调，并把 incomplete 结果在控制台静默（它不是错误，编译器那句 “expecting more input” 只会被读成失败）。
- **回显按差量**：续行时输入区仍保留上文，所以回显只写增量（`... ` + 去掉上文前缀的部分），否则控制台会把同一段代码印两遍。
- **前缀历史采用「有匹配才过滤」**：草稿匹配不到任何条目时退回全量历史。严格过滤会让任何非空草稿（例如 `half typed`）把 ↑ 变成哑键，等于回退了 v1 的「按 ↑ 调上一条」。这条与 v1 的 `history up keeps an unsent draft` 用例直接冲突，选了保留旧行为。
- **光标移动不用 `caret-up` action**：它走渲染视图，组件未上屏时抛 NPE（测试里复现），故按字符串算行首列宽自行移动；顺带让多行缓冲里 ↑ 只在首行边界才切历史。
- 视觉核对：验收截图里控制台依次出现 `>>> fun acceptanceSquare(n: Int) =` / `...     n * n` / `>>> acceptanceSquare(7)` / `=> 49  (kotlin.Int)`，输入区一行高、提示符顶对齐。
- 新增 `SessionContract` 一条（两实现各跑一遍）：`fun f(n: Int) =` 必须是 `incomplete` 而非编译错误，补完后可调用得到 49。这条是「Shell 敢把提示符交给编译器」的前提，也是升级 Kotlin 时最先该炸的地方。
- **偏差**：工单验收里「输入区高度变化时控制台可视区域不得跳动」已实现（`ConsoleView.attachInput` 监听 `componentResized` → `revalidate` + `scrollToBottom`），但没有断言——无头环境下滚动条几何值不可靠，硬断言会变成假绿。改为截图人工核对。
- 质量门：全量 161 条通过（core 65 / app 96）；`--acceptance` 18 步全绿（新增 5 步 S1，净化环境 PATH 无 java）；`--selftest` 5.25 s / 退出码 0；残留 `HostMainKt` 进程 0。
