---
status: accepted
superseded-by: 0014 (仓库基线部分)
---

# 联网解析脚本依赖并本地缓存

> 注：本 ADR 中「从 Maven Central 解析」的仓库基线已由 [ADR-0014](./0014-maven-mirror-baseline.md) 取代为阿里云镜像。其余约束不变。

`.kts` 中的 `@file:DependsOn` 坐标从 Maven Central 解析，产物缓存在用户目录供后续会话复用。理由：脚本自包含地声明依赖是 Kotlin Script 相对普通 Java 的核心优势，放弃它会让「现代版 Java」的设想失去意义。

**Considered options**: 仅本地 classpath（离线安全，但能力受限）；由外部 Gradle 文件声明依赖（工程化，但脚本不再自包含）。

**Consequences**: 需要处理离线/失败场景与缓存路径配置；依赖解析结果属于会话的一部分，Reset 不应删除磁盘缓存。
