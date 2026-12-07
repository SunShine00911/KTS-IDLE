# 41: 帮助菜单补上「关于」与离线说明

**What to build:** 帮助菜单加两项：**关于 KTS IDLE**（版本、Kotlin 运行时、JVM、许可）与**使用说明**（内置窗口，离线可读）。

**Blocked by:** —

**Status:** done

## 现象

帮助菜单只有「快捷键…」和「Kotlin 文档」，后者要联网 + 浏览器（`KtsIdlePanel.kt:1311-1314`）。对一个「解压即用、离线也能跑」的产品，唯一的内置帮助是一张快捷键表，唯一的文档在别人的网站上。

两件具体的事：

- **「我装的是哪版」**——0.1.x 进了预发布，报缺陷的人要说清版本，而现在窗口里没有任何地方写。ADR-0036 已经要求「关于」同时显示产品版本与 Kotlin 运行时版本（`KotlinVersion.CURRENT`），这条一直没落地。
- **离线帮助**——IDLE 把随包的 `help.html` 渲染进 Tk 窗口（`idlelib/help.py`，65 KB）。我们不需要那么大，但「这是什么 / 怎么跑一遍 / 有哪些限制」应当在没有网络时也读得到。

## 决策

- **版本只有一处来源**：`build.gradle.kts` 的 `version`。`:app` 的 jar 清单写入 `Implementation-Version`，代码从 `Package.implementationVersion` 读；从源码跑（无清单）时显示「开发构建」。不在 Kotlin 里复制一个版本常量——那会立刻出现两个来源。
- **说明窗口是摘要，不是 README 的副本**：三段（它是什么 / 三步跑起来 / 已知限制）+ 快捷键表。快捷键表**从菜单读**（`shortcutEntries()`，与快捷键对话框同一份数据），所以不会随菜单漂移；三段散文短到可以人工对齐 README。
- **窗口非模态**：读到「按 F5」时应当能立刻回去按。

## 任务

- [ ] `app/build.gradle.kts`：`tasks.jar { manifest { attributes("Implementation-Title" to "KTS IDLE", "Implementation-Version" to project.version) } }`。
- [ ] `About`：`version` / `kotlin` / `vm` / `license`（MIT，见仓库 `LICENSE`）/ `text()`（给 `JOptionPane` 的多行文本）。
- [ ] `HelpText.html(entries, version)`：纯函数，返回可按 `text/html` 渲染的字符串；含三段散文与快捷键表。
- [ ] 面板：帮助菜单加「使用说明」「关于 KTS IDLE」；注入点 `displayHelp: (String) -> Unit` 与 `displayAbout: () -> Unit`，默认分别开一个 `JDialog`（`JEditorPane` + 滚动条）与 `JOptionPane`。
- [ ] 无浏览器时「Kotlin 文档」既有提示不变（S8 的用例）。

## 验收

- [ ] `AboutTest`：`text()` 含产品名、版本、`KotlinVersion.CURRENT.toString()`、`MIT`；版本非空（源码运行时是「开发构建」）。
- [ ] `HelpTextTest`：含三个小标题；`shortcutEntries()` 里每一条的动作名都出现在 HTML 里；`<` `&` 被转义。
- [ ] `KtsIdlePanelTest`：`openHelp()` 调 `displayHelp` 且收到的 HTML 含「快捷键」；`openAbout()` 调 `displayAbout`。
- [ ] 手工：断网开「使用说明」，内容完整；「关于」里版本与 `bundle-manifest.txt` 一致。

## 不做

- 不渲染 README：没有 markdown 渲染器，也不值得为此加依赖；摘要够回答「这玩意儿怎么用」。
- 不做「首次启动弹帮助」：挡住了立刻要按 F5 的人。
- 不做更新检查、不链官网：离线产品的「关于」不该有网络调用。

## Comments

实现与验收完成（2026-12-07）。补上了 ADR-0036 里一直没落地的那一半：关于要同时显示产品版本与 Kotlin 运行时版本。

- **版本走 jar 清单**：`:app` 的 `tasks.jar` 写入 `Implementation-Version`，`About.version` 读 `Package.implementationVersion`。实测从打包的 jar 读到 `0.1.0-alpha.1`，从类目录（测试、IDE）读到「开发构建」。不写常量是因为 ADR-0036 规定版本只有 `build.gradle.kts` 一处来源。
- **离线说明是生成出来的 HTML**，快捷键表来自 `shortcutEntries()`（与 F1 对话框同一份数据），改键位不会漏改文档；三段散文短到可以人工跟 README 对齐。
- 窗口**非模态**：读到「按 F5」时应当能立刻回去按。
- 帮助菜单顺序：使用说明 / 快捷键… / Kotlin 文档 / 分隔线 / 关于 KTS IDLE。
