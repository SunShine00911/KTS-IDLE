# KTS IDLE v13 — 规格：无障碍树

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0056](../../docs/adr/0056-accessibility-tree.md) 全部决定

## Problem Statement

界面是纯 Swing，标准件自带 `AccessibleContext`，但除了 `TabHeader` 的关闭按钮，没有任何控件设过 `accessibleName`，表单也不 `labelFor` 字段；自绘行号栏是裸 `JComponent`（context 为 null），`JTabbedPane` 的自定义页头不在 `AccessibleJTabbedPane` 的可访问子树里，隐藏组件却仍在树里。结果是：

- 想写 UI 层自动测试只能沿用 `PanelFixture` 和各面板单独开的 `internal` 测试接缝，按实现找控件，而不是按用户在界面上看到的东西找；
- 读屏器读不出编辑器、控制台、输入框与标签栏的名字；
- 启动包的 jlink 运行时没有 `jdk.accessibility`，Windows 上读屏器根本看不到这个程序。

ADR-0056 把这个局面收成一条路：**把 `javax.accessibility` 那棵真树补全，测试与读屏共用它**。

## Solution

四张票，从测试侧工具到产品、再到打包：

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-tree-helper.md) | `app/src/test` 的 `AccessibleTree` | 沿组件层级建树、按角色+名字查找、读文本、触发动作 |
| [02](./issues/02-window-accessibility.md) | 主窗各控件（标签栏、编辑器、控制台、REPL 输入、查找条、状态栏、工具栏、菜单） | 有名字、有标签关联、装饰件断链、文本走 `AccessibleText` |
| [03](./issues/03-dialogs-and-popups.md) | 设置、运行输入、查找在文件里、帮助、补全/调用提示、快捷键表 | 表单字段补名 + `labelFor`，弹窗列表命名 |
| [04](./issues/04-bundle-bridge.md) | `distribution` | 运行时加 `jdk.accessibility`，Windows 启动器启用 AccessBridge，`checkBundle` 验模块 |

## 范围之外

- **另造 JSON 快照、`--a11y-tree` CLI、跨进程树协议**：ADR-0056 决定 1 排除。测试与程序同进程；外部工具需要时再加只读入口。
- **读屏端到端验收**（装 NVDA/JAWS 逐句听）：没有可自动化的判定，不进 CI；由 `checkBundle` 的模块断言 + 树用例兜底。
- **i18n / 英文无障碍名**：界面是中文，无障碍名就用中文并复用可见文案。
- **给 Swing 内部件改名**（滚动条箭头按钮、`JComboBox` 内部弹出列表）：不碰外部 LAF 内部件，断言里豁免。
- **键盘操作与焦点流改造**：现有键位不动（ADR-0031）；本批只补语义。
- **发版**：本批不单独发；发行说明在发版那一轮合并写（同 v10/v11/v12 的做法）。

## 完成标准

- [x] `AccessibleTree` 与 `AccessibleTreeTest` 在快档内；树遍历跳过不可见子树与无 context 组件、上提其子组件，属性读 `AccessibleContext`，文本走 `AccessibleText`/`AccessibleEditableText`，动作优先 `AccessibleAction`。
- [x] `AccessibilityTest` 钉住主窗：交互节点有非空名（滚动条与组合框内部件除外）；行号栏与 `▲` 不在树；隐藏查找条不在树、显示后在；编辑器/控制台/REPL/上下文条文本可读；一条完全经树触发「运行脚本」并读控制台的用例。
- [x] `SettingsFormTest`、`RunInputsFormTest`、`FindInFilesPanelTest` 及 `FindBar` 相关用例覆盖字段名与 `labelFor`。
- [x] 快档用例全部通过（无头可构造的部分不依赖显示器）；detekt 零报告。
- [x] `runtimeModules` 含 `jdk.accessibility`，Windows 启动器两个分支带 `assistive_technologies` 属性；`:distribution:checkBundle` 断言包内模块列表含它。
- [x] 交付前跑一次 `./gradlew build` 与 `:distribution:checkBundle`，并把结果写回本规格与各票 Comments。

## 验证记录（2026-12-16）

- `./gradlew detekt :core:fastTest :app:fastTest`：`BUILD SUCCESSFUL`，detekt 零报告。
- `./gradlew build`：`BUILD SUCCESSFUL`（`app:test` 全绿）。
- `./gradlew :distribution:checkBundle`：通过，自检末行 `SELFTEST OK`；包内 `runtime/bin` 有 `jabswitch.exe`、`runtime/lib` 有 `javaaccessbridge.dll` 与 `windowsaccessbridge-64.dll`；`bin/kts-idle.bat` 两个 java 调用行均带 `-Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge`；`runtime/bin/java --list-modules` 含 `jdk.accessibility@21.0.13.1`；`bundle-manifest.txt` 的 `modules:` 行含 `jdk.accessibility`。
- 新增/增补用例：`AccessibleTreeTest` 6 条、`AccessibilityTest` 7 条、`RunInputsFormTest` 2 条、`FindInFilesPanelTest` 1 条、`SettingsFormTest` +1 条。
- 已知差异：`AccessibleJTabbedPane` 的可访问子节点只有页不含自定义 `TabHeader`，页签标题与关闭按钮经组件层级 + 标题标签/`关闭 <title>` 命名断言；`HelpWindow` 无头不可构造，靠代码评审。
