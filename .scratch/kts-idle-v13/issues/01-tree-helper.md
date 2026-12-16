# KTS IDLE v13-01 — 测试助手 AccessibleTree

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0056](../../../docs/adr/0056-accessibility-tree.md) 决定 1 与决定 3

## Problem Statement

想从 UI 层写自动测试，先得有个能从任意组件读出「用户看到的控件树」的工具：知道每个节点是什么角色、叫什么、当前有什么文本与状态、能做什么动作。它必须与读屏器读的是同一份事实（`AccessibleContext`），又要把 Swing 树的几处毛边处理掉：自定义页头不在 `AccessibleJTabbedPane` 里、不可见组件仍留在可访问子节点里、裸 `JComponent` 没有 context。

## Solution

在 `app/src/test/kotlin/ktsidle/app/ui/AccessibleTree.kt` 建测试侧工具（不进启动包）：

- `AccessibleTree(component)`：沿 `Component` 层级前序遍历。
  - 自身或祖先 `isVisible == false` → 整棵子树不入树。
  - `getAccessibleContext() == null` → 该组件不入树，其可见子组件上提挂到最近的有 context 祖先（装饰件不挡路）。
  - 节点属性全部读 `AccessibleContext`：`role`、`name`、`description`、`states`、`actions`（`AccessibleAction` 的动作描述表）、`text`（`AccessibleText`，整段经 `AccessibleEditableText.getTextRange`，没有则按 `getAtIndex` 拼）。
  - 节点持有 `component` 引用，供测试对组件做组件级操作；常规查找与触发只经角色/名字。
- 查询：`all(role = …, name = …)` 返回全部匹配；`find(role, name)` / `findOrNull(…)`；`named(name)` 若多个抛错并列出候选。
- 动作：`AccessibleNode.invoke(action: String? = null)`：有 `AccessibleAction` 时按动作描述前缀匹配或取 0 号调用 `doAccessibleAction`；没有时若组件是 `AbstractButton`/`JMenuItem` 则 `doClick()`。返回是否成功触发。
- `AccessibleNode.describe()`：`ROLE 'name' (SimpleClassName)`，失败信息与调试用。

## 不做

- 不放进 `src/main`：这是测试工具，不进启动包、不成为产品 API。
- 不模拟键鼠事件（Robot）：那是 `--acceptance` 的领域（ADR-0022/0029）；本工具只读树与调无障碍动作。
- 不缓存快照跨线程：构造后只读；Swing 树改动后重造即可（测试都在 EDT 上读）。

## 用例

`AccessibleTreeTest`（无头可跑，合成 Swing 面板）：

- 找得到按钮 / 文本框 / 复选框并读出角色与名字；按角色+名字找不到时不命中另一角色。
- 不可见子树整体缺席；重新设为可见后出现。
- 无 context 的装饰 `JLabel` 与裸 `JComponent` 不入树；包着按钮的同特性容器被跳过时按钮仍上提出现在树里。
- `text` 读出 `JTextArea` / `JTextPane` 的全文；空文本组件读出空串。
- `invoke()` 触发 `JButton` 的 `ActionListener`；`JCheckBox` 切换选中状态。
- `all(role)` 能清点同类节点；`describe()` 含角色、名字与类名。

## Comments

- 已实现：`AccessibleTree.kt`（测试源）+ `AccessibleTreeTest.kt`（6 条，快档通过）。
- 实际查找 API 为 `all(role, name)`、`find(role, name)` 返回首个或 `null`、`require(role, name)` 失败抛 `AssertionError` 并附整棵 `describe()`；没有单独实现 `findOrNull`/`named`。
- 遍历比票面多补了一步：沿组件层级前序走之外，还把每个节点 `AccessibleContext` 可访问子节点中的 `Component` 未访问者补进树——否则 `JMenu` 的菜单项不可见（菜单项不在组件子树里）。`visited` 用 `IdentityHashMap` 去重。
- 动作：`AccessibleAction` 动作描述在 JDK 21 中本地化为「单击」，按描述匹配或取 0 号调用；无 `AccessibleAction` 时 `AbstractButton` 走 `doClick()`。`invoke` 的初版因 4 个 `return` 触发 detekt `ReturnCount`（上限 3），改写为 `when` 表达式。
- 文本：`AccessibleText` 计数为 0 时返回空串（空 `JTextArea` 的 `getTextRange` 返回 `null`），否则用 `AccessibleEditableText.getTextRange(0, count)`；`JPanel` 等无 `AccessibleText` 的节点返回 `null`。
- 不可见（自身或祖先）整棵跳过，因此未展开的 `JPopupMenu`（`isVisible=false`）天然缺席，不需要特判。
- 测试断言 `describe()` 时注意角色描述是中文本地化文案（如「按钮」），不是枚举名。
