# KTS IDLE

> 以 Python IDLE 为参照，做一个开箱即用的 Kotlin Script 交互式开发环境。

## 愿景

JetBrains 把 Kotlin 宣传为「现代版 Java」；Kotlin Script（`.kts`）的交互式开发又有对标 Python / Jupyter 的趋势。KTS IDLE 要验证的命题是：

> 能不能做出一个像 Python IDLE 一样双击即用、同时又能承载 `.kts` 脚本与交互式探索的 Kotlin 开发环境？

项目当前只有这一个设想，其余都是待决策项。**决策先于代码**：先把不可逆的选择写成 ADR，再把方案拆成 spec 与工单，最后才实现。

## 当前阶段

**决策前置（Decision-first）已完成，进入按工单实施阶段**。21 条 ADR、一份规格和 7 个带阻塞边的工单已经就绪；工单 01（执行核心）、02（会话求值与 Reset）、03（依赖解析与缓存）、04（Swing 编辑器与运行入口）、05（REPL 控制台与会话联动）与 06（内置 JRE 启动包）已完成。

- 规格：`.scratch/kts-idle-v1/spec.md`
- 工单：`.scratch/kts-idle-v1/issues/`（从 `01` 开始，按阻塞顺序取用）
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
```

启动包解压后双击 `bin/kts-idle.bat`（macOS/Linux 用 `bin/kts-idle`）即可，无需安装 JDK 或设置 `JAVA_HOME`。包内 `bundle-manifest.txt` 记录了构建用的 JDK、模块清单与每个 jar 的哈希。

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
