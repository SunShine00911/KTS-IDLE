---
status: accepted
---

# 基线锁在 JDK 21，Kotlin 线锁在 2.4

[ADR-0048](./0048-jdk-25-baseline.md) 在 2026-12-11 把字节码目标、测试 JVM 与内置运行时一起换到 JDK 25，同一天撤回。撤的不是「25 有什么毛病」，而是这笔账算错了方向：换来的是「以后可能用得上」的 API，付出去的是当下就要承担的复杂度。

代价摆在明面上，每一条都要人盯：

- **构建机要两份 JDK**：一份带 jmods 的 25 给测试与 jlink，一份 21 给 Gradle 与 detekt。`local.properties` 少写一行，测试任务就得在 `doFirst` 里教人怎么配（ADR-0048 自己记下了这条）。
- **CI 要绕 vendor**：Temurin 的 25 归档不带 jmods，`windows-latest` 预缓存的那份也不带，jlink 造不出镜像；只能换 Microsoft 的 25，再加一步「jmods 在不在」的断言。第一次红就是这个原因，查了两轮。
- **判题机的口径从「不保证」变成「不能」**：`--release 25` 的类文件 21 的 JVM 不加载。用户在别处跑脚本，多数机器不是本程序，这一条比「能用上新 API」重要得多。
- **包大 1 MB，日志多两条上游警告**，都是 25 带来的，不是我们加的。

而 21 仍在支持期内（Temurin 到 2029-12），本程序的运行时是随包发的——用户不需要装 JDK，也就不存在「新库把 25 当下限」的压力。升级的收益要等到很久以后，成本现在就要付。

同一天定下第二件事：**Kotlin 线也锁死**。`0.2.x` 绑定 2.4 线（[ADR-0036](./0036-product-versioning-decoupled-from-kotlin.md)），本仓不排跨线升级，也不在待办里给它留「到点再切」的位置。2.4 线的安全窗口到 2027-12-03，这之前没有换线的理由。

## 决定

- **字节码目标 21**：`build.gradle.kts` 里 Java 的 `sourceCompatibility`/`targetCompatibility` 与 Kotlin 的 `jvmTarget` 一起回到 21，仍然只在这一个文件里钉一次。
- **内置运行时由 JDK 21 的 jlink 生成**（ADR-0004/0021 的形态不变，只回到 21）。
- **测试跑在构建机自己的 JDK 21 上**：类文件是 65，21 直接加载。构建只需要一个 JDK，`JAVA_HOME` 与 `ktsidle.jlinkJdk` 指向同一个。
- **Kotlin 锁 2.4**：2.4 线内的补丁升级仍按 ADR-0036 单独开工单；跨线不在计划内，真要换按新决策另立项。

## Considered options

- **留在 25**：ADR-0048 的路。技术上能走通，但上面四条代价全在当下，收益全在未来。排除。
- **折中：jlink 用 25，字节码仍 21**：用户运行时变新，compile-time 仍按 21 校验，25 的库能力一点用不上；包更大、构建仍要两份 JDK，只剩「换了个 jlink 源」。排除。
- **只锁 JDK 21、Kotlin 仍留换线口子**：两条线的风险不同（JDK 影响判题机与打包，Kotlin 影响脚本能编的语法），但都是「要动就整条线动」。留一个待办只会让每次发版都要重新解释一遍「这次切不切」。排除。
- **把 Gradle 也升到 9.x 让整个构建跑在 25 上**：挡路的是 detekt 1.23.8 自带的 `JavaVersion` 解析（只认到 24），不是 Gradle；升 Gradle 解决不了，只多一次大版本迁移。排除。

## Consequences

- **ADR-0048 的整套机器拆掉**：双 JDK 配置、`requireJdk25`、Test 任务的 `executable` 覆写、detekt 为 25 加的 `jvmTarget = "21"` 补偿、CI 的第二个 setup-java 与 jmods 断言，全部删除。少一处配置，就少一处「静默用错 JDK」的机会。
- **模块清单回到 21 的那份**：`java.prefs` 与 `java.rmi` 是 25 的 jdeps 带出来的，回到 21 后不再需要；`checkBundle` 仍会在镜像里编译并运行脚本兜底。
- **包体回到 21 的量级**，`bundle-manifest.txt` 记 `jlink JDK 21.0.13.1`。
- **判题机口径回到「21 能编」**：脚本不能用 25 才有的 API，这是有意的。
- **25 上暴露的那处竞态修复保留**：`ProcessSession.onExchangeFailure` 先等 200 ms 再判存活（`EXIT_GRACE_MS`）。它本来就是正确的修法，与 JDK 版本无关，回归用例照旧守着。
- **日志里那两条 JVM 警告消失**：它们是 25 才触发的上游行为。
- **实测（2026-12-11，Windows 10，Temurin 21.0.13.1+2，Gradle 8.14.5 跑在同一个 JDK 上）**：`build` 绿，`:core` 175 条（1 跳过）、`:app` 669 条，0 失败，detekt 零报告；`:distribution:checkBundle` → `SELFTEST OK`；运行时 193 个文件，`bundle-manifest.txt` 记 `jlink JDK 21.0.13.1`；启动包 zip 115,961,196 B。
- **ADR-0009 恢复生效**；ADR-0048 标记 `superseded`，原文保留，作为「为什么会算错」的记录。
- 发行说明：`0.2.0-alpha.3` 整体撤回（发行说明、标签与 GitHub 预发布），由 `0.2.0-alpha.4` 取代；alpha.4 的正文按「相对 alpha.2」写，不提 25。

**2026-12-12 补**：本文「Kotlin 线也锁死」那半由 [ADR-0052](./0052-kotlin-24-is-the-only-k2-line.md) 收敛——不是「锁一条线」，是「只有这一条」；「2.4 之后没有换线的理由」这句要读成「没有换线的路」，因为 2.5 删除了 `jvmhost/repl`。JDK 21 这半（撤回 25 的整套账）继续生效，与本补注无关。
