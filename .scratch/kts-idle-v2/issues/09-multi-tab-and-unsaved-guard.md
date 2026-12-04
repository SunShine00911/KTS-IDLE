# 09: 单窗口多标签与未保存保护

**What to build:** 左侧编辑区变成 `JTabbedPane`：每个标签是一份独立文档，各有自己的光标、选区、撤销历史与未保存标记。关闭有未保存内容的标签要询问，取消则整体中止。会话不按标签切，仍是一个执行进程（ADR-0023/0024）。

**Blocked by:** 07（切标签运行会触发上下文重置，需要它先落地）

**Status:** ready-for-agent

## 任务

- [ ] 新增 `EditorTab`：`editor: ScriptEditor`、`file: File?`、`savedText: String`、`displayName`。未保存判定是 `editor.text() != savedText`，**不与磁盘内容比较**（ADR-0025 修正了 ADR-0015 的做法）。
- [ ] `KtsIdlePanel` 用 `JTabbedPane` 替换单个 `editor` 字段；当前标签通过 `selectedTab()` 取得。所有既有入口改成路由：`scriptText()`、`setScriptText`、`documentTitle`、`runCurrentScript`、`newScript`、`loadScript`、`saveScript`、`saveScriptTo`、`showDiagnostics`、`revealInEditor`。
- [ ] 新建标签：`Ctrl+T`，标题 `未命名`，空文本，光标在 0。新标签不抢已有标签的 `savedText`。
- [ ] 关闭标签：`Ctrl+W` 与标签上的 `×`。有未保存内容时弹「保存 / 不保存 / 取消」：
  - 保存 → 走 `saveScript()`；用户在弹出的文件选择器里取消，则**视同取消关闭**（不要关掉一个没存成的标签）。
  - 不保存 → 丢弃改动直接关。
  - 取消 → 什么都不做。
- [ ] 关闭窗口与「退出」逐标签询问；任一处取消就让 `windowClosing` 不做任何事（`doNothing`）。顺序从最后一个标签往前，避免用户处理到一半发现前一个已关。
- [ ] 关闭最后一个标签不退出应用：换成一个新的空标签。
- [ ] 切换：`Ctrl+Tab` / `Ctrl+Shift+Tab` 循环，`Ctrl+1..9` 直选前九个；切换后焦点回到该标签的编辑区。
- [ ] 窗口标题跟随当前标签（`ScriptFiles.title(file, dirty)`），状态栏行列跟随当前标签光标；切换时两者立刻刷新，不等下一次编辑。
- [ ] 诊断按 `path` 路由：`revealInEditor(target)` 先找 `file.absolutePath == target.path` 的标签，找到就选中它再跳；找不到就不跳，控制台里那行链接仍可点，但不做错误跳转。
- [ ] `Send to REPL`、`Ctrl+/`、查找条等既有动作全部作用于当前标签，不跨标签。
- [ ] 标签栏文本截断到约 20 字符、悬停给完整路径；脏标签标题前加 `*`。

## 验收（对应 S7）

- [ ] `Ctrl+T` 开第二个标签，两个标签各输入不同内容：切换后文本、光标位置、选区都保持。
- [ ] 在 A 写 `val a = 1`、在 B 写 `val b = 2`，A 里 `Ctrl+Z` 只撤销 A 的最后一次编辑，B 不受影响。
- [ ] A 有未保存内容时 `Ctrl+W`：出现三选一；选取消后 A 仍在，内容不变。
- [ ] A 有未保存内容时选「保存」但在文件选择器里取消：A 仍在且仍是脏的。
- [ ] 三个标签同时打开，打开第三个文件不替换前两个。
- [ ] 关闭窗口时 A、B 都脏：逐个询问，第一个选取消后窗口不关、两个标签都在。
- [ ] 关闭最后一个标签：出现一个新的空标签，应用不退出。
- [ ] 在 A 里失败产生的诊断，点 `file:line` 会切到 A 并定位；把 A 关掉后再点同一行，不跳转也不报错。

## Notes

- 别在 `ScriptEditor` 里塞 `file`/`savedText`：它现在只关心文本与高亮，文件绑定属于 `EditorTab`。这样撤销、行号、错误标记天然每标签一份，不需要额外复制状态。
- 改造顺序建议：先抽 `EditorTab` 并把所有入口改成「对当前标签操作」（此时只有一个标签，全部测试应保持绿），再加 `JTabbedPane` 与快捷键。一次改完两件事，回归时很难判断是哪一半坏的。
- `confirmDiscard()` 现在只处理「关闭窗口」一个调用点；本工单要把它拆成 `confirmClose(tab)`，供标签、窗口、退出三处复用，避免三套措辞不一致的对话框。
- 关闭窗口后执行进程不杀：会话跟着窗口存活到下次运行（ADR-0024 的「上下文随进程存活」）。
