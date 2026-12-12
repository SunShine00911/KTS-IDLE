# 01: 台账里的面板用例按七个套件归位

**What to build:** 把 `docs/idle-parity.md` 里 14 行、14 处 `KtsIdlePanelTest` 引用改成实际持有那些用例的套件；同时改正核对中发现的计数错误。

**Status:** done（2026-12-12）

## 归属基准

拆分前 172 例逐一 grep 七个新套件，172/172 命中，无缺失：

| 套件 | 主题 |
| --- | --- |
| `PanelSessionTest` | 会话标签与状态、运行、停止/重启、Check、每文档参数与 stdin |
| `PanelDocumentsTest` | 新建/命名/关闭/退出、标签头、每标签撤销、诊断切标签 |
| `PanelFilesTest` | 打开保存、外部修改、Save As/Copy、最近文件、编码与行尾、文件被删 |
| `PanelFindTest` | 查找替换、环绕、反向、选区查找、转到行、控制台查找、文件内查找 |
| `PanelConsoleTest` | 多行提交、历史回填、诊断渲染与跳转、等待输入、长输出折叠 |
| `PanelViewTest` | 状态栏、字号缩放、补全与调用提示、注释/Tab 缩进、行号、上下文条、设置对话框 |
| `PanelMenuTest` | 帮助、关于、Shift+F1、打印 |

## 逐行结果

| 台账行 | 旧引用 | 改为 | 核对依据 |
| --- | --- | --- | --- |
| Recent Files 写法 | 三例 | `PanelFilesTest` 三例 | `two files with the same name…`、`the position numbers run 1 to 9 then 0 then A to K`、`an empty recent list says so without a number` |
| Print Window | 5 | `PanelMenuTest` 5 | 五条打印用例（Ctrl+P、无文件、取消、被拒、无法建 job） |
| Regular expression | +2 | `PanelFindTest` +2 | `replace all expands groups…`、`a broken pattern is reported…` |
| Wrap around | +1 | `PanelFindTest` +1 | `with wrapping off f3 stops at the last match and says so` |
| Find Previous | +2 | `PanelFindTest` +2 | `shift-f3 starts at the caret and walks up`、`shift-f3 with nothing above wraps…` |
| Find in Files | `KtsIdlePanelTest` 5 | `PanelFindTest` **3** | Alt+F3 种子、记住的目录优先、命中打开定位；**原数 5 是错的** |
| Find in Files | `SearchInFilesTest` 17 | `SearchInFilesTest` **18** | 该类 JUnit 报告 `tests="18"`；**原数 17 自 v5 起就不对** |
| Show Completions | 4 | `PanelViewTest` 4 | 插入、Esc、Tab（v7-01）、迟到答案丢弃 |
| Show Call Tip | 2 | `PanelViewTest` 2 | `Ctrl+\` 显示/`)` 关闭、开提示先关补全 |
| New Indent Width | 6 | `PanelViewTest` 6 | 设置对话框六例（初值、字号、缩进两例、取消、与格式菜单同键） |
| Configure → Fonts/Tabs（字号 / 缩进） | 6 | `PanelViewTest` 6 | 同上 |
| Show Line Numbers | 3 | `PanelViewTest` 3 | 默认开、对所有标签生效、重启后仍关 |
| Zoom Height | 1 | `PanelViewTest` 1 | `zoom height without a window is a no-op, not a crash` |
| 上下文帮助 | 4 | `PanelMenuTest` 4 | 取词、空白、纯数字、无浏览器 |
| Shell 正文查找 | +7 | `PanelFindTest` +7 | 控制台 Ctrl+F / F3 / Shift+F3 / Ctrl+F3 / Ctrl+H / Ctrl+G / 折叠不可见 |

## 顺带改的两处源码注释

- `CallTipControllerTest` 的 KDoc：「面板接线在 `KtsIdlePanelTest`」→ `PanelViewTest`。
- `RunArgumentsTest` 的 KDoc：「面板那一半在 `KtsIdlePanelTest`」→ `PanelSessionTest`。

## 发现

- **tidy 工单 04 的预排表与结果不符**：计划把 ticket 06 设置、v5-10 最近菜单、08 带参数运行都放进 `PanelMenuTest`，实际按分段边界分别落到了 `PanelViewTest`、`PanelFilesTest`、`PanelSessionTest`；计划写六个类，实际七个（`PanelViewTest` 从视图簇独立）。台账若照计划表归位，会指错三处。
- **两处计数错误不是拆分类名带来的**：文件内查找的「5」和 `SearchInFilesTest` 的「17」在拆分前就存在，属于旧账；这次按实测改掉。

## 验收

- `grep -rn KtsIdlePanelTest docs/idle-parity.md app/src` 零命中。
- 历史记录未回改：`.scratch/kts-idle-v2..v8`、`docs/releases/`、`docs/adr/0030`、`docs/adr/0047` 保持原样；`docs/adr/0051` 对旧类名的引用保留（它描述的就是拆分本身）。
- 仅改文档与注释；`:app:fastTest` 复跑确认无回归。
