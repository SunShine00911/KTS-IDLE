# KTS IDLE v14-03 — 启动语言、设置项与测试区域

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0057](../../../docs/adr/0057-language-choice-and-message-catalogs.md) 决定 3、4、5

## Problem Statement

语言选择必须从用户配置进入窗口构造：`IdleFrame` 要在建控件前解析出语言并让核心与 `Locale.getDefault()` 对齐；`Main` 在 `--acceptance` 解析与启动失败弹窗时也要用同一种语言；设置对话框要能选语言并保存到 `ui/language`，且不能让用户误以为无需重启。与此同时，既有大量测试按中文断言，测试 JVM 的系统区域不能跟随运行机器。

## Solution

- `EditorSettings`（`SettingsDialog.kt`）新增第 6 字段 `val language: LanguageChoice = LanguageChoice.AUTO`；`SettingsForm` 构造新增 `labels: AppText = UiText.current`，加语言下拉 `languageCombo = JComboBox(arrayOf(labels["settings.languageAuto"], "简体中文", "English"))`，按 `current.language.ordinal` 预选，无障碍名 `labels["settings.language"]`；`current()` 返回含 `language = LanguageChoice.entries[languageCombo.selectedIndex]`；网格重排容纳该行。
- `KtsIdlePanel`：`editorSettings()` 写入 `language = languagePreference.choice`；`applySettings` 先记录 `val languageChanged = languagePreference.choice != settings.language`，写 `languagePreference.choice = settings.language`，最后状态栏 `if (languageChanged) labels["settings.languageSavedRestart"] else labels["settings.saved"]`；默认 `editSettings` 用 `SettingsDialog.show(window, current, labels)`。
- `IdleFrame(session, settings = PrefsSettings)`：`private val language: AppLanguage = LanguagePreference(settings).resolve().also { CoreText.language = it; Locale.setDefault(it.locale) }`；`KtsIdlePanel(..., labels = AppText(language), languagePreference = LanguagePreference(settings))`；转交打开失败用 `AppText(language).format("frame.cannotOpen", path)`。
- `Main.kt`：`launch` 里在 `AcceptanceOptions.parse` 前 `val text = AppText(LanguagePreference().resolve())`；参数错误 `System.err.println(text.format("main.argError", invalid.message))`；`runCatching { startWindow(args, text) }.onFailure { reportStartupFailure(it, text) }`；启动失败弹窗按是否有日志与平台（Windows）选 `main.startupFailedBody` / `main.startupFailedNoLog` / `main.startupFailedNoLogPlain`；`Claim.Unavailable` 与 `refuse` 用 `text`，并按语言选分隔符（中文 `，`/`（`/`）`，英文 `, `/` (`/`)`）。
- `Acceptance.run`：开头固定 `CoreText.language = AppLanguage.ZH_CN` 与 `Locale.setDefault(Locale.SIMPLIFIED_CHINESE)`，既有中文断言不变。
- `build.gradle.kts`：`subprojects { tasks.withType<Test>().configureEach { systemProperty("user.language", "zh"); systemProperty("user.country", "CN") } }`，注释说明断言按中文 UI 写、语言检测由显式 `Locale` 用例覆盖。
- 设置项持久化路径 `ui/language`：`LanguagePreference` 走注入的 `Settings`（生产 `PrefsSettings`，测试 `MemorySettings`）。
- 新用例 `app/src/test/kotlin/ktsidle/app/LanguageSettingsTest.kt`（3 条，继承 `PanelFixture`）：英文面板 + 记忆设置，通过设置对话框把语言改为 `EN_US` → 写入 `ui/language=en-US` 且状态栏显示英文重启提示；不改语言则配置仍 `AUTO` 且状态栏是普通已保存；预存 `zh-CN` 时设置对话框 `current().language == ZH_CN`。
- `AboutTest` 改用 `AppText(AppLanguage)` 的文案断言 `About.version(text)` 与 `about.devBuild`，不再引用已删常量 `About.DEV`。

## 不做

- 保存设置不自动重启、不重建窗口；只写配置并在状态栏说明重启生效。
- `--acceptance` 不测英文路径；英文面板由 `LanguageTest`/`LanguageSettingsTest` 的无头用例覆盖。
- 不在启动参数里新增语言开关（用户用 `ui/language` 配置）。

## 用例

`LanguageSettingsTest` 3 条覆盖设置往返；`LanguageTest` 覆盖设置表单英文标签与下拉项；`AppLanguageTest` 覆盖检测与回退。全量 `:app:test` 827 条、`:core:test` 219 条（1 跳过）全绿。

## Comments

- 已实现并随 `0.2.0-beta.1` 交付；`./gradlew build` `BUILD SUCCESSFUL`（5m25s），detekt 零报告。
- 修过的编译/静态检查问题：`IdleFrame`/`Main` 误导入 `ktsidle.app.i18n.AppLanguage`（应为 `ktsidle.core.i18n.AppLanguage`）；`KtsIdlePanel.findAction` 曾误用不存在的 `action.find` 键，已改为 `mainMenu.find`（修复 `AccessibilityTest` 218 条失败）；超长行折行与 `RunBlocks`/`ScriptEditor` 阈值问题见规格。
