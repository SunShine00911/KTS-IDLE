# IDLE 对标台账

**坐标系**：Python 3.15.2 的 `idlelib`，本机路径 `%LOCALAPPDATA%\Programs\Python\Python315\Lib\idlelib`（2026-10-25 安装）。
**规则**（2026-12-09 定，见 [ADR-0044](./adr/0044-idle-source-is-the-scope-oracle.md)）：它没有的，我们完全不做；它有的，我们尽量看齐；可行、有收益但代价大的，延后到下一个版本节点，并在本表留行。
**判定五值**：`对齐`（功能等价，形态可不同）· `已超`（我们做得更多）· `补`（本阶段做）· `延后`（记档，含触发条件）· `不做`（含理由）。`补` 必须带批次与工单号（`补（v5-01）`），批次规格在 `.scratch/kts-idle-v<n>/spec.md`——ADR-0044 §2 要求它挂在某个版本或批次上。

## 为什么换坐标系

v2 的覆盖矩阵上界是评估报告的表 1（八个维度）。它能回答「日常路径通不通」，不能回答「还差什么」——维度是概括的，IDLE 的功能是枚举的。以源码为上限，缺口就是可穷举的差集；而且每次 IDLE 或 Kotlin 升级都能重跑一遍枚举（见文末）。

代价要说清：IDLE 是「给 Python 用的」，不是「给脚本语言用的」。`browser.py`、`pathbrowser.py`、`tabify` 这些服务于 Python 的 import/缩进模型，在 `.kts` 里没有对应物——它们落在 `不做`，理由必须写在这一行里，不能默默消失。

## 1. 菜单逐项

对照对象：`mainmenu.py` 的 `menudefs`（8 个下拉，36 项）与 `config-keys.def` 的默认键位表。

### 文件

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| New File | `editor.new_callback` | 新建标签 Ctrl+T | 对齐（形态差异见 ADR-0025；`PanelDocumentsTest` 2：新标签不动第一个、空白页再开只说一句） |
| Open… | `iomenu.open` | 打开… Ctrl+O | 对齐 |
| Recent Files 级联（顺序、去重、剔除已删路径） | `editor.py:947-991`：`rf_list` 最新在前，同一路径先 `remove` 再 `insert(0)`；`:963-966` 用 `'\0' in path or not os.path.exists(path[0:-1])` 过滤掉死路径 | 最近打开（`RecentFiles` + `refreshRecentMenu`）：`remember` 去重移到队首，`prune()` 剔除已删文件 | 对齐（IDLE 在写列表时过滤，我们在建菜单时过滤——用户看到的一样。**原判词说「我们额外剔除已删除路径」是错的**：IDLE 也剔，这不是我们多做的） |
| Recent Files 的条目上限 | `editor.py:967-968`：`ulchars = "1234567890ABCDEFGHIJK"`（21 个字符），`rf_list = rf_list[0:len(ulchars)]`——上限 21 是硬编码的，没有配置键 | `RecentFiles.DEFAULT_LIMIT = 21`（`RecentFiles.kt`），无配置键 | 对齐（v5-09 绿，2026-12-10）：`RecentFilesTest` ——25 个文件只留 21、最新在前；老存储 ≤10 条自然往上长，无迁移。台账原写「10 条」是**把我们自己的数字写成了 IDLE 的** |
| Recent Files 菜单项的写法 | `editor.py:989`：`label=ulchars[i] + " " + file_name`，`file_name` 是绝对路径，`underline=0` 把序号同时做成键盘助记符 | `KtsIdlePanel.recentPosition()` + `${position} ${file.absolutePath}`：序号 + 完整路径，`toolTipText` 保留。序号字符表同 IDLE 的 `ulchars`（`1-9 0 A-K`） | 对齐（v5-10 绿，2026-12-10）：`PanelFilesTest` 三例——同名不同目录两项文本不同、序号序列 `1..9 0 A`、空列表显示「（暂无）」不带序号。**形态差异**：不绑 mnemonic，见下一行 |
| Recent Files 序号的键盘助记符 | `editor.py:989`：`underline=0` 把序号做成键盘助记符，展开菜单里按数字/字母直接选那一条 | 无：序号只做前缀，不绑 mnemonic（v5-10 决策，2026-12-10） | 延后（按需，无工单）：Swing 的 `setMnemonic` 与 Tk 的 `underline` 触发方式不同——是否要配 Alt、菜单已展开时按字符是否生效都取决于 LAF，绑了按不出来比没绑更糟。**触发条件**：有人在展开的菜单里想用键盘选第 N 项；第一步不是写代码，是在 Windows LAF 下实测已展开菜单的实际按键行为（[v5-10](../.scratch/kts-idle-v5/issues/10-recent-files-show-path.md) 的 Comments 记着这次实测没做） |
| Open Module… | `editor.open_module_event` | 无 | 不做：Python 的 `sys.path`+模块名寻址；`.kts` 没有模块名可开 |
| Module Browser | `browser.py` | 无 | 不做：需要类/包内省与 import 图，Kotlin 脚本没有等价模型 |
| Path Browser | `pathbrowser.py` | 无 | 不做：同上，它是 `sys.path` 的树视图 |
| Save / Save As… / Save Copy As… | `iomenu` | 齐 | 对齐 |
| Print Window… | `iomenu.print_window`：存临时文件交给系统打印命令 | 文件 → 打印…（Ctrl+P），`PrinterJob` 直接排版 | 对齐（A7 绿，2026-12-09）：未保存的文档也能打；正文不加行号，页眉文件名、页脚页码，长行在词边界折行（`PrintingTest` 12 + `PanelMenuTest` 5 + `MenuBarTest` 1） |
| Close Window / Exit IDLE | `editor.close_event` | 关闭标签 / 退出 | 对齐（`PanelDocumentsTest` 5：关脏标签先问且取消保住原样、关整窗逐个问且取消即停、运行中退出另问、确认后继续、无运行不问） |

### 编辑

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Undo / Redo | `undo.py` 按字符类合并 | 齐（ADR-0040） | 对齐 |
| Select All / Cut / Copy / Paste | 标准绑定 | 齐 | 对齐 |
| Find… / Find Again / Find Selection | `search.py`（`find` / `find_again` / `find_selection`）；三个勾选在 `searchbase.py:172-176` | 查找条：区分大小写 / 整词、Ctrl+F3 用选区、↑/↓ 历史 | 对齐（形态差异：方向由 Shift+F3／「查找上一个」表达，不做 Up/Down 单选；不含下面两行 `Regular expression` 与匹配计数） |
| 查找命中数（计数位 `1/5`、全部选中后的「共 N 处匹配」） | **IDLE 没有这个**：Find 面板从头到尾不显示计数，命中只是选中并 `see`（`search.py:106-115`），翻不到就 `bell()`（`search.py:103`、`:117`）；`searchbase.py` 全文件无计数控件。IDLE 唯一的计数在 Find in Files 的输出末尾 `Hits found: N`（`grep.py:184`），不是边查边显示 | `FindBar` 的计数位由 `FindController.updateCounter` 写 `i/n`（`FindController.kt:179-189`）：无匹配写 `0/0`，正则编译失败写报错偏移；「全部选中」后状态栏写「共 N 处匹配」（`FindController.kt:191-197`）；不响铃 | 已超（我们多给的，非 IDLE 行为；2026-12-10 核对 `search.py` / `searchbase.py` / `grep.py` 确认 IDLE 查找面板没有计数）。这一行原先并进上面「Find…」行才被判成 `对齐`——计数是我们的设计，不能拿来给别人记功 |
| Regular expression（查找面板的第三个勾选；替换与文件内查找共用同一套编译规则） | `searchbase.py:172-176`；`searchengine.py:84-101`：按原文编译模式、错误报到正确位置，与 Whole word 同用而模式含 `(?i)` 类全局前缀时给专门提示；`replace.py:108-118`：`m.expand` 展开 `\1`，非法替换表达式就地报错 | 查找条第三个勾选 `正则`（默认关，同 `revar`）；`Search.find` 捕获 `PatternSyntaxException` 并把偏移写进计数位；替换走 `Search.expand`（`\0` 整段、`\1..\9` 组、`\\` 一个反斜杠）；`SearchInFiles` 用同一套 `Search.compile` 包整词，编译失败写进对话框状态栏 | 对齐（v5 绿，2026-12-10；`SearchTest` +6、`SearchInFilesTest` +3、`PanelFindTest` +2）。**两处已知差异**：① `整词 + (?i)` 在 IDLE/Python 里报「global flags not at the start」，Java 允许模式中间出现内联标志，所以我们直接命中——这是我们多给的，不是缺口；② 引擎是 Java `Regex` 而非 Python `re`，`\Z`、占有量词等构造语义有出入 |
| `Wrap around`（关掉它，到文件尾 / 头就停，不绕回） | `searchbase.py:178-179`（`needwrapbutton` 为真才出现该勾选）；`searchengine.py:32`（`wrapvar` 默认 `True`）、`:140-158`（`search_forward(..., wrap, ...)`） | 查找条第三个勾选 `环绕`（`FindBar`，默认选中，同 `wrapvar`），`Search.Options.wrap` 传到 `nextIndex` / `indexAfter`：关掉后到端点返回 -1，面板停住并写「已到文件尾／文件开头，未环绕」 | 对齐（v5 绿，2026-12-10）：`SearchTest` +3（关掉后两端各自停住、默认仍环绕）+ `FindBarTest` +1（默认选中、取消后 `options().wrap == false`）+ `PanelFindTest` +1（三处匹配、末处按 F3 光标不动且状态栏出提示） |
| Find Previous 的起点（反向首次按下从光标往上找） | `searchengine.py:180`：`search_backward(text, prog, line, col, wrap, ok)` 从光标行列起算，接受条件是 `m.start() < col`（严格在起点之前） | `Search.indexBefore(matches, offset, wrap)`：最后一个 `first < offset` 的匹配；`findNext(forward=false)` 的首次分支用它，与正向的 `indexAfter` 对称 | 对齐（v5 绿，2026-12-10）：`SearchTest` +2（严格小于的四个端点、无上方匹配时按环绕设置）+ `PanelFindTest` +2（光标在第二处之后按 Shift+F3 选中第二处；环绕关且上方无匹配则不动并提示）。**未并进本行的第二处表现**见下一行 |
| Find Again 的第二个起点问题（查找条开着、在编辑器里点别处，再按 F3） | `searchengine.py:140-158`、`:180`：`find_again` 每次从选区/插入点重算，没有跨次游标 | 仍从上次命中的 `index` 推进：`ensureMatches` 只看文本与查询变没变（`FindController.kt:172-177`），光标移动不使之失效，于是不看新插入点 | 对齐（v15-02 交付 2026-12-28，ADR-0073 决定 1）：`index` 只在当前选区恰好等于 `matches[index]` 时算数，否则从光标按 `indexAfter` / `indexBefore` 重锚；编辑器与控制台同走 `FindController`，替换沿用同一判定；`ensureMatches` 的文本 / 查询失效规则不动。用例：`PanelFindTest` 6——点别处后 F3 从新光标之后起算、点别处后 Shift+F3 从新光标之前起算、选中非当前匹配后 F3 按光标重锚、连续 Shift+F3 在匹配仍选中时照旧逐处走、选区移走后替换跳到下一处而非替换旧索引、控制台 F3 同样跟光标 |
| Replace… | `replace.py`（组展开见「Regular expression」行） | 替换条：单次 / 全部，整体一次撤销 | 对齐（不含 `\1` 组展开，见「Regular expression」行） |
| Find in Files…（Alt+F3） | `grep.py` + `searchengine.py`：选目录、通配、结果列表可点 | `SearchInFiles` + `FindInFilesWindow`（编辑 → 查找在文件里… Alt+F3） | 对齐（A1 绿，2026-12-09；正则与编译报错见「Regular expression」行，v5 已补）：目录 + 通配 + 区分大小写/整词/正则，增量结果可双击跳转，上限 2000（`SearchInFilesTest` 22 + `PanelFindTest` 4 + `MenuBarTest` 1）。递归这一维见下一行 |
| Find in Files 的 `Recurse down subdirectories` | `grep.py:102`（`recvar = BooleanVar(root)`，未赋初值 ⇒ 默认关）、`:130` 建勾选、`:177` 才把 `self.recvar.get()` 传进 `findfiles` | `FindInFilesWindow` 的「递归子目录」勾选 + `SearchInFiles.run(recurse = …)`（不勾只读所选目录这一层）；勾选经 `SearchPreferences` 记住（`find/in-files/recurse`），**默认关** | 对齐（v8-02 交付 2026-12-12：`SearchInFilesTest` 4——非递归只读本层并核对扫过文件数、递归读两层且仍按路径排序、隐藏目录两种模式都不进、勾选默认为关且被记住；`PanelFindTest` 1——上次勾上则下次种子为勾上）。与 IDLE 的差异只有「记住」这一处：IDLE 每次开窗都是未勾 |
| Go to Line… | `editor.goto_line_event` | 齐（Ctrl+G） | 对齐 |
| Show Completions（Ctrl+Space，`.` 后闲置 2000 ms 自动弹） | `autocomplete.py` + `autocomplete_w.py`；`autocomplete.py:165-189,223` 在用户子进程里 `eval("dir()")` / `dir(eval(what))`，`HyperParser` 只用来找光标前的表达式 | 候选弹窗：`Candidates` / `CompletionText` / `CompletionController` + `SwingCompletionView`，Ctrl+Space 与「`.` 后 2000 ms」两个触发、自动触发时单候选直接插入、上限 100 条；编辑器与控制台底栏**同一个控制器**（形态差异：无 `HyperParser`，词法判断来自 `KotlinSyntax.literalMask`） | 对齐（v6 绿，2026-12-11；v10 补齐矩阵，2026-12-13）：`ScriptNamespaceTest` 23 + `CompletionControllerTest` 13 + `CandidatesTest` 6 + `CompletionTextTest` 9 + `PanelViewTest` 6 + `ReplInputTest` 1（`CompletionControllerTest` 与 `PanelViewTest` 的旧数各少一条，随 v10 一并改对）。边界是「反射可及」——活会话命名空间 + 可反射解析的限定符成员 + 关键字；类名的静态成员、包级类型与函数、stdlib 顶层函数都不在这条路径上。四条排除：**扩展函数**（门面类过滤 86%–93% 是噪音，真过滤要类型分析 → K2）、**调用型限定符**（`bump().` 返回空；IDLE 会 eval，我们不跟）、**数组成员**（纯反射为空）、**未提交文本里的局部变量**（编辑器里刚写完还没运行的 `val x`，服务端命名空间里没有；IDLE 的 `dir()` 同样看不见，ki 靠编译探针才有——见 [ADR-0054](./adr/0054-highlight-granularity-and-probe-forms.md)）。10 条 `gapXxx` 负向断言把「已知做不到」写成证据（ADR-0054 决定 C）：`gapNoExtensionCompletion`、`gapNoDeclaredExtensionOnReceiver`、`gapNoClassifiers`、`gapNoPackageQualifiers`、`gapNoStaticMembers`、`gapNoNullableReceiverSupport`、`gapNoGenericExtensionMatching`、`gapNoNamesFromUnrunText`、`gapNoLambdaParameterCandidates`、`gapNoCompletionAfterACallExpression`。依据 [spike 2026-12-11](./spikes/2026-12-11-completion-and-calltip-spike.md)：新请求 0.35 ms/次；`Evaluate` 探针 233 ms/次且 `history.pop()` 会把历史弄坏（不可回滚）。**这两个数是 JDK 25 上量的**，基线回到 21（ADR-0049）后没有重测——交付时的行为由 21 上跑的 `ScriptNamespaceTest` 钉住，不靠 spike 的数字背书 |
| Expand Word（Alt+/） | `autoexpand.py` | 齐（ADR-0040，只回收缓冲区里已有的词） | 对齐 |
| Show Call Tip（Ctrl+\） | `calltip.py` + `calltip_w.py` | 单行提示：`CallTip`（core，纯格式化）+ `CallTipController` + `SwingCallTipView`，`Ctrl+\` 强制、`(` 后 2000 ms 自动、`,` 重取、`)`/`Esc`/离开该行/开始运行关闭；与补全弹窗互斥 | 对齐（v6 绿，2026-12-11）：`CallTipFormatTest` 7 + `ScriptNamespaceTest` 4 + `CallTipControllerTest` 9 + `PanelViewTest` 2。重载只显示第一条并标 `（还有 N 个重载）`（IDLE 也只有一行）。用户函数用 kotlin-reflect 取「参数名 + 类型 + 默认值」（Java 反射只有 `arg0/arg1`），丢掉第一个隐式接收者；库函数退化成 `(...)`，与 IDLE 的退路一致 |
| Tab 补全（Tab 有前缀时先试补全，无候选再落回缩进） | `editor.py:267-283`：Tab 绑 `<<autocomplete>>`，`autocomplete_event` 无候选时 `return None` 落回 `smart-indent` | **只在弹窗打开时**提交高亮项（Tab 与 Enter 同义）；没有弹窗时 Tab 仍是缩进（行首加一级、行内补到下一档） | 对齐（v7-01 绿，2026-12-12）：`CompletionControllerTest` +1（开窗时 Tab 提交且不触发原绑定；关窗后同一键回到原来的 `ktsidle.indent`，不是绑默认值）+ `PanelViewTest` +1（`gre` + 列表 → Tab 得 `greeting`，紧接着再按 Tab 得 `greeting    `，把 v5-08 的缩进不变量钉成断言）。**形态差异**：比 IDLE 少「Tab 主动打开列表」这一半——v6-04 选 (c)（[ADR-0053](./adr/0053-tab-commits-an-open-completion.md)），理由是失败方向：判定失误时宁可「没补上」，不要「没缩进」；Shift+Tab 未拦，弹窗开着时仍是反缩进 |
| Show Surrounding Parens（闪烁配对） | `parenmatch.py` | 常开配对高亮（ADR-0040） | 已超：不必按键，但两端同时亮 |

### 格式

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Indent Region / Dedent Region | `editor` + `Ctrl+]` / `Ctrl+[` | 选区 Tab / Shift+Tab | 对齐 |
| Comment Out Region / Uncomment Region | `Alt+3` / `Alt+4` | Ctrl+/ 整块切换 | 对齐（键位按现代 IDE 习惯偏离，功能等价） |
| Strip Trailing Whitespace（格式菜单命令，同时收掉文件尾多余空行） | `format.py:392-419` 的 `Rstrip.do_rstrip`：逐行 `rstrip` 后删尾；随后若文件以换行结尾且不是 Shell，循环删到只剩一个结尾换行 | 格式 → 去除行尾空白（`rstripAction` → `ScriptEditor.rstripDocument` → `LineEdits.rstrip`）；无快捷键，IDLE 也没给 | 对齐（v8-01 交付 2026-12-12：`LineEditsTest` 5 + `PanelViewTest` 3 + `MenuBarTest` 1。`LineEdits.rstrip` 与 IDLE 的收尾判据逐条对齐：只换行的文件清空、不以换行结尾的文件尾部不动、干净文本原样返回；一次撤销覆盖整篇。IDLE 的 Shell 分支在我们这儿没有对应物，控制台只读） |
| 保存时自动去行尾空白 | **IDLE 没有这个**：`Rstrip` 只在菜单命令里跑，保存路径（`iomenu.save`）不调它 | 设置里默认开（`KtsIdlePanel.kt:943` 在 `trimOnSave` 时调 `ScriptEditor.trimTrailingWhitespace`） | 已超（我们多给的策略，非 IDLE 行为）。这一行原先并进上面那行才被判成`对齐`——「命令」与「保存策略」是两个能力，不能互相顶账 |
| Format Paragraph（按 72 列折行） | `format.py` | 无 | 延后（按需）：它是为 PEP 8 段落文字写的，`.kts` 里收益低；有人提就加 |
| New Indent Width（Alt+U） | `config` `[Indent]` | 「视图 → 设置…」三档下拉：2 / 4 / 8，默认 4（ADR-0045） | 对齐（A6 绿，2026-12-09）：唯一来源 `IndentStyle`，改动作用于下一次回车 / Tab / 退格，不重排已有代码（`TabStopsTest` 7 + `IndentationPolicyTest` 4 + `EditorPreferencesTest` 6 + `SettingsFormTest` 6 + `PanelViewTest` 6） |
| Tabify / Untabify Region（Alt+5 / Alt+6） | `format.py` | 无 | 不做：Kotlin 官方风格禁止 tab 缩进；`.kts` 里出现 tab 是需要修的错误，不是要保留的风格 |
| Toggle Tabs（缩进改用字面 tab 字符，宽度固定 8） | `format.py:362` 的 `Indents.toggle_tabs_event`（`Alt+T`；确认框写 "Turn tabs on/off? Indent width remains at 8."） | 无：Tab 与自动缩进只插空格 | 延后（按需，2026-12-28 更正事实）：它是「以后缩进改用 tab 字符」的开关，不是把 tab 画成箭头（原行误记；IDLE 也没有「显示不可见字符」）。要做先得解决 ADR-0045 搁置的 tab 渲染列宽（Swing 默认 tab stop 未必等于 8 列），等有人抱怨混入 tab 时一起做 |

### 运行

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Run Module（F5） | `editor.run_module_event` → `runscript.py` | 运行 F5 | 对齐（`PanelSessionTest` 1：F5 把编辑器文本交给会话并显示输出） |
| Run Customized（Shift+F5） | `runscript.py` + `run.py` 的命令行组装 | 带参数运行 Shift+F5（参数 + 标准输入，ADR-0030/0037） | 已超：IDLE 的定制运行只有一个「运行前是否重启」勾选，我们的参数与 stdin 都按文档记忆（`PanelSessionTest` 12：参数与 stdin 每文档各归各、保存后随迁、关标签留值、飞行中禁用） |
| Run Customized 的 `Restart shell` 勾选（默认开；非定制的 F5 也走 `restart = True`） | `query.py:359-361` 的 `restartvar = BooleanVar(self, value=True)`；`runscript.py:144` 的 `self.cli_args, restart = run_args if customize else ([], True)`、`:151` 据此重启子进程 | 无。运行按 ADR-0005 共用会话，变量与定义跨运行延续 | 不做（2026-12-12 定案）：IDLE 的重启是为 CPython 的子进程状态与模块缓存，我们的运行每次重新编译脚本、会话延续本身是产品定位。要干净会话已有显式的重启（`Ctrl+Shift+F5`）；把它做成默认勾选等于在默认路径上加一条分叉，ADR-0005 要为此破例，不值 |
| Check Module（Alt+X） | `runscript.check_module` | 只编译 Ctrl+F9 | 对齐（`PanelSessionTest` 4：先存盘再编译磁盘上的文本、不可写时不查、查中禁用 Stop 仍可用、Ctrl+F9 可达） |
| Python Shell（把 Shell 提到前面） | `pyshell` 单窗口 | 控制台常驻同窗口 | 对齐（形态差异：ADR-0015） |

### Shell

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| View Last Restart（F6） | `pyshell.view_restart_mark` | 重启横幅（ADR-0039） | 对齐 |
| Restart Shell（Ctrl+F6） | `pyshell.restart_shell` | 重启 Ctrl+Shift+F5 | 对齐（`PanelSessionTest` 2：重启与重置是两条入口、空重启没有可取消的东西） |
| Previous History / Next History（Alt+P / Alt+N） | `history.py` | ↑/↓ 前缀历史 | 对齐 |
| Interrupt Execution（Shell 里 Ctrl+C） | `pyshell.interrupt_subprocess` | 停止 Shift+F5 | 延后：IDLE 在 Shell 文本里 Ctrl+C 即中断；我们 Ctrl+C 是复制。要抢这个键就得在「有选区 / 无选区」之间分叉，属于容易惹恼人的改动，等真有人抱怨再议 |

### 调试

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Go to File/Line | `outwin.py:80,134`：`OutputWindow.goto_file_line`，绑在 `<<goto-file-line>>` 上（`PyShell` 继承而来，定义不在 `pyshell.py`） | 控制台 `file:line` 可点（ADR-0023） | 对齐（`PanelConsoleTest` 3：点帧跳行、别的文档的帧不跳错行、裸文件名也能找到标签） |
| Debugger（bdb：断点、单步、变量树） | `debugger.py` + `debugger_r.py` + `debugobj.py` | 无 | 延后：JVM 侧等价物是 JDI（`-agentlib:jdwp` + 附加 + 断点映射到脚本文本行），技术上可行，但和「长活执行进程」的拓扑正面冲突——单步要求执行进程暂停并接受检查命令，等于在协议里加一套暂停/恢复。排在下个版本节点，进之前先写 ADR |
| 异常后的栈帧**可见**（文本列表 + 可点的 `file:line`） | `stackviewer.py` 的树是展示形态；帧文本含模块、函数、行号与源码行（`FrameTreeItem.GetText`），双击定位在 `OnDoubleClick` | 控制台列出过滤后的帧，`file:line` 可点（ADR-0023、`DiagnosticText.kt`） | 对齐（可见性这一维）：异常后不用按任何键就能看到帧与位置 |
| 交互式栈树（帧 → `<locals>` / `<globals>` → 值，双击帧跳源码） | `stackviewer.py:49-85`：`FrameTreeItem.GetSubList` 挂 `VariablesTreeItem("<locals>", frame.f_locals)` 与 `<globals>`；`:83-89` 双击 `flist.gotofileline`；`tree.py` 提供展开控件 | 无：只有文本列表，不能展开看变量 | 延后（并入调试器那套大件）：变量树要读执行进程的帧对象，与 JDI/暂停恢复是同一块工作；单做树等于先造一半检查通道 |
| Auto-open Stack Viewer（`Options` 里的勾选，异常时自动弹树） | `pyshell.py:771`：`if self.tkconsole.getvar("<<toggle-jit-stack-viewer>>"): self.tkconsole.open_stack_viewer()`；`mainmenu.py:97` 是勾选项。**源码里没有任何 `setvar` 给它赋初值**，Tk 的 `Checkbutton` 也不会翻转未赋值的 `BooleanVar`（本机 3.15.2 实测初值 `False`）⇒ 默认关 | 无开关；控制台总是列帧，不能关 | 延后（与栈树控件一起做）。原判词写「我们总是列帧，等价于永远开」是错的：IDLE 这边默认关，我们是「没有开关、总是显示」，两者都不是对方 |

### 选项

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Configure IDLE → Fonts/Tabs 的**字号 / 缩进宽度** | `configdialog.py` 的 `FontPage`（字号、字体面、粗体）与 `HighPage`/`TabPage` 的缩进 | 「视图 → 设置…」（Ctrl+,）：字号 / 缩进宽度（另两项行号、去尾空格是我们把 IDLE 分散在菜单里的开关收进来的，不是 Fonts/Tabs 的内容） | 对齐（A6 绿，2026-12-09）：字号 spinner 取 `TextSize` 同一区间；对话框不是唯一的门——菜单勾选、Ctrl+滚轮继续存在，且与对话框双向同步（`SettingsFormTest` 9，其中字体面 3 例见下一行 + `EditorPreferencesTest` 6 + `MenuBarTest` 1 + `PanelViewTest` 6）。**字号以外的字体属性见下面两行** |
| 字体面（family） | `config-main.def:62-64` 的 `font= TkFixedFont` 可被自定义；`configdialog.FontPage` 提供族列表 | 设置对话框「字体」下拉；候选由 `MonoFonts` 从已装字体里筛等宽（`i` 与 `W` 等宽，`Monospaced` 始终在列作兜底）；`TextFace`（`ktsidle.app.ui`）与 `TextSize` 同寿命，编辑器 / 控制台 / 底栏 / 代码上下文条都读它，`CallTipView` / `CompletionView` 固定字号不动 | 对齐（v8-03 交付 2026-12-12：`TextFaceTest` 7——默认、下发、未装字体退回、落盘、坏监听不连坐；`MonoFontsTest` 4；`SettingsFormTest` +3；`PanelViewTest` 2——一处改字体三面一起变且字号不变）。已知偏差：图标字体（Wingdings 一类）每个字都是同一宽度，也满足等宽判据，会出现在下拉里——AWT 没有「这族没有字母」的信号，IDLE 的字体列表同样如此 |
| 粗体（font-bold） | `config-main.def:64` 的 `font-bold= 0` 可开；FontPage 有勾选 | `TextBold`（共享正文开关，键 `text.bold`，默认关）+ 设置对话框「粗体」勾选，作用于编辑器正文、控制台与 REPL 输入框正文；行号栏、上下文条与弹窗保持常规，REPL 提示符固定粗体不变，字符串模板的 `${…}` 按 token 加粗 | 对齐（v15-03 交付 2026-12-28，ADR-0073 决定 2）：`TextBoldTest` 5（默认关且无 store 可用、`set(true)` 落盘在 `text.bold`、同值不通知、退订生效、坏监听不连坐）+ `SettingsFormTest` 1（勾选随设置初值并带回 `fontBold`）+ `PanelViewTest` 5（默认常规、三处正文随开关变粗且不改字号、新标签继承、记住的粗体启动即生效、对话框回显当前值）+ `LanguageTest`（英文表单无障碍名 `Bold`）。按 token 加粗已用在模板上（v9-03）——量过 Monospaced 12/13/16/20 pt 加粗前后 `charWidth` 与 `getHeight` 一致，不动列宽与行高，见 [ADR-0054](./adr/0054-highlight-granularity-and-probe-forms.md) 附注 |
| Configure IDLE → Highlighting（4 套主题 + 自定义） | `config-highlight.def` | 一套硬编码 | 延后：主题要重写整套 `KotlinSyntax` 的取色路径，收益偏观感，排在下个版本节点。**本条只管配色**；该文件里的 `DEFINITION` 一类见下一行，已单独拆出 |
| 定义名单独配色（`DEFINITION` tag） | `config-highlight.def:15` 的 `definition-foreground`；`colorizer.py:373` 遇 `def` / `class` 就把紧随的标识符打上该 tag，每套主题都为它单列颜色 | 同左：声明关键字之后的名字单独上色，取 `#0000FF` | 对齐（v9-03 绿，2026-12-13）：`KotlinHighlighterTest` 7 条（含「连续 `applyTo` 两次结果不变」）。超出项同批落地：类型引用 `#267F99`、类型参数 `#7A3E9D`、字符串模板（同绿加粗）——IDLE 没有这三类，豁免理由见 [ADR-0054](./adr/0054-highlight-granularity-and-probe-forms.md) 决定 B |
| Configure IDLE → Keys（4 套键位集） | `config-keys.def` | 硬编码 | 延后：同上；ADR-0043 之后字号已能落盘，键位是最后一块 |
| Configure IDLE → Extensions / Help sources | `config-extensions.def`、`[HelpFiles]` | 无 | 延后：绑在扩展机制上的，先有扩展机制才有意义 |
| Show Code Context | `codecontext.py` + `sidebar.py`：顶部一条显示外层块首行，最多 15 行 | `CodeContext` + 编辑器顶部条（视图 → 显示代码上下文） | 对齐（A2 绿，2026-12-09）：花括号栈算外层链，编辑器顶部一条只读栏，超 15 层折叠最外层；形态是顶部条而非 IDLE 的左侧栏（`CodeContextTest` 10 + `ScriptEditorTest` 3） |
| Show Line Numbers（开关） | `editor.toggle_line_numbers_event`；默认值在 `config-main.def:68` 的 `line-numbers-default= 0`（关），开关作用于当前窗口 | 默认**开**、可关、窗口级落盘（`EditorPreferences.kt:24-26`：只有显式 `false` 才关） | 对齐（A4 绿，2026-12-09：视图菜单勾选、落盘、作用于所有标签；`EditorPreferencesTest` 5 + `MenuBarTest` 3 + `PanelViewTest` 3）。**有意偏离**：默认值与 IDLE 相反（我们开、它关），粒度也不同（我们一次落盘给所有窗口，它每窗口一个）。原判词写「常开，无开关」与同一格的 A4 证据自相矛盾，2026-12-12 修正 |
| Zoom Height（Alt+2） | `zoomheight.py` | `ZoomHeight`（视图 → 窗口高度最大化 Alt+2） | 对齐（A5 绿，2026-12-09）：只改高度与 y，宽度不动；回来时的矩形只存内存（`ZoomHeightTest` 4 + `PanelViewTest` 1 + `MenuBarTest` 1） |

### 窗口 / 帮助

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| 每文件一窗 + Window 菜单列全部窗口 | `filelist.py` | 单窗多标签（ADR-0025） | 不做：已固化。IDLE 的多窗口是 Tk 时代的选择，多标签在单窗口里给了同样的并行度，还省掉了窗口管理 |
| About IDLE | `help_about.py` | 关于（多显示 Kotlin 运行时版本） | 对齐 |
| IDLE Doc（离线 HTML） | `help.html` + `help.py` | 使用说明（离线 HTML，快捷键表从菜单生成） | 对齐 |
| Python Docs | `editor.py:128,601`：`EditorWindow.python_docs`，绑在 `<<python-docs>>` 上（`PyShell` 继承，定义在 `editor.py`，不在 `pyshell.py`） | Kotlin 文档 | 对齐 |
| 上下文帮助（Shift+F1，对选中词查 pydoc） | **只剩键位表里的条目**：`config.py:652` `'<<python-context-help>>': ['<Shift-F1>']`、`config-keys.def:21`（另四套键位方案也写了）。**3.15.2 里没有实现**：`pyshell.py` 既无 `python_context_help` 也无它当年调用的 `display_help`（3.12 同样没有）；全目录无任何 `bind` 监听 `<<python-context-help>>`。而 `editor.apply_bindings`（`:1215-1230`）对所有键无条件 `text.event_add`，所以 Shift+F1 会发出一个没人接的虚拟事件 | `ContextHelp`（帮助 → 查阅当前词 Shift+F1）→ 站内限定搜索 | 已超（A3 绿，2026-12-09）：取光标下词（或选区）→ 站内限定搜索；无浏览器时地址写控制台。kotlinlang 没有可拼的站内搜索页（实测 404），见工单 Comments（`ContextHelpTest` 3 + `PanelMenuTest` 4 + `MenuBarTest` 1）。**原判 `对齐` 是错的**：出处写的那个 `pyshell` 函数在对标版本里不存在（3.12 也没有），判词把「IDLE 有能力、我们照做」写成了平齐，实际是 IDLE 自己这条键早已是死键、我们这边真能用。**不因「它没有我们就不做」而删除**——ADR-0044 的 `不做` 针对 IDLE 从未有过的功能，不是它弄丢的功能 |
| 自定义帮助源（`[HelpFiles]` 列表） | `config-main.def` | 无 | 延后：跟设置对话框一起 |

## 2. 非菜单能力

这些是 IDLE 的行为，不在菜单里，但决定「用起来像不像」。

| IDLE 的行为 | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| **输出边跑边显示；运行中可向 stdin 送输入** | `run.py` + `redirector.py` + RPC：子进程 stdout 逐行经远程对象回传 | 协议 v7：输出成块回传（`ChunkedStream`，一行一块，v6 引入），脚本阻塞在 `readLine()` 时界面送一行、`Esc` 送 EOF（读请求握手）；预置 stdin 先消费 | 对齐（v6 流式 + 交互式输入，ADR-0046；`ChunkedStreamTest` 8 + `RunOutputTest` 5 + `StdinChannelTest` 7 + `ProcessSessionTest` 22 + `SessionControllerTest` 40 + `ReplInputTest` + `PanelConsoleTest` 3 + `--acceptance` 第 15/16 步）。面板层的三例是：等待中送来的答案不被当成 REPL 片段再求值、`Esc` 结束等待、等待态写在用户正在看的地方。顺序与残行可见性见下面两行 |
| **stdout 与 stderr 的顺序是真的**（先写 `a` 再写错误 `b`，控制台就是 a、b） | ADR-0046 §3：合并必须发生在**写入端**——两条 `PrintStream` 指向同一个 writer，「块的真实产生顺序就是程序的写入顺序」 | 两条独立的 `ChunkedStream`（`Output.kt`：`stdoutChunks` / `stderrChunks`），各有各的 `pending`。**结构上没照 §3 做，但顺序成立**：`out()`/`err()` 返回的是 `autoFlush = true` 的 `PrintStream`，而它在**每次**写入后都无条件 flush 底层流（JDK 21 `PrintStream.java:645`，不带换行也 flush），所以残行在 `print` 返回时已经发出去，不存在「残行滞留、后写的整行越过它」 | 对齐（行为对齐；`RunOutputTest` 5 条钉住顺序，含「无换行的 `print` 当次即发」）。**注意**：这条保证来自 `PrintStream` 的 autoFlush，不在 `ChunkedStream` 内部——改 `autoFlush` 或绕过 `PrintStream` 直接写流会立刻退回旧行为，`RunOutputTest` 就是那道闸 |
| **无换行残行的可见时机**（要 ≤ 100 ms） | ADR-0046 §4：「无换行的长段按 100 ms / 8 KB 兜底」 | 没有定时器：`flushMillis` 只在 `write()` 里比较，下次写入才检查。但 `PrintStream` 每次写都 flush，所以残行是**当次即发**，比 100 ms 更快；那条间隔分支在 `PrintStream` 路径上走不到 | 对齐（形态不同：不是定时器而是「每次写入即 flush」）。`ChunkedStreamTest` 原用例名 `a silent stream flushes after the interval` 断言了不存在的行为，已改名 `a line older than the interval goes out on the next write` |
| **超长输出折叠**（整块折成一个可点提示：点开还原、中键复制、右键开新窗） | `squeezer.py`；`[PyShell] auto-squeeze-min-lines=50`（`config-main.def:71`） | 50 行以上折成「首行 + 提示 + 末 49 行」，点提示展开；右键菜单「复制选中 / 复制可见部分 / 复制全部（含折叠内容） / 转到 file:line / 压缩连续空行 / 折叠长输出 / 另存为…」；8 MB 截断降级为兜底 | 对齐（ADR-0046 §6；`ConsoleBufferTest` 13 + `ConsoleViewTest` 36 + `PanelConsoleTest` 2 + `--acceptance` 第 17 步）。三处偏离：头部只留 1 行而非首尾各半（读长输出读的是尾部）；IDLE 的 Cut / Paste 不做——控制台正文不是输入框（ADR-0019）；IDLE 只自动折 `stdout`，我们对 `Output` 与 `Error` 都折 |
| **超长单行也折**（`1500!` 的 4115 位数字在 80 列下算 52 显示行，IDLE 因此把它折掉） | `squeezer.py:23-82` `count_lines_with_wrapping`；`:277-288` 传 `editwin.width`；宽度由 `editor.py:317-329` 每次窗口配置按像素重算 | 不折：`ConsoleBuffer.folded` 数的是**逻辑行**，`1500!` 只有 1 行 | 不做（2026-12-11 定案）：前提在我们这边不成立——IDLE 能按显示行计数，靠的是 Tk `text.configure(wrap="char")`（`pyshell.py:902`）；我们是裸 `JScrollPane(JTextPane)`（`ConsoleView.kt:81`），JDK 21 实测 `getScrollableTracksViewportWidth()==false`，500 字符在 300 px 宽里仍是同一 `y` 上的一行。不换行就没有「显示行」，照抄这个单位只会得到恒等于逻辑行数的量。控制台也不打算改成字符换行（同日定案：日志视图保持「一行就是一行」，列对齐与行号直觉比横向滚动更难放弃） |

| **Shell 正文能查找**（`Ctrl+F` / `F3` / `Ctrl+F3` 在 Shell 里同样生效） | `pyshell.py:870`：`class PyShell(OutputWindow)`；`outwin.py:58`：`class OutputWindow(EditorWindow)`；`editor.py:135-139`：`<<find>>`、`<<find-again>>`、`<<find-in-files>>`、`<<find-selection>>`、`<<replace>>`、`<<goto-line>>` 全绑在同一个 `text` 上 | 查找条按焦点换源：`FindSurface` 的两个实现（`EditorFindSurface` / `ConsoleFindSurface`），焦点在控制台就查控制台正文；控制台的命中是 `Highlighter` 标记（不改文档），`F3` 单选滚动到可见，「全部选中」改成全部高亮 + 「共 N 处匹配」 | 对齐（v5-04 绿，2026-12-11；`PanelFindTest` +7、`ConsoleViewTest` +4；规则见 ADR-0047）。两处按 IDLE 口径定的行为：折叠区的文字**不参与查找**，要先点开——IDLE 的 Auto-Squeeze 同样把原文摘出控件再换按钮；控制台只读，`Ctrl+H` 不展开替换行并提示「控制台只读，没有替换」。`Ctrl+G` 单独记在下一行 |
| **Shell 整段存盘**（File→Save 把整段 Shell 写盘） | `editor.py:228`：每个 `EditorWindow` 都建 `self.io = IOBinding(self)`，Shell 继承之；`iomenu.py:211-240`：无文件名时转 `save_as`，注释直接写着「may be a PyShell」 | 控制台右键「另存为…」（v4-04） | 对齐（形态差异：入口在控制台右键而非文件菜单；且只有另存为，不记文件名、不能再次覆盖保存） |
| **Shell 正文可替换 / 转到行** | 同一批绑定（`editor.py:135-139`） | 无 | 不做：控制台正文只读（ADR-0019 把输入放底栏），替换没有落点；转到行要有稳定行号，而流式追加与折叠让「第 N 行」不稳——真要找位置用查找 |
| 中断执行后会话可继续（子进程收到 `KeyboardInterrupt`，变量还在） | `pyshell.interrupt_subprocess` + `run` 的 `SIGINT` 处理 | Stop = 杀进程重建，变量全丢（ADR-0023，GLOSSARY 已写明文案必须说清） | 不做硬承诺：JVM 没有向指定线程异步投递异常的原语（`Thread.stop` 已移除，`interrupt()` 只置标志位）。协作式取消要脚本配合，不是等价物 |
| 撤销按字符类/词合并 | `undo.py` | 齐（ADR-0040） | 对齐 |
| 智能退格 / 删词（Ctrl+Backspace、Ctrl+Delete） | `editor.smart_backspace_event`、`del_word_left/right` | 齐（退格退一个缩进档；删词用系统默认） | 对齐 |
| 打开时按文件真实编码解码（询问/记忆编码） | `iomenu` + `[EditorWindow] encoding` | 按文件自己的编码读写：UTF-8 / UTF-8 BOM / GB18030（顶住 GBK）/ 带 BOM 的 UTF-16；UTF-8 解不开才问一次，状态栏独立标签常显当前标签编码，文件 → 以编码重新打开（含 UTF-8 BOM）/ 转存为 UTF-8（ADR-0055、ADR-0059） | 对齐（v12 绿，2026-12-13；`ScriptFilesTest` 编码 9 条、`PanelFilesTest` 6 条、`MenuBarTest` 1 条）。记忆编码这半不做——IDLE 的 `[EditorWindow] encoding` 也是全局一项，我们跟标签走；Big5/Shift-JIS/UTF-32 同样不做（ADR-0055 决定 4） |
| 运行前自动保存（`autosave`） | `runscript.py`：`if autosave and filename: save()` | 运行时取内存缓冲，不存在「跑的是旧文件」 | 对齐（问题已不存在，不是没做；`PanelSessionTest` 1：运行先把脏文档写到盘再跑） |
| 外部修改检测 | `filelist`/`editor` 的 mtime 检查 | 齐（mtime+size，切标签与获焦时，ADR-0038） | 对齐 |
| 单实例 / 文件交接 | 无（IDLE 允许多窗口各自独立） | 单实例 + `RAISE`/`OPEN` 交接（ADR-0034） | 已超：IDLE 的重复启动会开出第二个 IDLE，两边互相覆盖同一个文件 |
| 用户可写扩展（往编辑器挂新命令） | `extend.txt`、`config-extensions.def`、`zzdummy.py` | 无 | 延后（远期）：扩展机制是一次架构设计，不是一个工单；且要先有稳定的编辑器命令面 |
| 高亮主题 / 键位集 | `config-highlight.def`、`config-keys.def` | 硬编码 | 延后：见「选项」两行 |
| 每文件缩进宽度与 tab 宽度 | `[Indent]` | 全局可配（2/4/8），每文件不单独设 | 不做（每文件）：IDLE 的 `[Indent]` 也是全局；把宽度变成文档属性要一份 `.kts` 之外的 sidecar，ADR-0045 已排除 |
| 状态栏 Ln/Col（随光标、与行号列开关无关） | `editor.py:391-404`：两个右侧 label，`<KeyRelease>` / `<ButtonRelease>` 触发 `<<set-line-and-column>>`；`statusbar.py` 只是 label 容器 | `positionLabel` + `refreshCaret`（切标签重读当前标签；ADR-0025 修过「关标签后仍显示旧位置」）。位置格式走 `panel.position`：中文 `行 1, 列 1`，英文 `Ln 1, Col 1`；与常显编码的独立 `encodingLabel` 并列（ADR-0059），IDLE 是 `Ln: 1` / `Col: 1` 两个靠右 label | 对齐（S8 绿：`PanelViewTest` 2——光标移动后数字跟着走（中文 `行 2, 列 5`）、切回旧标签显示它自己的位置；`--acceptance` 第 12 步实跑 `行 3, 列 5`） |

### 2.1 只在键盘上的命令

`config-keys.def` 里有 14 个事件在任何菜单里都没有入口——它们最容易漏，因为读菜单读不到。逐条过：

| 事件 | IDLE 的默认键与作用 | 我们 | 判定 |
| --- | --- | --- | --- |
| `python-context-help` | Shift+F1 查光标下的词 | Shift+F1 查阅当前词 | 对齐（A3） |
| `smart-backspace` | BackSpace 按缩进档退 | 齐（ADR-0040） | 对齐 |
| `smart-indent`（行首空白处） | Tab 在缩进里加一级：`editor.py:1400-1409`，左侧只有空白时 `reindent_to(effective + indentwidth)` | 齐（`ScriptEditor.kt:902-917`）：行首空白时追加一个 `IndentStyle.unit`，2 空格 + Tab = 6 空格，与 IDLE 同 | 对齐 |
| `smart-indent`（行内，左侧已有非空白） | Tab 补齐到**下一个 tab stop**：`editor.py:1410-1423` 的 `effective = len(prefix.expandtabs(tabwidth))`、`pad = ' ' * (n - effective % n)` | `TabStops.padTo(prefix, width)`，`prefix` 是行首到光标那一段（含代码，所以按当前列算）。列 9 按 Tab 补 3 空格到列 12，与 IDLE 同 | 对齐（v5-08 绿，2026-12-10）：`TabStopsTest` 三例（停在档位上仍补满一个单位、前缀含真实 `\t` 按展开列算、跟随 2/4/8 宽度）+ `ScriptEditorTest` 三例（行内补 3、行首仍加一级、选区仍整块缩进）。备注：`TabStops` 原先只服务 `CaretMotion` 与 `IndentationPolicy`，Tab 键没走它——台账曾引它当证据，是引用了一个存在但没被这条路用的东西 |
| `newline-and-indent` | Return 换行 + 缩进 | 齐 | 对齐 |
| `del-word-left` / `del-word-right` | Ctrl+BackSpace / Ctrl+Delete 删词 | 系统默认键位 | 对齐 |
| `beginning-of-line` / `end-of-line` / `end-of-file` | Home / End / Ctrl+D | Swing 默认键位 | 对齐 |
| `remove-selection` | `config-keys.def:34`：`remove-selection=<Key-Escape>`，Esc 取消选区 | `ScriptEditor.bindKeys` 的 `ktsidle.clearSelection`：Esc 把选区塌到光标处，光标不动（`JTextPane` 默认表里确实没有 Esc——JDK 21.0.13.1 实测 0 条，所以这条必须自己绑） | 对齐（v5-07 绿，2026-12-10）：`ScriptEditorTest` 两例——有选区时清掉且光标停在移动端；无选区时不动光标、不改文本 |
| `center-insert`（Ctrl+L） | `config-keys.def:15`：五套键位集都绑 `Control-l`；`editor.py:1047-1057` 的 `center_insert_event` → `center()`：`top, bot = getwindowlines()`、`newtop = max(1, lineno - height//2)`、`text.yview(newtop)`——**行粒度**，不搬像素 | `ScriptEditor.centerInsert()`：`CenterInsert.topLine`（同一算式，`span = bot - top`）× `ViewportScroll`（读可见带两条边、把某行滚到顶端）；键绑在 `menuShortcut`（macOS 上是 Cmd+L，与同处的 Ctrl+Space、Ctrl+\ 一致） | 对齐（v11-01 绿，2026-12-13）：`CenterInsertTest` 5（正中 / 奇数跨度截断 / 不低于首行 / 一像素视口退回光标行 / 短文档交给视口夹）+ `ScriptEditorTest` 2（经真实视口滚到中间且光标行仍可见、未布局时空操作）+ `MenuBarTest` 1（快捷键表登记）。**形态差异**：滚动请求交给 `JViewport.setViewPosition`、越界由视口自己夹，等价于 Tk 的 `yview`；**无菜单项**，IDLE 的 `menudefs` 里也没有 |
| `plain-newline-and-indent`（Ctrl+J） | 换行 + 当前缩进，不做智能重算 | Shift+Enter 换行不缩进 | 不做：语义已被 Shift+Enter 覆盖 |
| `toggle-auto-coloring`（Ctrl+/） | 关掉语法着色 | Ctrl+/ 是注释 | 不做：着色是自写词法器一次遍历，关掉没有收益；这个键让给注释更值 |
| `do-nothing`（Ctrl+F12） | 占位键 | — | 不做 |

## 3. 模块清单

IDLE 把「一个关注点一个模块」做得很彻底，模块名本身就是一份功能目录。下表用来兜住菜单与行为里没有单列的项——尤其是那些「IDLE 有、但它是实现零件而不是功能」的东西，它们的不做理由只能是这一句：**它是 IDLE 的内部结构，不是用户能感知的能力**。

| 模块 | IDLE 职责 | 我们 | 判定 |
| --- | --- | --- | --- |
| `editor.py` | 编辑器主体：菜单装配、缩进、跳转、右键菜单、开关 | `ScriptEditor` + `KtsIdlePanel` | 对齐（不含 `remove-selection` 与行内 Tab 补齐，见第 3 节两行） |
| `colorizer.py` | 语法着色调度（按行增量重着色） | `KotlinHighlighter`（自写词法，ADR-0016） | 对齐（换实现） |
| `pyparse.py` | 缩进状态机（续行/括号/注释混合） | `IndentationPolicy`（括号栈，ADR-0040） | 对齐（语义相近，实现不同） |
| `hyperparser.py` | 由光标位置反推最内层表达式与括号 | `BracketMatch`（词法层定位） | 对齐 |
| `undo.py` | 撤销分组 | 齐（按字符类合并，ADR-0040） | 对齐 |
| `filelist.py`、`window.py` | 窗口/文档登记，IDLE 多窗口的中心 | `documents` + `JTabbedPane` | 对齐（形态见 ADR-0025） |
| `search.py`、`searchbase.py`、`searchengine.py`、`replace.py`、`query.py` | 查找、替换、对话框基类 | `Search`、`FindBar`、`ScriptDialogs` | 对齐（不含 `searchengine.py` 的正则引擎、环绕开关与反向起点，见第 1 节对应行） |
| `grep.py` | 文件内搜索 | `SearchInFiles` + `FindInFilesWindow` | 对齐（A1；正则与整词同用一套 `Search.compile`，见第 1 节；递归开关见第 1 节该行） |
| `history.py` | Shell 历史环 | `SubmissionHistory` | 对齐 |
| `pyshell.py` | Shell：提示符、中断、重启、跳转 | `ConsoleView` + `ReplInput` + `SessionController` | 对齐（底栏输入，ADR-0019；不含 Shell 正文的查找，见第 2 节；不含 Auto-open 栈查看器，见第 1 节） |
| `squeezer.py` | 长输出折叠 | 齐（`ConsoleBuffer` + `FoldedRegions`，50 行阈值、点提示展开） | 对齐（B3，ADR-0046 §6） |
| `statusbar.py` | Ln/Col 的 label 容器（文本在 `editor.py` 里写） | `positionLabel`（`KtsIdlePanel`） | 对齐（含格式差异，见第 1 节该行） |
| `outwin.py` | 独立输出窗口（IDLE 的遗留物，菜单里已无入口） | 无 | 不做：IDLE 自己废弃的东西 |
| `codecontext.py`、`sidebar.py` | 代码上下文条 | `CodeContext` + 编辑器顶部条 | 对齐（A2） |
| `autocomplete.py`、`autocomplete_w.py` | 补全候选与弹窗 | `Candidates` / `CompletionText` / `CompletionController` + `SwingCompletionView`，编辑器与底栏共用；Tab 在弹窗打开时提交（v7-01） | 对齐（v6-01/02 交付 2026-12-11，边界与证据见第 1 节「Show Completions」行；Tab 的一半见第 1 节「Tab 补全」行，v7-01 绿 2026-12-12） |
| `calltip.py`、`calltip_w.py` | 调用提示 | `CallTip`（core，纯格式化）/ `CallTipController` + `SwingCallTipView` | 对齐（v6-03 交付 2026-12-11，证据见第 1 节「Show Call Tip」行） |
| `autoexpand.py` | Expand Word | `WordExpander` | 对齐 |
| `parenmatch.py` | 括号闪烁 | `BracketMatch`（常开） | 已超 |
| `tooltip.py`、`textview.py`、`scrolledlist.py`、`tree.py` | 悬浮提示、只读文本窗、滚动列表、树控件 | Swing 等价物（`JToolTip`、`JTextArea`、`JList`、`JTree`） | 对齐（零件，不逐一对齐） |
| `browser.py`、`pathbrowser.py` | 类浏览器、路径浏览器 | 无 | 不做（见第 4 节） |
| `debugger.py`、`debugger_r.py`、`debugobj.py`、`debugobj_r.py`、`stackviewer.py` | 调试器、远程对象树、栈查看器 | 无 | 延后 |
| `config.py`、`config_key.py`、`configdialog.py`、`dynoption.py`、`delegator.py` | 配置读写、键位解析、设置对话框、选项联动、RPC 转发件 | `Settings`（字体面、字号、行号、代码上下文、缩进宽度、去尾空格）+ `SettingsDialog` | 部分对齐：A6 只取 `Fonts/Tabs` 一页的编辑器手感（字体面 v8-03 已交付，见第 1 节该行；粗体 v15-03 已交付，见第 1 节「粗体（font-bold）」行）；主题 / 键位 / 扩展 / 帮助源延后 |
| `macosx.py` | macOS Aqua 菜单特例 | 无 | 不做：Tk/Aqua 专属 |
| `rpc.py`、`run.py`、`redirector.py`、`multicall.py` | 执行模型：子进程 RPC、stdout 重定向、脚本执行、远程调用转发 | 协议 v7（v6 流式）+ `HostMain` + `ProcessSession` + `ChunkedStream` | 对齐（v6 流式，ADR-0046；`ChunkedStreamTest` 8 + `FramesTest` 20 + `ProcessSessionTest` 17 + `SessionControllerTest` 34） |
| `runscript.py` | Run / Run Customized 的组装，含 autosave | `SessionController.runScript` | 对齐（不含 `Restart shell` 勾选，见第 1 节该行：不做，ADR-0005） |
| `iomenu.py` | 打开/保存/编码判定/打印 | `ScriptFiles` + `ScriptDialogs` + `Printing` | 对齐（`Printing` 见 A7） |
| `help.py`、`help_about.py` | 离线帮助、关于 | `HelpWindow`、`About` | 对齐 |
| `util.py`、`percolator.py` | 杂项工具、Tk 事件过滤件 | `Edt.kt` 等 | 对齐（零件） |
| `zzdummy.py` | 扩展机制的最小样例 | 无 | 不做：先有扩展机制才有它 |

## 4. `不做` 清单（含理由）

| 项 | 理由 |
| --- | --- |
| Open Module / Module Browser / Path Browser | 三者都建立在 Python 的 `sys.path` + 模块名 + 包内省上。Kotlin 脚本按路径执行，没有模块名寻址；「打开依赖里的类」是另一件事，不是 IDLE 的这条 |
| Tabify / Untabify | Kotlin 官方风格是 4 空格，tab 缩进在 `.kts` 里是缺陷 |
| 多窗口 + Window 菜单 | ADR-0025 已固化单窗多标签 |
| 中断后保住变量 | JVM 无异步投递原语（见上） |
| Turtle Demo | 只存在于 `if find_spec('turtledemo')` 的后门里，属于 Python 生态 |

## 5. `延后` 清单与触发条件

**口径**：本表是第 1–3 节全部 `延后` 的汇总，**一个独立缺口一行**。同一件事被多处引用时并到一行（例：第 1 节「Configure IDLE → Highlighting」与「Configure IDLE → Keys」两行、第 2 节的「高亮主题 / 键位集」汇总行、第 3 节 `config.py` 行的延后部分，都归到「设置对话框」这一行）；反过来，某一行在表里找不到对应，或表里有行在第 1–3 节找不到源行，都是账错了。`按需` 的那些合在一行写，不为它们各开一行。

| 项 | 触发条件 |
| --- | --- |
| 补全 / 调用提示 | **spike 已做（2026-12-11），结论：不需要 K2。** 反射可及部分进入 v6（判定见第 1 节两行）；仍延后的是**扩展函数与类型感知**——触发条件是真正需要「`xs.filter` 这类候选」的反馈。届时的第一步不是写代码：先读 [ADR-0054](./adr/0054-highlight-granularity-and-probe-forms.md)——它把「探针」拆成求值 / 编译 / 反射三种形态，说明编译探针（`kotlin-interactive-shell` 的做法）为何也被排除（FIR 内部 API 绑版本、跨进程一次编译、且这能力在 IDLE 那边不算缺口），以及什么信号才值得重新翻开它 |
| 调试器 / 交互式栈树 | 下个版本节点；进之前先出 ADR：协议要加暂停/恢复与检查命令，与 ADR-0023 的原子请求模型正面冲突 |
| 设置对话框（主题、键位、扩展、帮助源） | 主题与键位一起做；A6 已把字体 / 缩进 / 行号 / 去尾空格四项单独做掉 |
| 扩展机制 | 远期；先有稳定的编辑器命令面 |
| Format Paragraph、Toggle Tabs、Ctrl+C 中断 | 按需：有人提再评估，成本都不大，不值得排期（`center-insert` 原在这个名单里，v11-01 已收掉，见第 2 节该行；字体粗体已由 v15-03 收掉） |
| 最近打开序号的键盘助记符 | 有人在展开的菜单里想用键盘选第 N 项；动手前先做 Windows LAF 实测——Swing 的 mnemonic 与 Tk 的 `underline` 触发方式不同，绑了按不出来比没绑更糟（第 1 节「Recent Files 序号的键盘助记符」行） |

## 维护方式

- 一行补完 → 判定改成 `对齐`，行尾追加测试名与日期。
- **判定只有 ADR-0044 的五个值；`待议` 是台账早期的第六值，2026-12-13 清零（最后一条是文件编码，转 [ADR-0055](./adr/0055-open-and-save-in-the-files-own-encoding.md)）。** 拿不准的事只有两条路：先出一份 ADR 把方案定下来，回来改判 `延后` 并把 ADR 链在行里；或者直接 `延后`，把「第一步做什么」写进触发条件。一个既不是「做」也不是「不做」的值，只会让人以为有人管着它。
- **`对齐` 是结论，不是目标。** 写 `对齐` 之前先看「我们」列：那里还写着「无」的行不许判 `对齐`——那只是「该对齐」，应落 `补`（本阶段）、`延后` 或 `不做`。判定列回答「这一项现在落在哪」；「还没做」由 `补` 与 `延后` 承担，`对齐` 不兼职。
- **一行只落一个值，缺一个选项就拆一行。** IDLE 的一个面板往往有多个勾选（查找面板：`Regular expression` / `Match case` / `Whole word` / `Wrap around`）。做了一半的行不许用 `对齐` 加括号糊过去——主体已做完的照写 `对齐` 并附证据，缺的那一项单列为一行落 `延后`/`补`/`不做`，两行互相引用。先例见第 1 节「Find…」与「Regular expression」两行。
- **拿不准的事不许只写在括注里。** 「待验证」「这半先留开」「等有人提」这类备注，只要意味着「IDLE 有、我们还没有」，就必须是一行 `延后`（触发条件写清第一步要做什么），不能挂在 `对齐` 行的括号里了事——2026-12-13 数账时才发现两条这样的散落项（Recent Files 序号的助记符、Find Again 的第二个起点），它们没有工单号，等于没人在管。括注可以留，但只许指向那一行。
- **引用函数要核到定义位置，不要顺着继承推。** 写 `模块.函数` 之前，先在声明的那个 idlelib 里 `grep -n 'def 函数名'` 确认它在**这个文件**里存在。`PyShell` 继承 `OutputWindow` / `EditorWindow` 的方法，把 `goto_file_line`、`python_docs` 记成 `pyshell.*` 就是这么来的（2026-12-10 修了三处）。更坏的情况是函数已经不存在：`pyshell.python_context_help` 在 3.15.2 里没有实现，只剩 `config.py` 的键位条目——**IDLE 自己也可能是死键**，不能因为 `config-keys.def` 里写了就认为它有这个能力。判「它有」之前，要找到那个 `bind` 或那个 `def`。
- IDLE 升级（或 Kotlin 换线）后重跑枚举，diff 出新增菜单项/虚拟事件，进本表。
- 枚举靠读源码，不靠记忆：`mainmenu.menudefs` 给菜单，`config-keys.def` 给虚拟事件（`<<...>>` 是功能的规范名），模块清单给非菜单能力。这三个来源变了，表就该动。
- 重跑（本机装了 CPython 才有意义，不进 CI）：

  ```
  python tools/idle_inventory.py            # 默认取 sys.base_prefix 下的 idlelib
  python tools/idle_inventory.py <idlelib>  # 或指定一份
  ```

  它打印菜单项、只在键盘上存在的事件、模块清单，并逐项标出台账里有没有提过；有缺行时退出码 1。检查是字面匹配，红了就改台账措辞（用 IDLE 的英文原名），不要把规则放宽。
