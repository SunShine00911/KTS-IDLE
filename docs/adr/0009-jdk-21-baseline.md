---
status: superseded
superseded-by: 0048
---

# 内置运行时基于 JDK 21 LTS

> **已被 [ADR-0048](./0048-jdk-25-baseline.md) 取代（2026-12-11）**：基线升到 JDK 25 LTS。下面保留原文，作为当时取舍的记录。

打包时用 JDK 21 LTS 生成精简运行时，Kotlin 编译目标也对齐 JVM 21。理由：生态兼容最稳，jlink + Swing 组合成熟，长期支持周期足够覆盖项目早期。

**Considered options**: JDK 25 LTS（最新 LTS，但需额外验证脚本 API 与依赖解析兼容性）；JDK 17 LTS（保守，但镜像偏大且新语言特性受限）。
