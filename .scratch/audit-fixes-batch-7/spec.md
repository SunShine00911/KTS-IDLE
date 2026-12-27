# KTS IDLE 审计修复批（第七组）— 规格

**Status:** 已交付（2026-12-27）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）
**Decision:** [ADR-0068](../../docs/adr/0068-audit-fixes-batch-7.md)

## Problem Statement

面向 `0.2.0-rc` 的只读审查按「力争不存在未捕获的静默错误」核对成品路径，确认 4 个现有测试覆盖不到的点：

1. `kts-idle missing.kts` 启动时 `Main.startWindow` 用 `File(path).takeIf { it.isFile }` 静默丢掉非文件参数：窗口开出空白页，没有状态栏说明，也没有对话框，和从菜单打开同一路径得到的反馈不一致。
2. 控制台右键菜单的三个复制动词与编辑菜单在控制台焦点下的「复制」直接调 `Toolkit...setContents`：系统剪贴板被其他程序占用时抛 `IllegalStateException`，在事件线程上成为未捕获异常，用户点「复制」毫无反应、只有日志里一条栈。
3. `SessionController.prepare()` / `complete()` / `callTip()` 的 `runCatching` 完全吞掉异常且不留日志：预热失败只有下一次 F5 才重新暴露，补全/调用提示失败则连痕迹都没有。
4. `ui/Actions.action` 的 `actionPerformed` 直接执行 `body()`：动作体异常逃到 EDT 默认处理器，全局处理器会记日志，但日志里只有匿名栈帧，看不出是哪个命令；`bindKey` / `bindWindowKey` 绑定的按键同理。

## Solution

按 ADR-0068 的 4 条决定逐项修复，并为每条补回归用例；不改协议字节布局、文件格式、菜单结构与剪贴板写入内容。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-startup-path-reports.md) | `Main`、`PanelDocumentsTest` | 启动参数不做 `isFile` 预检，失败由面板报错；外观设置失败记日志 |
| [02](./issues/02-clipboard-failure.md) | `ConsoleView`、`KtsIdlePanel`、资源表、`ConsoleViewTest`、`PanelMenuTest` | 剪贴板写入统一出口，失败写日志并在窗口提示 |
| [03](./issues/03-background-failures.md) | `SessionController`、`FakeSession`、`SessionControllerTest` | 预热/补全/调用提示失败经接缝记录，Stop 取消的不算失败 |
| [04](./issues/04-action-failures.md) | `ui/Actions`、`ActionsTest` | 动作体异常带动作名入日志，不再逃到 EDT 默认处理器 |

## Out of scope / Known Issues

- `PrefsSettings` 写不进去时退化为内存存储的降级保持原样，写入 `README.md` 已知问题第 9 节。
- 任意 `addActionListener { ... }` 的异常仍由全局未捕获处理器兜底（ADR-0041，只记日志不弹窗），同样写入第 9 节。
