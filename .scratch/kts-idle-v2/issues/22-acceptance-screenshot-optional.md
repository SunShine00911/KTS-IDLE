# 22: acceptance 的截图改为可选，并写明它需要桌面会话

**What to build:** `:distribution:acceptance` 不再强制 `--screenshot`，文档说清这条任务的运行前提。

**Blocked by:** —

**Status:** done

## 修正一个判断

审查说「acceptance 强制 `--screenshot`，headless CI 上会失败」。应用侧本来就是可选的（`AcceptanceOptions.kt` 的 `screenshot` 是 `String?`，`Acceptance.kt` 用 `?.let`），只有 Gradle 任务（`distribution/build.gradle.kts`）硬塞了这个参数。而且**删掉截图参数并不会让 acceptance 在 headless 上变绿**：它要真开一个窗口、真被 `java.awt.Robot` 点击，没有桌面会话就没有可点的东西。

所以这条的真实收益是：截图从「每次都做」变成「要证据时才做」，并且文档不再暗示 acceptance 能在任何机器上跑。

## 任务

- [ ] acceptance 任务不再无条件传 `--screenshot`；改为由 `-Pktsidle.screenshot=<路径>` 或同义属性控制，默认不传。
- [ ] 任务开头检查是否在无头环境（`GraphicsEnvironment.isHeadless()` 在 Gradle JVM 里不一定等价于子进程，改用 `HEADLESS`/`DISPLAY` 判据并在 Windows 上直接视为有桌面），无桌面时给出明确失败信息而不是让 Robot 抛异常。
- [ ] README 的 acceptance 段落写明：需要桌面会话；截图用属性开启。

## 验收

- [ ] `./gradlew :distribution:acceptance` 在有桌面的本机仍 `ACCEPTANCE OK`（46 项），日志里不再出现截图路径。
- [ ] 加 `-Pktsidle.screenshot=...` 时截图仍生成。
- [ ] 在 `-Djava.awt.headless=true` 下跑，报的是那句可读的前提说明，不是 `HeadlessException` 栈。

## Comments

**「无头就跑不了」这一步比想象中难验证。** Windows 上 `GraphicsEnvironment.isHeadless()` 默认返回 false，即使在没有交互桌面的会话里；`-Djava.awt.headless=true` 也不会生效，除非它进了**构建 JVM**——`JAVA_TOOL_OPTIONS` 只对新启动的 JVM 有效，复用的 Gradle daemon 读不到，`-Dorg.gradle.jvmargs=...` 在这台机器上实测也没有覆盖（探针打印 `prop=null`）。最终可复现的方式是 `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew --no-daemon ...`，测出 `prop=true, isHeadless=true`，失败信息就是那句中文前提说明。

检查因此同时读系统属性与 `isHeadless()`：前者覆盖「显式声明无头」，后者覆盖「Unix 无 DISPLAY」这类自动判定。它不是一张防不住的网——真正的无桌面 Windows 会话仍会让子进程在开窗时失败——但至少把最常见的两种情形挡在启动前。

截图名也从固定 `acceptance.png` 改成由 `-Pktsidle.screenshot` 指定，且只在要求时传参：默认跑完的日志里不再出现一个没人看的路径。

验证：默认跑 `ACCEPTANCE OK`（46 项，无截图参数）；`-Pktsidle.screenshot=build/acceptance-shot.png` 生成 81 KB 的 PNG；headless 下报那句前提说明，不是 `HeadlessException` 栈。
