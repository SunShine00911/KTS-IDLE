---
status: accepted
---

# 标准输入在 v0.1.x 只做「运行上下文里的批量输入」，交互式留待下一个大版本

ADR-0023 的理由里写着「Stop、stdin、隔离、崩溃自愈、真实退出码五项一次买断」。进程边界确实买断了其中四项，**stdin 只买断了一半**：请求/响应分家成立了，但线没接——`ProcessBuilder` 没设输入重定向，子进程的 stdin 是一条无人写、也永不关闭的管道。

实测（临时探针，跑完删除）：`readln()`、`readLine() ?: break`、`Scanner(System.in)` + `IntArray(n){ sc.nextInt() }`、`readlnOrNull()`、`System.in.bufferedReader().readLines()` 五种写法**全部无限挂起**，5 秒无回答、状态恒 `Busy`；`stop()` 1 ms 返回、约 4.0–4.1 s 回到 `Ready`，卡住的请求以 `SessionReplacedException` 收场。界面没有任何输入入口，`Run with Arguments` 只能传 argv，`echo | gradlew :core:runScript` 也读不到管道（Gradle JavaExec 不转发 stdin）。

同一批探针还测出三件决定实现方式的事实：

- **`setIn` 换流即时生效**：`setIn(A) → readln → setIn(B) → readln` 两次分别读到 A、B 的首行，`System.in` 不是一次性绑定的 `BufferedReader`。→ 每次运行换一次输入流在进程内可行，不必重启执行进程。
- **注入必须用内存流**：1.2 MB / 20 万行，`readln()` + `FileInputStream` 1736 ms，`readln()` + `ByteArrayInputStream` 37 ms，`readLine()` + `ByteArrayInputStream` 23 ms。`readln` 逐字节读，速度完全取决于底层 `read()` 的成本。→ 绝不能接裸管道让 `readln` 逐字节 syscall。
- **输出不是流式的**：脚本 t≈0 打印菜单、再睡 5 秒，预热后的会话在 2.0 s 时控制台仍只有表头，7.0 s 时两行 MENU 连同表尾一次性出现。→ 有 stdin 也做不了「看着菜单再决定敲什么」。

**决定：v0.1.x 只做批量输入；交互式不在这一线。**

- 运行上下文（ADR-0024）加一项**标准输入文本**，归属文档（与 ADR-0030 的运行参数同构），随请求过协议。
- 新增字段可选，缺省即空输入。
- 执行侧在跑脚本前 `System.setIn(ByteArrayInputStream(输入文本的 UTF-8 字节))`。
- **空输入 = 立即 EOF，不是挂起。** 这一条是本次改动的实际收益：上面五种写法从「永久挂起、只能 Stop」变成「跑完、报 EOF、可继续」——`readlnOrNull()` 得 `null`，`readln()` 抛 `ReadAfterEOFException`，`Scanner.nextInt()` 抛 `NoSuchElementException`。
- **不做**：控制台里的「等待输入」行、往管道写数据的通道、输出分块推送。这三件互为前提，属下一个大版本（见 ADR-0036）。

**为什么不算破坏性变更**：逻辑上 stdin 是「缺省为空输入」的可选输入，没有调用方依赖「读 stdin 会永久挂起」这个行为。帧布局确实多了一个字段，所以协议号从 4 升到 5——两端同包发布，握手会拒绝版本不匹配的旧子进程，不存在一个半懂半不懂的读者。这也是 ADR-0036 允许的范围：只增不改，跨版本由握手把错误变成启动失败而不是静默错位。

**Considered options**:

- **只加提示，不接线**（挂满 N 秒在控制台写「脚本在等待标准输入，本程序没有输入口」）：成本最低，但用户拿到的仍是「不能跑」；而且要把「等待」和「算得慢」区分开，得先有超时或状态推断，反而引入新的误报。排除——它治的不是这个病。
- **交互式 stdin（控制台逐行答，像 Python IDLE 的 `input()`）**：与「脚本执行是一次无回话的请求」直接冲突，需要输出分块推送 + 输入通道 + 「等待输入」态，并重写 Stop 的语义（现在 Stop 杀进程、丢会话，对一次交互式会话来说等于把整段对话删掉）。这是下一个 major 的主体，不是 0.1.x 的补丁。
- **只流输出、输入仍预先给全**：中间台阶，能让用户看见提示但还不能还嘴。它单独做的价值不如和交互式一起做——一次协议改动能同时兑现两件，分两次改要付两遍迁移成本。暂不做，等 major 一起。

**Consequences**:

- ADR-0023 的「五项一次买断」表述按本文修正：stdin 分两半，批量在 0.1.x，交互式在下一个 major。
- 文档（或输入框旁的提示）需要一句话说明：**`Scanner` 与 `readln` 不要混着读同一份输入**。实测 `Scanner.nextInt()` 会预读 8192 字节（`InputStreamReader` 的解码缓冲，边界不看行），之后 `readlnOrNull()` 拿到的是错位的后半行——不报错，静默给错数据。这是用户代码行为，IDLE 不做 shim。
- 输入文本的编码固定 UTF-8，与输出一致；不要跟随平台 `file.encoding`。
- 与 stdin 无关但同批测出的两条，另行开工单，不进本 ADR：stdout/stderr 交错顺序在分字段回传时丢失；单帧 64 MB 上限触发时以 `SessionCrashedException: 执行进程通信中断` 收场，输出全丢且会话重置，文案指向错误的原因。
