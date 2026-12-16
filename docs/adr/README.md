# Architecture Decision Records

每份 ADR 记录一个难以逆转的取舍。文件名格式：`NNNN-<kebab-case-title>.md`，从 `0001` 开始递增。

状态：`proposed` → `accepted` → `superseded`（由新 ADR 取代时，在旧 ADR 里注明取代者）。

当前 ADR：

- [0001 第一版做成 IDLE 式闭环](./0001-idle-shaped-first-version.md)
- [0002 执行核心基于嵌入式 Kotlin 编译器](./0002-embedded-kotlin-compiler.md)
- [0003 第一版界面使用 Swing](./0003-swing-for-first-interface.md)
- [0004 分发形态为内置精简 JRE 的启动包](./0004-bundled-jre-distribution.md)
- [0005 运行脚本与 REPL 共享同一会话](./0005-shared-session.md)
- [0006 联网解析脚本依赖并本地缓存](./0006-maven-dependency-resolution.md)
- [0007 第一版编辑器只做高亮、缩进、行号与运行入口](./0007-editor-capability-boundary.md)
- [0008 采用 Gradle Kotlin DSL 多模块结构](./0008-gradle-multimodule.md)
- [0009 内置运行时基于 JDK 21 LTS](./0009-jdk-21-baseline.md) — 2026-12-11 曾由 [0048](./0048-jdk-25-baseline.md) 取代，同日由 [0049](./0049-lock-jdk-21-and-kotlin-24.md) 撤回，恢复生效
- [0010 Kotlin 版本锁定在 2.4.21](./0010-pin-kotlin-2421.md)
- [0011 测试优先放在执行核心的公开接口](./0011-test-at-core-interface.md)
- [0012 v1 验收采用端到端闭环场景](./0012-end-to-end-acceptance.md)
- [0013 离线引导阶段允许临时偏离执行核心与构建决策](./0013-offline-bootstrap-deviation.md) — **superseded**（2026-12-01 已还清）
- [0014 脚本依赖统一走阿里云 Maven 镜像](./0014-maven-mirror-baseline.md)
- [0015 第一版界面为单窗口左右分栏](./0015-single-window-editor-and-console.md)
- [0016 编辑器自带词法高亮](./0016-self-lexed-syntax-highlighting.md)
- [0017 自动缩进采用四空格](./0017-four-space-indentation.md)
- [0018 脚本运行在后台线程](./0018-background-script-execution.md)
- [0019 REPL 输入放在控制台底部](./0019-repl-input-in-console-footer.md)
- [0020 发送到 REPL 使用选区或当前行](./0020-send-to-repl-uses-selection-or-line.md)
- [0021 启动包由 jlink 运行时与类路径启动器组成](./0021-jlink-runtime-with-classpath-launcher.md)
- [0022 启动包内置示例，验收在全新解压目录的净化环境里跑真实界面](./0022-shipped-examples-and-sanitized-acceptance.md)
- [0023 执行拓扑为长活执行进程 + loopback 协议](./0023-subprocess-execution-topology.md)
- [0024 运行上下文绑定执行进程](./0024-run-context-bound-to-execution-process.md)
- [0025 多文档为单窗口多标签](./0025-multi-tab-single-window.md)
- [0026 预热只填空闲会话，永不重置](./0026-prewarm-never-resets.md)
- [0027 请求不设读超时，I/O 失败先杀进程](./0027-no-request-read-timeout.md)
- [0028 静态检查只有 detekt 与编译器警告两条线](./0028-static-analysis-detekt-and-compiler-warnings.md)
- [0029 CI 只覆盖构建与打包，界面验收不进默认 CI](./0029-ci-covers-build-and-bundle-not-the-gui-acceptance.md)
- [0030 运行参数属于文档，不是全局记忆](./0030-run-arguments-belong-to-the-document.md)
- [0031 标签的操作住在标签栏里，快捷键只在一处登记](./0031-tab-actions-live-in-the-tab-strip.md)
- [0032 无名文档通过临时文件运行，不再先要文件名](./0032-untitled-documents-run-from-a-scratch-file.md)
- [0033 同时只允许一个无名文档](./0033-one-untitled-document-at-a-time.md)
- [0034 一个 home 只允许一个实例，第二个启动把请求交给它](./0034-one-instance-per-home.md)
- [0035 慢测试按「是否需要真进程」分家，默认任务仍跑全量](./0035-slow-tests-by-what-they-need.md)
- [0036 产品版本号与 Kotlin 版本解耦，v0.1.x 绑定 Kotlin 2.4 线](./0036-product-versioning-decoupled-from-kotlin.md)
- [0037 标准输入在 v0.1.x 只做批量输入，交互式留待下一个大版本](./0037-batch-stdin-in-v01.md)
- [0038 只支持 UTF-8 文件；行尾按文件原样保留；保存补末尾换行](./0038-utf8-only-and-eol-preservation.md) — 「只支持 UTF-8」与「BOM 不写回」由 [0055](./0055-open-and-save-in-the-files-own-encoding.md) 取代；行尾与末尾换行不变
- [0039 构造时的会话是「未启动」，重启要在控制台留一条带时间的横幅](./0039-session-not-started-and-restart-banner.md)
- [0040 编辑器的四件手感：Home 切换、退格按档、括号配对高亮、展开词不是补全](./0040-editor-typing-aids.md)
- [0041 启动失败必须留痕：日志文件、全局异常处理、启动失败弹窗](./0041-startup-failures-must-leave-a-trace.md)
- [0042 单次输出超限是截断并在文本里说明，不是「通信中断」](./0042-oversized-output-is-truncated-not-fatal.md)
- [0043 字号是应用级设置：一个正文字号，所有文本面跟着变](./0043-one-font-size-for-the-whole-window.md)
- [0044 范围由 IDLE 源码决定：一张台账 + 一个可重跑的枚举](./0044-idle-source-is-the-scope-oracle.md)
- [0045 缩进宽度默认 4，可配置为 2/4/8](./0045-indent-width-is-configurable.md)
- [0046 执行协议 v6：输出成块、stdin 显式握手、折叠在显示层](./0046-protocol-v6-streaming-and-stdin.md)
- [0047 查找跟随焦点：控制台可查、只读、折叠内容不入选](./0047-find-follows-focus.md)
- [0048 内置运行时升到 JDK 25 LTS](./0048-jdk-25-baseline.md) — **superseded**（由 [0049](./0049-lock-jdk-21-and-kotlin-24.md) 取代）
- [0049 基线锁在 JDK 21，Kotlin 线锁在 2.4](./0049-lock-jdk-21-and-kotlin-24.md)
- [0050 补全与调用提示：边界是「反射可及」，不是类型系统](./0050-reflection-scoped-completion.md)
- [0051 面板按协作对象拆分，不按扩展函数分文件](./0051-panel-split-by-collaborators.md)
- [0052 Kotlin 2.4 是唯一合理的 K2 线，产品版本不再绑线](./0052-kotlin-24-is-the-only-k2-line.md)
- [0053 Tab 在补全弹窗打开时提交选中项，其余时刻仍是缩进](./0053-tab-commits-an-open-completion.md)
- [0054 高亮只加「结构」，补全不换引擎：探针的三种形态与高亮粒度边界](./0054-highlight-granularity-and-probe-forms.md)
- [0055 按文件自己的编码打开与写回：拒绝降级为兜底，GB18030 一个值顶住 GBK](./0055-open-and-save-in-the-files-own-encoding.md)
- [0056 无障碍树就是 Swing 的那棵树：控件补名、装饰件断链、测试走同一棵树](./0056-accessibility-tree.md)
