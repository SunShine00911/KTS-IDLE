# 18: Gradle wrapper 升到 8.14.5

**What to build:** wrapper 不再是「被 Kotlin 插件标记弃用」的版本。

**Blocked by:** —

**Status:** done

## 为什么是 8.14.5 而不是 8.14.4

Kotlin 2.4.21 的插件打印：

```text
The minimum supported Gradle version will become Gradle 8.14.4 in Kotlin 2.5.0.
```

但依赖统一走阿里云镜像，`gradle-8.14.4-bin.zip` 在镜像上返回 404，8.14.5 返回 200。8.14.4 是 Kotlin 2.5 的下限，不是唯一的合规版本；取镜像上满足下限的最小版本。

不直接跳 9.x：Gradle 9 移除了若干 8.x 的 API，Kotlin 2.4 的插件与现有构建脚本都没有针对 9.x 验证过。这次只为消除弃用警告，不做大版本迁移。

## 任务

- [ ] `gradle/wrapper/gradle-wrapper.properties` 的 `distributionUrl` 指向镜像上的 8.14.5。
- [ ] 用新版本跑一次 `wrapper` 任务，让 `gradle-wrapper.jar` 与 properties 由 Gradle 自己写出，而不是手改后不管 jar。
- [ ] README 里的 Gradle 版本号同步。

## 验收

- [ ] `./gradlew :core:compileKotlin --rerun-tasks` 的输出里不再有 `Deprecated Gradle Version`。
- [ ] `./gradlew build` 全绿，用例数与升级前一致（340 条，1 跳过）。
- [ ] `./gradlew :distribution:bundle :distribution:checkBundle` 仍 `SELFTEST OK`——wrapper 变了，包内运行时没变。

## Comments

镜像上 8.14.4 确实 404，8.14.5 与 9.0.0/9.1.0 都返回 200。按 ADR-0028 的「满足下限的最小版本」取 8.14.5，不跳 9.x。

用 `./gradlew wrapper --gradle-distribution-url=<镜像地址>` 让 Gradle 自己重写 properties 与 wrapper jar，而不是手改 URL 后不管 jar。`gradle-wrapper.jar` 二进制与 8.14.3 相同（git 无变化），说明 wrapper 在两版之间没改。

验证：`./gradlew --version` 报 8.14.5；`compileKotlin --rerun-tasks` 不再出现 `Deprecated Gradle Version`；`build` 340 条用例 1 跳过；`bundle`/`checkBundle` 仍 `SELFTEST OK`。
