# GLOSSARY

统一语言。写议题、ADR、测试名和代码命名时优先使用这里的词；遇到表里没有的概念，说明语言有缺口，交给 `domain-modeling` 补齐。

| 术语 | 含义 | 避免混用的词 |
| --- | --- | --- |
| KTS IDLE | 本项目要做的 Kotlin Script 交互式开发环境 | IDE、编辑器（过宽） |
| 脚本（Script） | 一个 `.kts` 源文件，可被独立执行 | 代码片段、程序 |
| 执行核心（Execution Core） | 负责把脚本/表达式编译并运行、把结果回传给界面的那一层 | 编译器、运行时（过窄） |
| 交互会话（Session） | 一次从启动到关闭的运行状态，持有变量与依赖 | 进程、窗口 |
| Notebook | 以单元格为单位、可交错写代码与结果的交互形态 | REPL（仅指逐行输入） |
| 开箱即用（Out-of-the-box） | 用户下载后无需自行安装 Kotlin/JDK 即可启动 | 免安装、便携版 |
| 接缝（Seam） | 测试时可以替换或观察行为的边界 | 接口（过窄） |
| ADR | 架构决策记录，位于 `docs/adr/` | 设计文档、方案说明 |
| 会话重置（Reset） | 清空当前交互会话的变量状态，但保留磁盘上的依赖缓存 | 重启、清空缓存 |
| 表达式求值（Evaluate） | 在当前会话中编译并运行一个表达式，区别于执行完整脚本 | 执行脚本、解释 |
| 结果值（Value） | 表达式求值得到的运行时值，回传时连同其类型名一起给出 | 输出（仅指 stdout）、返回值（过宽） |
| 依赖缓存（Dependency Cache） | `@file:DependsOn` 解析后的 jar 所在的用户级 Maven 本地仓库，Reset 不清理 | classpath、依赖目录 |
| 版本目录（Version Catalog） | Gradle 中集中管理依赖版本的机制，本项目的 Kotlin 版本锁定在 2.4.21 | 依赖声明、构建脚本 |
| 启动包（Launch Bundle） | jlink 精简运行时与应用一起打包后的可双击目录 | fat JAR、安装包 |
| 自检（Self-check） | 启动包内 `--selftest` 入口：用真核心编译并求值一段脚本，不开窗口，靠退出码判定 | 测试、冒烟测试（指界面） |
| 验收驱动（Acceptance） | 启动包内 `--acceptance` 入口：构造真实界面控件、触发真实动作，按 ADR-0012 的闭环场景逐条断言 | 端到端测试（过宽）、演示 |
| 随包示例（Shipped Example） | 打包时复制到启动包根 `examples/` 的脚本，用来演示主链路与依赖解析 | 样例代码、模板 |
| 净化环境（Sanitized Environment） | 移除 `JAVA_HOME`/`CLASSPATH`、`PATH` 只留系统目录的进程环境，用来近似「没装 JDK 的机器」 | 干净系统、沙箱 |

> 本表会在 `grill-with-docs` / `domain-modeling` 过程中随决策增长。
