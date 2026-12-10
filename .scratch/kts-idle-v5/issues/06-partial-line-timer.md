# 06: 残行的 100 ms 兜底不是定时器，只写一次的半行会一直不可见

**What to build:** 让「无换行的残行最多等 100 ms」这句话在**没有后续写入**时也成立。

**Status:** ready-for-agent
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 每 run 一个 daemon `ScheduledExecutorService`，每 50 ms 扫两条流的 `pending`，`finish()` 里 `shutdownNow()`**。定时器放在 `RunOutput` 而不是 `ChunkedStream`——两条流共用一个，只起一个线程。(b) 借读循环不成立：读循环静默时同样不转；(c) 只改措辞等于放弃 `print` 进度提示这个真实场景。

## 现象

```kotlin
print("loading")        // 无换行、不 flush
Thread.sleep(10_000)    // 这 10 秒里什么都不写
```

这 10 秒里控制台**什么都没有**。`loading` 要等下一次写入、读请求前的 `flush()`，或整次运行结束的 `finish()` 才出现。

进度提示的典型写法（`print("loading")` 后去干重活）因此完全失效——而它失效的方式最坏：不报错、不提示，只是安静地什么都不显示。

## 证据

`Output.kt:64-71`：

```kotlin
override fun write(b: ByteArray, offset: Int, length: Int) {
    ...
    val now = clock()
    if (pending.size() >= chunkBytes || now - lastFlush >= flushMillis) drainAll()
}
```

超时判断只发生在 `write()` 内部。**没有定时器**：不写就不检查，静默的流永远不兜底。

ADR-0046 §4 的原话是「无换行的长段按 **100 ms** / 8 KB 兜底」，读起来像一个定时行为；实现里它是「下次写入时顺便看一眼」。

## 用例为什么没抓住它

`ChunkedStreamTest.kt`：

```kotlin
@Test
fun `a silent stream flushes after the interval`() {
    var now = 0L
    val stream = stream(clock = { now })
    stream.write("abc".toByteArray())
    assertEquals("", text.toString())
    now = 150
    stream.write("d".toByteArray())        // ← 再写一个字节才断言
    assertEquals("abcd", text.toString(), ...)
}
```

用例名说「静默的流在间隔后 flush」，正文却是在 `now = 150` 之后**再写一个字节**才断言——它验的是「下次写入时兜底」，正好是缺陷本身。名字断言了它没验的行为，这也是台账原先敢在「我们」列写「残行 100 ms 兜底」的来源。

同文件 `an unfinished line waits for the end of the run`（`:41-52`）其实已经把真实行为写对了：残行等到 `finish()`。两条用例并排放着，一条说「等结束」，一条名字说「等 100 ms」，矛盾当时没被发现。

## 修法（Q1）

- **(a) 每 run 一个定时任务（推荐）**：`RunOutput` 持有一个 daemon `ScheduledExecutorService`，每 50 ms 扫一次两条流的 `pending`，超期就 `drainAll()`；`finish()` 里 `shutdownNow()`。代价：一个线程 + 生命周期（漏了取消就是泄漏，run 结束必须收）。
- **(b) 用已有的读循环**：接收端已经有帧读取循环，但它只在有帧到达时转——静默时同样不动，等于换个地方重复同一个错误。
- **(c) 只把用例名改掉、把 ADR 措辞改成「下次写入时兜底」**：诚实但放弃了能力——`print` 一行进度提示然后跑长任务这个场景是真的存在，不是理论。

我倾向 **(a)**，并且把定时器放在 `RunOutput` 而不是 `ChunkedStream`：两条流共用一个定时器，只起一个线程。

顺带必须做的：那条用例名改成 `a partial line goes out on the next write after the interval`（描述现状），**另加**一条真的用定时器的用例（真实时钟 + `await` 到出现，或注入可控的 scheduler）。

## 与 05 的关系

05 修「两条流之间的顺序」，06 修「静默时的可见性」。两者都动 `pending` 的排空时机，但修法不重叠：05 是发之前先排空对方，06 是没人发的时候也要排空自己。

**建议先做 05 再做 06**：05 之后 06 的定时器只需扫两条流，不用担心顺序（05 已把「先发对方」这一步放进 `emit`）。

## 测试

- `ChunkedStreamTest`：注入可控 scheduler，只写一次、不写第二次，推进 100 ms → 断言已发出；未到 100 ms → 断言未发出。
- `ChunkedStreamTest`：改掉现有那条名字与断言不符的用例。
- `ProcessSessionTest`：真进程 `print("x")` + 睡 300 ms + 退出，断言 `x` 在退出帧之前到达（打 `@Tag("process")`）。
- 回归：`finish()` 之后定时器不再发块（不能出现「终结帧之后还有块」，ADR-0023 的原子性）。

## 不做

- 不引入用户可调的 flush 间隔配置键——100 ms 是 `ChunkedStream` 的常量，够用；配置项要等有人真的抱怨。
- 不改 8 KB 那条路径（同步检查，本来就是即时的）。
