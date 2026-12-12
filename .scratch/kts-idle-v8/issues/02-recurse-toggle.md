# 02: 文件内搜索的递归开关（默认关）

**Status:** ready-for-agent（2026-12-12）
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
