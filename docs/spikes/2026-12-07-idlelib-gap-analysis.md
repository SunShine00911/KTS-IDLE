# IDLE 源码对照：第二轮功能缺口

**日期**：2026-12-07
**对象**：`%LOCALAPPDATA%\Programs\Python\Python315\Lib\idlelib`（Python 3.15 开发版）
**上一轮**：2026-12-03 读 `pyshell.py` / `runscript.py` / `run.py` / `outwin.py`，结论落在 ADR-0023（执行拓扑）与 v2 覆盖矩阵。
**这一轮读的**：`editor.py`、`mainmenu.py`、`iomenu.py`、`undo.py`、`pyparse.py`、`format.py`、`parenmatch.py`、`autoexpand.py`、`searchengine.py` / `searchbase.py` / `replace.py`、`squeezer.py`、`codecontext.py`、`colorizer.py`、`sidebar.py`、`zoomheight.py`、`help.py`、`textview.py`、`query.py`（CustomRun）、`config-*.def`。**没读**：`debugger*.py` / `stackviewer.py` / `tree.py` / `browser.py` / `grep.py` / `configdialog.py`——它们在 v2 里已是明确不跟项，读了也不能改结论。

**方法**：只认两种证据——IDLE 里的具体行，和我们这边实测/读到的具体行。凡是"应该没问题"的地方不写。

**落地状态（2026-12-07 同一天）**：A1、A2、A3、B1、B2 已按 ADR-0038 与工单 32–36 实现并合入验证（471 条用例 0 失败、detekt 干净、`./gradlew build` 通过）；C 批、D 批与 cwd 仍未做，见文末待拍板。


---

## 结论

缺口分四类，性质完全不同：

| 类 | 条数 | 性质 | 建议 |
| --- | --- | --- | --- |
| **A 数据安全** | 3 | 不是缺功能，是会毁用户文件 | 0.1.x 之前必须修 |
| **B 编辑手感** | 6 | 天天撞、每条都是编辑器层几十行 | 下一批工单 |
| **C 查找与文件工作流** | 3 | 便宜的补齐 | 可并入 B 批 |
| **D 输出与会话** | 2 | 一条要改 ADR，一条中等成本 | 分开决策 |

另有一条**要推翻的既有结论**：README 已知问题 4 与 ADR-0024 那句"JVM 无 chdir 所以不承诺 cwd"，理由不成立（见最后一节）。

---

## A. 数据安全（建议最高优先）

### A1. 非 UTF-8 文件被静默改写成乱码

- **现象**：打开一个 GBK 编码的 `.kts`（Windows 上从旧编辑器、从判题系统下载的脚本很常见），中文注释在编辑器里是一串 `�`；Ctrl+S 之后原文件**永久损坏**。
- **我们的实现**：`ScriptFiles.read` = `file.readText(StandardCharsets.UTF_8)`（`app/.../ScriptFiles.kt:25`）。`readText` 内部是 `readBytes().toString(UTF_8)`，解码器用 `REPLACE` 策略，坏字节变成 U+FFFD，**不抛异常**。
- **实测**（JDK 21，`// 中文注释` 的 GBK 字节）：11 字节 → 解出 6 个 U+FFFD → 再按 UTF-8 编码变 23 字节，`Arrays.equals` 为 false。原文不可恢复。
- **IDLE 怎么做**：`idlelib/iomenu.py:126-176`。先 `tokenize.open()` 按 PEP 263 探测；`UnicodeDecodeError` / `SyntaxError` 时弹 `askstring("Specify file encoding")`，**明确告知"IDLE will convert it to UTF-8"**；转换过的文件 `set_saved(False)`，即"磁盘上还没被改写"。
- **建议**：我们不必学它的"问编码再转"，但**必须拒绝**。三条路，选一：
  1. 解码失败 → 弹窗"这个文件不是 UTF-8（疑似 GBK/GB18030），本版只支持 UTF-8"，不打开；
  2. 解码失败 → 用 GB18030 打开并以 UTF-8 另存（等于静默转码，不推荐）；
  3. 解码失败 → 只读打开 + 顶部横幅。
  推荐 1；顺带把 U+FEFF（BOM）在打开时剥掉——现在它会变成一个看不见的字符躺在第 1 行第 1 列。

> 与规格冲突，须显式说明：spec「Out of Scope」写着"编码选择"不做。这里要区分的不是"选择编码"这个功能，而是"解码失败不能静默损坏"。前者可以不做，后者不做就是缺陷。

### A2. 编辑一次就把文件变成混合换行

- **现象**：一个 LF 文件（Git 里 checkout 的、从 Linux/判题机拿来的）在 Windows 上编辑，回车一次再保存，文件里既有 CRLF 也有 LF。
- **根因两层**：
  1. `ScriptFiles.read` 不做归一，`\r\n` 原样进字符串；实测 Swing 文档模型也原样保留（`JTextPane.setText("a\r\nb")` 读回来仍是 `<CR><LF>`）——**读没问题**。
  2. 但回车插入的是裸 `\n`：`ScriptEditor.kt:539` `replaceSelection("\n$indent")`。于是新行 LF、旧行 CRLF。
- **后果**：Kotlin 编译器不管；`git diff` 会把整个文件标成改动；别的编辑器打开会提示混行。
- **IDLE 怎么做**：`iomenu.py:126-176` 记住 `eol_convention`（`f.newlines`）；混合时**加载即警告**"Mixed newlines detected. The file will be changed on save."；`fixnewlines()`（`iomenu.py:283-297`）在写盘前 `text.replace("\n", self.eol_convention)`，顺便补末尾换行（`text.get("end-2c") != '\n'` 就补一个）。
- **建议**：`EditorTab` 存 `Eol`（LF / CRLF / 混合→LF），打开时从首行检测；回车按该值插入 `"\r\n"` 或 `"\n"`；保存前统一转换并补末尾换行。**只改保存路径也能修 80%**（编辑器里仍是 LF，写盘时转成 CRLF），而且不动文档模型——功耗最低的版本。

### A3. 文件被外部删除后，界面上什么也没发生

- **现象**：另一个窗口 `git checkout` 或删掉了正在编辑的文件，切回来没有任何提示；再按 Ctrl+S，文件被**静默重建**（`writeAtomically` 会新建）。
- **我们的实现**：`KtsIdlePanel.kt:634` `val now = ScriptFiles.stamp(file) ?: return`——`stamp` 在 `IOException` 时返回 `null`，这里直接 `return`，连分支都没有。
- **IDLE 怎么做**：`editor.py:1147-1166` `deleted_file_event`，三选一对话框 **Close / Save As / Ignore**，并且先把 `mtime` 置空，避免对话框里再触发一次 FocusIn 递归弹窗。
- **建议**：`stamp == null` 且 `lastKnown != null` → 提示"文件已不存在"，给"关闭 / 另存为 / 保留（下次保存重建）"。

---

## B. 编辑手感

这六条都在 `app/.../editor/` 一层，改动量以十行计，但每天都会撞。

### B1. 缩进只认 `{`，闭括号与续行全部错位

- **现状**：`IndentationPolicy.indentAfterNewline` 只做两件事——复制当前行缩进；若上一非空字符是代码区 `{` 则加一级（`IndentationPolicy.kt:19-27`）。于是：
  - 回车后输入 `}`，这个 `}` 停在上一个块内部缩进上，不是块的起点；
  - 多行参数列表 `foo(\n a,\n b\n)` 里，第二行起都从行首开始；
  - `else` / `catch` / `finally` 前一行是按 `}` 结尾的，也不回退。
- **IDLE 怎么做**：`editor.py:1429-1541` 交给 `pyparse` 分类续行：`C_BRACKET` 时按 `compute_bracket_indent()` 对齐到最后一个未闭合括号后的第一个元素（`pyparse.py:463`）；`C_BACKSLASH` 按赋值号右侧对齐；新语句用 `get_base_indent_string()`；`is_block_opener()` 再缩进一级，`is_block_closer()` 回退一级（`pyparse.py:573-581`）；另外 `_closere`（`return/break/continue/raise/pass`）后面强制回退（`pyparse.py:86-96`）。
- **Kotlin 版更简单**：花括号语言不需要猜，`KotlinSyntax.tokenize` 已经能排除字符串与注释里的括号——按"从头到光标的代码区 `{`/`}` 净差"算深度即可，比 pyparse 那套状态机短。
- **建议**：一次做三件：①光标行首个非空白是 `}` 时回退一级（并在打 `}` 时让当前行对齐）；②按括号深度算缩进，不再只看"上一字符是不是 `{`"；③`else`/`catch`/`finally`/`when` 分支这些以关键字开头的行，按上一个 `}` 的位置对齐。

### B2. 撤销粒度是单字符（已实测）

- **实测**（JDK 21，`JTextPane` + `UndoManager`，模拟三次 `replaceSelection` 输入 `a`/`b`/`c`）：一次 `undo()` 之后文本是 `ba`——**一次撤销只掉一个字符**。
- **IDLE 怎么做**：`undo.py:192-206` `Command.merge`，连续单字符插入在"同一类"（字母数字 / 换行 / 其他）且首尾相接时合并成一条，于是一次 Ctrl+Z 撤销一个词、一次换行。
- **建议**：包一层 `UndoableEdit` 合并器（同类的连续插入合并，遇到光标移动/其它编辑就断开）。这条是"手感"里性价比最高的——现在写一行 `println("hello")` 想撤销得按 8 次。

### B3. Home 键不智能

- **现状**：`ScriptEditor.bindKeys()`（`ScriptEditor.kt:532-560`）没有绑 Home，走 Swing 默认 = 跳到行首（缩进之前）。缩进两级再按 Home，光标落在缩进左边，接着打字会把缩进顶开。
- **IDLE 怎么做**：`editor.py:341-382` `home_callback`，在"首个非空白字符"与"第 0 列"之间**切换**（已经在缩进处再按一次才到行首），带 Shift 时保持选区锚点。

### B4. 退格不按缩进级删

- **现状**：Tab 插入了 4 个空格，退格删 1 个，剩下 3 个空格，只能连按 4 次或 Shift+Tab。
- **IDLE 怎么做**：`editor.py:1351-1393` `smart_backspace_event`，退格落到"上一个缩进档位"（必要时**补**空格，因为可能跨过的是一个 tab 字符）。

### B5. 没有括号匹配高亮

- **IDLE**：`parenmatch.py`，三种样式（opener / parens / expression，默认 expression——整段高亮），`flash-delay=500ms`，不匹配响铃。`hyperparser` 保证只在代码区判括号，字符串里的 `)` 不算。
- **我们**：完全没有。`KotlinSyntax` 已有"这个位置是否在字面量/注释里"的判断，缺的只是"从光标向前找配对括号 + 加一个 HighlightPainter"。

### B6. 没有"展开词"（Alt+/）

- **IDLE**：`autoexpand.py:27-72`，整文件 60 行。取光标前的词前缀，在缓冲区里找同前缀的词（先向前、再向后），每次按 Alt+/ 换下一个候选，绕一圈响铃。
- **定位**：这不是补全——不查类型、不弹窗、不打断输入，只是"把你自己刚写过的词再吐出来一次"。v2 明确不跟补全（Out of Scope），但这一条在边界**之内**，是长脚本里最便宜的止痛药。

---

## C. 查找与文件工作流

### C1. 不能"查找选中的文本"

- **IDLE**：`<<find-selection>>` 绑 `Ctrl+F3`（`config.py:674`），把选中的词直接塞进查找框并搜下一处。
- **我们**：`FindBar` 只有 查找 / 下一个 / 全部选中 / 关闭 + 区分大小写 / 整词（`FindBar.kt:41-53`），要看别处的同名符号只能复制到查找框。改动量：一个菜单项 + 一次 `editor.selectedText()`。

### C2. 正则查找——**记录为有意的差异，不是缺口**

`Search.kt` 注释里已经写死理由："the field is a search box, not a query language, and a user typing `(` should not get a syntax error"。IDLE 的 regex 也是**默认关闭**的选项（`searchbase.py:173-181`）。保持现状，只在文档里说明，避免下一轮又被当成缺口讨论。

### C3. Recent Files 只增不减

- **IDLE**：`editor.py:966-975`，更新列表时逐个 `os.path.exists` 剔除死路径，顺带限制 20 条。
- **我们**：`RecentFiles.remember/forget` 只按"打开/保存"调（`RecentFiles.kt:26-36`），从没剔过不存在的文件。删掉的脚本会一直躺在菜单里，点开才报错。

### C4. 帮助菜单缺两块：关于、离线

- **IDLE**：`帮助 → About IDLE`（版本、64 位、Python 版本、许可）/ `IDLE Doc`（**离线手册**，`help.py` 把随包 `help.html` 65 KB 渲染进 Tk 窗口）/ `Python Docs`。
- **我们**：`帮助` 只有"快捷键…"和"Kotlin 文档"（`KtsIdlePanel.kt:1252-1255`），后者要浏览器 + 联网。对一个"解压即用、离线也能跑"的产品，**离线帮助**比在线文档更贴题：至少把 `README` 的"能做什么 / 已知问题 / 快捷键"做成一个内置窗口。
- **关于**：0.1.x 会收到"我装的是哪版"的问题，一个显示产品版本 + Kotlin 版本 + 许可的框，排障成本最低。

---

## D. 输出与会话

### D1. 长输出只有一刀杀，没有折叠

- **现象**：`for (i in 1..5000) println(i)`——5000 行全铺在控制台，滚动条失效；真到 64 MB 就杀会话、输出全丢（README 已知问题 3）。
- **IDLE**：`squeezer.py`。单个输出块超过 **50 行且 50 字符**（`config-main.def:70-71` `auto-squeeze-min-lines= 50`）自动折成一行按钮"Squeezed text (5000 lines)."；双击展开、中键复制、右键开独立窗口查看；stderr 与 traceback 同样处理；另可手动折叠当前输出（`squeeze_current_text`，`squeezer.py:290`）。
- **我们为什么能做**：输出本来就是**整块回传**的，折叠不需要流式。落点是 `ConsoleView` 渲染一个运行块时按行数阈值决定"插入全文"还是"插入一行占位 + 点击展开"。这与 ADR-0037"流式留到 major"不冲突：折的是已经到手的整块。
- **价值**：把"输出太多"从**灾难**降级为**可翻页**，与已知问题 3 是同一个用户痛点。

### D2. 重启没有横幅

- **IDLE**：每次重启往控制台写一条 `====== RESTART: demo.kts ======`（`pyshell.py:405-415`），Shell 菜单"View Last Restart"可跳回去（`pyshell.py:1414`）。
- **我们**：状态栏一句话（"正在重启执行进程…"）加会话横幅，控制台里不留痕。而重启会**丢变量**（GLOSSARY 里"停止"词条强调过），控制台里留一条带时间的横幅，事后翻记录会清楚"这条之前的变量为什么没了"。

---

## 要推翻的一条既有结论：cwd 是能设的

README 已知问题 4 与 ADR-0024 原先的口径是："JVM 没有 `chdir`，所以不承诺 cwd，用 `__FILE__` 拼绝对路径。"

**这条理由不成立。** 执行进程是**我们自己 spawn 的**（ADR-0023），`ProcessBuilder.directory(dir)` 直接决定子进程的初始工作目录——不需要 JVM 提供 `chdir`，也不是 ADR-0024 担心的 `System.setProperty("user.dir")` 那种假装。IDLE 干的就是这件事：`runscript.py:172-183` 在跑之前 `_os.chdir(dirname)` 并把脚本目录插到 `sys.path`。

> 2026-12-07 已按"先只改文档"处理：ADR-0024 那一条改成三条真实约束（见下），README 已知问题 4 补了一句"这是实现选择不是 JVM 限制，下一版处理"。**代码未动**，`ProcessSession.connect()` 仍然没有 `.directory(...)`。

**我们的现状**：`ProcessSession.connect()` 的 `ProcessBuilder(...)`（`ProcessSession.kt:488-497`）没有 `.directory(...)`，子进程继承启动器目录——所以 README 那句"`File("in.txt")` 找到的是启动器目录"是**当前实现的结果**，不是 JVM 的限制。

**要一起定的三件事**（都会影响 ADR-0024 的"运行上下文"）：
1. cwd 与 `__FILE__`/`args` 同级，必须在 **spawn 时**给定——所以它天然属于 `RunContext`，而不是请求；
2. **无名文档**的 `runPath` 是 `~/.kts-idle/temp.kts`（ADR-0032），照搬"脚本目录"会把 cwd 变成 `~/.kts-idle`——要么保持启动目录，要么明说无名文档的 cwd 是 home；
3. **classpath 必须绝对化**。启动器是 `-cp "%APP_HOME%\lib\*"`（绝对，安全），但 `:app:run` / 测试里 `System.getProperty("java.class.path")` 可能拿到相对路径或**通配符** `lib/*`——通配符由子 JVM 相对**它的** cwd 展开，改了 cwd 就会找不到 jar。改之前先把这个字符串展开成绝对路径列表。

按项目规矩，这条要新 ADR（supersede ADR-0024 最后一条），不是直接改代码。

---

## 明确不跟（与 v2 出界项对齐，避免下一轮重复讨论）

| IDLE 能力 | 位置 | 为什么不跟 |
| --- | --- | --- |
| 调试器 / 断点 / Stack Viewer / Auto-open | `debugger*.py`、`stackviewer.py`、`mainmenu.py:83-88` | 完整工程；要做应基于 JDI |
| 补全弹窗 / Calltip / Show Completions | `autocomplete*.py`、`calltip*.py` | 与本轮"日常手感"不同轴，单独立项；`展开词`（B6）在边界内 |
| Find in Files / grep | `grep.py` | 没有目录/工程模型 |
| Module Browser / Path Browser / Open Module | `browser.py`、`tree.py` | Python 的 import 语义，Kotlin 脚本没有对应物 |
| Configure IDLE（主题/字体/键位对话框） | `configdialog.py`（109 KB） | 只做 Ctrl+滚轮缩放的结论不变 |
| 每文件一个窗口 + Windows 菜单 | `window.py`、ADR-0025 | 多窗口会立刻逼出"会话归属"问题 |
| Print Window / Turtle Demo | `iomenu.py:330`、`mainmenu.py:107` | 平台相关 / 无关 |
| 交互式 `input()` 代理、Ctrl+C 不杀进程、流式输出 | `run.py`、`pyshell.py:556` | 已在 ADR-0036/0037 归入下一个 major |

## 反过来：我们已经比 IDLE 强的地方（别在这一轮改坏）

- **诊断**：结构化 `ScriptDiagnostic` + 点击跳转 + 编辑器区间高亮；IDLE 只是把 traceback 文本着色。
- **多标签**：每标签独立撤销/光标/脏标记/运行参数/标准输入；IDLE 每文件一个窗口。
- **文件安全**：原子保存（临时文件 + rename）、外部修改三选一、单实例转交、Recent Files 10 条。
- **运行上下文**：`__FILE__`/`args`/`stdin` 跟着文档走（ADR-0024/0030/0037），IDLE 的 `sys.argv` 是窗口级状态。

---

## 待拍板

1. **A 批（3 条）是否单独出一个补丁版本**（0.1.0-alpha.2 → 修数据安全），还是与 B 批合并成 0.1.1？
2. **A1 的处置**：拒绝打开 / GB18030 转码 / 只读打开——推荐"拒绝打开"。
3. **cwd**：认不认"能设"这个事实？认的话要写 ADR 并撤掉 README 已知问题 4。
4. **B 批范围**：全 6 条，还是先做 B1（缩进）+ B2（撤销）这两条最常撞的？
5. **D1 输出折叠**：现在做（改 `ConsoleView` 渲染，不动协议），还是等 major 的流式一起做？

---

## 落实（2026-12-07 晚）

上面「待拍板」的五个问题当天都有结论，报告留作当时的记录，这里只记结果：

| 项 | 结论 | 工单 / ADR |
|---|---|---|
| A1 编码 | 拒绝打开（不是转码） | 32 / ADR-0038 |
| A2 行尾 | 按文件原样保留，保存补末尾换行 | 33 / ADR-0038 |
| A3 外部删除 | 关闭 / 另存 / 保留 三选一 | 34 |
| B1 缩进 | 括号栈 + 闭括号归位 | 35 |
| B2 撤销 | 按字符类合并连续键入 | 36 |
| B3 Home | 首个非空白列与行首之间切换 | 42 / ADR-0040 |
| B4 退格 | 退一个缩进档，一次一步撤销 | 43 / ADR-0040 |
| B5 括号配对 | 只涂配对两端，不响铃 | 44 / ADR-0040 |
| B6 展开词 | `Alt+/`，只回收缓冲区里已有的词 | 45 / ADR-0040 |
| C1 查找选区 | `Ctrl+F3` | 39 |
| C2 Recent | 刷新菜单时剔除死条目 | 40 |
| C3 关于/帮助 | 离线使用说明 + 关于框 | 41 / ADR-0036 |
| D2 重启横幅 | 换进程留一行带时间的横幅 | 38 / ADR-0039 |
| 状态栏假进度 | 加 `NotStarted`，4 秒说明只在真启动时出现 | 37 / ADR-0039 |
| D1 输出折叠 | **未做**，等流式输出一起 | — |
| cwd | 只改文档，不动代码（`ProcessBuilder.directory` 能设，但排到下一批） | ADR-0024 修订 |

版本随之升到 `0.1.0-alpha.2`（`docs/releases/0.1.0-alpha.2.md`），全量 546 条用例 0 失败。
