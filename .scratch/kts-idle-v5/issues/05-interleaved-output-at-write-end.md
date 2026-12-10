# 05: stdout 与 stderr 没有在写入端合并，残行顺序会翻

**What to build:** 让「脚本先写什么，控制台就按什么顺序出现」在**残行**（无换行的 `print`）上也成立，而不是只在整行上成立。

**Status:** ready-for-agent（Q2 仍未答，但它只关乎文档，不阻塞本单）

**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) `emit()` 之前先 `drainAll` 对方流的残行**。理由：行级顺序已经是对的，缺的只是「半个行」这一层；真正写入端合并要重写 `ChunkedStream` 的边界与着色逻辑，留给「什么时候需要跨流字符级保序」那个还没出现的问题。残留代价已知：对方残行若以半个 UTF-8 字符结尾，顺序会差一个字符。

## 现象

```kotlin
print("loading")        // 无换行、不 flush
System.err.println("failed")
```

控制台先出 `failed`，再出 `loading`。脚本的写入顺序被颠倒。

## 证据

`Output.kt:185-186`：

```kotlin
private val stdoutChunks = sink?.let { ChunkedStream(OutputChannel.Stdout, it) }
private val stderrChunks = sink?.let { ChunkedStream(OutputChannel.Stderr, it) }
```

两个 `ChunkedStream`，各有各的 `pending` 与 `lastFlush`（`Output.kt:53-58`）。`out()` / `err()` 返回两条互不相干的 `PrintStream`（`:191-192`）。

于是：

- **整行**顺序是对的：`println` 触发 autoflush → `write()` → `drainLines()` 立刻发出。两条流各自即时，写入顺序即到达顺序。
- **残行**顺序是错的：`print("loading")` 不触发 autoflush，字节停在 stdout 的 `pending`；紧随的 stderr 整行立刻发出；`loading` 要等 stdout 下次写入、`flush()` 或 `finish()` 才出现。

`flush()` 只在读请求前被调（`KtsSession.kt:304` 的 stdin 回调）与 `finish()`；`finish()` 在整次运行结束时。所以「先 print 再报错」这种最常见的进度提示写法，顺序必翻。

## 与 ADR 的关系（必须先说清）

ADR-0046 §3 写的是：

> 合并必须发生在**写入端**：子进程把两条 `PrintStream` 指向同一个 writer，于是块的真实产生顺序就是程序的写入顺序。接收端拿到两条独立的管道再按到达时间合并只能靠时间戳猜。

现在的实现是「两条独立的流，各自缓冲、各自成块」——**正是 §3 明确否定的那个形态**，只是否定的是接收端版本，实现把它挪到了发送端内部，病根一样：块边界产生在缓冲之后，顺序就成了碰巧。

这一条不需要新 ADR（§3 已经定了方向），是**实现没照 ADR 做**。但它牵动两句已发布的话：

- `docs/releases/0.2.0-alpha.1.md:31`：「stdout 与 stderr 现在是**一个有序流**」。
- README 已知问题 2 的删除（0.1 线那条「先来后到不一定保序」）。

按 `AGENTS.md` 的纪律，这里显式说明：**这两句当前不成立**，且不是「措辞过宽」，是残行层面的真实反例。

## 修法（Q1）

- **(a) 发出前先排空对方（便宜，推荐先做）**：在 `emit()` 之前，把**另一个**流的 `pending` 残行 `drainAll()` 掉。对方 `pending` 里的字节一定更早写入，所以先发它就对。改动：两条流互相持有引用 + 一行调用。残留：若对方残行以半个 UTF-8 字符结尾，那半个字符仍留在后面，顺序差一个字符（可接受，且 `drainAll` 本来就不会切碎字符）。
- **(b) 真正写入端合并（照 §3 字面）**：一个 `pending` 缓冲，每次 `write()` 记录该段字节的 channel，drain 时按 channel 切块。代价：`ChunkedStream` 的 `channel` 从构造参数变成每次写入的参数，`RunOutput.out()/err()` 变成同一个 sink 的两个视图。更彻底，但要重写这个类的边界，且着色逻辑（按块 tag 上色）要在切块处一并改。

我倾向 **(a)**：一行级顺序已经对了，残行只是「半个行」的可见性问题，用最小改动把顺序补上；把 (b) 留给「什么时候需要跨流字符级保序」那个还没出现的问题。

## Q2（需要你定）：已发布的那句话怎么处理

`0.2.0-alpha.1.md` 是已发布版本的说明，改它就是改历史。

- (a) 不动 alpha.1，在**下一个版本**的发行说明里写「更正」段，并把 README 已知问题加回一条（我倾向这个）。
- (b) 直接改 alpha.1 那句话，并同步 README。

## 测试

- `RunOutputTest`（新建）：`out().print("loading")` → `err().println("failed")` → 断言 sink 收到的第一块以 `loading` 开头。
- `ProcessSessionTest`：起真进程跑 `print("loading")` + `System.err.println("failed")`，断言块序（打 `@Tag("process")`，ADR-0035）。
- 回归：单流场景（只有 stdout、只有 stderr）块数与内容不变。

## 不做

- 不改协议：帧格式、`stream` 标签、单帧上限都不动，只改子进程内部谁先成块。
- 不碰接收端的合并逻辑（`RequestOutput`，`HostMain.kt:187`）——顺序不该在那里猜。
