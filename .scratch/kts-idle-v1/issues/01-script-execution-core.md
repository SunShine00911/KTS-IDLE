# 01: 执行核心的脚本执行闭环

**What to build:** 调用方把一段 `.kts` 源码交给执行核心，就能拿到可判定的结果：标准输出、错误输出与结构化诊断。执行过程不依赖界面，可用一个小型命令行演示独立验证。

**Blocked by:** None (can start immediately)

**Status:** done

- [x] 会话公开接口可接收脚本文本并返回明确的结果类型
- [x] 一段仅含 `println` 的脚本执行后返回对应输出
- [x] 编译错误与运行时异常作为结果返回，而不是抛到调用方
- [x] 测试通过执行核心公开接口完成，无需启动界面
- [x] 顶层 `import` 与 `@file:DependsOn` 可用，依赖从配置的仓库解析
- [x] Gradle 多模块 + 版本目录 + JUnit 5，编译目标 JVM 21

## Comments

- 2026-12-01: 完成。红—绿循环覆盖「脚本输出」「运行时异常」「编译错误」三个用例，CLI 演示可用。
- 2026-12-01: code-review 双轴审查通过；按 ADR-0013 记录离线引导阶段的临时偏离（非 Scripting API、非 Gradle、JDK 25、手写测试 runner）。真正的 `.kts` 顶层语义与 `@file:DependsOn` 留待恢复条件满足后的工单重做。
- 2026-12-01: **ADR-0013 技术债已还清**。用户指定阿里云镜像后，执行核心切到 `BasicJvmScriptingHost` + 嵌入式编译器（`MainKtsScript` 模板）；新增顶层 `import` 与 `@file:DependsOn`（走阿里云）回归用例，共 7 个 JUnit 5 测试全绿；接入 Gradle 三模块 + 版本目录，字节码目标 JVM 21（major 65）；CLI 演示改为 `./gradlew :core:runScript --args=<script.kts>`。ADR-0013 已标记 `superseded`。
- 2026-12-01: 双轴复审后，按 ADR-0014 让宿主为未声明仓库的脚本自动注入阿里云镜像（含诊断行号映射），移除官方 Gradle Plugin Portal，统一 JVM 21 配置到根构建脚本。ADD ADR-0014 取代 ADR-0006 的仓库基线；spec 相应更新。
