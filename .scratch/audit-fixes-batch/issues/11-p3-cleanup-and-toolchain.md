# 11-p3-cleanup-and-toolchain

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P3：`ScriptFiles.sweepTemps` 清扫超时临时文件，`Main` 启动时清扫 `.kts-idle`；`PathIdentity` 对存在路径 `toRealPath` 归一并保留删除回退；`.kts-idle` 随 `instance.lock` 保留（ADR-0034 有意）；构建固定 Java 21 toolchain；detekt 预算通过拆分与重构清零。

## 验证

`ScriptFilesTest`（临时清扫）、`PathIdentityTest`（符号链接）、`./gradlew detekt` 与完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
