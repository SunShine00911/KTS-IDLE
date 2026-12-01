---
status: accepted
---

# 采用 Gradle Kotlin DSL 多模块结构

代码库分为 `:core`（执行核心）、`:app`（Swing 界面）、`:distribution`（jlink 打包）三个模块，跨模块只通过窄接口通信。理由：执行核心与界面未来都可能被替换或扩展，早期用模块边界把它们固化成测试接缝。

**Considered options**: 单模块分包（简单，但边界靠约定）；多构建脚本（灵活，但同步成本高）。

**Consequences**: `:core` 不依赖 Swing；`:app` 只依赖 `:core` 的公开接口；测试优先放在 `:core` 的最高接缝上。
