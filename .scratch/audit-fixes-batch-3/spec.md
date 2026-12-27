# KTS IDLE 审计修复批（第三组）— 规格

**Status:** 已交付（2026-12-21）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）
**Decision:** [ADR-0063](../../docs/adr/0063-audit-fixes-batch-3.md)

## Problem Statement

2026-12-21 的成品代码只读审查确认了 4 个现有快档与验收测试覆盖不到的缺陷：

1. `LocationText.find` 对 `file:line` 文本直接 `toInt()`，控制台出现任意超长数字（如 `demo.kts:99999999999999`）时右键菜单在 `show → updateState` 抛出 `NumberFormatException`，菜单弹不出来；它没有直接单测。
2. `KtsIdlePanel.auxiliaryText()` 只认 REPL 输入与查找栏，漏了控制台输出文本域；键盘焦点在控制台输出时编辑菜单的复制/剪切/粘贴/全选/撤销/重做全部回退到脚本编辑器。
3. 异步保存与写 scratch 的完成回调只回 `WriteResult`/路径，随后 `startRun`/`checkCurrentScript` 重新读 `tab.editor.text()`；写盘窗口内继续打字时，执行的代码与磁盘/scratch 上的旧快照不一致，违背 `Scratch` 的「每次运行先写自己的文本」与 `documentForRun` 的既有承诺。
4. `discardScratchFile` 在 `isBusy || scratchPending > 0` 时直接跳过且无重试；运行中关闭未命名标签或确认「终止并退出」后，`~/.kts-idle/temp.kts` 残留在磁盘上。

## Solution

按 ADR-0063 的 4 条决定逐项修复，并为每条补回归用例；不改协议字节布局、文件格式、菜单结构与 `reveal` 的 clamp 行为。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-console-location-parse.md) | `LocationText`、`ConsoleViewTest` | 文本位置解析全函数化：`toIntOrNull`、行/列 ≥ 1、跳过无效候选取下一个 |
| [02](./issues/02-edit-menu-console-focus.md) | `KtsIdlePanel`、`ConsoleView`、`ConsoleMenu` | 编辑菜单按真实焦点路由到控制台输出：复制/全选走控制台，写动词为空操作 |
| [03](./issues/03-run-saved-snapshot.md) | `KtsIdlePanel` | 保存/scratch 完成携带落盘快照，运行与检查执行快照而非重读缓冲区 |
| [04](./issues/04-scratch-cleanup-on-exit.md) | `KtsIdlePanel`、`Main`、`Scratch` | 忙时清理登记重试；退出钩子与启动时兜底回收 `temp.kts` |
