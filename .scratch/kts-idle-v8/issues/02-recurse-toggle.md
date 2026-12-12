# 02: 文件内搜索的递归开关（默认关）

**Status:** done（2026-12-12，`SearchInFilesTest` +4、`PanelFindTest` +1；`:app:fastTest` 735 例、`:core:fastTest` 132 例、detekt 零报告）
**来源:** 台账复核第 2 条；IDLE `grep.py:102,130,177`
**Blocked by:** 无

## 要什么

`Find in Files` 对话框加一个勾选「递归子目录」，默认**不勾**（对齐 IDLE：`recvar = BooleanVar(root)` 未赋初值）。
`SearchInFiles` 的候选枚举接一个 `recurse: Boolean`：

- `false`：只看所选目录这一层（与 IDLE 的 `findfiles(folder, filepat, False)` 同）。
- `true`：现有 `walkTopDown` 行为，含隐藏目录与软链的既有排除规则（`SearchInFiles.kt:168-171`）。

不改的：通配、区分大小写/整词/正则、结果上限 2000、双击跳转、增量回填。递归只决定「哪些文件进候选集」。

## 注意（用户可见的默认值变化）

今天是**恒递归**。开关落地后默认不递归，同一次搜索的结果会变少——这是对齐 IDLE 的代价，用户已经拍板。发版说明里点名；工单交付时在 `docs/releases/*.md` 对应版本加一条已知变化。

## 用例

- `SearchInFilesTest`：非递归只命中顶层文件；递归命中子目录；两种模式的命中数与顺序；隐藏目录/软链在两种模式下都被排除。
- `PanelFindTest`（或该对话框所在套件）：勾选默认未选中；勾上再搜，候选含子目录；对话框重开时保留本次选择（若既有对话框有记忆约定，按既有来，不新造）。
- `MenuBarTest`：不受影响（菜单项没变），跑一遍防回归。

## Comments

- **勾选记在 `SearchPreferences` 里**（键 `find/in-files/recurse`，默认关）。工单要求「重开保留本次选择，按既有记忆约定来」——那个对话框的既有约定就是 `SearchPreferences`（目录与通配都记在里面），所以顺着它走，而不是新造一个面板字段或回调。代价是与 IDLE 有一处不同：IDLE 每次开窗都是未勾，我们记一次就一直在。默认值两边相同，所以「默认关」这一条仍然成立。
- **引擎的 `recurse` 参数默认 `true`**：`SearchInFiles` 的职责就是「搜一棵树」，不递归是收窄；对话框把用户的勾选显式传进来，所以默认值不影响用户看到的行为，也不会让将来新增的调用方意外收窄。
- **对话框本身没有用例**：`JDialog` 在没有 display 的机器上构造就抛，仓库里既有的做法是不构造它（`displayFindInFiles` 接缝 + 断言请求）。因此「勾选默认未选中」落在请求种子上，「重开保留」落在 `SearchPreferences` 往返上；窗口里那两行（读勾选、写偏好）与既有的 `preferences.directory = root` 同处一个函数、同一约定，同样不在单测覆盖内。
- **软链没有用例**：Windows 上建软链要特权，既有 `SearchInFilesTest` 也没测；本轮只钉住隐藏目录在两种模式下都不进候选集。
- **发版说明**：本单要求「发版时点名默认值变化」。`docs/releases/` 里还没有 alpha.5 的文件（发行说明在发版时才写，带版本号、日期与运行时），所以在 v8 spec 的完成标准里挂了一条待办，发版那一轮补写。
