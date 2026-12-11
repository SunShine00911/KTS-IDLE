# 01: 协议 v7 的 Complete / CallTip 请求与宿主反射

**What to build:** 两条新请求（`Complete` / `CallTip`）＋ `DefaultKtsSession` 的命名空间反射。做完之后，界面一行不改也能用 `KtsSession.complete()` 的进程内用例证明候选表是对的。

**Status:** done（2026-12-11：协议 v7、`ScriptNamespace`、`quiet` 旁路、握手拒旧子进程全部到位；`:core:fastTest` 132 例、`:core:test` 198 例、detekt 零报告）

## 现象

- 协议只有 4 种请求：`ExecuteScript(1)`、`Evaluate(2)`、`Reset(3)`、`Check(4)`（`core/src/main/kotlin/ktsidle/core/protocol/Frames.kt:55-66`），`PROTOCOL_VERSION = 6`（`:39`）。界面没有任何通道能问「这个命名空间里有什么」。
- `KtsSession` 接口（`KtsSession.kt`）只有运行、求值、检查、预热、重置、重启——「取候选」这件事**在核心层没有入口**，所以无论前端怎么写补全，都得先在这里开一条路。
- spike 已经证明：宿主侧反射 0.35 ms/次；走 `Evaluate` 探针 233 ms/次，而且 `history.pop()` 会把历史弄坏（`ArrayIndexOutOfBoundsException` / `$$earlierScripts[32] is null`）。见 [spike](../../../docs/spikes/2026-12-11-completion-and-calltip-spike.md) 第 5 节。

## 要做的

### 1. 协议（v7）

- `PROTOCOL_VERSION` 6 → 7；`RequestKind` 加 `Complete(5)`、`CallTip(6)`。
- 请求 payload 复用 `source` 槽（限定符），**不加帧字段**：`EvalRequest` 的形状已经够用。
- 响应复用 `value`：`Complete` 是换行分隔的名字列表，`CallTip` 是一行签名（`null` = 没有可显示的提示）。
- 服务端硬上限 500 条（防失控），显示层的 100 条截断在 `app`（02）。

### 2. 会话接口

```kotlin
fun complete(qualifier: String): List<String> = emptyList()
fun callTip(qualifier: String): String? = null
```

带默认实现，`InProcessSession`、测试替身与 `FakeSession` 不用改。`DefaultKtsSession` 覆写成真反射；`ProcessSession` 覆写成发请求再拆 `value`。

### 3. 反射（建议单独一个对象，别塞进 `DefaultKtsSession`）

`DefaultKtsSession` 已经背着编译器与历史，反射是一段纯函数式的读取，单独成 `ktsidle.core.ScriptNamespace`（或 `Completion`）更容易测：

- **走 `$$earlierScripts` 链，不要走 `superclass`**。Kotlin 2.4 的 REPL 把每行编成独立的 `Line_N_main`，直接继承 `MainKtsScript`；前几行的实例挂在合成字段 `$$earlierScripts: Object[]` 里。按 `superclass` 走只看得到最后一行（spike 第一次就是只捞到 `file`）。
- **名字包括三类**：每行类上的 `declaredFields`（`val`/`var`）、`declaredMethods` 里 public 且非合成的（脚本里的 `fun`）、`declaredClasses`（`data class Point` 这类声明）。三者都是「名字」，一个都不能少。
- **成员解析**：对 `ident.ident...` 求值返回**值**是不允许的，所以只做「解析」——字段读值、无参方法**不调用**。`bump()` 这种带括号的限定符直接返回空。
- **成员来源**：`javaClass` 的 public 方法与非合成字段；`val`/`var` 是字段，所以「字段优先、`getX()` 折叠成属性名」在用户类型上产出 `greeting` 而不是 `getGreeting`。
- **包私有类回退接口**：`listOf(1,2,3)` 的类是 `java.util.Arrays$ArrayList`，`setAccessible` 会被模块系统拒绝（`InaccessibleObjectException`）；改成「成员所在类不 public 时去它的接口上找同名无参方法」。不做这一步，`foo.size` 这类最常见的限定符会全部失手。
- **数组返回空**：`intArrayOf(1,2).javaClass` 上 `declaredFields`/`declaredMethods` 都是空的，不猜。
- **过滤**：`$$earlierScripts`、`res\d+`、`getRes\d+`、`main` 一律不进候选。`args` / `__FILE__` 见 Q1。
- **任何 `Throwable` 一律当空**并写日志：补全弹不出来是小事，为它抛异常是大事。

### 4. 调用提示

- 同一条解析链拿到 callee；用 kotlin-reflect（`method.kotlinFunction`）取 `parameters`，**丢掉第一个隐式接收者**（脚本实例），拼成 `fun name(a: Int, b: String = …)`。
- 拿不到 kotlin 元数据（库函数、Java 方法）就退化成 `name(...)`——与 IDLE 的退路一致（`calltip.py` 对拿不到 `__doc__` 的函数也只给 `(...)`）。
- 目标不是函数（属性、类、值）就返回 `null`。

### 5. 不要让补全把会话说成「运行中」

`ProcessSession.request(...)` 在交换前后无条件 `setState(Busy)`（`ProcessSession.kt:272-290`）。补全走这条路的话，状态栏会在**每次按键后**闪一下「运行中…」、进度条跟着闪，`busyIndicatorVisible()` 还会影响关窗确认等判断。两条要求：

- `request(...)` 加一个 `quiet = true` 的旁路：跳过 `Busy` 的推入与恢复，但**保留**真正的 `Starting` / `Restarting`（子进程确实在拉起时，用户该看到）。
- `ProcessSession.complete` / `callTip` **只在 `state == Ready` 时发**；取 `requestLock` 用 `tryLock`，取不到（说明有请求在飞）立即返回空，**不排队**。`requestLock` 被整个运行期持有（ADR-0023 的原子请求），排队等于让补全等一次 `while(true)`；虽然后台线程堵着不冻界面，但每次按键都堆一个线程不是做法。

## Q1（需要你定）

`args` 与 `__FILE__` 要不要进候选表？

- spike 把它们列进了「服务端就该滤掉」的机器字段。
- 但它们是真实的、README 写明可用的脚本绑定；IDLE 的 `dir()` 也会把 `__file__` 列出来。
- 建议：**保留**，只滤 `$$earlierScripts`、`res\d+`、`getRes\d+`、`main`。用户能看见自己能用什么，比「候选表更干净」重要。

## 测试

- `ScriptNamespaceTest`（core，进程内，不打 `@process`）：
  - 两行会话：第 1 行声明的名字在第 2 行可见（**tripwire**：`$$earlierScripts` 与 `Pair<KClass, instance>` 都不是公开形状，Kotlin 升级先红这条）
  - `res0`/`getRes0`/`$$earlierScripts` 不在候选里
  - `data class Point` 作为声明可见；`Point` 的成员可解析
  - `listOf(1,2,3).size` 走接口回退成功
  - `intArrayOf(1,2)` 的成员为空
  - `bump()` / `xs.filter { … }` 返回空，且**没有副作用**（调用前后 `hits` 不变）
  - 反引号标识符 `` `my value` `` 可解析
- `FramesTest`：`Complete` / `CallTip` 编解码；未知 kind 仍报 `未知的请求类型`；版本号 7。
- `ProcessSessionContractTest`：`complete` 前后 `state` 不变、`evaluate("existingName")` 的历史不变；运行中调用立即返回空且不阻塞。
- 手工验证：在示例脚本里对 `greeting.` 与 `Point().` 各按一次，确认候选质量（不是用例，写进 PR 描述）。

## 不做

- 不 eval 限定符、不猜扩展函数、不猜数组、不缓存候选（0.35 ms/次，缓存只带来失效问题）。
- 不为 Complete 单独开一条连接或线程池：它和 Check 一样是「轻请求」，共用现有连接。

## Comments

### 2026-12-11 交付

**落了什么。** `PROTOCOL_VERSION` 7、`RequestKind.Complete(5)` / `CallTip(6)`（复用 `source` 槽提问、`value` 槽作答，没有新帧字段）；`KtsSession.complete` / `callTip` 带默认实现，`DefaultKtsSession` 覆写成反射、`ProcessSession` 覆写成发请求；`ktsidle.core.ScriptNamespace`（反射）与 `ktsidle.core.CallTip`（签名格式化）各自独立成对象，都不碰编译器。

**Q1 按建议执行：`args` / `__FILE__` 保留。** 只滤 `$$earlierScripts`、`(get)?res\d+`、`main`。理由是这两条是 README 写明可用的脚本绑定，IDLE 的 `dir()` 也不会藏 `__file__`。

**`quiet` 为什么是必需的（实测）。** 不是洁癖：`request(...)` 无条件 `setState(Busy)` 的话，每次按键都会推一次 `Busy` 再推一次 `Ready`，`busyIndicatorVisible()` 跟着闪，而这个字段还被关窗确认读着。旁路做成 `QuietRequest`：先查 `state == Ready`，再 `tryLock`，拿到锁后**再查一次** `Ready`（`stop()` 可能在我们等锁时换掉子进程），任何异常一律回答空并写日志。`ProcessSessionContractTest` 的三条新用例把它钉住：

- `completion leaves the state and the variables alone` —— 补全前后 `state` 不变、`evaluate("existingName")` 的结果不变（没有留下历史条目）；
- `a call tip crosses the process boundary with parameter names` —— `greet` 的提示里 `name: String`、`times: Int = …` 都在，且不含隐式接收者；
- `completion during a run answers empty without waiting` —— 另一线程跑 `Thread.sleep(3000)`，等状态进 `Busy` 后调 `complete("")`，断言立刻返回空且耗时 < 1000 ms（不排队）。

**JDK 版本这件事（重要）。** spike 的 0.35 ms/次与 `history.pop()` 不可回滚是在 **JDK 25** 上测的；ADR-0049 之后基线是 **JDK 21**，所以这里的结论没有一条是照搬 spike 的：`ScriptNamespaceTest` 在 JDK 21 上跑真会话，`Arrays$ArrayList` 那条接口回退正是 JDK 21 拒绝 `setAccessible` 的行为。spike 只当线索用，不当证据——`$$earlierScripts` 的形状仍然由 `ScriptNamespaceTest` 第一例当 tripwire 钉住。

**协议握手（spec 完成标准里的那条）。** 新增 `ProtocolVersionHandshakeTest`（`@Tag("process")`）与它的对手方 `StaleHost.kt`：一个只把 ack 写成 `PROTOCOL_VERSION - 1` 的子进程。断言 `start()` 当场抛 `IllegalStateException`，消息里同时出现「协议版本不匹配」和 `7`、`6`，且会话进 `Unavailable`——不把版本差留到第一次按键（`complete` 的静默路径会把它变成「补全忽然不灵了」）。0.26 s。

**与工单文字的两处小偏差。**
- 「`File(...)` 之类退化成 `(...)`」：改用 `greeting.substring`（库方法，同样拿不到 kotlin 元数据）验证退化，`File` 是顶层函数不是方法，走的是另一条 `callTip` 分支，测它测不到「方法退化」这条；
- 工单写 `fun callTip(qualifier: String)`，实现里参数名叫 `callee`——同一个东西，叫 `callee` 是因为它必须是可调用的目标，`resolve` 也用它。

**测试。** `ScriptNamespaceTest` 11 例（首行可见的 tripwire、机器名过滤、`Point` 声明与成员、`Arrays$ArrayList` 走接口、数组为空、调用型限定符空且 `hits` 不变、反引号、`greet` 的参数名与默认值、`substring` 退化、`Point(...)`、属性不可调用）；`CallTipFormatTest` 7 例（普通/默认值/vararg/泛型/类型变量/空参/null 名字）；`FramesTest` 21 例（两个新 kind 往返、未知 kind 仍报 `未知的请求类型`、版本 7）。

