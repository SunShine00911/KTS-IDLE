---
status: accepted
---

# 审查修复批（审计第三组）：控制台文本边界、焦点路由、保存快照与退出清理

2026-12-21 对成品代码的只读审查确认了 4 个现有测试覆盖不到的缺陷：控制台右键菜单的 `file:line` 文本解析对超长数字 `toInt()` 溢出、编辑菜单在键盘位于控制台输出时仍作用于脚本编辑器、异步保存或写 scratch 期间继续键入使随后运行取新缓冲区而磁盘仍是旧快照、忙时跳过 scratch 清理且退出后无重试。它们都只在任意控制台输出、焦点所在控件或真实异步写盘窗口里才出现。本决定把它们收成一批：不改协议字节布局、文件格式、菜单结构与运行语义。

## 决定 1：控制台文本位置解析必须是全函数

- 控制台正文是脚本任意输出，是不可信输入。`LocationText.find` 从文本得到 `JumpTarget` 的任何路径都不许抛异常：行、列两组数字用 `toIntOrNull()`，任一组解不出或行、列小于 1，整个候选作废；不退化成「只认行号」。
- 解析层不设「合理上限」魔法数，也不在正则里量化位数（如 `(\d{1,9})`）：那会把超长数字截成前缀，把垃圾输出变成指向第 999999999 行的假链接。`\d+` 必须吃完整串，再整串拒绝。
- `Int` 范围内但超过目标文档末行的行号保持原行为：`ScriptEditor.reveal` 已把行号 clamp 到末行；语义上限是「目标文档有没有这一行」，只有 `revealInEditor`/`ScriptEditor` 知道，`LocationText` 不知道用户开着哪个 tab、对应哪个文件。
- 取第一个有效匹配而不是第一个匹配：`PATTERN.findAll(text).firstNotNullOfOrNull { parse(it) }`，同一行或选区里前面的溢出片段不挡住后面的有效 `demo.kts:12`。
- 新增 `LocationTextTest` 钉边界：`2147483647` 有效 / `2147483648` 拒绝、14 位行号与列号拒绝、行或列为 `0` 拒绝、无效在前有效在后取后者；`ConsoleViewTest` 补一条 `refreshAt` 回归，证明该行上菜单不再抛且「转到」置灰。

## 决定 2：编辑菜单按键盘焦点路由到控制台输出

- `KtsIdlePanel` 的编辑菜单动词以键盘焦点所有者为唯一依据，补上控制台输出文本域（`console.find.holdsKeyboard(owner)`），与现有 `consoleHasFocus()` 用同一个判据。
- 焦点在控制台输出时：复制取控制台的折叠感知选区（`ConsoleMenu.selectedCopyText()`，折叠中段拼回）写入剪贴板，无选区为空操作；全选作用于输出文本域（`selectAll()`）；剪切、粘贴、撤销、重做是空操作——输出只读，绝不能回退到 `currentTab().editor`。
- REPL 输入的撤销/重做仍走自己的 `UndoManager`，查找栏字段仍走组件自身的通用动作；焦点在编辑器或不在上述控件时仍作用于编辑器。
- 提供焦点所有者与剪贴板写入的测试接缝（headless 不能真取键盘焦点）；用例用真实焦点所有者值驱动六个编辑动词，断言编辑器正文与选区不变、控制台复制拼回折叠内容、全选选中的是整段输出、只读动作不落到脚本编辑器。

## 决定 3：运行与检查执行落盘的那份快照

- 保存与写 scratch 的完成续接携带实际落盘的快照文本，而不是让回调重新读 `tab.editor.text()`：
  - 保存续接拿到携带 `outcome` 与落盘快照 `snapshot` 的结果（取消或失败为 null；成功时是 LF 的落盘文本，含保存规则保证的末尾换行，对应 `pending.diskText`）；`deliverSave` 把同一份落地结果交给所有等待者，被更新请求合并的续接拿到的是最后落地那次写的快照。
  - `runScratch` 的完成回传目标文件与实际写入的 `source`；`documentForRun` 的 `onReady` 多带一份执行文本：干净文档取当时的 `tab.editor.text()`，脏文档与未命名文档取实际写入的快照。
  - `startRun` 与 `checkCurrentScript` 用这份文本提交 `runScript` / `check`，不再读编辑器缓冲区。
- 语义：F5 与检查执行的就是写到磁盘的那份文本；写盘窗口内新打的字留在编辑器里、保持脏，不自动二次保存、不重跑，也不会出现「执行的代码里有新字，`__FILE__` 指向的文件里是旧字」的分叉。
- 带 `\r\n` 的已保存命名文件：编辑器正文始终是 LF 规范形（`ScriptCodec` 载入时已把 `\r\n` 归一），执行快照是 LF 的落盘文本，落盘按 `tab.eol` 转回；行尾风格属于磁盘编码，不属于编译输入。
- 测试：`PanelRunSnapshotTest`（从 `PanelAsyncIoTest` 拆出的 ADR-0063 套件，避免该测试类触发 `LargeClass`）在 F5、检查、未命名 scratch 的写盘在途时输入新文本，作业完成后断言会话收到的是旧快照、磁盘是旧快照、编辑器保留新文本并保持脏；另加一条 CRLF 命名文件：写盘后执行文本为 LF 快照，磁盘仍为 CRLF。

## 决定 4：忙时跳过的 scratch 清理要登记重试，退出时兜底

- `discardScratchFile` 在运行忙或 `scratchPending > 0` 时不再静默返回：把路径记入待删集合；`drainScratchDiscards()` 在控制器回到空闲与 `scratchPending` 归零时重试，只删除当前没有活标签指向的路径——仍被活标签使用就留在集合里，等最后一个标签关闭再删。
- 退出：`closeAll` 确认关闭时把全部标签的 `scratchPath` 登记进待删集合并清空标签的持有（窗口已确定关闭，之后不存在取消），立即尝试清理一次；确认关闭后不再启动在途 scratch 写入的后续运行，写盘完成只登记清理。若运行仍忙来不及清理，JVM 关闭钩子在 `session.close()` 之后再 `Scratch.discard(Scratch.file(home))`：钩子只在取得 `Claim.Held` 后注册才允许碰固定路径，单实例锁（ADR-0034）在钩子执行时仍由本进程持有，被拒绝的第二实例不得删除正在使用的 `temp.kts`。
- 启动：拿到 `Claim.Held` 之后调用 `Scratch.sweepLeftovers(home)`（`ScriptFiles.sweepTemps` 扫临时形状文件，再 `Scratch.discard(Scratch.file(home))` 清掉上次异常退出留下的固定 `temp.kts`，不误删 `.kts-idle` 内其它文件）。
- 测试：`PanelScratchCleanupTest`（同批拆出）补「运行中的未命名标签关闭后，运行结束即删除 scratch」「忙时确认退出登记待删、运行结束后文件不存在」「确认退出时 scratch 写入在途不启动运行并清理」「共享路径仍被另一标签使用时不误删」；`ScratchTest` 钉启动清扫与固定路径。

## Consequences

- 不改协议字节布局、版本、文件格式与菜单结构；`JumpTarget`、`DiagnosticText`、`ScriptEditor.reveal` 的语义不变。
- `KtsIdlePanel` 的保存/scratch 续接多携带快照文本，`auxiliaryText()` 路由扩展为控制台输出；`KtsIdlePanel` 增加焦点所有者与剪贴板写入测试接缝，`ConsoleMenu` 多出复制选区/全选接缝，`Scratch` 多出启动清扫入口。
- 新增/更新用例：`LocationTextTest`（新）、`ConsoleViewTest`（右键菜单溢出回归）、`PanelMenuTest`（六个编辑动词按真实焦点所有者路由、无选区复制不写剪贴板）、`PanelRunSnapshotTest`（写盘期间键入后的执行快照、CRLF 快照）、`PanelScratchCleanupTest`（忙时关闭/退出清理、在途 scratch 写入、共享路径）、`ScratchTest`（启动清扫与固定路径）。
- 不在本批：`reveal` 对超出文档行号的 clamp 行为不变；控制台输出不获得撤销历史或可写能力。
