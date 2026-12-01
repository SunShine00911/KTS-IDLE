# 07: 端到端验收场景

**What to build:** 按 ADR-0012 的场景完整可演示：打开示例 `.kts` 文件 → 运行并看到输出 → 在 REPL 里继续使用脚本声明的变量 → 从内置 JRE 的启动包双击启动并重复上述流程。

**Blocked by:** 03（依赖解析与本地缓存）、06（内置 JRE 启动包）

**Status:** done（2026-12-01）

- [x] 应用随附一个可运行的示例 `.kts` 脚本
- [x] 示例脚本依赖第三方库时，依赖能被解析并缓存
- [x] 从启动包启动后，编辑器 → 运行 → 控制台继续探索的流程全程可用
- [x] 上述流程在同一台未安装 JDK 的机器上可重复演示

## Comments

- 2026-12-01: 决策固化在 ADR-0022：示例随包分发、`--acceptance` 驱动真实控件与真实动作、「没装 JDK」用「全新解压 + 净化环境」近似并写明局限。
- 2026-12-01: 随包示例两个。`examples/demo.kts` 是主链路（`greeting` + 大写输出，供 REPL 继续探索）；`examples/dependencies.kts` 声明 `org.apache.commons:commons-lang3:3.17.0`，首次运行由阿里云镜像解析进 `~/.m2`，之后读缓存。`bundle` 复制 `examples/`，清单新增 `examples:` 区段（逐文件 SHA-256），示例改动会触发重新打包。
- 2026-12-01: `--acceptance` 不是旁路：它构造真的 `KtsIdlePanel`（给截图时构造真的 `IdleFrame`），用 `runAction.actionPerformed`（F5 同一个 Action）、`resetSession()`、`submitRepl()` 走完 6 步，逐步断言控制台文本。为此 `KtsIdlePanel` 增加了只读的 `isBusy`，验收靠它等待后台队列排空，而不是 sleep 猜时间。
- 2026-12-01: 实测（包内、净化环境）：`ACCEPTANCE OK`，退出码 0；截图 `distribution/build/acceptance/acceptance.png` 显示左侧 `dependencies.kts` 高亮、右侧控制台完整记录 `HELLO FROM A SCRIPT FILE` → `>>> greeting` → `=> hello from a script file  (kotlin.String)` → `— 会话已重置 —` → `行 1, 列 1: Unresolved reference: greeting` → `dependency-resolved-and-cached` / `=> 4  (kotlin.Int)`。
- 2026-12-01: `:distribution:acceptance` 把 zip 解压到清空后的目录，清掉 `JAVA_HOME`/`JDK_HOME`/`CLASSPATH`、`PATH` 只留 `%SystemRoot%\System32;%SystemRoot%`，先用同一环境跑 `where java` 并要求失败，再用包内启动器跑 `--acceptance`。因此复选框 4 的证据是「同一台机器的干净进程环境 + 全新解压目录」，不是另一台机器。
- 2026-12-01: 补齐工单 06 的遗留：`:distribution:guiSmoke` 用净化环境执行启动器的默认分支（`start javaw`），轮询 PowerShell 拿到窗口标题 `demo.kts — KTS IDLE` 后结束进程。此前它是纯人工截图。
- 2026-12-01: **坑**：`start javaw` 的进程会继承启动器的 stdout，如果测试从管道读启动器输出会一直阻塞到应用退出；必须把输出重定向到文件。第一次实现就卡在这里。
- 2026-12-01: **纠正工单 03 的一个假设**：用「声明失效仓库」证明缓存复用并不可靠。解析器发现缓存产物来自另一个远端仓库时会回头校验可达性，`file:///...` 直接失败；它此前绿是因为同一坐标在同一进程里被解析过、命中了编译器脚本缓存。换成新坐标（3.17.0）立刻暴露。验收改成比对缓存 jar 的大小与修改时间前后不变。
- 2026-12-01: 新增测试 `AcceptanceOptionsTest`（5 个，其中一个是真核心跑完整场景），`:app` 69 个 + `:core` 22 个全绿。
