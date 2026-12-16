# KTS IDLE v13-02 — 主窗无障碍：名字、标签关联、装饰断链、文本可读

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0056](../../../docs/adr/0056-accessibility-tree.md) 决定 2

## Problem Statement

主窗里除了 `TabHeader` 的关闭按钮，没有任何控件设过 `accessibleName`；编辑器/控制台/REPL 输入/上下文条文本可读但无法按名字定位；查找条字段没有 `labelFor` 也没有名字；`TabHeader` 的 `▲` 会话标记是文本标签会读成「▲」；工具栏按钮来自 Action 名（默认已可用，需用例钉住）。隐藏的查找条也仍留在可访问子树里，测试按树找控件会误命中。

## Solution

只补语义与关联，不改布局、键位、行为：

| 位置 | 改动 |
| --- | --- |
| `TabHeader` | `▲` 会话标记改为 `getAccessibleContext()` 返回 `null` 的装饰（仍可 `isVisible` 切换）；标题标签保持文本即名；关闭按钮沿用 `"关闭 <title>"`（已有）；页头容器可无名 |
| `ScriptEditor` | 编辑器 `textPane`：`accessibleName = "脚本编辑器"`；上下文条 `contextStrip`：`accessibleName = "代码上下文"`；行号栏保持裸 `JComponent`（null context）不入树 |
| `ConsoleView` | 输出 `textPane`：`accessibleName = "控制台输出"`；顶部「控制台」标签保持文本即名 |
| `ReplInput` | 输入 `field`：`accessibleName = "REPL 输入"`；`prompt` 标签 `labelFor = field`（`>` / `...` 文本保留为标签名） |
| `FindBar` | `queryField`：`accessibleName = "查找内容"`，「查找」标签 `labelFor`；`replaceField`：`accessibleName = "替换内容"`，「替换为」标签 `labelFor`；计数标签文本即名；复选框/按钮文本即名 |
| `KtsIdlePanel` | 标签页列表 `accessibleName = "文档标签"`；`busyBar` 进度条 `accessibleName = "启动进度"`；状态栏三个标签（状态、会话、光标位置）文本即名；工具栏按钮名字来自 Action，用例钉住；菜单栏/菜单/菜单项来自文本，用例钉住 |
| 不用改 | `LineNumberGutter`、滚动条箭头按钮（豁免）、标签文本 |

## 不做

- 不给容器起强制名（面板、分隔窗格等可无名）。
- 不改 `JTabbedPane` 的可访问子树实现：自定义页头不在 `AccessibleJTabbedPane` 的子节点里这个事实不修，测试助手沿组件层级找得到标题与关闭按钮。
- 不给标题标签加「标签页：」前缀之类的包装，文本就是名字。

## 用例

`AccessibilityTest`（`app/src/test`，无头构造 `KtsIdlePanel`，用 `AccessibleTree`）：

- 主窗每个交互节点有非空名字（角色集合：按钮、文本、页签、菜单项/复选项、组合框等；排除滚动条与组合框内部件子树）；失败信息列出缺名节点的角色+类名。
- 标签栏：两个标签时页签以标题为名；页头标题标签、`关闭 <title>` 按钮可查；`▲` 与行号栏不在树里（按组件类型清点）。
- 表单/查找：默认查找条隐藏 → 树的文本节点里没有「查找内容」；显示查找（及替换）后两个字段按名可查、标签有 `labelFor` 关系；替换字段的标签关系只在替换行显示后算数（组件始终存在，树按可见性过滤）。
- 文本可读：编辑器 `AccessibleText` 等于脚本内容；运行后控制台 `AccessibleText` 含输出；REPL 输入读回输入内容；上下文条读回块头。
- 菜单与工具栏：工具栏「运行脚本」「检查（只编译）」「停止并重置会话」「发送到 REPL」「重置会话」按角色+名可查；菜单栏六个菜单与「文件 → 打开…」「编辑 → 查找…」「运行 → 重置会话」按名可查。
- 整条 UI 级用例：不调用 `panel.runCurrentScript()`，只在树上找到并触发「运行脚本」，再从树上读「控制台输出」文本断言收到脚本输出。

## Comments

- 已实现：`TabHeader` 的 `▲` 改为匿名对象 `override fun getAccessibleContext(): AccessibleContext? = null`；`ScriptEditor` 的 `textPane`「脚本编辑器」、`contextStrip`「代码上下文」；`ConsoleView` 的 `textPane`「控制台输出」；`ReplInput` 的 `field`「REPL 输入」且 `prompt.labelFor = field`；`FindBar` 的 `queryField`「查找内容」/`replaceField`「替换内容」及两个标签 `labelFor`；`KtsIdlePanel` 的 `tabs`「文档标签」、`busyBar`「启动进度」。
- `AccessibilityTest.kt` 7 条全部通过：交互节点非空名（`interactiveRoles()` 含 PUSH_BUTTON/TOGGLE_BUTTON/CHECK_BOX/RADIO_BUTTON/TEXT/COMBO_BOX/SPIN_BOX/MENU/MENU_ITEM/PAGE_TAB/PAGE_TAB_LIST/LIST/TABLE，`unnamed()` 递归排除 `SCROLL_BAR` 子树）；标签栏与装饰件（行号栏、`▲`、隐藏/显示的查找条、`labelFor`）；四类文本面可读；菜单与工具栏按名可查；`completionList` 与快捷键表有名字；整链路经树 `invoke`「运行脚本」后从「控制台输出」读到 `HELLO FROM TREE`。
- 原票写「页签以标题为名」实测不成立：`AccessibleJTabbedPane` 的子节点只有页，不含自定义 `tabComponent`（`TabHeader`），树里能看到的是 `PAGE_TAB_LIST`「文档标签」、页头标题 `LABEL` 与 `关闭 <title>` `PUSH_BUTTON`；用例按此断言。
- 菜单栏不在未装入窗口的 `panel` 组件子树里，且 `JMenu` 的菜单项不在组件子节点里：实测用 `AccessibleTree(panel.menuBar)` 单独走树（`01` 里已把可访问子节点中的 `Component` 补进树），断言六个菜单与「文件 → 打开…」「编辑 → 查找…」「运行 → 重置会话」。
- JDK 21 没有 `CHECK_BOX_MENU_ITEM`/`RADIO_BUTTON_MENU_ITEM` 这些 `AccessibleRole` 常量，菜单项统一为 `MENU_ITEM`，角色集合相应只保留 `MENU_ITEM`。
- `AccessibleTreeTest` 的失败消息断言用中文角色「按钮」；`settingsDialog` 未涉及（03 覆盖）。
