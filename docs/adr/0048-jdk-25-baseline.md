---
status: superseded
superseded-by: 0049
---

# 内置运行时升到 JDK 25 LTS

> **已被 [ADR-0049](./0049-lock-jdk-21-and-kotlin-24.md) 取代（2026-12-11，同日）**：升级撤回，基线回到 JDK 21。下面保留原文，作为当时取舍的记录；随之拆掉的机器见 ADR-0049 的 Consequences。

ADR-0009 定的基线是 JDK 21。现在 25 是当前 LTS，21 变成上一代：Java 25 于 2025-09-16 GA，Oracle 高级支持到 2030-09、延伸支持到 2033-09；Temurin 25 支持到 2031-09（oracle.com/cn/news/announcement/oracle-releases-java-25-2025-09-16、oracle.com/java/technologies/downloads，2026-12-11 查）。留在 21 不算错，但也没有收益：新发布的库会逐渐把 25 当默认下限，越晚换成本越高。这次升级也不是「换个 jlink 源」，它把字节码、测试 JVM、打包运行时三件事绑在一起。

## 决定

- **字节码目标 25**：`build.gradle.kts` 里 Java 的 `sourceCompatibility`/`targetCompatibility` 与 Kotlin 的 `jvmTarget` 一起改，三处仍然只在这个文件里钉一次。
- **打包运行时由 JDK 25 的 jlink 生成**（ADR-0004/0021 的形态不变，只换版本）。
- **测试跑在 JDK 25 上**：类文件是 69，21 的 JVM 加载不了。测试 JVM 走与 jlink 同一个机器本地路径（`ktsidle.jlinkJdk`，从 `-P` 或 `local.properties` 读）——它们本来就是同一个 JDK 25，没必要配两遍。
- **Gradle 自身仍跑在 JDK 21**：见下，这是被依赖挡住的，不是选择。

## 为什么 Gradle 不跟着上 25

detekt 1.23.8 自带一份 Kotlin 编译器，其中 `JavaVersion.parse` 只认到 24；在 25 上它初始化就抛 `IllegalArgumentException: 25.0.5.1`，`:app:detekt` 直接失败（本机实测）。修好的是 detekt 2.x 那条线，而阿里云镜像没有 2.x（ADR-0028）。所以构建机是两条 JDK 并存：Gradle 与 detekt 跑 21，编译目标、测试 JVM 与 jlink 跑 25。

同一条原因下，detekt 任务的 `jvmTarget` 钉在 21：它做的是 PSI 分析加类路径读取，`--jvm-target` 只决定分析器怎么读输入，不影响规则看到什么，而我们真正发行的字节码仍是 25。

**Considered options**:

- **留在 21**：21 仍是受支持的 LTS（Temurin 到 2029-12），换不换都不影响当下能跑。但 25 是当前 LTS，且没有别的收益。排除。
- **上 27（非 LTS）**：27 是 2026-09 的功能版，不是基线；六个月内再换一次，等于把「基线」当滚动版用。排除。
- **只把 jlink 换成 25，字节码仍 21**：用户运行时变新了，但编译期仍按 21 校验 API，25 的语言与库能力一点用不上，升级只剩「换了个 jlink 源」。排除。
- **先把 Gradle 升到 9.x 好让构建整个跑在 25**：镜像上有 9.7.1，实测也能配置成功。但它不解决问题——挡路的是 detekt 的 `JavaVersion`，不是 Gradle（8.14.5 自己的 `JavaVersion` 认识到 28，`--version` 在 25 上正常）。升 Gradle 只会把一次正常构建换成一次大版本迁移，再加上 detekt 兼容性的新风险，收益为零。排除。
- **同时升到 Kotlin 2.5**：与本条正交。25 是 JVM 线，2.4 线的安全窗口到 2027-12（ADR-0036）。排除。

## Consequences

- `:distribution` 的 `requireJdk21` 改名 `requireJdk25`，版本不是 25 直接构建失败——静默用别的 JDK 会让「内置运行时」与 ADR 的名义再次不符。
- 运行时模块清单按 `jdeps --print-module-deps --ignore-missing-deps --multi-release 25` 重新核对，比 21 那份多了 `java.prefs` 与 `java.rmi`；反射触达的 `java.compiler`、`java.xml`、`java.logging`、`jdk.zipfs` 仍靠人工补，`checkBundle` 仍在镜像里编译并运行脚本兜底。
- Kotlin 2.4.21 的 `JvmTarget` 已含 `JVM_25`（`kotlin-compiler-embeddable-2.4.21.jar` 的常量池实测），不需要换编译器线；ADR-0010 与 ADR-0036 不受影响，JNA 5.14.0、JUnit 5.12.2 的版本也不动。
- **构建机需要两个 JDK**：`JAVA_HOME` 指向 21（Gradle 与 detekt），`local.properties` 的 `ktsidle.jlinkJdk` 指向 25（测试 JVM、jlink）。少配第二个时，测试任务会在 `doFirst` 里报一句指明该配哪里的话，而不是抛 `UnsupportedClassVersionError`。
- **构建机需要一个带 jmods 的 JDK 25**：Temurin 的 25 归档（包括 `windows-latest` 预缓存的那份，以及从 Adoptium 现下的 141 MB 完整包）只有 `bin/jlink.exe`、没有 `jmods`，jlink 从这样的 JDK 造不出镜像——CI 实测两次，`requireJdk25` 两次都拒绝得对。Microsoft 的 25.0.5.1+2 带 jmods，也正是我们发行的那一份，CI 因此用 `distribution: microsoft`，并在打包前单独断言 `jlink.exe` 与 `jmods` 都在。
- 运行日志里多两条 JVM 警告：Kotlin 编译器调用 `sun.misc.Unsafe::invokeCleaner`（终将移除）、JNA 走原生访问（`--enable-native-access` 可消，未加）。都不影响运行；GUI 控制台看不到（子进程 stderr 进日志），`--selftest` / `--console` 会看到。这是上游要修的事，不在这里绕。
- 顺带修了一处竞态：交换失败时原先直接读 `isAlive` 判定「通信中断 / 已退出」，而 `Runtime.halt` 关掉 socket 与进程真正退出之间有几毫秒的窗口，25 上更快，于是崩溃常被判成断管。现在先给 200 ms 等进程被回收（`ProcessSession.onExchangeFailure`），消息才与事实一致。
- 实测（2026-12-11，Windows 10，Microsoft OpenJDK 25.0.5.1+2，Gradle 8.14.5 跑在 Temurin 21.0.13.1）：`build` 绿，`:core` 175 条、`:app` 669 条测试 0 失败，detekt 零报告；`:distribution:checkBundle` → `SELFTEST OK`；运行时目录 201 个文件，`bundle-manifest.txt` 记 `jlink JDK 25.0.5.1`；启动包 zip 116,949,095 B（alpha.2 为 115,940,076 B，多出的约 1 MB 来自更胖的 25 运行时）。
