# GLOSSARY

统一语言。写议题、ADR、测试名和代码命名时优先使用这里的词；遇到表里没有的概念，说明语言有缺口，交给 `domain-modeling` 补齐。

| 术语 | 含义 | 避免混用的词 |
| --- | --- | --- |
| KTS IDLE | 本项目要做的 Kotlin Script 交互式开发环境 | IDE、编辑器（过宽） |
| 脚本（Script） | 一个 `.kts` 源文件，可被独立执行 | 代码片段、程序 |
| 执行核心（Execution Core） | 负责把脚本/表达式编译并运行、把结果回传给界面的那一层 | 编译器、运行时（过窄） |
| 交互会话（Session） | 一次从启动到关闭的运行状态，持有变量与依赖；由执行进程承载（ADR-0023） | 进程、窗口 |
| 执行进程（Execution Process） | 承载交互会话的独立 JVM，与界面进程通过 loopback 协议通信；长活，仅在重启或死亡时更换 | 子进程（过泛）、运行时 |
| 重启（Restart） | 杀掉执行进程并新建一个，变量与依赖声明全部丢弃 | 会话重置（Reset 保留依赖缓存与窗口） |
| 停止（Stop） | 对用户而言与重启同一动作，区别只在意图：用户在脚本跑飞时按下它。UI 文案必须写明变量已丢弃，不能只说「已停止」 | 中断（Interrupt，暗示停完变量还在）、暂停 |
| Notebook | 以单元格为单位、可交错写代码与结果的交互形态 | REPL（仅指逐行输入） |
| 开箱即用（Out-of-the-box） | 用户下载后无需自行安装 Kotlin/JDK 即可启动 | 免安装、便携版 |
| 接缝（Seam） | 测试时可以替换或观察行为的边界 | 接口（过窄） |
| ADR | 架构决策记录，位于 `docs/adr/` | 设计文档、方案说明 |
| 会话重置（Reset） | 清空当前交互会话的变量状态，但保留磁盘上的依赖缓存 | 重启（会换进程，见上）、清空缓存 |
| 表达式求值（Evaluate） | 在当前会话中编译并运行一个表达式，区别于执行完整脚本 | 执行脚本、解释 |
| 续行（Continuation） | 提交的片段被编译器判定为未完成（`incomplete`）时，提示符转 `...`、文本保留，下一次提交与上文合并为**一次**求值 | 多行输入（指 Shift+Enter 主动换行，与编译器判断无关）、自动补全 |
| 去除行尾空白（Rstrip） | 编辑器文本清理，两个入口：**格式菜单命令**清整篇（每行去尾，并把文件尾多余空行折叠成一个）；**保存策略**只去每行尾巴、不动文件尾。代码里命令带 `rstrip`，保存策略带 `trim` | 去空白（过宽）、格式化（含缩进与折行） |
| 字体面（Face） | 正文用哪个字族，与**字号**一起构成正文样式；全窗口共享一个值（`TextFace`，与 `TextSize` 同寿命），只列等宽族 | 字体（含字号、粗体，过宽）、font（代码里的类名语境） |
| 结果值（Value） | 表达式求值得到的运行时值，回传时连同其类型名一起给出 | 输出（仅指 stdout）、返回值（过宽） |
| 依赖缓存（Dependency Cache） | `@file:DependsOn` 解析后的 jar 所在的用户级 Maven 本地仓库，Reset 不清理 | classpath、依赖目录 |
| 版本目录（Version Catalog） | Gradle 中集中管理依赖版本的机制，本项目的 Kotlin 版本锁定在 2.4.21 | 依赖声明、构建脚本 |
| 启动包（Launch Bundle） | jlink 精简运行时与应用一起打包后的可双击目录 | fat JAR、安装包 |
| 快档（Fast suite） | `fastTest` 任务跑的那部分用例：排除 `@Tag("process")`，本地改一行时用，约 37s | 全量测试、验收 |
| 自检（Self-check） | 启动包内 `--selftest` 入口：用真核心编译并求值一段脚本，不开窗口，靠退出码判定 | 测试、冒烟测试（指界面） |
| 验收驱动（Acceptance） | 启动包内 `--acceptance` 入口：构造真实界面控件、触发真实动作，按 ADR-0012 的闭环场景逐条断言 | 端到端测试（过宽）、演示 |
| 随包示例（Shipped Example） | 打包时复制到启动包根 `examples/` 的脚本，用来演示主链路与依赖解析 | 样例代码、模板 |
| 净化环境（Sanitized Environment） | 移除 `JAVA_HOME`/`CLASSPATH`、`PATH` 只留系统目录的进程环境，用来近似「没装 JDK 的机器」 | 干净系统、沙箱 |
| 诊断（Diagnostic） | 一次可展示的失败：消息、严重级别、文档路径、行列与栈帧；编译错误与运行时异常共用同一结构 | 错误消息（仅指字符串）、异常 |
| 栈帧（Frame） | 异常的一个调用层：类名、方法、文件名、行号，以及是否属于用户脚本；由执行核心过滤，界面不再判断 | traceback（指整段文本） |
| 跳转（Jump） | 点击控制台上的 `file:line` 或 `行 L, 列 C` 片段，把编辑器切到该位置；当前只处理同一文档 | 超链接（指控件） |
| 运行上下文（Run Context） | 一次运行绑定的文档路径与命令行参数，由执行进程在 spawn 时持有并派生出 `__FILE__` 与 `args`；它与进程不符时只能重置，不能就地修改（ADR-0024） | 环境变量、程序参数（过窄） |
| 预热（Prewarm） | 在用户按下 Run 之前先把执行进程与编译器热起来，只填空闲会话，不改变已有会话的归属（ADR-0026） | 重启、Restart（预热不丢变量） |
| 文档标签（Tab） | 编辑区里一份文档的容器：编辑器、文件绑定、光标、撤销历史与未保存标记；标签之间不共享这些状态（ADR-0025） | 窗口、页签、面板 |
| 实例（Instance） | 持有某个 home 的应用进程；同一 home 同时只允许一个，由 `~/.kts-idle/instance.lock` 上的文件锁判定（ADR-0034） | 窗口（一个实例一个窗口，但窗口不是身份）、进程（过泛） |
| 转交（Hand-over） | 第二个启动把 `RAISE` 或 `OPEN <path>` 发给持有 home 的实例，自己退出（ADR-0034） | 转发（网络语义过强）、单实例锁（只指锁本身） |
| 类型位置（Type Position） | 词法器认为「这里在写类型」的那一段：`:`、`as` / `is`、声明头、`typealias` 的等号之后进入，遇到语句性字符退出；判据只看字符，不看名字含义（ADR-0054） | 类型注解（只指冒号后那一段）、表达式 |
| 声明头（Declaration Head） | 紧随声明关键字或声明名的那对 `<…>`（`fun <T> f`、`class Box<T>`），里面是**声明**类型参数；与使用处的 `<…>` 不是一回事 | 泛型参数、尖括号（过宽） |
| 无障碍树（Accessibility Tree） | 由 Swing 的 `javax.accessibility.AccessibleContext` 提供的界面语义树：角色、名称、状态、动作与文本。测试侧沿真实组件层级遍历、属性仍读 `AccessibleContext`（ADR-0056） | 可访问快照、dump 树（不另造第二套结构） |
| 无障碍名（Accessible Name） | 控件的 `accessibleName`：读屏与 UI 测试用来点名控件的短中文名，优先复用可见文案或 Action 名，无可见文字才补 | 标题（过窄）、标签（指 `JLabel` 本身） |
| 装饰件（Decorative） | 纯视觉、不承载操作或文本语义的控件（行号栏、`▲` 会话标记）：不进无障碍树 | 隐藏控件（指 `isVisible=false`） |
| 语言选择（Language Choice） | 设置里的语言项 `LanguageChoice`：`auto`（跟随系统，默认）、`zh-CN`、`en-US`，存于配置键 `ui/language`（ADR-0057） | 区域（Locale，仅系统值）、语言包（安装物） |
| 系统语言（System Language） | `Locale.getDefault()` 报出的用户系统区域；检测只看主语言子标签，`zh*` → `zh-CN`、`en*` → `en-US`，其余回退 `en-US` | 界面语言（指最终选择的结果） |
| 回退语言（Fallback Language） | 系统语言不在支持列表时采用的语言，本项目为 `en-US`（`AppLanguage.FALLBACK`） | 默认语言（易和「默认跟随系统」混） |
| 文案表（Text Catalog） | 一种语言的全部界面/核心文案，存在 UTF-8 `.properties` 资源里，键缺失即抛错（`TextCatalog`）；界面侧门面是 `AppText`，核心侧是进程级的 `CoreText`（ADR-0057） | 翻译文件（过泛）、资源包（指 jar） |
| 正文 IO（Content IO） | 读写脚本正文与 scratch 文件的磁盘操作：`ScriptFiles.load`、`ScriptFiles.writeAtomically`、`Scratch.write`、`Scratch.discard`。在独立单线程 `kts-io` 执行器上跑，结果回 EDT 提交（ADR-0058） | 文件 IO（含元数据，过宽）、保存（只指动作） |
| 元数据 IO（Metadata IO） | 只读文件属性或存在性的操作：`ScriptFiles.stamp`、`target.exists()`、`RecentFiles.prune`。本轮仍留在 EDT（ADR-0058 决定 6） | 文件 IO（过宽）、正文 IO |

> 本表会在 `grill-with-docs` / `domain-modeling` 过程中随决策增长。
