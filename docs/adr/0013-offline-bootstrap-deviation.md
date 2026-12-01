---
status: accepted
---

# 离线引导阶段允许临时偏离执行核心与构建决策

本地环境没有 Gradle、没有 `kotlin-compiler-embeddable`，网络下载曾被沙箱拦截；用户提供了一份完整的 Kotlin 2.4.21 发行包。因此工单 01 的引导实现临时改用 `K2JVMCompiler` 把脚本包进一个生成的 Kotlin 文件后执行，测试与 CLI 用 shell 脚本驱动，编译基线实际是 JDK 25。

这是对 ADR-0002、0005、0008、0009、0010 的**有期限偏离**，不是永久方案。恢复条件：能拿到 Gradle 发行版与 `kotlin-compiler-embeddable` 且构建可复现。届时必须：

1. 把执行核心换成嵌入式编译器 + Kotlin Scripting API，恢复 `.kts` 顶层语义与 `@file:DependsOn` 支持；
2. 把会话做成持有变量与依赖的一等对象；
3. 接入 Gradle `:core` / `:app` / `:distribution` 多模块与版本目录，编译目标回到 JVM 21；
4. 测试改用 JUnit 5（本地目前只有 `kotlin-test` 与 JUnit 引擎 jar，缺少 platform launcher/console，暂用手写 runner）。

**Consequences**: 生成文件里的诊断行号需要映射回用户源码；`import` 与文件注解在临时方案下不可用。工单 01 的可验收范围因此收窄为「普通脚本执行 + 输出/错误返回 + 结构化诊断」，不覆盖真正的 `.kts` 语法。恢复条件满足后应新开工单重做，而不是在临时实现上继续叠加。
