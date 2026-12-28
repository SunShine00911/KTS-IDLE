---
status: accepted
---

# 脚本依赖优先走阿里云镜像，失败回退 Maven Central

[ADR-0014](./0014-maven-mirror-baseline.md) 把 `@file:DependsOn` 的默认仓库收敛为阿里云镜像单一来源、不尝试官方源。2026-12-28 修订该策略：阿里云仍是第一优先源，但不再是唯一来源——镜像缺件、临时不可用或网络受限时，解析应能落到其它仓库，而不是让脚本依赖直接失败。

## 决定 1：默认前置阿里云与 Maven Central 两条 `@file:Repository`

- 脚本未声明 `@file:Repository` 时，宿主前置两行，顺序固定：
  - `@file:Repository("https://maven.aliyun.com/repository/public/")`
  - `@file:Repository("https://repo1.maven.org/maven2/")`
- `kotlin.script.experimental.dependencies.Repository` 是 `@Repeatable`；脚本主机的注解解析按声明顺序把仓库加入解析器列表，Maven 解析按该列表顺序尝试，前一个解析失败（缺件、不可达）时落到下一个。阿里云因此仍是第一优先源，Maven Central 只作兜底。
- 注入行数由 1 变 2。诊断与栈帧的行号回退本来就以「注入行数」为参数（`withDefaultRepository` 的返回值），用户源码行号不变。
- 脚本自己声明了 `@file:Repository` 时不注入，仓库列表完全由脚本决定（ADR-0014 的「尊重脚本声明」不变）；需要多源回退的脚本可以按顺序写多条仓库注解。

## 决定 2：Gradle 构建侧同样「阿里云优先、官方源兜底」

- `settings.gradle.kts` 的 `pluginManagement` 与 `dependencyResolutionManagement` 保持阿里云仓库排在前面，在其后追加 `mavenCentral()`（插件仓库再追加 `gradlePluginPortal()`）。
- `gradle-wrapper.properties` 的 `distributionUrl` 仍是单一阿里云地址（wrapper 本身没有回退机制）。

## Consequences

- 正常路径仍先访问阿里云，行为与耗时不变；阿里云缺件或故障时由 Maven Central 兜底。离线时仍依赖 `~/.m2` 缓存。
- ADR-0006 的其余约束（联网解析、用户目录缓存、失败诊断、Reset 不清缓存）与 ADR-0014 的注入/行号回退/尊重脚本声明保持不变。
- 文档与测试：README「能做什么」「依赖解析首次需要联网」「从源码构建」、`examples/dependencies.kts` 注释同步；`KtsSessionTest` 新增不联网的注入顺序用例，并补一条网络标记的回退解析用例。
