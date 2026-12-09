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
