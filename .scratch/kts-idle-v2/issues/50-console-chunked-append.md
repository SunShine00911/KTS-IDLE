# 50: 控制台分块追加，大输出不再冻住 EDT

**What to build:** `ConsoleView` 每轮事件循环最多插入 32 K 字符，排队保证顺序；`clear()` 丢弃待写分片。

**Blocked by:** —

**Status:** done

## 现象

`appendOutput` 把整段 stdout 一次 `insertString` 进 `StyledDocument`。8 MB 输出会先让事件线程排版整篇文档、再被杀进程，窗口冻结数秒，看起来和崩溃一样。

## 决策

见 **ADR-0042** 后半：按块写入并让出事件循环；队列按到达顺序消费，stderr 不会插进还没写完的 stdout；清空控制台时一并清队列。

## 任务

- [x] `PendingAppend(text, style, from)` + `ArrayDeque`，`draining` 标记。
- [x] 每块不超过 `CHUNK_CHARS`，块边界不切开代理对。
- [x] 一块写完后同步处理队首的下一条（本身大就自己让出）；整条写完才置 `draining = false`。
- [x] `clear()` 清队列，避免刚清空又被排队分片画回来。

## 验收

- [x] `ConsoleViewTest`：20 000 行输出分段写入后全文一致。
- [x] `ConsoleViewTest`：清空后等待事件队列，文本保持为空。
- [x] 既有控制台用例全绿（小文本仍是一次插入、同步可见）。

## 不做

- 不做按字符上限裁剪历史：裁块由 `trimRuns` 按运行边界做，按字符裁会把栈切一半。
- 不引入定时器/后台线程：所有文档写入仍在 EDT 上。

## Comments

- 2026-12-11: 远端 HEAD `230eac9` 的 CI 红了一条，就是本单的验收用例：`ConsoleViewTest > a large output is appended in pieces without losing any of it`（`ConsoleViewTest.kt:264`，442 条里 1 条失败，`org.opentest4j.AssertionFailedError`）。**原因在用例，不在产品**——旧用例在测试线程上直接 `console.text()` 轮询，而 EDT 正按 32 K 分片 `insertString`；`StyledDocument.getText` 与插入并发时会读到未定型的中间态（文档里还留着 GapContent 的填充字节），断言于是偶发不等。`3fa2135` 把快照改成 `onEdt { console.fullText() }`，读与写都被 EDT 串行化，竞态消失；折叠上线后流式输出在同一轮事件里写完，用例也不再依赖轮询。
- 顺带记一笔行为变化：`appendNextChunk` 的 stream 分支直接走 `folded.append` 并同步递归，不再让出事件循环；32 K 分片如今只作用于 notice、REPL 回显与诊断。ADR-0042 那句「大输出不冻 EDT」现在由折叠承担（文档只留首行 + 提示 + 末 49 行），分片只对未折叠的文本还有意义。
