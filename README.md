# KTS IDLE

![powered by deepseek](https://img.shields.io/badge/powered_by-deepseek-4D6BFE?style=flat-square&logo=deepseek&logoColor=white)

> 以 Python IDLE 为参照，做一个开箱即用的 Kotlin Script 交互式开发环境。

## 愿景

JetBrains 把 Kotlin 宣传为「现代版 Java」；Kotlin Script（`.kts`）的交互式开发又有对标 Python / Jupyter 的趋势。KTS IDLE 要验证的命题是：

> 能不能做出一个像 Python IDLE 一样双击即用、同时又能承载 `.kts` 脚本与交互式探索的 Kotlin 开发环境？

项目当前只有这一个设想，其余都是待决策项。**决策先于代码**：先把不可逆的选择写成 ADR，再把方案拆成 spec 与工单，最后才实现。

## 当前阶段

**v1 的 7 个工单全部完成**（执行核心、会话求值与 Reset、依赖解析与缓存、Swing 编辑器、REPL 控制台、内置 JRE 启动包、端到端验收）；ADR 从 ADR-0001 起逐条记录不可逆取舍。

**v2 已收口**：覆盖矩阵的八行全部判「已覆盖」，每行附可断言的测试名；工单 01–17 全部 `done`，没有挂着未决项。最后补的是第 3 行的强杀孤儿进程（工单 12）：Windows Job Object 让内核在父进程被强杀时收掉执行进程，代价是一个 1.8 MB 的 JNA 依赖，拿不到时软失败、退回原来的两道防线。

**2026-12-05 一轮全仓审查后的四条边界修正**（ADR-0026 / 0027，工单 14–17）：预热不再重置会话（Ctrl+S 与打开文件丢变量）、请求不再有 5 分钟读超时且通信失败必杀旧进程、查找条 Esc 从输入框可达、bundle 被占用时给人话诊断。主干功能未动，340 条用例、46 项验收断言全绿。

**2026-12-05 工程化补强**（ADR-0028 / 0029，工单 18–22）：Gradle wrapper 从 8.14.3 升到 8.14.5（镜像上没有 8.14.4，取满足 Kotlin 2.5 下限的最小版本）；接入 detekt 并把 233 条基线清零（真问题 9 条，其余按文件排除并写明理由）；编译器警告升级为错误，冗余 `!!` 由编译器拦下；GitHub Actions 在 Windows runner 上跑 `build detekt bundle checkBundle`；补 MIT 许可证；acceptance 的截图改为按需开启，文档说清它需要桌面会话。

**2026-12-05 两条小一致性修正**（工单 23、24）：参数解析里的反斜杠只在引号与空白前转义，`C:\temp` 与 `\\server\share` 原样到达脚本（原来会变成 `C:temp`）；路径比较统一到 `PathIdentity`，同一文件的不同拼写（`./`、Windows 大小写）只占一个标签、只命中一次诊断跳转、只占一格最近文件。

**2026-12-05 运行参数归属文档**（ADR-0030，工单 25）：参数不再是「一格全局记忆」——在 A 标签跑过 `--input a.txt`，切到 B 按 Ctrl+Shift+F5 曾经预填 A 的值，回车就发出去了。现在参数是文档状态（跟着标签与撤销历史同级），已保存文档按身份哈希做键持久化，未保存只在内存，最近 10 个文档淘汰即删键。旧 `run/args` 键不迁移，升级后参数从空开始。

**2026-12-06 标签操作回到标签栏**（ADR-0031，工单 26）：`编辑` 与 `格式` 下那排空白项并非漏写文字——菜单栏在所有 action 属性之前构建，`JMenuItem(null)` 把标签留空；改成 `by lazy` 后菜单与动作一一对应。`标签` 菜单删除（点标签本身比进菜单找「标签 3」直接），但它绑的 `Ctrl+Tab`、`Ctrl+1…9` 仍绑在窗口上，并连同所有菜单加速器一起登记到新的 `帮助 → 快捷键…`（F1）。每个标签标题右侧多了一个 ×，未保存时照旧询问。

**2026-12-06 界面说出它已知道的事**（ADR-0032，工单 27）：空窗口按 F5 不再先弹「另存为」——无名文档写入 `~/.kts-idle/temp.kts` 后运行，`__FILE__` 指向该文件，标签仍是无名、仍算未保存（写盘失败才退回另存为）。状态栏常驻 `会话：demo.kts args=[…]`，所属标签带一个 ▲，reset / stop / 关闭该标签都会清空；控制台的运行头把本次参数单独一行列出（`args=["--input", "a.txt"]`，过长截断）；首次启动执行进程时状态栏写明「首次约 4 秒，编译器初始化」并显示不定进度条。

**2026-12-06 无名文档只能有一个**（ADR-0033，工单 28）：ADR-0032 的临时文件让所有的无名文档共用一条路径，也就共用一个会话——A 的变量在 B 的标签下继续作答。现在空白页最多一张：再按新建时，空白就直接复用并说明一句，有内容则先要求命名（取消则一个字不动）。临时文件也随文档消失：关闭标签或窗口且没有运行在跑时删掉，空的 `.kts-idle` 一并清理；崩溃留下的最多一个文件，下次运行覆盖。不做 `untitled0` 自动编号——名字背后还是同一条路径，只会让共用会话更难看出来。

**2026-12-06 一个 home 只允许一个实例**（ADR-0034，工单 29）：单窗口的承诺此前只管到一个 JVM 内部——再点一次启动器就是第二个进程，两个窗口共用 `~/.kts-idle/temp.kts`，一方按 F5 就把另一方的脚本文本换掉。现在 `~/.kts-idle/instance.lock` 上有一把 `FileLock`（锁偏移 1024 起的 1 字节，前 1KB 写 pid/port/host/启动时间），持有者就是实例。第二个启动不再静默退出：它把 `RAISE` 或 `OPEN <path>` 发给持有者的本机端口，已有窗口把脚本开进去并置前；转交成功退出码 0（不弹框——窗口置前、脚本被打开就是回执），失败退出码 3 并弹一句带持有者 pid 的说明。锁随进程消失（没有残留锁要清理），锁文件本身永不删除。`--selftest` 不碰 home 也不持锁；`--acceptance` 用临时 home，跑完即删，于是它跟开着窗口的应用不再互相覆盖，也不再往用户目录里留 `temp.kts`。

**2026-12-06 慢测试按「是否需要真进程」分家**（ADR-0035，工单 30）`--rerun-tasks` 跑 core+app 原要 7m30s，其中 `ProcessSessionTest` 一个类 310.5s / 36 个用例——一半时间不是断言在工作，而是 36 次各付一次子进程冷启动。现在契约的 23 个用例搬进 `ProcessSessionContractTest`，整类共用一个子进程（每例前 `reset()` 并把上下文恢复到 `contract.kts`），13 个考察进程身份与生命周期的用例留在原类、继续每例新起进程。四类慢测试打上 `@Tag("process")`，`fastTest` 任务排除它们；`test` 与 `build` 仍然跑全量。`maxParallelForks = 核数/4`（取 2–4）让四个大类互相重叠。实测：全量 3m5s（原 7m30s），快档 37s。

- 规格：`.scratch/kts-idle-v1/spec.md`；`.scratch/kts-idle-v2/spec.md`（含覆盖矩阵，每补一行就改判定，是活文档）
- 工单：`.scratch/kts-idle-v1/issues/`、`.scratch/kts-idle-v2/issues/`
- 决策：`docs/adr/`

## 构建与测试

依赖与 Gradle 发行包统一走阿里云镜像，不使用官方源（见 `settings.gradle.kts` 与 `gradle/wrapper/gradle-wrapper.properties`）。

```bash
./gradlew build                 # 构建全部模块（含测试、detekt 与编译器警告检查）
./gradlew detekt                # 只跑静态分析；配置在 config/detekt/detekt.yml
./gradlew :core:test            # 运行执行核心测试（全量，含真进程用例）
./gradlew :app:test             # 运行界面层测试（全量，含验收场景）
./gradlew :core:fastTest        # 快档：跳过 @Tag("process") 的用例，改一行代码时用（ADR-0035）
./gradlew :app:fastTest         # 同上，界面层：约 15s
./gradlew :app:run              # 启动桌面应用
./gradlew :core:runScript --args=<script.kts>   # 用执行核心跑一个 .kts 文件

# 启动包：需要本机有 JDK 21（只用于 jlink；路径写在 local.properties 的 ktsidle.jlinkJdk，
# 或用 -Pktsidle.jlinkJdk=<路径> 传入。local.properties 不入库）
./gradlew :distribution:bundle       # 产出 distribution/build/bundle/kts-idle/
./gradlew :distribution:checkBundle  # 在打包出来的运行时里跑自检（不用外部 JDK）
./gradlew :distribution:bundleZip    # 压缩成 distribution/build/dist/kts-idle-0.1.0-SNAPSHOT.zip
./gradlew :distribution:acceptance   # 解压 zip 到空目录，在无 JDK 的净化环境里跑完整验收（ADR-0022）
./gradlew :distribution:guiSmoke     # 按双击路径起窗口，确认标题出现后关掉（仅 Windows）
```

`build` 会先失败于两件事：Kotlin 编译警告（`allWarningsAsErrors`）与 `detekt` 的任何一条报告（`maxIssues: 0`）。规则为什么这么配、哪些规则按文件排除，写在 `config/detekt/detekt.yml` 的注释与 ADR-0028 里。

启动包解压后双击 `bin/kts-idle.bat`（macOS/Linux 用 `bin/kts-idle`）即可，无需安装 JDK 或设置 `JAVA_HOME`。包内 `bundle-manifest.txt` 记录了构建用的 JDK、模块清单与每个 jar、示例的哈希。

## 验收（工单 07）

包根的 `examples/` 随包分发：`demo.kts`（无依赖）与 `dependencies.kts`（`@file:DependsOn` commons-lang3）。不想点鼠标时，`bin\kts-idle.bat --acceptance` 会自己走完 ADR-0012 的场景：

打开示例 → 运行（与 F5 同一个 Action）→ 在 REPL 里用脚本声明的变量 → Reset 后变量消失 → 运行依赖示例并确认 jar 进了本地缓存 → 再跑一次确认缓存没有被重写。成功打印 `ACCEPTANCE OK` 并返回 0，失败逐条列出差异。加 `--screenshot=<路径>` 会把窗口截下来。

`./gradlew :distribution:acceptance` 做的是同一件事，但把 zip 解到一个**刚清空的目录**，并清掉 `JAVA_HOME`/`CLASSPATH`、把 `PATH` 限制在系统目录；运行前先断言这套环境里 `where java` 失败。证据边界：同一台机器、同一个用户目录（`~/.m2` 与用户配置共用），没有模拟缺 VC++ 运行库、杀软拦截等；真机双击仍需人工确认一次（ADR-0022）。

**acceptance 需要桌面会话**：它会真的开窗，并让 `java.awt.Robot` 走完查找、运行、Reset；没有桌面就没有可点的东西。截图是证据而不是证明，默认不拍，需要时加 `-Pktsidle.screenshot=<路径>`。只想验证「包内运行时能编译并跑脚本」而不开窗，用 `:distribution:checkBundle`。

Gradle 8.14.5，Kotlin 2.4.21（版本目录 `gradle/libs.versions.toml`），字节码目标 JVM 21。模块：`:core`（执行核心）、`:app`（Swing 界面）、`:distribution`（启动包）。

## 持续集成

`.github/workflows/ci.yml` 在 `windows-latest` 上跑 `build detekt bundle checkBundle`，JDK 21 只用于构建与 jlink，不进包。选 Windows 是因为 `.bat` 启动器、Job Object 与 `cmd /c` 的引号规则只在这里有真实语义。

**CI 绿不等于验收通过**：界面验收（`acceptance`）不在默认流水线里，托管 runner 没有交互桌面，跑必红。它由 `workflow_dispatch` 手动触发，目标是一台注册了 `desktop` 标签的自托管 Windows 机器（ADR-0029）。

## 决策流程

项目级技能位于 `.workbuddy/skills/`（源自 mattpocock/skills 1.3.2）。建议流程：

1. `grill-with-docs` — 通过访谈打磨想法，同时沉淀 `GLOSSARY.md` 与 ADR
2. `to-spec` — 把已讨论清楚的内容收敛成规格
3. `to-tickets` — 拆成带阻塞边的 tracer-bullet 工单
4. `implement` — 每个工单走 `tdd` 红绿循环，收尾跑 `code-review`

大方向仍模糊时，用 `wayfinder` 先绘制决策地图，只产出决策、不产出交付物。

## 目录约定

- `docs/adr/` — 架构决策记录（ADR）
- `docs/agents/` — Agent 工作约定（议题跟踪器、统一语言、分类标签）
- `GLOSSARY.md` — 项目统一语言
- `.scratch/` — 本地 markdown 议题跟踪器（spec 与工单）
- `.workbuddy/skills/` — 项目级技能包

## 远端

`https://github.com/SunShine00911/KTS-IDLE.git`

## 许可

[MIT](./LICENSE)，版权 2026 SunShine00911。
