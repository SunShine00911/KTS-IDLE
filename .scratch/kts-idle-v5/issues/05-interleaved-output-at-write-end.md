# 05: stdout 与 stderr 没有在写入端合并 —— 但残行顺序不会翻（已证伪）

**Status:** `wontfix`（2026-12-10：前提被实测推翻，无行为缺口）

**原判定：** `补（v5-05，缺陷）`——理由是「两个独立的 `ChunkedStream` 各自缓冲，残行会滞留，于是 stderr 的整行越过 stdout 的残行」。这个理由是**读代码推出来的，没有实跑**。

## 更正（实测）

`print("loading")` 不会把字节留在 `pending` 里。`RunOutput.out()` / `err()` 返回的 `PrintStream` 是 `autoFlush = true`：

```kotlin
fun out(): PrintStream = PrintStream(stream(OutputChannel.Stdout), true, UTF_8)
```

而 `PrintStream` 在 `autoFlush` 时对**每次**写入都 flush 底层流：`implWrite(byte[] buf, int off, int len)` 最后是 `if (autoFlush) out.flush();`（JDK 21 `PrintStream.java:645`，无条件）。`print(String)` → `implWrite(String)` → `textOut.flushBuffer()` / `charOut.flushBuffer()`，而 `charOut` 的底层流就是 `PrintStream` 自己（`PrintStream.java:118`：`new OutputStreamWriter(this, charset)`），所以那一步会走回 `implWrite(byte[])` 并触发 flush。

结果：**每写一次，`ChunkedStream.flush()` 就被调一次**，`flush()` 把残行连同完整行一起发出去。残行不跨调用滞留，顺序无从翻转。

实测序列（本机 JDK 21.0.13.1，autoFlush=true 时 `print` 也调底层 `flush`；autoFlush=false 时不调）与用例 `core/src/test/kotlin/ktsidle/core/RunOutputTest.kt`（5 条，全绿）都指向同一结论：

```
out().print("loading")  →  sink 立刻收到 Stdout: "loading"
err().println("failed") →  sink 随后收到 Stderr: "failed\n"
```

## 仍然成立的部分

ADR-0046 §3 要求「合并发生在写入端」，实现是**两条独立缓冲**——结构上确实没照 §3 做。但 §3 的目的（块的真实产生顺序等于写入顺序）由 `autoFlush` 这一层外部保证达成了，用户看到的就是写入顺序。

因此不修：改结构不会改变任何可见行为，只会引入 `ChunkedStream` 边界重写的风险。

## 残留风险（记录在案，不是待办）

这条保证**不在 `ChunkedStream` 内部**，它依赖两处外部事实：

1. `RunOutput.out()/err()` 用 `autoFlush = true` 构造 `PrintStream`；
2. 脚本不绕过 `PrintStream` 直接写 `ChunkedStream`。

任一条被破坏，顺序就退回「残行滞留、后写的整行越过它」。`RunOutputTest` 是这条保证的守卫——它断言的是**当前可见行为**，谁改了 `autoFlush` 或绕开 `PrintStream`，它会红。

## 对已发布文档的结论

- `docs/releases/0.2.0-alpha.1.md:31`「stdout 与 stderr 现在是一个有序流」：**成立**，不必更正。
- README 已知问题里 0.1 线那条「先来后到不一定保序」的删除：**成立**，不必加回。

（原先写的「这两句当前不成立」是错的，此处更正。）

## 原判断（保留备查，已被推翻）

> `print("loading")` 不触发 autoflush，字节停在 stdout 的 `pending`；紧随的 stderr 整行立刻发出；`loading` 要等 stdout 下次写入、`flush()` 或 `finish()` 才出现。

错在「`print` 不触发 autoflush」这一步：autoflush 只是**命名**，`implWrite(byte[])` 的 flush 不区分是否带换行。
