# KTS IDLE v12-03 — 两个动作：以编码重新打开、转存为 UTF-8

**Status:** 已交付（2026-12-13）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0055](../../../docs/adr/0055-open-and-save-in-the-files-own-encoding.md) 决定 3

## Problem Statement

探测不可能全对：GBK 双字节组合里 8%（1920/23940）单独拿出来也是合法 UTF-8，这类文件会被静默读成乱码。所以要有一个**不猜**的出口。另外，GBK 文件能打开之后，把文件真正转成 UTF-8 也得有路——ADR-0038 那句「想转码的用户自己用别的工具」的前提已经不在了。

## Solution

文件菜单两项，语义严格分开：

| 项 | 做什么 | 写盘 |
| --- | --- | --- |
| 文件 → 以编码重新打开（子菜单：UTF-8 / GB18030 / UTF-16LE / UTF-16BE） | 用该编码重新解释磁盘上的字节 | 否 |
| 文件 → 转存为 UTF-8 | 把缓冲区按 UTF-8 写回同一路径，标签编码改成 UTF-8 | 是（原子写） |

- 重开前脏缓冲区先问「放弃修改？」（复用 `confirmDiscardPrompt`）；解码失败则保持原样并提示，标签编码不变。
- 转存只在「已绑定文件且编码不是 UTF-8」时可用。
- 两项的启用条件在菜单展开与状态变化时刷新。

## 不做

- 不合成一个「换编码」按钮：重开改解释、转存改字节，合成后用户没法在写错之前改判。
- 不给重开/转存绑键位（IDLE 也没有；无菜单的键才需要登记进快捷键表）。

## 用例

- `MenuBarTest`：文件菜单有这个子菜单（四项）与「转存为 UTF-8」，前者无加速器。
- `PanelFilesTest`：乱码文件经「以 GB18030 重新打开」读回正确文本且不写盘；「转存为 UTF-8」把 GBK 文件改写为 UTF-8 且标签编码随之变化；脏标签重开前会问；未绑定文件时两项禁用。

## Comments

- **启用条件挂在 `fileMenu` 的 `MenuListener` 上**（`menuSelected` → `refreshEncodingMenu()`），而不是散在各处动作里：菜单任何时刻被拉开都能重算，别的代码路径不需要记得调用。测试直接调同一个 `internal` seam，不靠 `setSelected` 触发 Swing 事件。
- **子菜单四项来自 `ScriptEncoding.rereadable`**，文案是 `以 ${label} 重新打开`——`UTF8_BOM` 故意不在里面：用 BOM 变体重读没有意义（BOM 是标记不是内容），它只在探测里出现。
- **`reopenAs` 不做「同编码就直接返回」的短路**：以当前编码重开就是「重新加载」，脏缓冲区照样要问，这条路径本来就存在（外部修改检测也走它）。
- **两项都没绑键。** `the reference lists every accelerator the menus carry` 那条用例会把菜单上的加速器逐个对上快捷键表，新增项若偷偷绑了键而没登记就会红——现在是 `null`，自然通过。ADR-0055 决定 4 也给过理由：这是设置项性质的动作，不是命令。
