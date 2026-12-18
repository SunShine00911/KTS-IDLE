---
status: accepted
---

# 界面说两种话：按系统语言自动检测，不支持的系统语言回退 en-US

KTS IDLE 在 0.2.0-beta.1 之前只有中文文案，而且散落在各控件与执行核心里；系统区域是非中文的机器上，读屏器念出来的无障碍名、启动失败弹窗、子进程回传的诊断与提示也全是中文。本决定给界面和执行核心各建立一份双语文案表（`zh-CN` / `en-US`），并把「说哪种话」变成一个用户可配置、默认跟随系统的设置。

## 事实

- 界面层的用户可见文字此前是源码里的中文字面量：菜单项、按钮、对话框标题与内容、状态栏、表单标签、无障碍名（v13 补的那一批）、帮助 HTML、打印页眉页脚，以及执行核心（`:core`）里的输出标记、会话通知与诊断头部。
- 执行核心的文案在执行进程（子进程）里格式化后经协议回传，界面再原样显示或拼进状态栏。若只翻译界面层，英文界面下从子进程回来的诊断与通知仍是中文。
- 系统语言由 `Locale.getDefault()` 给出；用户机器可能是 `zh-CN`、`zh-TW`、`en-US`、`en-GB`、`fr-FR`、`ja-JP` 等。JDK 自带 `ResourceBundle` 与 `MessageFormat`，但 `Properties.load(InputStream)` 按 ISO-8859-1 解码、`MessageFormat` 的撇号转义对含代码片段的文案是陷阱。
- 既有测试的断言几乎全部按中文写死；在非中文机器上跑测试，任何依赖 `Locale.getDefault()` 的代码都会漂移。
- 无障碍名（ADR-0056）就是界面文案的一部分：英文界面下应为英文名，否则读屏器在英文界面念中文。

## 决定 1：两种语言，按主语言子标签检测，其余一律回退 `en-US`

- 产品支持的语言只有两种：`zh-CN` 与 `en-US`，由 `:core` 的 `AppLanguage` 枚举统一表示（`tag` 与 `locale` 成对）。
- 检测只看主语言子标签（不区分大小写）：`zh*` → `zh-CN`，`en*` → `en-US`，其它一律回退 `FALLBACK = EN_US`。`zh-TW` / `zh-HK` 也落到 `zh-CN`（只维护一份简体中文），`en-GB` / `en-AU` 落到 `en-US`。
- 设置项有三个值：`auto`（默认，跟随系统）、`zh-CN`、`en-US`，存在配置键 `ui/language`（`LanguagePreference.KEY_LANGUAGE`）。未写过、空串或来自更新版本无法识别的值一律按 `auto` 处理（`LanguageChoice.fromStored` 大小写无关，未知值回 `AUTO`）。
- 默认跟随系统，因此中文系统的用户第一次打开得到中文界面，其它语言系统的用户第一次打开得到英文界面；回退值是 `en-US`，不是界面源码的原始语言。

## 决定 2：文案全部进 UTF-8 `.properties` 资源表，缺键即报错

- 两份资源表命名固定：`:core` 的 `/ktsidle/core/messages_<tag>.properties` 与 `:app` 的 `/ktsidle/app/messages_<tag>.properties`，每个支持的语言一份。键分段用点号（`menu.file`、`panel.ready`、`core.runContext.missing` 等）。
- 加载统一走 `TextCatalog.load(resource, language)`：`getResourceAsStream` 后经 `InputStreamReader(…, UTF_8)` 读入 `Properties`。值里的前导空格会被 `Properties.load` 吞掉，需要保留缩进的值在文件里写成 `\ ` 开头的转义；换行写 `\n`。
- 占位符只认 `{0}`、`{1}`…：`format` 用 `Regex("\\{(\\d+)}")` 逐 token 替换为对应实参的 `toString()`，无实参时原样返回模板，实参不足时未匹配的 token 原样保留。不引入 `MessageFormat`：它按区域格式化数字、对单引号有转义规则，而文案里常见 `{ it }`、`args[0]` 这类代码片段；自写的占位符规则固定、无区域差异、字面大括号保持原样。
- **严格失败**：请求不存在的键抛 `MissingTextException`（消息含键名、资源路径与语言标签）；资源本身丢失抛 `MissingTextResourceException`。不做「回退到另一种语言」或「显示键名」——半截翻译必须在测试或启动时炸出来，而不是悄悄发给用户。
- 两种语言的键集必须完全相等，由测试对 `CoreText.keys(language)` 与 `AppText.keys(language)` 做集合相等断言。帮助 HTML 的正文也拆成多段存在 `.properties` 里（`help.limit.*` 等），不另建 HTML 文件。
- 语言下拉里的「简体中文」「English」两项在 `SettingsForm` 里直接写出语言自称原文、不进文案表：英文界面下语言列表仍以各自文字显示「简体中文」与「English」。

## 决定 3：窗口控件按实例注入 `AppText`，执行核心用进程级 `CoreText`

- `:app` 的 `AppText(language)` 是一个语言的文案表门面（`get(key)`、`format(key, vararg args)`），按语言缓存 `TextCatalog`。每个控件（`KtsIdlePanel`、各对话框、编辑器、控制台、查找条、菜单、打印、文件读写……）的构造参数带一个 `AppText` 默认值 `UiText.current`。
- `UiText.current = AppText(AppLanguage.detect(Locale.getDefault()))` 只作构造时的默认值；生产路径由 `IdleFrame` 解析出语言后把同一个 `AppText(language)` 显式传给 `KtsIdlePanel` 并层层下传。这样测试可以在中文 JVM 上直接 `AppText(AppLanguage.EN_US)` 构造英文面板断言英文文案，不靠改进程全局状态。
- `:core` 的 `CoreText` 是进程级的：`@Volatile var language`，初值取 `-Dktsidle.language` 系统属性，解析不到再按系统区域检测；`get` / `format` 读当前语言的 `:core` 表。执行核心在构造诊断、会话通知、输出标记、协议错误时直接读 `CoreText`，不把语言字段塞进协议消息。
- **子进程继承同一语言**：`ProcessSession` 启动执行进程时在命令行加 `-Dktsidle.language=<tag>`；执行进程里 `CoreText` 由该属性初始化，因此诊断与提示由子进程用自己的表生成，界面与核心对同一条消息的措辞一致。协议仍是 v7，未新增字段。
- **启动顺序**：`IdleFrame` 构造前先 `LanguagePreference(settings).resolve()` 得到语言，设置 `CoreText.language`，并把 `Locale.setDefault(language.locale)` 对齐（让未显式传表的控件默认值也是同一语言）；`Main` 在 `--acceptance` 解析与启动失败弹窗前用 `AppText(LanguagePreference().resolve())`；`--acceptance` 固定 `CoreText.language = ZH_CN` 且 `Locale.SIMPLIFIED_CHINESE`，因为验收断言按中文写。`KtsIdlePanel` 自己持有一个 `LanguagePreference`（测试注入 `MemorySettings`）供设置对话框读写。

## 决定 4：语言是设置对话框里的一项，保存即持久化，重启生效

- `EditorSettings` 新增 `language: LanguageChoice = AUTO`；设置对话框新增「语言」下拉（`settings.languageAuto` /「简体中文」/「English」），当前值按 `current.language.ordinal` 预选。
- 确定时 `KtsIdlePanel.applySettings` 把语言写入 `LanguagePreference.choice`（落到同一个用户配置）；若本次保存改变了语言，状态栏提示 `settings.languageSavedRestart`（「设置已保存；新语言在重启后生效」），否则照旧提示 `settings.saved`。
- **不实时重建界面**：切换语言要重建菜单、键位绑定、所有控件与对话框文案，等于第二个窗口生命周期；语言是低频选择，先保存、下次启动生效。不自动重启进程。
- 无障碍名随文案表走：同一个控件在中文表下叫「脚本编辑器」，英文表下叫「Script editor」；ADR-0056 的树断言因此也能按当前语言配置检查。

## 决定 5：测试 JVM 固定中文区域，语言检测用显式 `Locale` 用例

- 根 `build.gradle.kts` 的测试任务统一加系统属性 `user.language=zh`、`user.country=CN`：既有大量断言按中文 UI 编写，固定测试进程的区域比逐条改断言可审查；生产的语言检测不受影响。
- `AppLanguage.detect` 的检测规则（`zh-CN`/`zh-TW`/`zh-HK` → `zh-CN`，`en-US`/`en-GB` → `en-US`，`fr-FR`/`de-DE`/`ja-JP`/`ru-RU`/`ar-EG`/`pt-BR` → `en-US`）与 `fromTag` 用显式 `Locale` / 字符串测试，不依赖测试进程的默认区域。
- 新增 `AppText` 层面的用例：英文面板的文案、设置表单的英文无障碍名与语言下拉项、英文诊断/控制台提示/帮助 HTML、`LanguagePreference` 的默认值与持久化读写、`LanguageChoice.fromStored` 的未知值回退；另有用例以记忆设置构造英文面板走设置对话框，断言写入 `ui/language` 与状态栏提示。
- `:core` 的 `Output.TRUNCATED` 等改为 `get()` 读 `CoreText`；用纯 ASCII 造 GBK 字节的旧陷阱与此无关，不再重述。

## Considered options

- **只译界面层，执行核心保持中文**：拒绝。子进程回传的诊断、会话通知、输出标记在英文界面里会是中文；要么在界面层二次翻译（维护两套映射），要么把核心文案也当数据传（协议膨胀）。
- **`ResourceBundle` + `ListResourceBundle`/`PropertyResourceBundle` + `MessageFormat`**：拒绝。`ResourceBundle` 的父链回退会让缺键悄悄落到另一种语言或默认区域，违背「缺键即错」；`Properties.load(InputStream)` 不是 UTF-8；`MessageFormat` 对单引号与数字格式的区域敏感，文案里的代码片段需要处处转义。
- **运行时根据 `Locale.getDefault()` 直接取文案的全局单例**：拒绝。测试无法在中文 JVM 上构造英文面板，除非改进程全局区域，用例间互相污染。改为构造注入 `AppText`；仅在默认值与 `CoreText` 两处保留进程级状态。
- **设置一改就重建整个窗口**：暂不做。菜单、键位、对话框、面板都要重新装配，收益是少数用户的一次操作，风险是引入新的窗口生命周期路径；先持久化 + 重启生效 + 状态栏说明。
- **支持繁体中文、日文或任意系统语言**：不做。当前只有一份简体中文译文，`zh-TW`/`zh-HK` 用简体；其它语言按决定 1 回退英文。将来加语言 = 枚举加一项 + 两份资源表 + 语言下拉加一项，探测与回退规则无需改。
- **按 BCP 47 完整匹配区域（`zh-CN` 与 `zh-TW` 分开）**：拒绝。译文只有一份，细分区域只会产生空表或重复表。

## Consequences

- 任何新的用户可见字符串都必须同时进两份资源表；少数几种语言就写几份，键集不齐测试直接失败。代码里硬编码用户可见文字不再可接受。
- 配置新增一个键 `ui/language`（默认 `auto`）；旧版本不认识该键会忽略它，不破坏既有配置。协议仍为 v7，脚本与 `.kts` 文件格式未变。
- 执行进程命令行多一个 `-Dktsidle.language=` 参数；子进程的诊断语言随窗口语言走，服务端不接受单独指定语言。
- 测试进程默认区域固定为 `zh_CN`；依赖默认区域的新用例必须显式传 `Locale`，否则在任何机器上都只测中文路径。
- 新语言（若将来有）：`AppLanguage` 加枚举项、补两份 `.properties`、`LanguageChoice` 与设置下拉加一项，可复用现有严格目录与回退链。
- ADR-0044 台账不新增行：多语言不是 IDLE 有而我们缺的功能，它服务本产品自身的可用性；不增加菜单项或执行语义。
- 已知边界：帮助正文与下拉自称等少量字符串是有意保留；执行核心仍有个别英文碎片未纳入本轮文案表，留待后续小版本清理；`--acceptance` 只验证中文路径。

## 2026-12-19 补记（ADR-0059）

状态栏位置、执行核心用户帧的 `at` 与 `KtsIdlePanel`/`Main` 中剩余写死的对话框标题已进入两份资源表：状态栏中文为 `行 {0}, 列 {1}`、英文保持 `Ln {0}, Col {1}`；用户帧中文为 `位于 …（file:line）`、英文保持 `at … (file:line)`。此前「用户帧的 `at` 留待清理」一条已收掉。
