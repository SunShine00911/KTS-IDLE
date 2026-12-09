# A6: 设置对话框（字号 / 缩进宽度 / 行号 / 去尾空格）

**What to build:** 「视图 → 设置…」一个四项对话框：字号、缩进宽度、显示行号、保存时去除行尾空白。对应台账 `Configure IDLE → Fonts/Tabs`（IDLE `configdialog.py`）。

**Blocked by:** —

**Status:** done（2026-12-09）

## 现象

四项偏好现在散在三个地方：字号在 `Ctrl+=` / `Ctrl+-` / 格式菜单里，行号根本没有开关（A4 补），缩进宽度写死在 `IndentationPolicy` 的常量里，去尾空格是格式菜单的一个勾选项。

它们都改不了、或者只能通过快捷键间接改，且没有一处能一眼看全。

## 决策

- **只做四项**。IDLE 的 Configure 是一个 109 KB 的对话框（字体、主题、键位、扩展、帮助源），我们只取 `Fonts/Tabs` 一页里与「编辑器手感」直接相关的四项。主题与键位留在台账延后项里，不因为开了这个对话框就顺手做——那会把一个下午的工单变成一个月。
- **对话框不是唯一的门**：字号的快捷键、格式菜单里的去尾空格勾选、视图菜单里的行号勾选继续存在，且与对话框双向同步（改一处，另一处立刻反映）。同一份 `Settings`，没有第二个真相。
- **缩进宽度默认 4**，允许 2 / 4 / 8（三档下拉，不给任意数字：`IndentationPolicy` 的括号栈对齐、退格退档、代码上下文的前缀折算都得以它为唯一来源，任意值会让「对齐到配对行」的语义在有 tab 混排时变脆）。口径已定在 ADR-0045。
- **改缩进宽度立即生效**于下一次回车/退格，**不重排已有代码**。重排是格式化命令，这里没有。
- **ADR-0045 取代了 ADR-0017 的宽度部分**：ADR-0017 的「不做括号自动补齐」「缩进规则是纯函数」继续有效，只有「四空格」从常量降级为默认值。ADR-0017 顶部已加指向 0045 的修订行，不重写原文。

## 任务

- [x] `EditorPreferences`（值对象）：`indentWidth`、`lineNumbers`、`trimOnSave`，读写 `Settings`；缺键取默认（4 / true / **true**，见 Comments）。
- [x] `IndentStyle(width)` 值对象（默认 4）：`unit = " ".repeat(width)`。把现在各写一遍的五处收进来——`IndentationPolicy.INDENT_UNIT`、`TabStops.WIDTH`、`LineEdits.indent/dedent`、`ScriptEditor` 的 Tab 与退格、`CaretMotion` 的上一档。`TabStops` 由 `object` 改为按宽度参数化。
- [x] `SettingsDialog.kt`：四项控件 + 确定/取消；字号用 spinner（`TextSize.MIN..MAX`，8–40），缩进宽度三档下拉，两个复选框。
- [x] 双向同步：`TextSize.onChange`、格式菜单勾选、视图菜单勾选都写回同一 `EditorPreferences`；对话框打开时读当前值。
- [x] 台账 `New Indent Width` 行判定由 `补（A6）` 改为 `对齐` 并附测试名。
- [x] `Alt+,`（或平台惯用的 `Ctrl+,`）绑定 + 视图菜单入口；快捷键表自动收录（走 `menuShortcuts`，无需另加）。

## 验收

- [x] `EditorPreferencesTest`：缺键默认值；写入后读回；存储里出现 3（手改注册表或旧版本写入）时读回 4；`trimOnSave` 与格式菜单共享同一键；另加「写入非 3/2/8 时落盘的是 4」。
- [x] `IndentationPolicyTest`：既有 18 条不改断言仍绿（默认 `IndentStyle` 即 4）；新增 4 条覆盖宽度 2 与 8。
- [x] `TabStopsTest`（新文件 7 条）：宽度 2 时一个 tab 前进 2 列、宽度 8 时前进 8 列；`CaretMotion` 的退格档位跟着变。
- [x] `KtsIdlePanelTest` 6 条：对话框读到当前值；改字号后编辑器与终端立即变；改缩进宽度后回车缩进 2 格、新标签也是 2；取消不写盘；去尾空格同一键。
- [x] `--acceptance` 第 14 步：桩掉对话框答案 → 改缩进宽度 → 回车得两个空格 → 从面板自己的 store 读回 2 / 去尾空格关。
- [x] `SettingsFormTest`（新文件 6 条）：控件 ↔ 值往返、三档标签、每档映射回宽度、非法值显示为 4、字号越界被夹、复选框初值。

## 不做

- 不做主题、键位集、扩展开关、帮助源（台账延后项；各有前置条件）。
- 不做「任意缩进宽度」（见决策）。
- 不做「应用后重排已有代码」。
- 不引入新的配置存储：仍是 `Settings`（`Preferences` + 内存兜底），键名沿用 `run/args/` 那套斜杠命名空间的风格。

## Comments

### 与工单原文的四处出入

1. **`trimOnSave` 的默认是 `true`，不是工单写的 `false`。** 工单那句「缺键取默认（4 / true / false）」与 spec v2「保存时按开关去除行尾空白（默认开，可关）」和既有行为（`internal var trimOnSave = true`）都冲突。改默认值会静默改变所有人的保存结果，而工单没有给理由——按 spec v2 取 true，并把这条写在这里，而不是让它在代码里无声地分叉。
2. **没有「应用」按钮，只有 确定 / 取消。** 这个对话框没有实时预览：四项都是关闭后才生效，于是「应用」要么什么都不显，要么与「确定」做完全一样的事，只是不关窗。一个点了不见动静的按钮比没有更坏。
3. **字号区间用 `TextSize.MIN..MAX`（8–40），不是工单的 8–32。** 工单括号里写的是「同 `TextSize` 的区间」，而 `TextSize.MAX` 早已是 40；引用常量而不是再抄一遍数字，对话框就不会和缩放快捷键各说各话。
4. **ADR-0045 的最后一条 consequence（`CodeContext` 前缀折算同源）在这里不适用。** A2 的代码上下文条按**花括号深度**缩进（`Header.depth`），不按列宽折算前缀，所以没有那个数字要同源。没有为了对齐一句话去改一段本来正确的代码。

### 两处实现上的取舍

- **`indentForCloser` 没有收 `IndentStyle`。** 它返回的是「打开该块那一行的前导空白」原样字符串，宽度从不进入算术；给它加一个用不到的参数只是为了签名整齐，detekt 的 `UnusedParameter` 先一步指出了这点。相应的 ADR-0045「五处」清单是「算术」的五处，不含它。
- **tab 的**渲染**列宽没跟着变**（算术跟了）。`TabStops.width`、回车、退格、选区缩进都已同源；`JTextPane` 里 tab 画多宽仍由 Swing 默认段落属性决定。要改得给文档打 `TabSet` 段落属性，而 `setParagraphAttributes` 会进撤销栈、空文档上设置等于没设（插入后还得重打一遍）。我们的 Tab 键只插空格，只有外部带 tab 的文件看得出来。这条差额已写进 ADR-0045 的 Consequences，不留作暗账。

### 顺带改到的地方（都因为这一工单才成立）

- `IdleFrame(session, settings: Settings = PrefsSettings)`：字号与 `EditorPreferences` 从此共用**一个** store。此前是两处各传一次 `PrefsSettings`，加第三个值时就会有人漏掉一处；`--acceptance` 也因此能把自己的 `MemorySettings` 递进去，不再有「截图模式写用户注册表」的旁路。
- `Acceptance.runSteps` 的参数从六个收成五个（`StepRun(options, settings)`）：detekt 的 `LongParameterList` 已经在叫。

