# 01: 机械整理——协议帧结构还原、重复 API 与样板收敛

**What to build:** 零行为风险的整理：`Frames.kt` 按实际结构重排缩进与括号位置；合并「一个概念两个名字」的 API；把散落 7 个文件的 `object : AbstractAction()` 包装收成一处；把 8 处 `JOptionPane.showOptionDialog` 收成一个 `askChoice`；把重复三次的「保存失败播报」收成一个；把 `setLineNumbers`/`setCodeContext` 这对双胞胎收成一个开关；把散在 8 个文件的 `0x6B6B6B` 收进调色板。

**Status:** done

## 结果

全部做完，`./gradlew detekt :core:fastTest :app:fastTest` 绿，835 例（132 + 703）不变。

- `Frames.kt` 结构还原：`readResponseBody`/`writeFrame` 留在顶层并补 KDoc，`writeString` 移回 `readString` 之后，`HostFrames` 三个函数体补一级缩进，`}}` 与两处连续空行消除。没有动任何 `writeInt`/`readInt` 的顺序与类型。
- `consolePane()` 删除，5 处调用点（`Acceptance.kt` 1 处、测试 4 处）改 `consoleView()`。
- `ScriptFiles.writeCopy()` 别名删除，3 处调用改 `writeAtomically()`。
- 22 处匿名 `object : AbstractAction()` 与三套本地包装收进 `ui/Actions.kt`（`action`、`bindKey`、`bindWindowKey`、`menuShortcutMask`）。
- 8 处 `showOptionDialog` 收进 `ui/Ask.kt` 的 `askChoice`。
- 保存/复制/控制台保存三处「写失败播报」收成 `wrote()` + `reportWriteFailure()`。
- `setLineNumbers` / `setCodeContext` / `setIndentWidth` 的重复四步收成 `eachTab(change)`，各自保留原有步骤顺序。
- 8 个文件的中性色收进 `ui/Palette.kt`（19 个角色色）。`KotlinHighlighter` 的语法主题不搬——它是一张整体读的表。
- 顺带收掉同形的样板：`viewCheckBox` 工厂、`lineNumbersMenuItem`/`codeContextMenuItem`、`chromeLabel`。

`KtsIdlePanel.kt` 2306 → 2046 行。

**一次真实的行为回归**：`FindBar` 的 Esc 用例红了。把 `action("find-close", body = onClose)` 写成取值而非 lambda，会在绑定时就把构造默认值捕获进去，而面板是在 `FindBar` 构造之后才赋值 `onClose`。改成 `{ onClose() }`。这条被既有用例当场抓住，已记录在 `ui/Actions.kt` 的用法注释里。


## 现象

- `core/.../protocol/Frames.kt:393-517`：`readResponseBody`、`writeFrame` 已掉到文件顶层，却保留类内 4 空格缩进；`HostFrames` 三个写入函数的函数体少一级缩进；`:507` 是 `}}`；`:366-367`、`:389-390` 各有两行连续空行。
- `KtsIdlePanel.kt:1420-1422`：`consolePane()` 与 `consoleView()` 函数体完全相同，两边都有调用点（`Acceptance.kt:355,380,735`、`KtsIdlePanelTest.kt:1820,1843,2960` 用前者，其余用后者）。
- `ScriptFiles.writeCopy()` 是 `writeAtomically()` 的纯别名，注释却声称「same safety, different file」——它并不 differ。
- `object : AbstractAction()` 共 22 处：`ScriptEditor`(11)、`FindBar`(6)、`KtsIdlePanel`(1)、`ReplInput`(1)、`CompletionController`(1)、`CallTipController`(1)、`FindInFilesWindow`(1)；同时存在三套本地包装（`KtsIdlePanel.action()`、`bindWindowShortcut()`、`ReplInput.bind()`）。
- `JOptionPane.showOptionDialog` 在 `KtsIdlePanel` 里出现 8 次，每次都是同一段 options 数组 + 返回值 `when`。
- 「状态栏失败句 + `reportError` 弹窗」三处（`writeTo`、`saveCopyAs`、`saveConsoleAs`），其中两处还各自拼「（文件系统不支持原子保存）」。
- `setLineNumbers`/`setCodeContext` 是同一段：写偏好 → 遍历所有标签应用 → 同步 checkbox → 说一句状态栏；两个 checkbox 工厂也同形。
- `0x6B6B6B` 出现 8 次（`ConsoleStyles.FADED` 与面板里的字面量同值不同源），`0x1F1F1F` 3 次，`0x1565C0` 3 次；面板里三个状态标签各自重复同一段 4 行样式。

## 要做的

1. `Frames.kt`：只重排缩进与括号/空行，不动任何 `writeInt`/`readInt` 的顺序与类型——`FramesTest` 是守门人。
2. 删 `consolePane()`，把 3 处调用点改成 `consoleView()`；删 `ScriptFiles.writeCopy()`，3 处调用点改 `writeAtomically()`。
3. 新增 `app/src/main/kotlin/ktsidle/app/ui/Actions.kt`：`action(name, accelerator, body)` 与 `bind(target, key, name, body)`；替换 7 个文件里的 22 处匿名类与三套本地包装。
4. 新增 `app/src/main/kotlin/ktsidle/app/ui/Ask.kt`：`askChoice(component, message, title, options, initial)` 返回索引；`KtsIdlePanel` 的 8 处改成一行调用 + `when`。
5. 面板内抽 `reportSaveFailure(verb, target, failure)` 与 `atomicSuffix(outcome)`，三处保存路径共用。
6. 面板内抽 `viewToggle(...)`，`setLineNumbers`/`setCodeContext` 各剩一行；checkbox 工厂合并成一个。
7. 新增 `app/src/main/kotlin/ktsidle/app/ui/Palette.kt`：`INK`/`FADED`/`FAINTER`/`LINK`/`SURFACE`/`RULE` 等；`ConsoleStyles`、`ConsoleView`、`ScriptEditor`、`SettingsDialog`、`TabHeader`、`KtsIdlePanel` 改引常量；三个状态标签用同一个工厂。

## 验收

`./gradlew detekt :core:fastTest :app:fastTest` 通过，用例数不变（835）。
