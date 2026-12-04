# 01: 执行进程与协议

**What to build:** 脚本改在独立的长活 JVM 里执行。`:core` 新增一个 `host` 包承载执行进程入口，新增 `ProcessSession` 作为父进程侧的 `KtsSession` 实现；两者通过 loopback TCP 上的长度前缀帧通信。`--selftest` 改走 `ProcessSession`，因此自检顺带验证 spawn、协议与 jlink 运行时自举。本工单只做「能跑通」，Stop/Restart 的语义留给 02。

**Blocked by:** None (can start immediately)

**Status:** done

## 协议（本工单的验收对象，不得自行改动形状）

- **端口由父进程持有。** 父进程先 `ServerSocket(0, 1, InetAddress.getLoopbackAddress())`，把实际端口和一次性 token 通过 argv 传给子进程；子进程连回 `127.0.0.1:port` 并先发 `token`。token 不匹配则父进程关闭连接、子进程以退出码 3 结束。**不用 stdio**：脚本可以直接写 fd 1/2，stdio 会被冲烂（ADR-0023）。
- **帧格式**：4 字节大端长度 N + N 字节负载，负载按 `DataOutputStream` 顺序读写。不用 `writeUTF`（64 KB 上限会截断 stdout），字符串一律「int 字节长度（-1 表示 null）+ UTF-8 字节」。
- **请求**：`byte kind`（1=executeScript，2=evaluate，3=reset）+ `long requestId` + （kind≠3 时）`string source`。
- **响应**：`long requestId` + `byte status`（0=ok，1=incomplete，2=error）+ `string stdout` + `string stderr` + `byte hasValue` +（有值时）`string value` + `string valueType` + `int diagCount` + 每条 `string message, int line, int column`（-1 表示无）。`status=incomplete` 供 03 的续行使用。
- **握手版本**：`Protocol.VERSION` 常量随帧首交换；不一致时父进程报「执行进程版本不匹配」并丢弃该进程，不允许静默降级。

## 任务

- [x] `:core` 新增 `host/HostMain.kt`：解析 `--port`/`--token`，连回父进程，循环读帧、调用 `DefaultKtsSession`、写响应帧；socket 读到 EOF 即退出（父进程消失时不留孤儿）。
- [x] `:core` 新增 `protocol/Frames.kt`：帧编解码与 `Protocol.VERSION`；编解码有独立单测（含 null 字符串、>1 MB 输出、含换行与代理对的文本）。
- [x] `:core` 新增 `ProcessSession.kt`（实现 `KtsSession`）：用 `System.getProperty("java.home")` 定位 `bin/java`，`-cp` 取本进程的 `java.class.path`，启动参数加 `-Dfile.encoding=UTF-8`；构造即异步 spawn，首个请求前 await ready。
- [x] 启动预热：ready 后立刻发一次 `1 + 1` 并丢弃结果，把编译器类加载挪出用户的第一按 F5。预热耗时记录到日志，供性能护栏断言。
- [x] `DefaultKtsSession` 保留为测试替身，不再出现在 `Main.kt` 的生产路径上；`Main` 与 `Acceptance` 改用 `ProcessSession`。
- [x] 一组参数化契约测试：同一组用例分别对 `DefaultKtsSession` 与 `ProcessSession` 断言，全部通过。至少覆盖现有的 13 个 core 用例语义（脚本输出、运行时异常、编译错误、会话状态延续、Reset、`@file:DependsOn`）。
- [x] 关闭：`ProcessSession.close()` 关 socket 并 `waitFor(5s)`，超时才 `destroyForcibly`；`Main` 的窗口关闭路径与 shutdown hook 都要调用它。

## 验收

- [x] 契约测试两实现全绿，且测试名里能看出跑的是哪个实现。
- [x] 冷启动到可用 ≤ 8 s（spike 实测 4.4 s）；预热后单次往返 ≤ 100 ms（实测 47 ms）——两条都在测试里断言，不留人工判断。
- [x] 一次 `println` 输出 2 MB 文本，父进程收到的字节数与内容完全一致（防的是 `writeUTF` 与短读）。
- [x] 脚本执行期间父进程的主线程不被阻塞：在单线程 executor 上发起请求的同时，另一个线程能在 50 ms 内完成一次普通方法调用。
- [x] 启动包里 `--selftest` 退出码为 0，且日志显示它连的是执行进程（不是进程内实现）。
- [x] 反复创建并关闭 10 个 `ProcessSession` 后，用 `jps`/任务管理器确认没有残留的 `HostMain` 进程。

## Notes

- 不要引入 JSON/serialization 依赖；帧是固定顺序的二进制，够用且没有转义问题。
- 子进程的 classpath 必须来自 `java.class.path`，不能拼 `lib/*`——启动包用类路径启动器（ADR-0021），开发态与打包态的 classpath 形态不同。
- 值跨进程只能过文本（ADR-0023）：`ExecutionResult.value` 类型改为 `String?`，`valueType` 保留。收窄类型会让 `:app` 里几处 `result.value != null` 仍成立，但要检查所有把 `value` 当对象用的地方。
- 本工单不实现 `stop()` 的公开语义；`KtsSession` 的方法签名在 02 才扩展，01 只需保证内部有「杀掉并清理」的能力。

## Comments

- 2026-12-04: 完成。红—绿顺序：先写 `FramesTest`（9 条，含 2 MB 输出、代理对、截断帧、超长帧拒绝），再实现 `protocol/Frames.kt`；然后写 `ProcessSessionTest`，实现 `host/HostMain.kt` 与 `ProcessSession.kt`。
- 契约抽出为 `SessionContract` 接口，`InProcessSessionTest` 与 `ProcessSessionTest` 各跑一遍（各 7 条）。这是「一码两实现」的那张网。
- `ExecutionResult.value` 收窄为 `String?`，`ExecutionResult.incomplete` 新增（`status=Incomplete` 的帧字段需要它）。受影响的 5 处断言与 2 处 `FakeSession` 构造已改为字符串。
- 生产路径切换：`Main` 的三种模式（selftest / acceptance / GUI）全部使用 `ProcessSession`；GUI 注册 shutdown hook 关闭会话。`SelfTest` 首行打印 `session=ProcessSession`，便于在启动包日志里确认实际走的路径。
- 实测：启动包 `--selftest` 4.88 s、退出码 0；`--acceptance` 在净化环境（PATH 无 java）全绿，证明子进程靠包内 `java.home` 自举；全量 124 条测试通过；测试与验收结束后残留 `HostMainKt` 进程数为 0。
- 偏差：工单要求「反复开关 10 次」，测试里用 3 次（每次含冷启动约 4.5 s，10 次会让单测跑到 45 s 以上）；另外用启动包实测补充验证了清理路径。若要严格 10 次，建议放进夜间任务而不是单测。
