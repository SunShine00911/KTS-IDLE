# KTS IDLE 审计修复批（第二组）— 规格

**Status:** 已交付（2026-12-20）；版本落点：`0.2.0-beta.3`（发行说明 2026-12-20 已写）
**Decision:** [ADR-0061](../../docs/adr/0061-audit-fixes-batch.md)

## Problem Statement

2026-12-20 的 0.2.0-beta.2 成品代码审计确认了 7 条 P0、9 条 P1、15 条 P2 与若干 P3 缺陷：Enter+`}` 两次撤销删错字符、Shift+Tab 吃掉标识符、读请求顶掉在途保存令牌、保存期间键入被丢弃、读后才取 `lastKnown`、补全反射调用任意零参方法、残留线程从 `System.in` 拿到下一次请求；以及 `JWindow` 不 dispose、坏 glob 卡死查找、正则爆栈逃逸、超长输出 O(n²)、关窗链无法取消、自身保存被当外部修改、`trimRuns` 切穿折叠区、孙子进程残留；P2/P3 覆盖换行/编码/参数/输入/焦点/打印/预热/查找替换与构建工具链。

## Solution

按 ADR-0061 的 11 组决定逐项修复，并为每条补充或更新回归用例；不改协议字节布局、文件格式与菜单结构。P3 的 `.kts-idle` 目录保留是 ADR-0034 单实例锁的有意结果，其余 P3 已处理或补清扫。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-editor-undo-outdent.md) | `ScriptEditor`、`CodeContext` | 补全括号单一可撤销编辑、Shift+Tab 只删空格、匹配上限、每键 O(n) |
| [02](./issues/02-save-state-machine.md) | `KtsIdlePanel`、`EditorTab`、`ScriptCodec` | 读写令牌分离、写期间键入重问、关窗代际、读取 stamp、编码 BOM |
| [03](./issues/03-namespace-reflection.md) | `ScriptNamespace`、`ScriptNamespaceSupport` | 反射只调属性 getter，不调裸名无参方法 |
| [04](./issues/04-inbound-single-reader.md) | `HostMain`、`Frames`、`ProcessSession` | 宿主入站单读者、`System.in` 绑定服务线程、子进程 stdout 排空 |
| [05](./issues/05-window-lifecycle-and-print.md) | `CompletionView`、`CallTipView`、`KtsIdlePanel`、`Main` | `JWindow` dispose、关窗关弹窗、打印离 EDT |
| [06](./issues/06-find-error-boundaries.md) | `Search`、`SearchInFiles`、`FindInFilePanel`、`FindController`、`FindBar` | 模式/正则/IO 失败都成为报告结果，替换不重复触发查找 |
| [07](./issues/07-stream-fold-sync.md) | `FoldedRegions`、`ConsoleView` | 增量 pending、未换行补行、流分片、选区/光标不被抢、安全裁剪 |
| [08](./issues/08-process-tree-and-job.md) | `JobObject`、`ProcessSession` | 每次运行独立 Job Object，stop/退出终止孙进程 |
| [09](./issues/09-input-args-encoding-recent.md) | `Arguments`、`SessionController`、`RecentFiles` | 引号末尾反斜杠、等待输入只收一次、不可达最近文件保留 |
| [10](./issues/10-menu-focus-and-prewarm.md) | `KtsIdlePanel` | 编辑菜单按焦点路由、预热带保存参数 |
| [11](./issues/11-p3-cleanup-and-toolchain.md) | `ScriptFiles`、`PathIdentity`、构建脚本 | 临时文件清扫、符号链接/短名同一、Java 21 toolchain、detekt 预算 |
