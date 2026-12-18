---
status: accepted
---

# CI 只覆盖构建与打包，界面验收不进默认 CI

340 条用例、启动包自检、46 项界面验收，全部靠手动跑。回归靠自觉，而「这次只改了一行」恰恰是最容易漏跑的场景。

**CI 跑能在一台没有桌面的机器上重复出结果的部分：构建、单测、detekt、打包、包内自检。界面验收留在本地，单独手动触发。**

具体约束：

- **平台固定 `windows-latest`。** `.bat` 启动器、Windows Job Object、jlink 的路径拼接、`cmd /c` 的引号规则——这个项目的分发形态一半是 Windows 特有的。ubuntu runner 更快更便宜，但它测不到这些，等于只验证了一半。
- **JDK 21（temurin），由 `actions/setup-java` 提供，只用于构建。** 打包产物自带运行时（ADR-0021），CI 里的 JDK 不进包；`checkBundle` 用包内运行时跑自检，正好验证这一点。
- **流水线是 `./gradlew build detekt :distribution:bundle :distribution:checkBundle`。** `build` 已经包含 `test`；`checkBundle` 必须排在 `bundle` 之后，因为它要跑包里的东西。`bundle` 需要 `ktsidle.jlinkJdk`，CI 里传 `-Pktsidle.jlinkJdk=$JAVA_HOME`。
- **`acceptance` 不进默认流水线。** 它是 GUI 验收、要求非 headless 的桌面会话（`acceptance` 任务运行前先检查；步骤直接调用面板动作入口，默认不开窗，`Robot` 只在可选截图时使用，见 ADR-0022），托管 runner 跑在 session 0（无交互桌面），必红。一个长期红的检查等于没有检查。它改为 `workflow_dispatch` 手动触发，并注明需要带桌面会话的 runner。
- **缓存只缓存 Gradle 的下载与构建缓存，不缓存 `build/` 产物。** 缓存构建产物会让「本地能过、CI 不能过」的差异藏起来；依赖缓存已经能省掉大部分时间。

**Considered options**:

- **ubuntu runner**：便宜且快，但 `.bat`、Job Object、jlink 的 Windows 语义全都测不到。排除——本项目的主要分发目标是双击 `.bat`。
- **自托管 Windows runner（带桌面）跑 acceptance**：能覆盖全链路，但要一台常开的 Windows 机器与桌面会话维护，对个人项目是净负担。留作将来的可选项，不进本轮。
- **不接 CI**：现状。排除，因为「忘了跑」正是要解决的问题。

**Consequences**:

- CI 绿的含义是「能构建、能打包、单测与静态分析过」，**不包括界面验收**。这条边界必须写在 README 里，否则半年后会有人把 CI 绿当成可以发布。
- Windows runner 比 Linux 慢，单次流水线预计 10–20 分钟（340 条用例里 90 条要起子 JVM）。这是选 Windows 的代价，接受。
- `bundle` 在 CI 里需要 jlink，`setup-java` 提供的 JDK 21 自带 `jlink`，不需要额外步骤。
- 手动触发的 acceptance 仍要人工看结果。它是「发布前跑一次」的仪式，不是每次提交的守卫。
