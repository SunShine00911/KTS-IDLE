# 26: 菜单空项、标签菜单与标签关闭按钮

**What to build:** `编辑` 与 `格式` 下不再有空白项；`标签` 菜单消失，切标签的快捷键仍在且能在 `帮助 → 快捷键…` 里查到；每个标签带一个 ×，点它就关。

**Blocked by:** —

**Status:** done

## 为什么单独一单

三条都是用户报的界面问题，落在同一块代码（`KtsIdlePanel.buildMenuBar` / 标签栏），又指向同一个判断：标签是界面上的东西，不该再有一个菜单去复述它。裁决记为 ADR-0031，此单只落实现。

## 任务

- [x] `menuBar` 改 `by lazy`：`buildMenuBar()` 曾在所有 action 属性之前执行，`JMenuItem(null)` 渲染成空行——`编辑` 第二组 5 项、`格式` 第一组 3 项全中。KDoc 写明顺序约束。
- [x] 删除 `标签` 菜单；菜单栏剩 `文件 / 编辑 / 格式 / 运行 / 帮助`。
- [x] 标签快捷键改绑面板 `WHEN_IN_FOCUSED_WINDOW`：`Ctrl+Tab`、`Ctrl+Shift+Tab`、`Ctrl+1…9`；`bindWindowShortcut` 统一注册 input map 与 action map。
- [x] 新增 `TabHeader`（标题 + ×）；`addTab` 用 `setTabComponentAt` 挂上；`syncTabTitle` 成为标题唯一出口（`setTitleAt` 与 header 文字、tooltip 一起写）。
- [x] × 不可聚焦、可访问名为「关闭 <标题>」、hover 变色；点击标题选中标签（自定义 tab component 会吞掉 JTabbedPane 的那次按下）。
- [x] 新增 `Shortcuts.kt`：`menuShortcuts(menuBar)` 从菜单读 accelerator、`windowShortcuts()` 补标签行、`keyText` 按键盘写法格式化、`shortcutTable` 只读表格；`帮助 → 快捷键…`（F1），`displayShortcuts` 作为测试缝。
- [x] 把 `打开… / 保存 / 另存为… / 退出` 从内联匿名 action 提为字段，菜单与快捷键表共用同一份动作。
- [x] `ShortcutEntry` 单独成文件（detekt `MatchingDeclarationName`：一个文件里多个顶层声明时，文件名要对上第一个）。

## 验收

- [x] `MenuBarTest`：所有菜单项都有文字（原实现下 8 项为空）；菜单恰好五个；`标签` 不在其中。
- [x] `MenuBarTest`：`Ctrl+Tab` / `Ctrl+Shift+Tab` / `Ctrl+1` 在没有菜单的情况下真的切了标签；`Ctrl+1…9` 九个槽都有绑定。
- [x] `MenuBarTest`：`帮助` 有 `快捷键…` 且绑 `F1`；表里覆盖菜单的每一个 accelerator，另含标签三组；没有一键两用；每行三项都有内容。
- [x] `MenuBarTest`：`keyText` 输出 `F5` / `Ctrl+F5` / `Ctrl+Shift+F5` / `Ctrl+/` / `Ctrl+1`；表格行数等于条目数、不可编辑。
- [x] `TabHeaderTest`：标题可改；× 文字、可访问名随标题变；点击触发 `onClose`；点标题触发 `onSelect`；× 不可聚焦；**header 真的包含两个子组件且 preferredSize 高度 > 0**（漏 `add` 时标签会塌成 8×0）。
- [x] `KtsIdlePanelTest`：每个标签都有 ×；× 关的是它所在的那个标签而不是前台那个；未保存时 × 仍会问、取消后标签还在；点标题切到该标签；改脏后 header 文字带 `*`。
- [x] 全量 386 用例绿（core 121 + app 265，1 跳过）；`:distribution:acceptance` 46 项断言 OK。
- [x] 截图核对：两个标签显示 `未命名 ×` 与 `* 未命名 ×`，× 为真正的乘号、不截断；快捷键表三列不截断。

## Comments

**空菜单项是初始化顺序，不是排版问题。** `KtsIdlePanel` 的属性按声明顺序初始化，`val menuBar = buildMenuBar()` 排在第 154 行，而 `findAction`、`commentAction`、`indentAction`、`outdentAction` 从第 806 行起才声明。构建时读到的是 null；`JMenuItem(Action)` 对 null 不抛，只把文字留空，于是菜单里出现能点、什么都不做的行。Kotlin 不为私有函数的非空参数插运行时检查，所以既不崩也不报警。`by lazy` 让「首次访问」发生在构造之后，顺序就再也写不反。

**删菜单不等于删快捷键。** 那些加速器原本由菜单项持有；直接删掉 `标签` 菜单会让 `Ctrl+Tab` 与 `Ctrl+1…9` 一起失效。因此先把它们绑到面板的 `WHEN_IN_FOCUSED_WINDOW`（编辑器、REPL 输入、查找条获得焦点时都生效），再删菜单。测试用 input map + action map 走一遍真实按键路径，而不是只断言「菜单没了」。

**× 曾经被压成 `...`。** 第一版给按钮写死 `preferredSize = 16×16` 与左右各 2 px 的 margin，BasicButtonUI 在不够宽时把单字裁成省略号，截图上看到的是 `未命名 ...`。改成让按钮自己算尺寸（只关掉边框与背景填充）。

**标签头第一版根本没显示。** `TabHeader` 建了 `titleLabel` 与 `closeButton`，却忘了 `add` 进面板：FlowLayout 没有子组件，preferredSize 是 8×0，标签条被压成一条细线，整排标题消失。这个错误没有任何异常，只有截图上「标签栏不见了」。因此测试里加了「header 确实含两个子组件且高度 > 0」——它拦的正是「建了但没装」。

**快捷键表从菜单读，不另抄一份。** 手写表格第一次改键就过期；`menuShortcuts` 走 `JMenuItem.getAction().getValue(ACCELERATOR_KEY)`，菜单是唯一声明处。代价是「没有菜单的键」必须手工登记在 `windowShortcuts()`，这一点写进了 ADR 的 Consequences。

测试：`MenuBarTest` 12 条、`TabHeaderTest` 6 条、`KtsIdlePanelTest` 78 条（+5）。
