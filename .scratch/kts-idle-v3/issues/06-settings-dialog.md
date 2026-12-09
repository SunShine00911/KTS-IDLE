# A6: 设置对话框（字号 / 缩进宽度 / 行号 / 去尾空格）

**What to build:** 「视图 → 设置…」一个四项对话框：字号、缩进宽度、显示行号、保存时去除行尾空白。对应台账 `Configure IDLE → Fonts/Tabs`（IDLE `configdialog.py`）。

**Blocked by:** —

**Status:** ready-for-agent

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

- [ ] `EditorPreferences`（值对象）：`indentWidth`、`lineNumbers`、`trimOnSave`，读写 `Settings`；缺键取默认（4 / true / false）。
- [ ] `IndentStyle(width)` 值对象（默认 4）：`unit = " ".repeat(width)`。把现在各写一遍的五处收进来——`IndentationPolicy.INDENT_UNIT`、`TabStops.WIDTH`、`LineEdits.indent/dedent`、`ScriptEditor` 的 Tab 与退格、`CaretMotion` 的上一档。`TabStops` 由 `object` 改为按宽度参数化。
- [ ] `SettingsDialog.kt`：四项控件 + 应用/取消；字号用 spinner（同 `TextSize` 的 8–32 区间），缩进宽度三档下拉，两个复选框。
- [ ] 双向同步：`TextSize.onChange`、格式菜单勾选、视图菜单勾选都写回同一 `EditorPreferences`；对话框打开时读当前值。
- [ ] `CodeContext`（A2）的前缀折算改读同一个 `IndentStyle`（A2 先合时按默认 4 写，A6 合入时接线）。
- [ ] 台账 `New Indent Width` 行判定由 `补（A6）` 改为 `对齐` 并附测试名。
- [ ] `Alt+,`（或平台惯用的 `Ctrl+,`）绑定 + 视图菜单入口；快捷键表自动收录。

## 验收

- [ ] `EditorPreferencesTest` ≥6 条：缺键默认值；写入后读回；存储里出现 3（手改注册表或旧版本写入）时读回 4；`trimOnSave` 与既有格式菜单勾选共享同一键。
- [ ] `IndentationPolicyTest`：既有 18 条不改断言仍绿（默认 `IndentStyle` 即 4）；新增 2 条把宽度设为 2 时回车与退格的表现。
- [ ] `TabStopsTest`：宽度 2 时一个 tab 前进 2 列、宽度 8 时前进 8 列；`CaretMotion` 的退格档位跟着变。
- [ ] `KtsIdlePanelTest` ≥3 条：对话框改字号后编辑器立即变；改缩进宽度后回车缩进 2 格；取消不写盘（重开仍是旧值）。
- [ ] `--acceptance` 加一步：打开设置、改一项、关闭、断言落盘。

## 不做

- 不做主题、键位集、扩展开关、帮助源（台账延后项；各有前置条件）。
- 不做「任意缩进宽度」（见决策）。
- 不做「应用后重排已有代码」。
- 不引入新的配置存储：仍是 `Settings`（`Preferences` + 内存兜底），键名沿用 `run/args/` 那套斜杠命名空间的风格。
