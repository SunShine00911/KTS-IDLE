---
status: accepted
---

# 启动包内置示例，验收在全新解压目录的净化环境里跑真实界面

工单 07 要证明「打开示例 → 运行 → REPL 继续 → 在没装 JDK 的机器上重复」。三件事各有一条取舍。

## 1. 示例脚本随包分发

仓库根 `examples/` 整体复制到启动包根的 `examples/`，`bundleZip` 一并带上。默认两个：

- `demo.kts` —— 无依赖，验证「打开 → 运行 → 控制台」的主链路；
- `dependencies.kts` —— 声明 `@file:DependsOn` 的第三方库，验证解析与缓存。

打开方式沿用既有行为：`bin/kts-idle.bat examples\demo.kts`，或在界面里「文件 → 打开…」。**不新增「示例」菜单**：v1 界面按 ADR-0015 / 0007 从简，示例只是几个文件，多一个入口就多一处要维护的 UI 状态（未保存提示、最近打开、路径失效）。

**Considered options**：把示例编译进 jar 资源（用户打不开、改不了，也演示不了「编辑器」）；首次启动自动装载示例（会污染「新建即空白」的直觉，且未保存提示会立刻亮起）。

## 2. 验收驱动 `--acceptance` 走真实面板与真实动作

`--acceptance` 在进程内构造真的 `KtsIdlePanel`（要截图时构造真的 `IdleFrame` 并显示），用 `runAction.actionPerformed(...)`、`resetSession()`、`submitRepl(...)` —— 也就是 F5、菜单、控制台输入实际调用的那些入口，而不是另写一条「核心直连」的旁路。步骤与断言写死为脚本的输出，失败时返回非零退出码并逐条报出差异。

**理由**：工单 06 的遗留正是「`javaw` + Swing 路径没有自动化证据」；旁路只能证明核心能跑，证明不了按钮接对了线、控制台把结果显示出来了。默认不开窗（Swing 组件在非 headless 环境里离屏也能工作），让打包验收不带窗口闪烁；`--screenshot=<png>` 时显示窗口、用 `Robot` 截整窗，作为「双击后长这样」的证据。

## 3. 「没装 JDK 的机器」用「全新解压 + 净化环境」近似

`:distribution:acceptance` 把 `bundleZip` 解压到一个刚清空的目录，然后在**净化环境**里运行包内启动器：`JAVA_HOME` / `JDK_HOME` / `CLASSPATH` 移除，`PATH` 只留系统目录（不含任何 JDK 的 `bin`）；运行前先用同一环境跑 `where java`（POSIX 用 `command -v java`），**必须失败**，否则整个任务失败——环境不干净时，验收通过说明不了任何事。

**局限（写进 README，不假装是另一台机器）**：同一台机器、同一个用户目录（`~/.m2` 缓存与用户配置共用），也没有模拟缺少 VC++ 运行库、杀软拦截、中文用户名路径等。真机双击仍需人工确认一次。若将来要更强的证据，路径是拉一台干净 Windows 虚拟机跑同样的 `bin/kts-idle.bat --acceptance`，本 ADR 的接口不用改。

## 4. 缓存证据看「缓存文件没有被重写」

依赖示例跑通后：先断言 `DependencyCache.local().artifact(...)` 命中，记录 jar 的大小与修改时间，`Reset`（重置只换内存引擎，磁盘缓存不动），再跑一次同一个示例——两次的时间戳必须一致，说明第二次是读缓存而不是重新下载/覆盖。

**为什么不按工单 03 的「声明失效仓库」写**：实测那个手法只在编译器脚本缓存命中时成立。真正的解析器会检查「本地缓存里的产物来自另一个远端仓库，当前上下文里不可达」，于是回头向当前仓库重新校验，`file:///...` 仓库直接失败（`Artifact ... is present in the local repository, but cached from a remote repository ID that is unavailable ...`）。它曾经绿过，是因为同一坐标在同一进程里被解析过、走了脚本缓存；换一个新坐标（3.17.0）就暴露了。所以验收改用时间戳，不再依赖解析器的内部路径。

**Consequences**：
- 启动器的批处理要把 `--acceptance` 和 `--selftest` 一起当前台控制台模式跑（默认走 `javaw`，输出与退出码都拿不到）。
- `examples/` 进 `bundle` 的输入声明，示例改动会触发重新打包；示例内容也纳入包清单的哈希范围。
- 验收会写 `~/.m2`（首次解析）并开一次真实窗口（截图时）；它属于打包后的验证，不进 `./gradlew build`。
- 「双击」路径单列 `:distribution:guiSmoke`：用净化环境执行启动器的默认分支（`start javaw`），等窗口标题出现 `KTS IDLE` 再关掉。它只证明窗口能起来，不覆盖界面内的操作——那是 `--acceptance` 的事。detached 的 `javaw` 会继承 stdout，所以启动器的输出必须重定向到文件，读管道会一直等到应用退出。
