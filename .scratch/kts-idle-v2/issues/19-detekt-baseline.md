# 19: 接 detekt 并清零基线

**What to build:** `./gradlew detekt` 通过，且能拦住新引入的问题。

**Blocked by:** 18（detekt 1.23.8 在 8.14.3 上可用，但同一次升级只跑一遍构建更省时）

**Status:** done

## 为什么现在做

编译器已经报了 4 个 `Unnecessary non-null assertion`（`OrphanTest.kt:116`、`KtsIdlePanelTest.kt:1005/1024/1103`），没人处理——因为没人系统地看警告。格式类问题（行宽、import 顺序、尾随空白）则完全没有检查。ADR-0028 定了用 detekt 单工具覆盖这两类。

## 任务

- [x] `libs.versions.toml` 加 detekt 1.23.8，根构建 `apply false`，`subprojects` 里对 Kotlin 模块 `apply`。
- [x] `config/detekt/detekt.yml`：`buildUponDefaultConfig = true`，只写与默认值不同的项。行宽 140（理由见 ADR-0028）。
- [x] 删掉那 4 个多余的 `!!`（先确认每处的前一行确实已经把值约束成非空）。
- [x] 折掉 `FramesTest.kt:73` 那行 144 列的断言，不放宽行宽上限。
- [x] 若默认规则集在本项目语境下有不适用的规则，在 yml 里逐条注明理由后关闭；不允许在源码里散 `@Suppress`。
- [x] `detekt` 任务挂在 `check` 上，让 `./gradlew build` 顺带跑它。
- [x] 根构建开 `allWarningsAsErrors`——见下面「验收」里的修正。

## 验收

- [x] `./gradlew detekt` 通过，报告里没有 disable 掉整条规则集这种粗暴做法。
- [x] 故意引入一行 200 列的代码，`detekt` 失败（`MaxLineLength`）；撤掉后恢复绿。
- [ ] 故意引入一个冗余 `!!`，`detekt` 必须失败。

> **第二条验收改了。** detekt 的 `UnnecessaryNotNullOperator` 需要类型解析，纯 PSI 分析下对 `"x"!!` **静默通过**（实测，`BUILD SUCCESSFUL`）。ADR-0028 明确不做 type resolution，所以这条规则在这个配置下永远不生效。改为：编译器警告升级为错误（`allWarningsAsErrors = true`），冗余 `!!` 由编译器拦下——实测 `e: Unnecessary non-null assertion ... / -Werror specified`。当前基线零警告，升级没有成本。

- [x] 故意引入冗余 `!!`，`./gradlew :core:compileKotlin` 失败并指名那一行；撤掉后恢复绿。
- [x] `./gradlew build` 全绿，用例数仍是 340。

## Comments

**基线 233 条的构成**：`MagicNumber` 122、`ReturnCount` 26、`TooGenericExceptionCaught` 21、`MaxLineLength` 15、`TooManyFunctions` 9、`SwallowedException` 8、`ComplexMethod`/`LongMethod`/`LoopWithTooManyJumpStatements` 各 4。

真问题只有 9 条：4 个冗余 `!!`、2 处 `throw IllegalStateException` 改 `check`/`error`、`KotlinSyntax` 两处复杂条件（提取 `isHexDigit`/`isBinaryDigit`）、`FramesTest` 超宽 1 行。顺带把 `KtsSession.runSnippet`（60 行）的流重定向段拆成 `compileAndEvaluate`、`malformedCoordinates` 的 7 个 `||` 拆成命名判断——这两处是规则指出的真实可读性问题，不是凑数。

其余全部是「规则的假设与本项目不符」，按文件排除并写明理由：手写词法分析器的状态转移、Swing 面板的装配点数量、UI 常量（颜色/字号/边距）、协议失败分类的多种异常、测试类即用例集合。**没有一条是「反正能过就关」的。**

**中间踩的坑**：`detekt-formatting`（ktlint 规则集）实测在本仓库产生约 200 条 `ArgumentListWrapping` / `MultiLineIfElse` / `ImportOrdering`，它要求「每个参数一行」，与仓库的紧凑调用风格正面冲突。逐条修等于整库重排，关掉一半等于没引入——于是决定不引入，并在 ADR-0028 里把「缩进与 import 顺序没有自动检查」写成明确的代价，而不是悄悄漏掉。

**另两个坑**：规则集键名以 detekt 自带 `default-detekt-config.yml` 为准，`SwallowedException`/`TooGenericExceptionCaught` 在 `exceptions` 下、`ThrowsCount` 在 `style` 下，写错位置 config validation 直接拒绝；`libs` 版本目录在 `subprojects {}` 里不可见，需要在根脚本先取成普通 `val`（本轮最终没用到，因为没加 formatting 依赖）。

