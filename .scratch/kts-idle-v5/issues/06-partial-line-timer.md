# 06: 残行的 100 ms 兜底不是定时器 —— 但残行不会滞留（已证伪）

**Status:** `wontfix`（2026-12-10：前提被实测推翻，无行为缺口）

**原判定：** `补（v5-06，缺陷）`——理由是「`print("loading")` 后去干 10 秒重活，这 10 秒里控制台什么都没有」。与 05 同源，也是**读代码推出来的，没有实跑**。

## 更正（实测）

同 05：`PrintStream` 在 `autoFlush = true` 时对每次写入都 flush 底层流（JDK 21 `PrintStream.java:645`，无条件），所以 `print("loading")` 返回时 `ChunkedStream` 已经发出去了。

```kotlin
print("loading")        // 返回时 sink 已收到 Stdout: "loading"
Thread.sleep(10_000)    // 这 10 秒里它一直在屏幕上
```

进度提示不再失效——而且比 100 ms 更快，是「当次即发」。

## 仍然成立的部分

`Output.kt` 里 `flushMillis` 那条分支确实只在 `write()` 里检查，**没有定时器线程**。ADR-0046 §4 的「按 100 ms / 8 KB 兜底」读起来像一个定时行为，实现不是。

但这条分支在 `PrintStream` 路径上永远走不到：每次写入之前，`flush()` 已经把 `pending` 清空了。它只在「有人绕开 `PrintStream` 直接写 `ChunkedStream`」时才有意义——那种情况下它是「下次写入时顺便看一眼」，不是兜底。

因此不修：加一条 daemon 定时器只为了给一条走不到的分支配备份机制，代价（线程 + 生命周期 + 「终结帧之后不许有块」的时序约束）大于收益。

## 顺带修掉的名字

`ChunkedStreamTest` 那条用例名断言了一个不存在的行为：

- 原名 `a silent stream flushes after the interval`（静默的流在间隔后 flush）
- 正文其实是 `now = 150` 之后**再写一个字节**才断言

已改名 `a line older than the interval goes out on the next write`，让它说自己在验什么。台账当年敢在「我们」列写「残行 100 ms 兜底」，来源就是这个名字。

## 残留风险（记录在案，不是待办）

与 05 相同：可见性依赖 `PrintStream` 的 `autoFlush`。`RunOutputTest` 里 `a partial line without a newline is published by the write that produced it` 就是这条保证的守卫。

## 原判断（保留备查，已被推翻）

> 这 10 秒里控制台什么都没有。`loading` 要等下一次写入、读请求前的 `flush()`，或整次运行结束的 `finish()` 才出现。

错在同一个前提：`print` 返回时字节已经不在 `pending` 里了。
