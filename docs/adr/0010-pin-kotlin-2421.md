---
status: accepted
---

# Kotlin 版本锁定在 2.4.21

用 Gradle 版本目录统一管理 Kotlin 版本，第一版锁定 2.4.21（截至 2026-12 的稳定版），升级单独开工单。理由：构建必须可复现；2.5.0 虽计划于本月发布，但预览期不适合作为基线。

**Considered options**: 跟随最新稳定版（能第一时间用上新特性，但可能引入破坏性变化）；立即切到 2.5.0（需接受预览期不稳定）。

**Consequences**: 升级 Kotlin 时应同时复核 `kotlin-compiler-embeddable` 与脚本 API 的兼容性。
