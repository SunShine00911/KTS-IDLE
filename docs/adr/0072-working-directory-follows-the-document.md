---
status: accepted
---

# 运行目录跟着文档走：已保存脚本的工作目录是脚本所在目录，无名文档保持启动器目录

2026-12-28，重启 feature 演进后的第一批（v15-01、v15-07）。ADR-0024 把「不承诺 cwd」留成待新 ADR 决策的悬项：执行进程是我们自己 spawn 的，`ProcessBuilder.directory` 能设初始工作目录（更正见 `docs/spikes/2026-12-07-idlelib-gap-analysis.md` 末节）；三条前置约束里，classpath 绝对化已经在 `ProcessSession.childClasspath`（`Classpath.absolutize`）里做完，剩下的要定的是：cwd 归谁，以及无名文档用什么目录。

## 决定 1：cwd 进 `RunContext`，spawn 时确定、变化即重置

- `RunContext` 增加 `workingDirectory: Path`，与 `path`、`args` 同级：执行进程在 spawn 时拿到它，进程内不可变。`RunContext.sameAs` 同时比对参数、文档路径与工作目录（工作目录走 `PathIdentity.same`，Windows 不分大小写）；任何一项变化都走既有的「杀进程重建 + 可见重置提示」路径，不新造机制。
- `RunContext.of(path, args, workingDirectory = null)`：`workingDirectory` 为空时取文档路径的父目录（规范化走 `PathIdentity.of`）。有文档的 Run 与预热（`prepare`）默认就是脚本所在目录，调用方不必再算一次。
- `KtsSession.executeScript` 与 `KtsSession.prepare` 在参数表末尾加可选 `workingDirectory: String? = null`，语义同上：`null` 表示按文档路径推导，显式值表示覆盖（只给「文档没有所在目录」的情形用）。
- `ProcessSession.connect(context)` 在 `context != null` 时给 `ProcessBuilder` 挂 `.directory(context.workingDirectory.toFile())`；`context == null`（无上下文的裸 `start()`）维持继承启动器目录。`DefaultKtsSession` 不改 JVM 工作目录（JVM 没有 `chdir`），只让 `RunContext` 的比对包含它，作为进程内替身保持签名一致。

## 决定 2：无名文档保持启动器目录

- ADR-0032 的无名文档从 `~/.kts-idle/temp.kts` 运行；照「文档父目录」推导会把 cwd 变成 `~/.kts-idle`，用户的相对写入会落进内部清理目录。界面层在 `tab.file == null` 的 Run 与预热里显式传启动器目录（`System.getProperty("user.dir")`），已保存文档传 `null` 让核心按父目录推导。核心不认识 scratch 概念。
- `StartRun`、保存后预热（`armSession`）与打开文件预热三处走同一条判定：未保存文档 → 启动器目录；已绑定文件的标签 → `null`。

## 决定 3：协议、自检与文档

- 线协议不变（仍 v7）：cwd 只由父进程在 spawn 时设定，握手帧的 `(path, args)` 与请求帧都不加字段。
- `--selftest` 的脚本用临时目录里的文件运行，预期 cwd 改成该临时文件所在目录（原先断言等于启动器目录的那行同步改写）——它仍是「上下文确实交给了子进程」的端到端证据。
- README 已知问题原第 2 节（相对路径按启动器目录）删除，规则改写进「能做什么」；ADR-0024 的「不承诺 cwd」一条标注由本 ADR 修订。

## Considered options

- **由请求携带 cwd**：与 ADR-0024「上下文在进程内不可变」冲突；换目录就得换进程，却绕过了可见的重置提示。排除。
- **无名文档用用户主目录**：比启动器目录更常「看起来合理」，但改变了现有行为，还把未保存脚本的相对读写搬离启动器旁边。排除。
- **无名文档用 scratch 目录**：相对写入会落进 `~/.kts-idle`，启动清扫只删 `temp.kts`，用户文件被留在内部目录里。排除。

## Consequences

- **行为变化（预期）**：已保存脚本的 `File("in.txt")`、`readText("data.csv")` 相对脚本所在目录解析；依赖「相对路径落在启动器目录」的脚本会换目录，写进发行说明。无名文档行为不变（仍是启动器目录）。
- 同一路径的文档若工作目录不同（目前只出现在无名文档与保存后的真实路径之间）会触发一次会话重置并给出现有提示；同文档、同参数、同目录不重置。
- 开发者注记：`:core:runScript` 调试入口走 `DefaultKtsSession`，不改 JVM 工作目录，相对路径仍是启动器目录；它不面向用户，与窗口行为的差别仅此。
- 回归用例：`RunContextTest`（默认父目录、显式覆盖、同路径不同目录不 `sameAs`）；`ProcessSessionWorkingDirectoryTest`（`@Tag("process")`：已保存脚本的 `user.dir` 与相对读写落在脚本目录、显式覆盖生效、换工作目录触发重启）；`SelfTest` 期望改为临时文件父目录（cwd 比较走 `PathIdentity.same`，容忍符号链接路径）；界面转发见 `SessionControllerTest` / `PanelSessionTest` 的新用例；应用内帮助文案与 `HelpTextTest` 事实断言同步。
- 验证（2026-12-28 实测）：`./gradlew detekt`、`:core:fastTest`、`:app:fastTest` 通过；`./gradlew build` 通过（含 `@Tag("process")` 全量测试）；`:distribution:checkBundle` 末行 `SELFTEST OK`，自检输出 `cwd=C:\Users\SUNSHI~1\AppData\Local\Temp`（即临时脚本所在目录）。新增用例 14 条：`RunContextTest` 4、`ProcessSessionWorkingDirectoryTest` 4（`@Tag("process")`）、`SessionControllerTest` 2、`PanelSessionTest` 4；`SelfTestTest` / `SelfTestProcessTest` 随新预期保持通过。另为 `ProcessSessionLifecycleTest` 的虚拟脚本路径补建父目录（cwd 现在按文档父目录解析，目录必须存在）。
