---
status: accepted
---

# 无障碍树就是 Swing 的那棵树：控件补名、装饰件断链、测试走同一棵树

动机是让 **UI 层自动测试**不必只靠 `PanelFixture` 这类内部接缝：按角色与无障碍名找控件、读文本、触发动作，像读屏器一样从界面的可访问树出发。同一个目标顺带把读屏支持补齐——两者读的是同一棵树，所以只做一份。

## 事实：现状哪里是空的

2026-12-16 在 JDK 21.0.13.1 上探针核对（临时 Java 程序，不进仓库）：

| 位置 | 默认树里的样子 | 后果 |
| --- | --- | --- |
| `TabHeader.closeButton` | 全仓唯一设过 `accessibleName` 的控件（`"关闭 <title>"`，`TabHeader.kt:88`） | 说明此前只做了单点 |
| `LineNumberGutter`（裸 `JComponent` 自绘） | `getAccessibleContext()` 返回 `null` | 装饰件正好不在树里，保留这条边界 |
| 编辑器、控制台、REPL 输入、上下文条 | 角色 `TEXT`，文本可经 `AccessibleText` 读，`accessibleName` 为 `null` | 能读文本但没法可靠点名 |
| `FindBar`、`SettingsForm` 的字段 | 标签是独立 `LABEL` 节点，没 `labelFor`，字段名为 `null` | 读屏读到输入框没有名字；测试也点不到名 |
| `JTabbedPane` 的自定义 `tabComponent` | `AccessibleJTabbedPane` 的可访问子节点只有页（`页标签`），不含 `TabHeader` | 标签标题与关闭按钮在默认可访问子树里找不到 |
| 不可见组件 | 仍在可访问子树里（`isVisible=false` 的 `JPanel` 子节点照列） | 按树找控件会把隐藏的查找条算进来 |
| 滚动条箭头按钮 | Swing 自建的 `JButton`，名字是空串 | 「每个按钮都有名」的断言必须排除它 |
| 启动包 | `runtimeModules` 没有 `jdk.accessibility`；JDK 21 的 Java Access Bridge 默认不启用 | 包内程序对 Windows 读屏不可见 |

关于打包还要记住一条机制：JDK 9+ 的 `Toolkit` 在非无头模式初始化时读系统属性 `javax.accessibility.assistive_technologies`，按名字经 `ServiceLoader` 找 `javax.accessibility.AccessibilityProvider` 并激活。`jdk.accessibility` 模块正好提供 `ProviderImpl`，它声明的名字就是 `com.sun.java.accessibility.AccessBridge`，jmod 里带 `lib/javaaccessbridge.dll` 与 `lib/windowsaccessbridge-64.dll`。

## 决定 1：唯一事实源是 `AccessibleContext`，不另造结构

树节点的角色、名字、描述、状态、可用动作与文本，一律读 `javax.accessibility.AccessibleContext`（文本读 `AccessibleText` / `AccessibleEditableText`）。不新增平行的快照结构、不写 JSON/CLI dump：同一份界面事实抄两遍必然漂移，而测试与屏幕阅读器本来就能直接读这棵树。

**树的层级沿真实组件层级走，属性仍读 `AccessibleContext`。** 原因就在上表最后几行：`AccessibleJTabbedPane` 不暴露自定义 `tabComponent`，而标签栏的关闭按钮在那里；不可见组件又留在 Swing 的子节点列表里。所以测试助手的遍历规则是：

- 沿 `Component` 树前序走，每个节点取自己的 `AccessibleContext`；
- 组件不可见（自身或祖先 `isVisible == false`）→ 整棵子树跳过；
- 组件 `getAccessibleContext() == null` → 该组件本身不进树（装饰件），其子组件仍照常上提；
- 节点的 role/name/description/state/action/text 全部来自 `AccessibleContext`，不读私有字段。

## 决定 2：覆盖整个应用，命名用中文并复用现有文案

- **每个可交互或有语义的控件带非空 `accessibleName`**：有可见文字的沿用文字/Action 名（按钮、菜单项、复选框、标签）；没有可见文字或文字不是名字的控件补中文名（脚本编辑器、控制台、REPL 输入、代码上下文条、查找/替换字段、各表单字段、补全候选列表、启动进度条等）。
- **表单字段同时 `labelFor`**：`FindBar` 的「查找」「替换为」，`SettingsForm` 的「字体」「字号」「缩进宽度」，`FindInFiles` 的「目录」「文件名」「查询」，`askRunInputs` 的「运行参数」「标准输入」。字段自己带名，标签关系供读屏查上下文。
- **装饰件不进树**：行号栏（裸 `JComponent` 保持现状）、`TabHeader` 的 `▲` 会话标记（`getAccessibleContext()` 返回 `null`）。纯提示标签（设置里的缩进说明、stdin 说明）保留为 `LABEL` 节点。
- **文本只留一份**：编辑器、控制台、REPL 输入、代码上下文条继续用 `JTextPane`/`JTextArea` 自带的 `AccessibleText`，不另造文本节点，也不包一层「无障碍文本」。
- **标签页**：页的名字继续由 `JTabbedPane` 的页标题给出；`TabHeader` 的标题标签以标题为名（`JLabel` 文本即名），关闭按钮沿用 `"关闭 <title>"`。自定义页头不在 `AccessibleContext` 子树里这一事实写进测试注释，不假装它在。
- **弹窗与对话框**：补全弹窗的 `JList` 命名「补全候选」；调用提示的 `JLabel` 以签名文本为名字，不另盖一层；查找在文件里、帮助窗、设置/运行输入/快捷键表的控件按上面两条补齐。
- **容器可无名**：面板、滚动窗格、分隔窗格、标签页列表等布局容器不强制命名（可给测试用的区域名，但不作为验收条件）。
- **Swing 内部件豁免**：滚动条箭头按钮、`JComboBox` 弹出列表内部件不要求命名——它们由 Swing 创建且没有暴露可配名字的稳定接缝，外层控件已有名。

## 决定 3：验收放在快档的树断言上，另给测试一个树助手

- 测试源新增 `AccessibleTree`（`app/src/test`，不进启动包）：从任意组件建树，节点暴露 `role / name / description / states / text / actions`，提供按角色+名字查找与触发动作（优先 `AccessibleAction`，菜单项等用组件自己的点击入口），并能按角色清点节点。
- `AccessibilityTest` 钉住主窗：每个交互节点（按钮、文本、页签、菜单项、组合框、微调框等，排除滚动条/组合框内部件）有非空名字；行号栏与 `▲` 不在树里；隐藏的查找条不在树里、显示后出现；编辑/控制台/REPL/上下文文本可经 `AccessibleText` 读出；再留一条完全经树点「运行脚本」并读控制台文本的用例，证明这套路真能写 UI 级测试。
- 表单各自用例（`SettingsFormTest`、`RunInputsFormTest`、`FindInFilesPanelTest`）钉字段名与 `labelFor`。
- 只加名字、关联与断链，不改键位、布局顺序或行为。

## 决定 4：启动包带上 Java Access Bridge，Windows 启动器默认启用

- `distribution/build.gradle.kts` 的 `runtimeModules` 加入 `jdk.accessibility`。
- Windows 批处理启动器（窗口分支与控制台分支）加 `-Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge`；`.sh` 不加——JAB 是 Windows 桥。
- `:distribution:checkBundle` 在自检之外断言包内 `runtime/bin/java --list-modules` 含 `jdk.accessibility`。

## Considered options

- **另造一份快照树 / `--a11y-tree` CLI**：拒绝。事实重复、必漂移；进程内测试直接读树即可。将来真要让外部 agent 从包外读，再加只读入口也不迟——它读的仍是这棵树。
- **只给测试加 dump，不修 `AccessibleContext`**：拒绝。工作量相同，但读屏得不到任何好处，而且等于第二次实现一套树。
- **用 Robot/像素坐标做 UI 测试**：拒绝。坐标随布局、字号、字体、DPI 漂；现有 `--acceptance` 留给「启动包真能跑」这一个问题，不拿来做常规 UI 测试。
- **只做主窗**：拒绝。对话框与弹窗同样缺名；一次树遍历验收就会列出全部缺口，分两批只是把同一张清单过两遍。
- **默认不启用 JAB、只加开关**：暂不采用。启用只是一个 JDK 系统属性，若它影响启动或日志，退路是关掉默认属性并把开关写进文档。

## Consequences

- **ADR-0044 显式豁免**：无障碍树不是 IDLE 没有的新用户功能，不增加菜单项、键位或可见界面；它服务两个既有场景——用键盘/读屏操作编辑器与控制台，以及维护者做 UI 级回归。台账不新增行。
- 新增控件默认必须带名：`AccessibilityTest` 的遍历会抓住漏名；装饰件若换成真实控件，要显式断链。
- 测试助手只在测试源，不随包分发；后续 UI 测试可以按 `(role, name)` 找控件，不必再给 `KtsIdlePanel` 加 `internal` 测试接缝。
- 启动包多带 `jdk.accessibility`（含 JAB 动态库与 `jabswitch`/检查工具）与默认激活的 AccessBridge；Windows 每次打开窗口时 `Toolkit` 初始化会加载它。
