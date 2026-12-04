# 09: 单窗口多标签与未保存保护

**What to build:** 左侧编辑区变成 `JTabbedPane`：每个标签是一份独立文档，各有自己的光标、选区、撤销历史与未保存标记。关闭有未保存内容的标签要询问，取消则整体中止。会话不按标签切，仍是一个执行进程（ADR-0023/0024）。

**Blocked by:** 07（切标签运行会触发上下文重置，需要它先落地）

**Status:** done

## 任务

- [x] 新增 `EditorTab`：`editor: ScriptEditor`、`file: File?`、`savedText: String`、`displayName`。未保存判定是 `editor.text() != savedText`，**不与磁盘内容比较**（ADR-0025 修正了 ADR-0015 的做法）。
- [x] `KtsIdlePanel` 用 `JTabbedPane` 替换单个 `editor` 字段；当前标签通过 `selectedTab()` 取得。所有既有入口改成路由：`scriptText()`、`setScriptText`、`documentTitle`、`runCurrentScript`、`newScript`、`loadScript`、`saveScript`、`saveScriptTo`、`showDiagnostics`、`revealInEditor`。
- [x] 新建标签：`Ctrl+T`，标题 `未命名`，空文本，光标在 0。新标签不抢已有标签的 `savedText`。
- [x] 关闭标签：`Ctrl+W` 与标签上的 `×`。有未保存内容时弹「保存 / 不保存 / 取消」：
  - 保存 → 走 `saveScript()`；用户在弹出的文件选择器里取消，则**视同取消关闭**（不要关掉一个没存成的标签）。
  - 不保存 → 丢弃改动直接关。
  - 取消 → 什么都不做。
- [x] 关闭窗口与「退出」逐标签询问；任一处取消就让 `windowClosing` 不做任何事（`doNothing`）。顺序从最后一个标签往前，避免用户处理到一半发现前一个已关。
- [x] 关闭最后一个标签不退出应用：换成一个新的空标签。
- [x] 切换：`Ctrl+Tab` / `Ctrl+Shift+Tab` 循环，`Ctrl+1..9` 直选前九个；切换后焦点回到该标签的编辑区。
- [x] 窗口标题跟随当前标签（`ScriptFiles.title(file, dirty)`），状态栏行列跟随当前标签光标；切换时两者立刻刷新，不等下一次编辑。
- [x] 诊断按 `path` 路由：`revealInEditor(target)` 先找 `file.absolutePath == target.path` 的标签，找到就选中它再跳；找不到就不跳，控制台里那行链接仍可点，但不做错误跳转。
- [x] `Send to REPL`、`Ctrl+/`、查找条等既有动作全部作用于当前标签，不跨标签。
- [x] 标签栏文本截断到约 20 字符、悬停给完整路径；脏标签标题前加 `*`。

## 验收（对应 S7）

- [x] `Ctrl+T` 开第二个标签，两个标签各输入不同内容：切换后文本、光标位置、选区都保持。
- [x] 在 A 写 `val a = 1`、在 B 写 `val b = 2`，A 里 `Ctrl+Z` 只撤销 A 的最后一次编辑，B 不受影响。
- [x] A 有未保存内容时 `Ctrl+W`：出现三选一；选取消后 A 仍在，内容不变。
- [x] A 有未保存内容时选「保存」但在文件选择器里取消：A 仍在且仍是脏的。
- [x] 三个标签同时打开，打开第三个文件不替换前两个。
- [x] 关闭窗口时 A、B 都脏：逐个询问，第一个选取消后窗口不关、两个标签都在。
- [x] 关闭最后一个标签：出现一个新的空标签，应用不退出。
- [x] 在 A 里失败产生的诊断，点 `file:line` 会切到 A 并定位；把 A 关掉后再点同一行，不跳转也不报错。

## Notes

- 别在 `ScriptEditor` 里塞 `file`/`savedText`：它现在只关心文本与高亮，文件绑定属于 `EditorTab`。这样撤销、行号、错误标记天然每标签一份，不需要额外复制状态。
- 改造顺序建议：先抽 `EditorTab` 并把所有入口改成「对当前标签操作」（此时只有一个标签，全部测试应保持绿），再加 `JTabbedPane` 与快捷键。一次改完两件事，回归时很难判断是哪一半坏的。
- `confirmDiscard()` 现在只处理「关闭窗口」一个调用点；本工单要把它拆成 `confirmClose(tab)`，供标签、窗口、退出三处复用，避免三套措辞不一致的对话框。
- 关闭窗口后执行进程不杀：会话跟着窗口存活到下次运行（ADR-0024 的「上下文随进程存活」）。

## Comments

**改造按工单建议分两半做**：先抽 `EditorTab` 并把所有入口改成「对当前标签操作」，此时只有一个标签、41 条面板测试全绿；再加 `JTabbedPane` 与快捷键。中间那一步没有回归，所以后面出问题时范围很明确。

**`loadScript` 的语义变了，且必须变。** 旧实现是「替换当前文档」，现在同一个路径如果已经打开，只切标签、**不重读文件**——重读会静默扔掉用户没保存的编辑。这个改动立刻打脸了验收脚本：`useScratch` 一直复用同一个临时文件、靠 `loadScript` 换内容，于是「停掉死循环后再跑一次」跑的还是那段死循环，`isBusy` 永不归零，验收在 180 秒后超时。表现是**挂起**不是报错，和之前模态框那次一模一样。修法是 `useScratch` 显式比较并 `setScriptText`。

**每个标签有自己的 `ScriptEditor`，所以 undo、光标、错误标记天然隔离**，不需要复制状态。为了能测「A 的 Ctrl+Z 不动 B」，给编辑器加了 `internal fun type(text)`：`setText` 会 `discardAllEdits`，用它测撤销等于什么都没测。

**关闭的三处共用 `confirmClosePrompt`**（标签 `Ctrl+W`、窗口关闭、退出），选项文字写死成「保存 / 不保存 / 取消」而不是用 JOptionPane 的默认按钮，避免跟着系统语言漂移。窗口关闭按**从后往前**问，取消就整体中止。

**「保存」在文件选择器里被取消 ≠ 关闭**：`closeTab` 把 `saveDocument(tab)` 的 false 当成取消关闭，否则会关掉一个从未写盘的标签。

**诊断按 `path` 路由**：`revealInEditor` 找 `file.absolutePath` 匹配的标签并选中它；找不到（标签已关）就什么都不做——控制台那行仍然可点，只是不跳。

快捷键走菜单加速器（`Ctrl+T`/`Ctrl+W`/`Ctrl+Tab`/`Ctrl+1..9`），与既有 `Ctrl+N`/`Ctrl+O` 同一机制；单元测试直接调动作，不模拟按键。

**JUnit 单条上限从 3m 提到 5m**：验收场景要连跑五个脚本，自带 180 秒单步等待，3m 会在一个慢但正常的运行结束前把它掐死，而且只报 「timed out after 3 minutes」，丢掉全部步骤日志。
