---
status: accepted
superseded-by: 0074 (默认仓库无回退部分)
---

# 脚本依赖统一走阿里云 Maven 镜像

> 注：本 ADR 中「只走阿里云、不尝试官方源」的仓库策略已由 [ADR-0074](./0074-dependency-mirror-fallback.md) 修订（2026-12-28）：阿里云仍是第一优先源，失败时回退 Maven Central。其余约束（宿主注入、尊重脚本声明、诊断行号回退、缓存与失败诊断）不变。

`@file:DependsOn` 的默认仓库改为阿里云镜像 `https://maven.aliyun.com/repository/public/`，取代 ADR-0006 中「从 Maven Central 解析」的仓库基线。理由：官方 Maven Central 在本机网络下解析缓慢；用户明确要求所有依赖获取走阿里云镜像、不尝试官方源。

应用在运行脚本时，若脚本未显式声明 `@file:Repository`，宿主会自动前置阿里云仓库注解，使「只写 `@file:DependsOn`」的脚本也能从镜像解析。若脚本声明了自己的仓库，则尊重脚本、不注入。诊断行号会减去注入的行数，保证映射回用户源码。

Gradle 构建侧同步收敛：`settings.gradle.kts` 的插件与依赖仓库、Gradle wrapper 的 `distributionUrl` 均指向阿里云，不使用 Gradle Plugin Portal 等官方源。版本目录仍锁定 Kotlin 2.4.21（ADR-0010）。

**Consequences**:
- ADR-0006 中「从 Maven Central 解析」由本 ADR 取代；其「联网解析 + 用户目录缓存 + 失败诊断 + Reset 不清缓存」等其余约束保持不变。
- 依赖解析结果依赖镜像可用性与本地缓存；离线时需依赖已缓存产物（工单 03 会显式处理缓存与失败诊断）。
- 脚本自定义 `@file:Repository` 仍可用，用于引入镜像未收录的仓库。
