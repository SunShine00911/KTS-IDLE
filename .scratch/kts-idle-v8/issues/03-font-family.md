# 03: 字体面：只列等宽字体

**Status:** ready-for-agent（2026-12-12）
**来源:** 台账复核第 5 条；IDLE `config-main.def:62-64`、`configdialog.FontPage`
**Blocked by:** 无（与 ADR-0043 同源扩展，不另立 ADR——范围限定等宽，不动列宽语义）

## 要什么

设置对话框（Ctrl+,）加「字体」下拉，**只列等宽族**；选择落盘，并与 ADR-0043 的字号一样作用于所有「随字号」的文本面：编辑器、控制台、底栏、行号槽、代码上下文条。

- 候选来源：`GraphicsEnvironment.getAvailableFontFamilyNames()` 里筛等宽——同一族用 `FontMetrics` 比较 `'i'` 与 `'W'` 的宽度，相等才算（逻辑字体 `Monospaced` 始终在列表里，作为兜底）。
- 默认值：`Font.MONOSPACED`（现状），保证老用户打开看到的就是今天的样子。
- 唯一来源：仿 ADR-0043 的 `TextSize`，新增一个同寿命的「字面」值（`TextFace` 或让 `TextSize` 同时带 family，实现二选一由实现者定），所有 `Font.MONOSPACED` 硬编码从这里读。
- `CallTipView` / `CompletionView` 的固定字号不动：它们是瞬态控件，跟正文换family会挤坏布局；这条写在代码注释里。
- 落盘键与 A6 的其它项同族；读回时若该族已卸载，退回 `Font.MONOSPACED` 而不是崩。

## 不做

- **比例字体**：选到它会打破 tab stop、代码上下文前缀折算、行号槽对齐的等宽假设；要支持得先出 ADR 重做列宽语义。
- **粗体**：台账单列 `延后（按需）`，本单不碰。

## 用例

- `TextSizeTest`（或新套件）：默认是 `Monospaced`；设置后所有监听者收到同一个族；未知/已卸载的族读回退默认。
- `SettingsFormTest`：下拉里只有等宽族（用测试注入的固定族列表，不依赖本机装了哪些字体）；选中后落盘；对话框重开显示上次的选择。
- `PanelViewTest`：改字体后编辑器、控制台、底栏三处 `font.family` 一致。
