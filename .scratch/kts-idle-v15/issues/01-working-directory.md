# 01 运行目录绑定文档（cwd）

**决策：** ADR-0072 决定 1–3

## 问题

执行进程由本程序 spawn，`ProcessSession.connect` 的 `ProcessBuilder` 没有 `.directory(...)`，子进程继承启动器目录：`File("in.txt")` 读到的是启动器旁边而不是 `.kts` 文件旁边（README 已知问题第 2 节）。classpath 已由 `Classpath.absolutize` 绝对化，前置条件只剩 cwd 归谁、无名文档用什么目录。

## 验收

- `RunContext` 增加 `workingDirectory: Path`，与 `path`、`args` 同级；`RunContext.of(path, args, workingDirectory = null)` 在 `null` 时取文档路径的父目录（`PathIdentity.of` 规范化），显式值则覆盖；`sameAs` 同时比对 args、文档路径与工作目录（`PathIdentity.same`）。
- `KtsSession.executeScript` / `KtsSession.prepare` 末尾加 `workingDirectory: String? = null`（KDoc 写清 `null` = 按文档目录推导、显式 = 覆盖，以及 `DefaultKtsSession` 不改 JVM 工作目录）。`DefaultKtsSession` 与全部测试替身（`FakeSession`、`SessionControllerTest` 里的匿名 `KtsSession`）同步签名；`FakeSession` 记录最后收到的 `workingDirectory`（运行与预热分开记）。
- `ProcessSession.connect(context)`：`context != null` 时 `.directory(context.workingDirectory.toFile())`；`context == null` 保持不设。
- 界面：`SessionController.runScript` / `prepare` 透传 `workingDirectory`；`KtsIdlePanel` 的 `startRun`、`armSession`（保存后预热）、`ScriptEditor` 无、打开文件预热与 `documentForUntitled` 之后的运行走同一判定——`tab.file == null` 传 `System.getProperty("user.dir")`，已绑定文件传 `null`。
- `SelfTest`：预期 cwd 改为 `scriptFile.parentFile` 的绝对路径，更新注释与输出行。
- 用例：
  - 新增 `RunContextTest`：默认取父目录、显式覆盖生效、同路径同参数不同工作目录 `sameAs == false`、同目录相等。
  - 新增 `ProcessSessionWorkingDirectoryTest`（`@Tag("process")`）：已保存脚本的 `user.dir` 是脚本目录且 `File("probe.txt").writeText(...)` 落在那；显式覆盖目录生效；同路径换工作目录触发重启且输出「上下文已改变」提示。
  - `SessionControllerTest`：`runScript` 与 `prepare` 把 `workingDirectory` 透传给会话。
  - `PanelSessionTest`：未保存文档 F5 与预热传启动器目录；已保存文档 F5 传 `null`（由核心按父目录推导）。
  - `SelfTestTest` / `SelfTestProcessTest`（后者 `@Tag("process")`）随新预期保持通过。
- 不改协议（仍 v7）、不碰 Check 路径（Check 不建上下文）。
