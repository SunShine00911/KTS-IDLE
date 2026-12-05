---
status: accepted
---

# 静态检查只有 detekt 与编译器警告两条线

334 条用例全绿，打包与验收也可复现，但**没有任何静态分析**：编译器给出的 4 个 `Unnecessary non-null assertion` 警告没人处理，缩进、行宽、通配 import、空块这类问题只能靠人眼在评审里看。测试证明「行为对不对」，证明不了「代码会不会在半年后变成另一种风格」。

**两个现成的检查器，不加第三个：detekt 用它自带的规则集，加上 Kotlin 编译器自己的警告。** 两者都在构建里，不引入 ktlint、spotless 或任何需要额外配置文件的工具。

具体约束：

- **编译器警告视为错误（`allWarningsAsErrors = true`）。** 不是风格洁癖：detekt 的 `UnnecessaryNotNullOperator` 需要类型解析，纯 PSI 模式下对 `"x"!!` **静默通过**（实测），而编译器本来就会报。这 4 个警告之所以积着，是因为它们是 warning——构建照绿，没人往上看。基线已是零警告，把警告升成 error 是零成本的回归门。Kotlin 升级若带来新警告，构建会红，那正是需要有人看一眼的信号。

- **版本钉 1.23.8。** 阿里云镜像上有 1.23.8 的插件与规则集，2.0.0 没有。与 Kotlin 2.4.21 的匹配以实测为准：detekt 默认走纯 PSI 分析，不加载编译器前端，因此不随 Kotlin 版本漂移。
- **不做 type resolution。** `detekt` 需要完整 classpath 才能开类型解析，会把每次检查拖成一次编译，且与 `kotlin-compiler-embeddable` 的内部 API 耦合。代价是放弃少数依赖类型信息的规则（`UnnecessaryNotNullOperator`、部分 `UnusedPrivateMember` 判定），前者由编译器警告补上，后者由 `build` 里的真实编译与测试补上——一个没被用到的私有成员不会影响编译，但会在这里被发现。
- **不引入 `detekt-formatting`。** 那是 ktlint 规则集，实测在本仓库产生约 200 条 `ArgumentListWrapping` / `MultiLineIfElse` / `ImportOrdering` / `MaximumLineLength(120)` 报告：它要求「每个参数独占一行」「if 必须带大括号」，而本仓库的既有风格是「能一行就一行」的紧凑调用。逐条修等于整库重排，关掉其中一半又等于没引入。缩进与 import 顺序因此**没有自动检查**，由 `UnusedImports` / `WildcardImport` / `ModifierOrder` 与评审兜底；将来若要做，应当作一次独立的「全库格式化」提交，而不是混在功能改动里。
- **配置在 `config/detekt/detekt.yml`，`buildUponDefaultConfig = true`。** 只写与默认值不同的项，差值本身就是文档。规则集的键名以 detekt 自带的 `default-detekt-config.yml` 为准——`SwallowedException` / `TooGenericExceptionCaught` 在 `exceptions` 下，`ThrowsCount` 在 `style` 下，写错位置会被 config validation 直接拒绝。
- **行宽 140。** 现状最长 144 行，且本仓库的注释常引用路径与协议字段，120 会迫使解释性文字折行。140 是「不改写现有注释风格」与「拦住真正失控的长行」之间的取舍点；那唯一 144 列的行按规则折掉，不放宽到 150。
- **不用 baseline 文件。** baseline 会把现存问题一次性合法化，之后没人再回头看。基线必须清零，规则一开就是绿的。
- **两条线都进 `build`。** `./gradlew build` 同时跑编译（含警告升级）与 `detekt`（挂到 `check` 上），CI 不需要记住额外的命令（ADR-0029）。不接 IDE 插件、不接 pre-commit 钩子：钩子能被 `--no-verify` 绕过，IDE 插件在各人机器上版本不一。

**Considered options**:

- **ktlint + spotless**：格式化能力强，但要两个插件，且 spotless 的 `apply` 会整文件重写，把「改一行」的提交变成几百行 diff，历史不可读。排除。
- **只依赖编译器警告**：`-Werror` 能拦住一部分问题，但格式类规则编译器根本不管，而这类问题恰恰是长期维护里最先腐化的。排除。
- **Android Lint**：为 Android 设计，对纯 JVM 桌面应用的规则覆盖不如 detekt，且需要 Android Gradle 插件。排除。

**Consequences**:

- 新代码要过 `detekt` 且不许产生编译警告。规则集按默认开启，若某条规则在本项目语境下确实不适用，必须在 `detekt.yml` 里注明理由后关闭（或按路径排除到具体文件），不能靠 `@Suppress` 散落在源码里。
- 首轮基线 233 条里，只有 9 条是真问题（4 个冗余 `!!`、2 处 `throw IllegalStateException`、2 处复杂条件、1 行超宽），其余是复杂度与魔数规则对**手写词法分析器、Swing 装配类、UI 常量**的系统性误报；这些按文件排除并写了理由，而不是放宽到「反正都过」。
- `allWarningsAsErrors` 会让 Kotlin 升级变成一次需要处理的失败，而不是一条滚过去的 warning。接受：这个项目的依赖与编译器版本本来就钉死（ADR-0010），升级是显式动作。
- detekt 与 Kotlin 编译器的版本是两条独立的升级线。升级 Kotlin 时要跑一次 `detekt`，确认它仍能解析新语法；若不能，detekt 升级先于 Kotlin 升级。
- 缩进与 import 顺序不在门禁内。这是选「不引入 ktlint」的直接代价，写在这里以免被当成遗漏。

