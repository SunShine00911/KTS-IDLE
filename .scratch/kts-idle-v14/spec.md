# KTS IDLE v14 — 规格：界面语言（zh-CN / en-US）

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0057](../../docs/adr/0057-language-choice-and-message-catalogs.md) 全部决定

## Problem Statement

到 v13 为止 KTS IDLE 只有中文：菜单、对话框、状态栏、无障碍名、帮助 HTML、打印页眉页脚，以及执行核心回传的输出标记、会话通知与诊断头部，全是源码里的中文字面量。非中文系统上打开程序还是中文，既无法切换也没有回退；系统区域检测、文案表、缺键失败都没有约定，后续每加一条文案都在继续堆字面量。

目标：先只做 `zh-CN` 与 `en-US`；默认语言自动检测系统语言，系统语言不在支持列表里时回退 `en-US`；用户可在设置里固定语言；执行核心与子进程说同一种话；连同 v13 的无障碍树一起发 `0.2.0-beta.1`。

## Solution

四张票，从核心文案表到打包发版：

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-core-catalog-and-language.md) | `core` 的 `AppLanguage`、`TextCatalog`、`CoreText`、两份 core 表、子进程 `-Dktsidle.language` | 核心文案进严格 UTF-8 资源表，按语言标签在进程内取用 |
| [02](./issues/02-app-text-and-widget-injection.md) | `app` 的 `AppText`、`UiText`、`LanguageChoice`、`LanguagePreference`、两份 app 表 | 窗口每个控件按实例拿文案表，缺键爆、键集对齐 |
| [03](./issues/03-startup-settings-and-tests.md) | `IdleFrame`、`Main`、`KtsIdlePanel`、`SettingsDialog`、`Acceptance`、根构建脚本 | 启动时解析语言并统一核心/区域；设置里可选语言；测试 JVM 固定中文区域 |
| [04](./issues/04-release-beta-1.md) | 发行说明、README、版本号、包校验 | 合并 v13（无障碍树）与 v14（多语言）发 `0.2.0-beta.1` |

## 范围之外

- **实时切换语言（不重启）**：设置保存即持久化，重启后生效；重建整窗（菜单、键位、控件）作为下一轮再做。
- **繁体中文、日文、更多语言**：只做 `zh-CN` 与 `en-US`；`zh-TW` / `zh-HK` 与其它语言分别按 `zh-CN` / `en-US` 处理（ADR-0057 决定 1）。
- **`ResourceBundle` / `MessageFormat`**：不引入；自有的 `{0}` 占位符与严格目录（ADR-0057 决定 2）。
- **协议变更**：协议仍 v7；子进程只多一个 `-Dktsidle.language` 启动参数。
- **全量清扫所有残留英文碎片**：核心个别英文格式片段与测试断言里的中文字符串不追求一次清完；按本轮发现记录在规格里。
- **新功能模块**：自 `0.2.0-beta.1` 起 `0.2.0` 线不再增加功能，只修缺陷。

## 完成标准

- [x] `AppLanguage.detect` 按主语言子标签匹配 `zh`/`en`，其余 `FALLBACK = EN_US`；`fromTag` 大小写无关、未知返回 null。
- [x] `TextCatalog` 从 UTF-8 `.properties` 加载；缺键抛 `MissingTextException`，缺资源抛 `MissingTextResourceException`；`{n}` 占位符无实参原样、实参不足保留 token。
- [x] `CoreText.language` 初值取 `-Dktsidle.language` 再回退系统检测；`:core` 用户可见文案全部来自两份 core 表；`ProcessSession` 子进程命令行带 `-Dktsidle.language=<tag>`。
- [x] `AppText(language)` 按语言缓存表；`UiText.current` 是构造默认；`LanguageChoice` 的 `auto`/`zh-CN`/`en-US` 存取 `ui/language`，未知值回 `AUTO`；`LanguagePreference` 默认 `AUTO`。
- [x] 两份 app 表键集相等且与使用点一致（缺键在测试中抛错被捕获）；`SettingsForm` 有语言下拉且 `EditorSettings.language` 往返。
- [x] `IdleFrame` 启动解析语言后设置 `CoreText.language` 与 `Locale.setDefault`；`Main` 在参数解析与启动失败弹窗前解析语言；`--acceptance` 固定 `zh-CN`。
- [x] 设置保存改语言写 `ui/language` 且状态栏给重启提示；不改语言仍旧提示。
- [x] 根 `build.gradle.kts` 固定测试 JVM `user.language=zh`、`user.country=CN`；`AppLanguageTest`、`LanguageTest`、`LanguageSettingsTest` 覆盖探测、回退、键集、英文界面、持久化。
- [x] `./gradlew build` 全绿、detekt 零报告；`:distribution:checkBundle` 通过并 `:distribution:bundleZip` 产出 `kts-idle-0.2.0-beta.1.zip`。
- [x] 写 `docs/releases/0.2.0-beta.1.md`（合并 v13 与 v14）并同步 README、GLOSSARY、ADR 索引与版本号。

## 验证记录（2026-12-16）

- `./gradlew build`：`BUILD SUCCESSFUL`（5m25s）；`detekt` 零报告；`allWarningsAsErrors` 开启。
- 全量用例：`:core:test` 219 条（1 跳过，`ProcessSession` 相关），`:app:test` 827 条，0 失败；合计 1046 条。
- 新增用例：`AppLanguageTest` 9 条（`:core`）、`LanguageTest` 12 条、`LanguageSettingsTest` 3 条（`:app`）。
- 资源表：`core` 两份各 47 行、`app` 两份各 385 行；中英键集相等。
- 清掉的编译/静态检查关口：4 处超长行（`Capture.kt`、`KtsIdlePanel.kt`）折行；`RunBlocks` 对象函数数从 15 降到 13（删除 `headerPrefix`/`checkPrefix`，改用 `prefix(Action, text)`）；`ScriptEditor` 压缩新增签名避免越过 `LargeClass` 行数线，无需放宽 detekt 配置。
- 测试进程区域固定后，既有中文断言无需逐条改写；`--acceptance` 固定中文期望。
- 已知残余：`RunBlocks.arguments` 的 `args=` 前缀在英文文案下会与 `panel.sessionArgsDetail` 的 `args=` 前缀重复一次；核心用户帧/秒数格式、`Acceptance` 的 `RUN_HEADER`/`FOLD_HINT` 仍按中文写死；设置下拉里的「简体中文」「English」两种界面故意保留自称原文。
