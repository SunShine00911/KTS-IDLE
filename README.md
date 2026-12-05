# KTS IDLE

> 以 Python IDLE 为参照，做一个开箱即用的 Kotlin Script 交互式开发环境。

## 愿景

JetBrains 把 Kotlin 宣传为「现代版 Java」；Kotlin Script（`.kts`）的交互式开发又有对标 Python / Jupyter 的趋势。KTS IDLE 要验证的命题是：

> 能不能做出一个像 Python IDLE 一样双击即用、同时又能承载 `.kts` 脚本与交互式探索的 Kotlin 开发环境？

项目当前只有这一个设想，其余都是待决策项。**决策先于代码**：先把不可逆的选择写成 ADR，再把方案拆成 spec 与工单，最后才实现。

## 当前阶段

**v1 的 7 个工单全部完成**（执行核心、会话求值与 Reset、依赖解析与缓存、Swing 编辑器、REPL 控制台、内置 JRE 启动包、端到端验收）；ADR 从 ADR-0001 起逐条记录不可逆取舍。

**v2 已收口**：覆盖矩阵的八行全部判「已覆盖」，每行附可断言的测试名；工单 01–17 全部 `done`，没有挂着未决项。最后补的是第 3 行的强杀孤儿进程（工单 12）：Windows Job Object 让内核在父进程被强杀时收掉执行进程，代价是一个 1.8 MB 的 JNA 依赖，拿不到时软失败、退回原来的两道防线。

**2026-12-05 一轮全仓审查后的四条边界修正**（ADR-0026 / 0027，工单 14–17）：预热不再重置会话（Ctrl+S 与打开文件丢变量）、请求不再有 5 分钟读超时且通信失败必杀旧进程、查找条 Esc 从输入框可达、bundle 被占用时给人话诊断。主干功能未动，340 条用例、46 项验收断言全绿。

- 规格：`.scratch/kts-idle-v1/spec.md`；`.scratch/kts-idle-v2/spec.md`（含覆盖矩阵，每补一行就改判定，是活文档）
- 工单：`.scratch/kts-idle-v1/issues/`、`.scratch/kts-idle-v2/issues/`
- 决策：`docs/adr/`

## 构建与测试

依赖与 Gradle 发行包统一走阿里云镜像，不使用官方源（见 `settings.gradle.kts` 与 `gradle/wrapper/gradle-wrapper.properties`）。

```bash
./gradlew build                 # 构建全部模块
./gradlew :core:test            # 运行执行核心测试
./gradlew :app:test             # 运行界面层测试
./gradlew :app:run              # 启动桌面应用
./gradlew :core:runScript --args=<script.kts>   # 用执行核心跑一个 .kts 文件

# 启动包：需要本机有 JDK 21（只用于 jlink；路径写在 local.properties 的 ktsidle.jlinkJdk，
# 或用 -Pktsidle.jlinkJdk=<路径> 传入。local.properties 不入库）
./gradlew :distribution:bundle       # 产出 distribution/build/bundle/kts-idle/
./gradlew :distribution:checkBundle  # 在打包出来的运行时里跑自检（不用外部 JDK）
./gradlew :distribution:bundleZip    # 压缩成 distribution/build/dist/kts-idle-0.1.0-SNAPSHOT.zip
./gradlew :distribution:acceptance   # 解压 zip 到空目录，在无 JDK 的净化环境里跑完整验收（ADR-0022）
./gradlew :distribution:guiSmoke     # 按双击路径起窗口，确认标题出现后关掉（仅 Windows）
```

启动包解压后双击 `bin/kts-idle.bat`（macOS/Linux 用 `bin/kts-idle`）即可，无需安装 JDK 或设置 `JAVA_HOME`。包内 `bundle-manifest.txt` 记录了构建用的 JDK、模块清单与每个 jar、示例的哈希。

## 验收（工单 07）

包根的 `examples/` 随包分发：`demo.kts`（无依赖）与 `dependencies.kts`（`@file:DependsOn` commons-lang3）。不想点鼠标时，`bin\kts-idle.bat --acceptance` 会自己走完 ADR-0012 的场景：

打开示例 → 运行（与 F5 同一个 Action）→ 在 REPL 里用脚本声明的变量 → Reset 后变量消失 → 运行依赖示例并确认 jar 进了本地缓存 → 再跑一次确认缓存没有被重写。成功打印 `ACCEPTANCE OK` 并返回 0，失败逐条列出差异。加 `--screenshot=<路径>` 会把窗口截下来。

`./gradlew :distribution:acceptance` 做的是同一件事，但把 zip 解到一个**刚清空的目录**，并清掉 `JAVA_HOME`/`CLASSPATH`、把 `PATH` 限制在系统目录；运行前先断言这套环境里 `where java` 失败。证据边界：同一台机器、同一个用户目录（`~/.m2` 与用户配置共用），没有模拟缺 VC++ 运行库、杀软拦截等；真机双击仍需人工确认一次（ADR-0022）。

Gradle 8.14.3，Kotlin 2.4.21（版本目录 `gradle/libs.versions.toml`），字节码目标 JVM 21。模块：`:core`（执行核心）、`:app`（Swing 界面）、`:distribution`（启动包）。

## 决策流程

项目级技能位于 `.workbuddy/skills/`（源自 mattpocock/skills 1.3.2）。建议流程：

1. `grill-with-docs` — 通过访谈打磨想法，同时沉淀 `GLOSSARY.md` 与 ADR
2. `to-spec` — 把已讨论清楚的内容收敛成规格
3. `to-tickets` — 拆成带阻塞边的 tracer-bullet 工单
4. `implement` — 每个工单走 `tdd` 红绿循环，收尾跑 `code-review`

大方向仍模糊时，用 `wayfinder` 先绘制决策地图，只产出决策、不产出交付物。

## 目录约定

- `docs/adr/` — 架构决策记录（ADR）
- `docs/agents/` — Agent 工作约定（议题跟踪器、统一语言、分类标签）
- `GLOSSARY.md` — 项目统一语言
- `.scratch/` — 本地 markdown 议题跟踪器（spec 与工单）
- `.workbuddy/skills/` — 项目级技能包

## 远端

`https://github.com/SunShine00911/KTS-IDLE.git`
