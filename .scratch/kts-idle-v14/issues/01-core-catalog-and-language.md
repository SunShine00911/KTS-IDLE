# KTS IDLE v14-01 — 核心文案表与语言判定

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0057](../../../docs/adr/0057-language-choice-and-message-catalogs.md) 决定 1、2、3

## Problem Statement

`:core` 在执行进程里产出会话通知、诊断头部、输出截断标记与协议错误，此前全部是中文源码字面量；窗口无法切换语言，子进程也不知道自己该说哪种语言。需要一个核心层的语言枚举、严格资源表与进程级语言状态，使核心与界面说同一种话。

## Solution

- `core/src/main/kotlin/ktsidle/core/i18n/AppLanguage.kt`：枚举 `ZH_CN("zh-CN", Locale.SIMPLIFIED_CHINESE)`、`EN_US("en-US", Locale.US)`；`FALLBACK = EN_US`；`detect(locale = Locale.getDefault())` 按 `locale.language.lowercase(Locale.ROOT)`：`zh→ZH_CN`、`en→EN_US`、其它 `FALLBACK`；`fromTag(tag)` 大小写无关，未知/null → null。
- `core/src/main/kotlin/ktsidle/core/i18n/TextCatalog.kt`：`load(resource, language)` 用 `getResourceAsStream` + `InputStreamReader(…, UTF_8)` + `Properties.load(Reader)`；`get(key)` 缺失抛 `MissingTextException(language, source, key)`；资源缺失抛 `MissingTextResourceException(resource, language)`；`format(key, vararg args)`：无实参返回模板，否则 `Regex("\\{(\\d+)}")` 逐个替换已提供实参，缺实参保留原 token；`val keys`。
- `core/src/main/kotlin/ktsidle/core/i18n/CoreText.kt`：`@Volatile var language = initialLanguage()`，初值取 `System.getProperty("ktsidle.language")` 的 `fromTag`，否则 `AppLanguage.detect()`；`get`/`format`/`keys(language)`；资源 `/ktsidle/core/messages_<tag>.properties`。
- 两份核心表 `core/src/main/resources/ktsidle/core/messages_{zh-CN,en-US}.properties`（各 47 行），覆盖 `core.depends.*`、`core.output.*`、`core.runContext.*`、`core.session.*`、`core.protocol.*`、`core.capture.*` 等键；保留前导空格的属性值在 `.properties` 中写作 `\ `。
- `:core` 主代码改读 `CoreText[...]`/`CoreText.format(...)`：`KtsSession`、`Output`（`TRUNCATED` 改 `get()`）、`RunContext`、`ScriptNamespace`、`host/HostMain`、`protocol/Capture`、`protocol/Frames`、`ProcessSession`。
- `ProcessSession` 启动子进程命令行增加 `-Dktsidle.language=${CoreText.language.tag}`，使执行进程按属性初始化自己的 `CoreText`。
- `core/src/test/kotlin/ktsidle/core/i18n/AppLanguageTest.kt`（9 条）：检测各语言、`FALLBACK`、`fromTag` 大小写与未知、`TextCatalog` 占位符替换/无实参保留/缺实参保留、缺失键与缺失资源异常、两份核心表键集相等。

## 不做

- 不在协议消息里新增语言字段；语言只由启动参数传递。
- 不引入 `ResourceBundle` 或 `MessageFormat`。
- 不把 `TextCatalog` 做成可回退的父子链：缺键必须失败。

## 用例

`AppLanguageTest` 覆盖上列断言：`zh-CN`/`zh-TW`/`zh-HK` → `zh-CN`，`en-US`/`en-GB` → `en-US`，`fr-FR`/`de-DE`/`ja-JP`/`ru-RU` → `en-US`；`core.output.chunkBytes` 无参数原样含 `{0}`，有参数被替换；缺键异常消息含键名、资源路径与语言标签；两份 core 表键集相等。

## Comments

- 已实现并随 `0.2.0-beta.1` 交付；`:core:test` 219 条（1 跳过）全绿，detekt 零报告。
- `.properties` 值前导空格会被 `Properties.load` 吞掉，需要在文件中写 `\ ` 转义；此前 `core.capture`、`diagnostic.libraryFrame` 等处因此出现过空格丢失，已统一修正。
- `ProcessSession` 子进程参数变化不改变线协议（仍 v7）。
