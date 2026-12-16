# KTS IDLE v14-02 — 界面文案表与控件注入

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0057](../../../docs/adr/0057-language-choice-and-message-catalogs.md) 决定 2、3、4

## Problem Statement

界面层的用户可见文案此前是各控件类里的中文字面量。若用全局单例读文案，测试无法在中文 JVM 上构造英文面板；若把文案留在类里，则无法检查两种语言是否覆盖同样的键。需要一层按语言缓存、按控件实例传递的文案表，以及语言选择在用户配置中的持久化模型。

## Solution

- `app/src/main/kotlin/ktsidle/app/i18n/AppText.kt`：
  - `AppText(val language: AppLanguage)`：`get(key)`、`format(key, vararg args)`、`keys(language)`；资源 `/ktsidle/app/messages_<tag>.properties`，`ConcurrentHashMap<AppLanguage, TextCatalog>` 缓存。
  - `object UiText { val current: AppText get() = AppText(AppLanguage.detect(Locale.getDefault())) }`：构造默认值用。
  - `enum class LanguageChoice(val stored: String) { AUTO("auto"), ZH_CN("zh-CN"), EN_US("en-US"); fun resolve(locale = Locale.getDefault()) }`；`fromStored` 大小写无关、未知/空 → `AUTO`。
  - `class LanguagePreference(settings: Settings = PrefsSettings)`：key `ui/language`，`var choice` 读写即持久化，`fun resolve(locale)`。
- 两份界面表 `app/src/main/resources/ktsidle/app/messages_{zh-CN,en-US}.properties`（各 385 行）：覆盖关于、验收选项、补全、控制台、诊断、标签页、查找、文件对话框、帮助 HTML（`help.limit.*`）、通知、实例、启动失败、打印、运行块（`run.*`）、运行输入、草稿、编解码提示、脚本对话框、会话、设置（含 `settings.languageAuto`、`settings.languageSavedRestart`）、快捷键、代码上下文、编辑器、REPL、搜索、主菜单、动作、面板、对话框等键；`settings.languageZh`/`settings.languageEn` 的值保持「简体中文」/「English」原文。
- 控件注入：`KtsIdlePanel` 构造新增 `labels: AppText = UiText.current` 与 `languagePreference: LanguagePreference`，把同一 `AppText` 传给 `ConsoleView`、`SessionController`、`ReplInput`、`FindController`、`FindBar`、`TabSet`、`ScriptEditor`、`EditorTab`、`CompletionController`/`SwingCompletionView`、`SettingsDialog`、`HelpText`/帮助窗、快捷键表、`PrintDocument`、文件/编码对话框、`Scratch` 等；各控件构造参数取 `labels: AppText = UiText.current` 默认，文案改读 `labels[...]`/`labels.format(...)`。
- 编辑器、控制台、查找、补全、运行块、诊断、文件读写、编码探测、打印、设置、帮助等原有中文常量（如 `ABOUT`、`UNTITLED`、`FOLD_HINT`、`CLOSE_HINT`、`KTS_FILTER`、`TABS`/`EDITOR`）移除或改为文案键。
- `app/src/test/kotlin/ktsidle/app/i18n/LanguageTest.kt`（12 条）：`LanguageChoice.resolve` 多区域、`fromStored` 大小写/未知、`LanguagePreference` 默认值与持久化、两份界面表键集相等、英文文案断言、英文 `SettingsForm` 下拉与无障碍名、英文 `RunInputsForm` 无障碍名、英文 `ConsoleBuffer.hintText`、英文 `DiagnosticText.plainText`、英文 `HelpText.html`、`About.text(en/zh)`。

## 不做

- 不引第三方 i18n 库，不建格式化 DSL；占位符只用 `{0}`…。
- 不给每个控件建独立文案类；表按「核心/界面」两份，界面内按前缀分键。
- 不修改无障碍树的遍历与角色规则（v13 保持）。

## 用例

`LanguageTest` 覆盖上列断言；既有 `SettingsFormTest`、`AccessibilityTest`、`HelpTextTest` 等在测试 JVM 固定中文区域下继续通过，不改断言。

## Comments

- 已实现并随 `0.2.0-beta.1` 交付；`:app:test` 827 条全绿（含 v13 无障碍用例），detekt 零报告。
- 编译期修过的问题：`FindBar` 的构造属性 `labels` 与父类字段 `text` 命名冲突，统一改名为 `labels`；`ConsoleMenu` 批量替换多出一个 `}` 已删；`FoldedRegions`/`ConsoleView` 把 `labels` 误传给 `text`/`labels` 参数的三处已纠正；`ScriptFiles` 被误删的一行 `private` 已恢复。
- `AppText` 的 `format` 已支持替换不足实参保留模板 token；测试用 `core.output.chunkBytes`、`core.depends.invalidCoordinate` 等键覆盖。
