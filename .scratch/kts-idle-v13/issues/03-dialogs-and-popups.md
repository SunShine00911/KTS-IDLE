# KTS IDLE v13-03 — 对话框与弹窗无障碍：表单补名与标签关联

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0056](../../../docs/adr/0056-accessibility-tree.md) 决定 2

## Problem Statement

`SettingsForm` 的三个标签是独立 `JLabel`，「运行参数与标准输入」对话框的字段与说明没有名字也没有 `labelFor`，`FindInFilesWindow` 的目录/通配/查询字段无名且标签不关联，帮助窗的 `JEditorPane`、补全弹窗的 `JList` 没有名字；快捷键表 `JTable` 无名。`JDialog`/`JWindow` 在无头环境构造会抛 `HeadlessException`，现有快档测试不碰它们，因此这些界面没有任何断言语义。

## Solution

**对话框按钮与标题**：`JOptionPane` 的选项按钮（确定/取消/搜索等）自带文本即名，不动。

| 位置 | 改动 | 验证方式 |
| --- | --- | --- |
| `SettingsForm` | 字体/字号/缩进宽度三个标签 `labelFor` 对应控件；`fontFamilyCombo` 名「字体」、`fontSizeSpinner` 名「字号」（连带其内部编辑器 `textField` 也设名）、`indentWidthCombo` 名「缩进宽度」；复选框文本即名；提示标签文本保留 | `SettingsFormTest` 直接构造（无头），用 `AccessibleTree` 断言 |
| `ScriptDialogs.askRunInputs` | 把参数输入、计数、stdin 输入区、说明从函数里拆成 `RunInputsForm`（`JPanel`，无头可构造，与 `SettingsForm` 同型）：参数字段名「运行参数」并配可见标签 `labelFor`、stdin 区名「标准输入」并配标签 `labelFor`；计数/说明标签文本保留；`askRunInputs` 只用它组 `JOptionPane` | 新建 `RunInputsFormTest`（无头） |
| `FindInFilesWindow` | 把控件组装与查询逻辑拆成无头可构造的 `FindInFilesPanel`（`JPanel`）：目录/文件名/查询字段设名并 `labelFor`（目录：`directoryField` 名「目录」；`globField` 名「文件名」；`queryField` 名「查询」）；结果 `JList` 名「搜索结果」；状态标签文本即名；复选框/按钮文本即名。窗口只负责模态、搜索线程与关闭，布局与字段在 panel 上 | 新建 `FindInFilesPanelTest`（无头）：名字、`labelFor`、结果列表名 |
| `HelpWindow` | `JEditorPane` 名「使用说明」 | 无头不可构造，靠代码评审；不新开显示依赖用例 |
| `CompletionView`（`SwingCompletionView`） | `JList` 名「补全候选」；把列表构造抽成可无头调用的 `completionList(model)` 工厂供 `AccessibleTree` 断言 | 在 `AccessibilityTest` 或视图用例里直接调工厂并断言角色 LIST、名「补全候选」 |
| `CallTipView` | `JLabel` 文本（签名）就是名字，保持；不另盖常量名 | 代码评审 |
| `Shortcuts` 快捷键表 | `JTable` 名「快捷键」；列名来自表模型 | 现有 `MenuBarTest`/`Shortcuts` 相关用例补一条树断言（JTable 无头可构造） |
| `KtsIdlePanel` 关于/确认等 `JOptionPane` | 文本消息与选项按钮由 Swing 以文本作名，不改 | `AccessibilityTest` 抽查不涉及显示模态框 |

不新增任何模态框的自动显示测试：`JDialog`/`JWindow` 依赖显示会话，保留给打包后的 `--acceptance` 人工/冒烟路径。

## 不做

- 不改 `FindInFilesWindow` 的搜索/取消/线程语义，只搬控件组装。
- 不给 `JOptionPane` 的消息标签另设无障碍名（文本就是名）。
- 不测真实 `JDialog`/`JWindow` 的可见性（无头约束）。

## 用例

- `RunInputsFormTest`：字段名与 `labelFor`；输入内容经 `current()`（或字段读取）往返；计数标签仍随参数变化（沿用现有逻辑）。
- `FindInFilesPanelTest`：三个字段名与 `labelFor`（目录/文件名/查询）；结果列表名「搜索结果」；启动/取消回调仍经按钮与 Enter 触发（保留现有 `FindInFilesWindow` 相关行为不变，若现有测试只测请求种子，不新增强依赖）。
- `SettingsFormTest` 增补：三个标签的 `labelFor` 指向对应控件；组合框/微调框/内部编辑框名字非空。
- `AccessibilityTest` 增补：`completionList` 的角色与名；快捷键表角色 `TABLE` 名「快捷键」。
- `:app:fastTest` 全绿，detekt 零报告；`FindInFilesWindow` 仍能被 `PanelFindTest` 的注入接缝装配（编译通过）。

## Comments

- 已实现：`SettingsForm` 三个标签 `labelFor`、`fontFamilyCombo`「字体」、`fontSizeSpinner`「字号」且内部 `JSpinner.DefaultEditor` 的 `textField` 也设名、`indentWidthCombo`「缩进宽度」；`RunInputsForm.kt`（新建）承载参数输入「运行参数」、stdin「标准输入」、标签 `labelFor` 与实时参数计数，`ScriptDialogs.askRunInputs` 改为用它组 `JOptionPane`；`FindInFilesPanel.kt`（新建）从 `FindInFilesWindow` 拆出全部控件与搜索线程逻辑，四个字段名与三个标签 `labelFor`（`results` `JList`「搜索结果」），`FindInFilesWindow` 只留 `JDialog` 外壳与 Esc 绑定；`HelpWindow` 的 `JEditorPane`「使用说明」；`CompletionView` 抽出 `internal fun completionList(model): JList<String>`「补全候选」；`Shortcuts.shortcutTable` 设「快捷键」。
- 用例：`SettingsFormTest` +1 条（总 10 条）、`RunInputsFormTest` 2 条、`FindInFilesPanelTest` 1 条、`AccessibilityTest` 中 `completionList` 与快捷键表断言；`:app:fastTest` 全绿，detekt 零报告；`FindInFilesWindow` 仍在 `PanelFindTest` 注入接缝下编译通过。
- 编译注意：`-Werror` 下 `FindInFilesPanelTest` 的 `(it.component as JLabel)` 被判冗余 cast、`SettingsFormTest` 的 `?: Unit` 被判无用 Elvis，分别改为名字断言（`it.name == " "`）与在 EDT 上跑断言的 helper 写法。
- `HelpWindow` 仍无头不可构造，靠代码评审；`FindInFilesPanelTest` 末尾 `onEdt { panel.close() }` 收拾线程。
