---
status: accepted
---

# 分发形态为内置精简 JRE 的启动包

「开箱即用」定义为：用户下载解压后双击即可启动，无需自行安装 JDK 或 Kotlin。构建时用 `jlink` 生成精简运行时，与应用一起打包；预期体积约 50–80MB。

**Considered options**: 单个 fat JAR 并要求本机 JDK 17+（分发简单但不满足开箱即用）；仅源码 + Gradle 构建脚本（面向开发者，普通用户无法直接运行）。

**Consequences**: 构建管线需要显式的打包阶段；应用启动时不得依赖外部 `JAVA_HOME` 或环境变量。

> 实测（2026-12-01，见 ADR-0021）：运行时 62MB + 应用 jar 73MB，合计 135MB，压缩包 109MB。50–80MB 的估计偏乐观，主要来自 `kotlin-compiler-embeddable`（58MB）。
