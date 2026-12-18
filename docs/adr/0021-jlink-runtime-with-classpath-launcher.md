---
status: accepted
---

# 启动包由 jlink 运行时与类路径启动器组成

分发包 = `jlink` 生成的精简运行时（`runtime/`）+ 应用与依赖 jar（`lib/`）+ 启动脚本（`bin/`）。启动脚本用类路径方式启动 `ktsidle.app.MainKt`，不做 JPMS 模块化，也不生成自定义运行时镜像。

理由：Kotlin 编译器、脚本宿主与我们的两个模块都是自动模块（automatic module），`jlink` 拒绝把自动模块链接进镜像；要模块化就得为每个依赖补 `module-info`，成本远高于收益。类路径启动器让「运行时」与「应用」解耦：换 Kotlin 版本只换 jar，不必重建镜像，符合 ADR-0004 与 ADR-0008 的分层。

**Considered options**: 模块化镜像（需为全部依赖补 `module-info`，且 `kotlin-compiler-embeddable` 的拆包不现实）；fat jar + 要求本机 JDK（违反 ADR-0004 的开箱即用）。

**Consequences**:
- 镜像由 JDK 21 构建（ADR-0009/0049）：先读 `-Pktsidle.jlinkJdk`，再读机器本地的 `local.properties`（已 gitignore），都没有就报错并说明怎么配。版本不是 21 时构建直接失败——静默用别的 JDK 会让「内置运行时」与 ADR-0009 的名义不符。
- 模块清单是把 `jdeps --print-module-deps` 的输出抄进脚本，再补 `java.compiler`、`java.xml`、`java.logging`、`jdk.zipfs`（脚本编译器反射触达）。不在构建期现算：jdeps 看不见反射，人工判断不可避免。清单是否够用不靠人眼，由 `checkBundle` 在镜像里编译并运行一个脚本兜底。
- `checkBundle` 跑的是打包出来的启动器（`bin/kts-idle.bat --selftest` / `bin/kts-idle --selftest`），不是 `runtime/bin/java`——否则启动脚本里的相对路径与引号永远没人验证。启动器对 `--selftest` 走前台 `java`，其余情况走 `javaw`。
- 启动器分 `.bat`（`javaw`，避免控制台闪烁；内容保持 ASCII，cmd 在中文 Windows 下按 OEM 代码页读取批处理）与 `sh`（macOS/Linux 用 `bin/kts-idle`）。
- 可复现：所有归档任务关闭时间戳并固定文件顺序，`bundle-manifest.txt` 记录 JDK 版本、运行时目录的内容哈希（写这条时 2026-12-01 实测 193 个文件，不含时间戳；0.2.0-beta.2 为 201 个）、模块清单与每个 jar 的 SHA-256。全量重建后清单与 `bundleZip` 产物都逐字节一致（实测 md5 相同）。
- 写这条时（2026-12-01）实测体积 135MB（运行时 62MB + jar 73MB，压缩包 109MB），明显超出 ADR-0004 写的 50–80MB；到 0.2.0-beta.2 压缩包约 111 MB，量级与结论未变。主因是 `kotlin-compiler-embeddable` 单文件 58MB——脚本编译器必须随包分发，这不是可优化项，而是 ADR-0004 的估计偏乐观。
- `--selftest` 是只跑核心、不开窗口的自检入口，`checkBundle` 用它验证镜像；`./gradlew build` 不包含打包，因为打包需要构建机装 JDK 21。
- 踩过的坑：Kotlin 构建脚本的块注释里，**行尾反斜杠会把后面的脚本整段吞掉且不报错**（脚本会在注释处静默结束，任务全部消失）。注释里的命令行一律不折行加 `\`。
