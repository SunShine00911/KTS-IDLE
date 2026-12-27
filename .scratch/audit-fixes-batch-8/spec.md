# KTS IDLE 审计修复批（第八组）— 规格

**Status:** 已交付（2026-12-27）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）
**Decision:** [ADR-0069](../../docs/adr/0069-audit-fixes-batch-8.md)

## Problem Statement

面向 `0.2.0-rc` 的只读审查按四个分组核对「不存在未捕获的静默错误」以及失败后的状态收尾，确认：

1. 关窗保存期间用 `asReversed()` 活视图按下标递归；关闭一个标签后索引前移，后面的脏标签被跳过并直接关窗。
2. `StdinChannel` 把非服务线程的线程闸门 EOF 写进通道状态，残留线程读 `System.in` 会让当前运行真正的 `readLine()` 静默得到 null。
3. 上一批只兜住控制台复制；编辑器、REPL、查找框的 Ctrl+C/X/V 与右键动作仍把剪贴板 `IllegalStateException` 抛到 EDT。
4. 补全弹窗打开后键入空格/括号会以空 qualifier 重问根命名空间；调用提示的 `onOpen` 会把自己关闭并清空 pending，逗号刷新永远不触发。
5. 保存续接一个回调抛异常会吞掉其余等待者；标签关闭后的写入失败无痕且状态栏停在「正在保存」；scratch 提前返回同样跳过失败收尾。
6. `SessionController` 在 Stop 与真实执行失败重叠时吞掉异常；`prepare/complete/callTip` 遇执行器拒绝时回调永不结算。
7. 单实例监听把任何 `SocketException` 当主动关闭；转交/应答/读票据的失败无日志。
8. 查找条把非模式异常显示成「模式错误」；搜索 worker 的代际字段无跨线程可见性；不可列目录被当成空目录。
9. 入站泵只捕获 Exception 会在 Error 后永久阻塞；恢复线程可在 close 后继续拉起子进程；独立 Job 分配失败完全无痕。

## Solution

按 ADR-0069 的决定 1–9 逐项修复并补回归用例；不改协议字节布局、文件格式、菜单结构与既有快捷键。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-close-snapshot.md) | `KtsIdlePanel`、`PanelAuditIoTest` | 关窗按当轮活标签和已丢弃版本推进，不跳过脏标签 |
| [02](./issues/02-stdin-owner-thread.md) | `Output.kt`、`StdinChannelTest` | 输入通道只服务创建线程，外来线程 EOF 不污染 |
| [03](./issues/03-clipboard-guard.md) | `ui/ClipboardActions`、`ScriptEditor`、`ReplInput`、`FindBar`、`KtsIdlePanel`、`ClipboardActionsTest`、`PanelMenuTest` | 所有可编辑文本面的剪贴板失败有回音 |
| [04](./issues/04-typing-aids-wiring.md) | `CompletionController`、`TypingAids`、`TabSet`、`CompletionControllerTest`、`PanelViewTest` | 分隔符不再弹回根补全；调用提示逗号刷新可用 |
| [05](./issues/05-save-delivery.md) | `SaveController`、`ScratchKeeper`、`PanelAuditIoTest`、`SaveControllerTest` | 保存续接逐个隔离，标签关闭后失败/状态有收尾 |
| [06](./issues/06-session-failures.md) | `SessionController`、`FakeSession`、`SessionControllerTest` | Stop 后的真实失败留痕，执行器拒绝仍结算回调 |
| [07](./issues/07-instance-listener.md) | `Instance` | 监听线程不在瞬时 accept 失败后静默死亡，转交失败留痕 |
| [08](./issues/08-find-boundaries.md) | `FindController`、`FindInFilesPanel`、`SearchInFiles`、`SearchInFilesTest` | 查找失败不再冒充模式错误，不可列目录计入跳过 |
| [09](./issues/09-process-boundaries.md) | `HostMain`、`ProcessSession`、`JobObject` | Error 也唤醒入站队列，关闭后不再恢复，Job 降级留痕 |

## Out of scope / Known Issues

写入 `README.md` 已知问题第 10 节：子进程在等待输入时退出会让恢复等待输入或 Stop；超过 64 MB 的单帧/请求在父侧提示不准确；日志文件运行中写失败不会提示；已提交的保存无法被之后选择的「不保存」撤销；帧长度前缀中途断开仍按正常 EOF 处理。StdinChannel 的非 owner 线程 EOF 是明确边界。
