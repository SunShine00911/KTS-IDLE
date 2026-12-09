# IDLE 对标台账

**坐标系**：Python 3.15.2 的 `idlelib`，本机路径 `%LOCALAPPDATA%\Programs\Python\Python315\Lib\idlelib`（2026-10-25 安装）。
**规则**（2026-12-09 定，见 [ADR-0044](./adr/0044-idle-source-is-the-scope-oracle.md)）：它没有的，我们完全不做；它有的，我们尽量看齐；可行、有收益但代价大的，延后到下一个版本节点，并在本表留行。
**判定五值**：`对齐`（功能等价，形态可不同）· `已超`（我们做得更多）· `补`（本阶段做）· `延后`（记档，含触发条件）· `不做`（含理由）。

## 为什么换坐标系

v2 的覆盖矩阵上界是评估报告的表 1（八个维度）。它能回答「日常路径通不通」，不能回答「还差什么」——维度是概括的，IDLE 的功能是枚举的。以源码为上限，缺口就是可穷举的差集；而且每次 IDLE 或 Kotlin 升级都能重跑一遍枚举（见文末）。

代价要说清：IDLE 是「给 Python 用的」，不是「给脚本语言用的」。`browser.py`、`pathbrowser.py`、`tabify` 这些服务于 Python 的 import/缩进模型，在 `.kts` 里没有对应物——它们落在 `不做`，理由必须写在这一行里，不能默默消失。

## 1. 菜单逐项

对照对象：`mainmenu.py` 的 `menudefs`（8 个下拉，36 项）与 `config-keys.def` 的默认键位表。

### 文件

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| New File | `editor.new_callback` | 新建标签 Ctrl+T | 对齐（形态差异见 ADR-0025） |
| Open… | `iomenu.open` | 打开… Ctrl+O | 对齐 |
| Recent Files 级联（10 条，`recent-files.lst`） | `editor.recent_files_menu` | 最近打开 | 对齐（我们额外剔除已删除路径，工单 40） |
| Open Module… | `editor.open_module_event` | 无 | 不做：Python 的 `sys.path`+模块名寻址；`.kts` 没有模块名可开 |
| Module Browser | `browser.py` | 无 | 不做：需要类/包内省与 import 图，Kotlin 脚本没有等价模型 |
| Path Browser | `pathbrowser.py` | 无 | 不做：同上，它是 `sys.path` 的树视图 |
| Save / Save As… / Save Copy As… | `iomenu` | 齐 | 对齐 |
| Print Window… | `iomenu.print_window`：存临时文件交给系统打印命令 | 文件 → 打印…（Ctrl+P），`PrinterJob` 直接排版 | 对齐（A7 绿，2026-12-09）：未保存的文档也能打；正文不加行号，页眉文件名、页脚页码，长行在词边界折行（`PrintingTest` 12 + `KtsIdlePanelTest` 5 + `MenuBarTest` 1） |
| Close Window / Exit IDLE | `editor.close_event` | 关闭标签 / 退出 | 对齐 |

### 编辑

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Undo / Redo | `undo.py` 按字符类合并 | 齐（ADR-0040） | 对齐 |
| Select All / Cut / Copy / Paste | 标准绑定 | 齐 | 对齐 |
| Find… / Find Again / Find Selection | `search.py` | 齐（查找条、计数、Ctrl+F3 用选区） | 对齐 |
| Find in Files…（Alt+F3） | `grep.py` + `searchengine.py`：选目录、通配、结果列表可点 | 无 | 对齐（A1 绿，2026-12-09）：目录 + 通配 + 区分大小写/整词，增量结果可双击跳转，上限 2000（`SearchInFilesTest` 14 + `KtsIdlePanelTest` 3 + `MenuBarTest` 1） |
| Replace… | `replace.py` | 齐（单次/全部，整体一次撤销） | 对齐 |
| Go to Line… | `editor.goto_line_event` | 齐（Ctrl+G） | 对齐 |
| Show Completions（Ctrl+Space，闲置 2000 ms 自动弹） | `autocomplete.py` + `autocomplete_w.py` | 无 | 延后：需要 K2 分析 API 拿到符号集；与调试器并列为两个最大单项 |
| Expand Word（Alt+/） | `autoexpand.py` | 齐（ADR-0040，只回收缓冲区里已有的词） | 对齐 |
| Show Call Tip（Ctrl+\） | `calltip.py` + `calltip_w.py` | 无 | 延后：与补全同源，都要类型信息；无类型时只能退化成「参数个数」猜测，不值得单独做 |
| Show Surrounding Parens（闪烁配对） | `parenmatch.py` | 常开配对高亮（ADR-0040） | 已超：不必按键，但两端同时亮 |

### 格式

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Indent Region / Dedent Region | `editor` + `Ctrl+]` / `Ctrl+[` | 选区 Tab / Shift+Tab | 对齐 |
| Comment Out Region / Uncomment Region | `Alt+3` / `Alt+4` | Ctrl+/ 整块切换 | 对齐（键位按现代 IDE 习惯偏离，功能等价） |
| Strip Trailing Whitespace | `format.py`（显式命令） | 保存时开关 | 对齐（IDLE 是命令，我们是策略，各有取舍） |
| Format Paragraph（按 72 列折行） | `format.py` | 无 | 延后（按需）：它是为 PEP 8 段落文字写的，`.kts` 里收益低；有人提就加 |
| New Indent Width（Alt+U） | `config` `[Indent]` | 「视图 → 设置…」三档下拉：2 / 4 / 8，默认 4（ADR-0045） | 对齐（A6 绿，2026-12-09）：唯一来源 `IndentStyle`，改动作用于下一次回车 / Tab / 退格，不重排已有代码（`TabStopsTest` 7 + `IndentationPolicyTest` 4 + `EditorPreferencesTest` 6 + `SettingsFormTest` 6 + `KtsIdlePanelTest` 6） |
| Tabify / Untabify Region（Alt+5 / Alt+6） | `format.py` | 无 | 不做：Kotlin 官方风格禁止 tab 缩进；`.kts` 里出现 tab 是需要修的错误，不是要保留的风格 |
| Toggle Tabs（把 tab 显示成箭头） | `Alt+T` | 无 | 延后（按需）：与「显示不可见字符」同族，等有人抱怨混入 tab 时一起做 |

### 运行

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Run Module（F5） | `editor.run_module_event` → `runscript.py` | 运行 F5 | 对齐 |
| Run Customized（Shift+F5） | `runscript.py` + `run.py` 的命令行组装 | 带参数运行 Shift+F5（参数 + 标准输入，ADR-0030/0037） | 已超：IDLE 只有一个「运行前是否重启」勾选，我们参数与 stdin 都按文档记忆 |
| Check Module（Alt+X） | `runscript.check_module` | 只编译 Ctrl+F9 | 对齐 |
| Python Shell（把 Shell 提到前面） | `pyshell` 单窗口 | 控制台常驻同窗口 | 对齐（形态差异：ADR-0015） |

### Shell

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| View Last Restart（F6） | `pyshell.view_restart_mark` | 重启横幅（ADR-0039） | 对齐 |
| Restart Shell（Ctrl+F6） | `pyshell.restart_shell` | 重启 Ctrl+Shift+F5 | 对齐 |
| Previous History / Next History（Alt+P / Alt+N） | `history.py` | ↑/↓ 前缀历史 | 对齐 |
| Interrupt Execution（Shell 里 Ctrl+C） | `pyshell.interrupt_subprocess` | 停止 Shift+F5 | 延后：IDLE 在 Shell 文本里 Ctrl+C 即中断；我们 Ctrl+C 是复制。要抢这个键就得在「有选区 / 无选区」之间分叉，属于容易惹恼人的改动，等真有人抱怨再议 |

### 调试

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Go to File/Line | `pyshell.goto_file_line` | 控制台 `file:line` 可点（ADR-0023） | 对齐 |
| Debugger（bdb：断点、单步、变量树） | `debugger.py` + `debugger_r.py` + `debugobj.py` | 无 | 延后：JVM 侧等价物是 JDI（`-agentlib:jdwp` + 附加 + 断点映射到脚本文本行），技术上可行，但和「长活执行进程」的拓扑正面冲突——单步要求执行进程暂停并接受检查命令，等于在协议里加一套暂停/恢复。排在下个版本节点，进之前先写 ADR |
| Stack Viewer（异常时自动弹出调用栈树） | `stackviewer.py` + `tree.py` | 控制台已列过滤后的栈帧 | 对齐（可见），但无交互式展开 |
| Auto-open Stack Viewer（开关） | `pyshell.toggle_jit_stack_viewer` | 无 | 延后：与栈树控件一起做；现在的默认行为（总是列帧）等价于「永远开」 |

### 选项

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| Configure IDLE → Fonts/Tabs | `configdialog.py` | 「视图 → 设置…」（Ctrl+,）四项：字号 / 缩进宽度 / 行号 / 去尾空格 | 对齐（A6 绿，2026-12-09）：字号 spinner 取 `TextSize` 同一区间；对话框不是唯一的门——菜单勾选、Ctrl+滚轮继续存在，且与对话框双向同步（`SettingsFormTest` 6 + `EditorPreferencesTest` 6 + `MenuBarTest` 1 + `KtsIdlePanelTest` 6） |
| Configure IDLE → Highlighting（4 套主题 + 自定义） | `config-highlight.def` | 一套硬编码 | 延后：主题要重写整套 `KotlinSyntax` 的取色路径，收益偏观感，排在下个版本节点 |
| Configure IDLE → Keys（4 套键位集） | `config-keys.def` | 硬编码 | 延后：同上；ADR-0043 之后字号已能落盘，键位是最后一块 |
| Configure IDLE → Extensions / Help sources | `config-extensions.def`、`[HelpFiles]` | 无 | 延后：绑在扩展机制上的，先有扩展机制才有意义 |
| Show Code Context | `codecontext.py` + `sidebar.py`：顶部一条显示外层块首行，最多 15 行 | 无 | 对齐（A2 绿，2026-12-09）：花括号栈算外层链，编辑器顶部一条只读栏，超 15 层折叠最外层；形态是顶部条而非 IDLE 的左侧栏（`CodeContextTest` 10 + `ScriptEditorTest` 3） |
| Show Line Numbers（开关） | `editor.toggle_line_numbers_event` | 常开，无开关 | 对齐（A4 绿，2026-12-09）：视图菜单勾选、落盘、作用于所有标签（`EditorPreferencesTest` 5 + `MenuBarTest` 3 + `KtsIdlePanelTest` 3） |
| Zoom Height（Alt+2） | `zoomheight.py` | 无 | 对齐（A5 绿，2026-12-09）：只改高度与 y，宽度不动；回来时的矩形只存内存（`ZoomHeightTest` 4 + `KtsIdlePanelTest` 1 + `MenuBarTest` 1） |

### 窗口 / 帮助

| IDLE | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| 每文件一窗 + Window 菜单列全部窗口 | `filelist.py` | 单窗多标签（ADR-0025） | 不做：已固化。IDLE 的多窗口是 Tk 时代的选择，多标签在单窗口里给了同样的并行度，还省掉了窗口管理 |
| About IDLE | `help_about.py` | 关于（多显示 Kotlin 运行时版本） | 对齐 |
| IDLE Doc（离线 HTML） | `help.html` + `help.py` | 使用说明（离线 HTML，快捷键表从菜单生成） | 对齐 |
| Python Docs | `pyshell.python_docs` | Kotlin 文档 | 对齐 |
| 上下文帮助（Shift+F1，对选中词查 pydoc） | `pyshell.python_context_help` | 无 | 对齐（A3 绿，2026-12-09）：取光标下词（或选区）→ 站内限定搜索；无浏览器时地址写控制台。kotlinlang 没有可拼的站内搜索页（实测 404），见工单 Comments（`ContextHelpTest` 3 + `KtsIdlePanelTest` 4 + `MenuBarTest` 1） |
| 自定义帮助源（`[HelpFiles]` 列表） | `config-main.def` | 无 | 延后：跟设置对话框一起 |

## 2. 非菜单能力

这些是 IDLE 的行为，不在菜单里，但决定「用起来像不像」。

| IDLE 的行为 | 出处 | 我们 | 判定 |
| --- | --- | --- | --- |
| **输出边跑边显示；运行中可向 stdin 送输入** | `run.py` + `redirector.py` + RPC：子进程 stdout 逐行经远程对象回传 | 协议 v6：输出成块回传（`ChunkedStream`，一行一块、残行 100 ms 兜底），脚本阻塞在 `readLine()` 时界面送一行、`Esc` 送 EOF（读请求握手）；预置 stdin 先消费 | 对齐（v6 流式 + 交互式输入，ADR-0046；`ChunkedStreamTest` 8 + `StdinChannelTest` 7 + `ProcessSessionTest` 22 + `SessionControllerTest` 40 + `ReplInputTest` + `--acceptance` 第 15/16 步） |
| **超长输出折叠**（50 行以上折成一个可点按钮：双击展开、中键复制、右键开新窗） | `squeezer.py`，`[PyShell] auto-squeeze-min-lines=50` | 50 行以上折成「首行 + 提示 + 末 49 行」，点提示展开；右键菜单「复制全部 / 复制可见部分 / 折叠长输出」；8 MB 截断降级为兜底 | 对齐（ADR-0046 §6；`ConsoleBufferTest` 11 + `ConsoleViewTest` 10 + `--acceptance` 第 17 步）。偏离一处：头部只留 1 行而非首尾各半——读长输出读的是尾部 |
| 中断执行后会话可继续（子进程收到 `KeyboardInterrupt`，变量还在） | `pyshell.interrupt_subprocess` + `run` 的 `SIGINT` 处理 | Stop = 杀进程重建，变量全丢（ADR-0023，GLOSSARY 已写明文案必须说清） | 不做硬承诺：JVM 没有向指定线程异步投递异常的原语（`Thread.stop` 已移除，`interrupt()` 只置标志位）。协作式取消要脚本配合，不是等价物 |
| 撤销按字符类/词合并 | `undo.py` | 齐（ADR-0040） | 对齐 |
| 智能退格 / 删词（Ctrl+Backspace、Ctrl+Delete） | `editor.smart_backspace_event`、`del_word_left/right` | 齐（退格退一个缩进档；删词用系统默认） | 对齐 |
| 打开时按文件真实编码解码（询问/记忆编码） | `iomenu` + `[EditorWindow] encoding` | 只认 UTF-8，非 UTF-8 拒绝打开（ADR-0038） | 待议：ADR-0038 是「宁可拒绝也不毁文件」，IDLE 是「问一次，之后按该编码读写」。中文用户的 GBK 老文件在这条上被挡住；要动需要新 ADR 取代 0038 的拒绝分支 |
| 运行前自动保存（`autosave`） | `runscript.py`：`if autosave and filename: save()` | 运行时取内存缓冲，不存在「跑的是旧文件」 | 对齐（问题已不存在，不是没做） |
| 外部修改检测 | `filelist`/`editor` 的 mtime 检查 | 齐（mtime+size，切标签与获焦时，ADR-0038） | 对齐 |
| 单实例 / 文件交接 | 无（IDLE 允许多窗口各自独立） | 单实例 + `RAISE`/`OPEN` 交接（ADR-0034） | 已超：IDLE 的重复启动会开出第二个 IDLE，两边互相覆盖同一个文件 |
| 用户可写扩展（往编辑器挂新命令） | `extend.txt`、`config-extensions.def`、`zzdummy.py` | 无 | 延后（远期）：扩展机制是一次架构设计，不是一个工单；且要先有稳定的编辑器命令面 |
| 高亮主题 / 键位集 | `config-highlight.def`、`config-keys.def` | 硬编码 | 延后：见「选项」两行 |
| 每文件缩进宽度与 tab 宽度 | `[Indent]` | 全局可配（2/4/8），每文件不单独设 | 不做（每文件）：IDLE 的 `[Indent]` 也是全局；把宽度变成文档属性要一份 `.kts` 之外的 sidecar，ADR-0045 已排除 |
| 状态栏 Ln/Col（随光标、错时显示 Ln/Col 而非行号） | `statusbar.py` | 齐（ADR-0025 修过「关标签后仍显示旧位置」） | 对齐 |

### 2.1 只在键盘上的命令

`config-keys.def` 里有 14 个事件在任何菜单里都没有入口——它们最容易漏，因为读菜单读不到。逐条过：

| 事件 | IDLE 的默认键与作用 | 我们 | 判定 |
| --- | --- | --- | --- |
| `python-context-help` | Shift+F1 查光标下的词 | Shift+F1 查阅当前词 | 对齐（A3） |
| `smart-backspace` | BackSpace 按缩进档退 | 齐（ADR-0040） | 对齐 |
| `smart-indent` | Tab 缩进到档位 | 齐（`TabStops`） | 对齐 |
| `newline-and-indent` | Return 换行 + 缩进 | 齐 | 对齐 |
| `del-word-left` / `del-word-right` | Ctrl+BackSpace / Ctrl+Delete 删词 | 系统默认键位 | 对齐 |
| `beginning-of-line` / `end-of-line` / `end-of-file` | Home / End / Ctrl+D | Swing 默认键位 | 对齐 |
| `remove-selection` | Esc 取消选区 | Swing 默认 | 对齐 |
| `center-insert`（Ctrl+L） | 把当前行滚到可视区中央 | 无 | 延后（按需）：一行 `scrollRectToVisible`，不值得排期 |
| `plain-newline-and-indent`（Ctrl+J） | 换行 + 当前缩进，不做智能重算 | Shift+Enter 换行不缩进 | 不做：语义已被 Shift+Enter 覆盖 |
| `toggle-auto-coloring`（Ctrl+/） | 关掉语法着色 | Ctrl+/ 是注释 | 不做：着色是自写词法器一次遍历，关掉没有收益；这个键让给注释更值 |
| `do-nothing`（Ctrl+F12） | 占位键 | — | 不做 |

## 3. 模块清单

IDLE 把「一个关注点一个模块」做得很彻底，模块名本身就是一份功能目录。下表用来兜住菜单与行为里没有单列的项——尤其是那些「IDLE 有、但它是实现零件而不是功能」的东西，它们的不做理由只能是这一句：**它是 IDLE 的内部结构，不是用户能感知的能力**。

| 模块 | IDLE 职责 | 我们 | 判定 |
| --- | --- | --- | --- |
| `editor.py` | 编辑器主体：菜单装配、缩进、跳转、右键菜单、开关 | `ScriptEditor` + `KtsIdlePanel` | 对齐 |
| `colorizer.py` | 语法着色调度（按行增量重着色） | `KotlinHighlighter`（自写词法，ADR-0016） | 对齐（换实现） |
| `pyparse.py` | 缩进状态机（续行/括号/注释混合） | `IndentationPolicy`（括号栈，ADR-0040） | 对齐（语义相近，实现不同） |
| `hyperparser.py` | 由光标位置反推最内层表达式与括号 | `BracketMatch`（词法层定位） | 对齐 |
| `undo.py` | 撤销分组 | 齐（按字符类合并，ADR-0040） | 对齐 |
| `filelist.py`、`window.py` | 窗口/文档登记，IDLE 多窗口的中心 | `documents` + `JTabbedPane` | 对齐（形态见 ADR-0025） |
| `search.py`、`searchbase.py`、`searchengine.py`、`replace.py`、`query.py` | 查找、替换、对话框基类 | `Search`、`FindBar`、`ScriptDialogs` | 对齐 |
| `grep.py` | 文件内搜索 | `SearchInFiles` + `FindInFilesWindow` | 对齐（A1） |
| `history.py` | Shell 历史环 | `SubmissionHistory` | 对齐 |
| `pyshell.py` | Shell：提示符、中断、重启、跳转 | `ConsoleView` + `ReplInput` + `SessionController` | 对齐（底栏输入，ADR-0019） |
| `squeezer.py` | 长输出折叠 | 齐（`ConsoleBuffer` + `FoldedRegions`，50 行阈值、点提示展开） | 对齐（B3，ADR-0046 §6） |
| `statusbar.py` | Ln/Col | 齐 | 对齐 |
| `outwin.py` | 独立输出窗口（IDLE 的遗留物，菜单里已无入口） | 无 | 不做：IDLE 自己废弃的东西 |
| `codecontext.py`、`sidebar.py` | 代码上下文条 | `CodeContext` + 编辑器顶部条 | 对齐（A2） |
| `autocomplete.py`、`autocomplete_w.py` | 补全候选与弹窗 | 无 | 延后 |
| `calltip.py`、`calltip_w.py` | 调用提示 | 无 | 延后 |
| `autoexpand.py` | Expand Word | `WordExpander` | 对齐 |
| `parenmatch.py` | 括号闪烁 | `BracketMatch`（常开） | 已超 |
| `tooltip.py`、`textview.py`、`scrolledlist.py`、`tree.py` | 悬浮提示、只读文本窗、滚动列表、树控件 | Swing 等价物（`JToolTip`、`JTextArea`、`JList`、`JTree`） | 对齐（零件，不逐一对齐） |
| `browser.py`、`pathbrowser.py` | 类浏览器、路径浏览器 | 无 | 不做（见第 4 节） |
| `debugger.py`、`debugger_r.py`、`debugobj.py`、`debugobj_r.py`、`stackviewer.py` | 调试器、远程对象树、栈查看器 | 无 | 延后 |
| `config.py`、`config_key.py`、`configdialog.py`、`dynoption.py`、`delegator.py` | 配置读写、键位解析、设置对话框、选项联动、RPC 转发件 | `Settings`（字号、行号、代码上下文、缩进宽度、去尾空格）+ `SettingsDialog` | 部分对齐：A6 只取 `Fonts/Tabs` 一页的编辑器手感四项，主题 / 键位 / 扩展 / 帮助源延后 |
| `macosx.py` | macOS Aqua 菜单特例 | 无 | 不做：Tk/Aqua 专属 |
| `rpc.py`、`run.py`、`redirector.py`、`multicall.py` | 执行模型：子进程 RPC、stdout 重定向、脚本执行、远程调用转发 | 协议 v6 + `HostMain` + `ProcessSession` + `ChunkedStream` | 对齐（v6 流式，ADR-0046；`ChunkedStreamTest` 8 + `FramesTest` 20 + `ProcessSessionTest` 17 + `SessionControllerTest` 34） |
| `runscript.py` | Run / Run Customized 的组装，含 autosave | `SessionController.runScript` | 对齐 |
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

| 项 | 触发条件 |
| --- | --- |
| 补全 / 调用提示 | 下个版本节点起一个 spike：K2 分析 API 能否在脚本会话里给出「当前偏移处的候选符号」。拿不到就继续延后，不硬编词表 |
| 调试器 / 交互式栈树 | 下个版本节点；进之前先出 ADR：协议要加暂停/恢复与检查命令，与 ADR-0023 的原子请求模型正面冲突 |
| 设置对话框（主题、键位、扩展、帮助源） | 主题与键位一起做；A6 已把字体 / 缩进 / 行号 / 去尾空格四项单独做掉 |
| 扩展机制 | 远期；先有稳定的编辑器命令面 |
| Format Paragraph、Toggle Tabs、Ctrl+C 中断 | 按需：有人提再评估，成本都不大，不值得排期 |
| 文件编码（GBK/GB18030/UTF-16 打开与回写） | 有人拿非 UTF-8 文件被拒并抱怨时；需要新 ADR 取代 ADR-0038 的拒绝分支 |

## 维护方式

- 一行对齐 → 判定改成 `对齐`，行尾追加测试名与日期。
- IDLE 升级（或 Kotlin 换线）后重跑枚举，diff 出新增菜单项/虚拟事件，进本表。
- 枚举靠读源码，不靠记忆：`mainmenu.menudefs` 给菜单，`config-keys.def` 给虚拟事件（`<<...>>` 是功能的规范名），模块清单给非菜单能力。这三个来源变了，表就该动。
- 重跑（本机装了 CPython 才有意义，不进 CI）：

  ```
  python tools/idle_inventory.py            # 默认取 sys.base_prefix 下的 idlelib
  python tools/idle_inventory.py <idlelib>  # 或指定一份
  ```

  它打印菜单项、只在键盘上存在的事件、模块清单，并逐项标出台账里有没有提过；有缺行时退出码 1。检查是字面匹配，红了就改台账措辞（用 IDLE 的英文原名），不要把规则放宽。
