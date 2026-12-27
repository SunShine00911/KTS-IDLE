---
status: accepted
---

# 审查修复批（审计第七组）：启动参数走面板的错误出口、剪贴板写入失败有回音、预热与补全失败留痕、动作体异常带名入日志

2026-12-27 面向 `0.2.0-rc` 的只读审查按「不存在未捕获的静默错误」逐条核对成品路径，确认 4 个现有快档覆盖不到的静默/未捕获点：命令行传入不存在或不可读的路径时启动开出一个空白窗口且什么都不说；系统剪贴板被其他程序占用时控制台「复制」在 EDT 抛出未捕获异常、用户点完没有任何反馈；`SessionController.prepare/complete/callTip` 用 `runCatching` 吞掉失败且不留日志；`ui/Actions.action` 的动作体异常直接逃到 EDT 默认处理器，日志里只有匿名栈帧、看不出是哪个命令。本批只改这些失败出口，不改协议、文件格式、菜单结构与既有行为边界。

## 决定 1：启动参数不做 `isFile` 预检，交给面板的打开路径

- `Main.startWindow` 不再用 `File(path).takeIf { it.isFile }` 过滤第一个参数；任何非空参数直接 `frame.open(File(path))`。
- 不存在的路径、目录、无读权限文件因此走 `loadScript → ScriptFiles.load` 失败分支，由 `reportOpenFailure` 在状态栏写原因并弹错误对话框（与从菜单打开同一套路径）；指向普通文件的参数行为不变。
- `UIManager.setLookAndFeel` 的 `runCatching` 失败补记 `AppLog.report("look and feel failed", ...)`，外观降级不再是静默两字。

## 决定 2：剪贴板写入只有一个出口，失败必须被接住并说明

- `ConsoleView` 新增两个测试接缝：`clipboardWriter: (String) -> Unit`（默认写系统剪贴板）与 `onCopyFailed: (Throwable) -> Unit`（默认 `Log.write("[console] clipboard write failed: ...")`）。`ConsoleMenu` 的三个复制动词统一走 `writeClipboard`，它捕获 `Exception` 后交 `onCopyFailed`，不再把 `IllegalStateException`（剪贴板被占用）或 headless 异常抛给事件线程。
- `KtsIdlePanel` 在 `init` 里把 `console.onCopyFailed` 接到 `Log.write("[clipboard] ...")` 加 `reportNotice(labels["console.copyFailed"])`（动作时读面板接缝，测试可替换）。
- 编辑菜单在控制台焦点下的「复制」改走 `copyToClipboardOrReport`：`writeClipboard` 接缝抛 `Exception` 时记日志并弹同样提示，不再让动作体异常逸出。
- 中英文资源表新增 `console.copyFailed`；剪贴板的正常写入路径与写入内容不变。

## 决定 3：SessionController 的背景失败经一个接缝留痕

- 新增 `internal var reportBackgroundFailure: (String, Throwable) -> Unit`，默认 `AppLog.report`；测试替换它观察，不碰真实日志文件。
- `prepare()` 的失败除 `SessionReplacedException`（Stop/换上下文主动取消预热）外记 `"session warm-up failed"`；`complete()` / `callTip()` 的失败同样跳过 `SessionReplacedException` 后分别记 `"completion lookup failed"` / `"call tip lookup failed"`，对调用方的返回值仍是空列表 / null，弹窗与状态栏行为不变。

## 决定 4：`ui/Actions.action` 兜住动作体异常并带上动作名

- 新增 `internal var actionFailed: (String, Throwable) -> Unit`，默认 `AppLog.report("action '<name>' failed", error)` 并把栈打印到 stderr（保持 `--console` 可见）。
- `action(name, accelerator, body)` 的 `actionPerformed` 用 `try/catch (Exception)` 包住 `body()`，失败交 `actionFailed`；`bindKey` 与 `bindWindowKey` 复用同一 `action()`，因此菜单项、编辑器按键、窗口快捷键三条入口都被覆盖。`Error` 仍交给全局未捕获处理器。
- 这一层只负责留痕与隔离，不弹窗：与 ADR-0041 对全局未捕获的取舍一致，已写入 README「已知问题与局限」。

## Consequences

- 新增回归用例：`PanelDocumentsTest`（打开不存在的路径报错且不建标签）、`ConsoleViewTest`（剪贴板拒绝时复制动词报告失败而不抛）、`PanelMenuTest`（控制台右键与编辑菜单的复制失败都进状态栏提示）、`SessionControllerTest`（预热/补全/调用提示失败被记录且仍返回空；被 Stop 取消的预热不算失败）、`ui/ActionsTest`（动作体异常带动作名交接缝且不外逸）。
- `README.md`「已知问题与局限」新增第 9 节：全局未捕获与非动作监听的异常只记日志不弹窗（ADR-0041），以及设置存储写不进去时静默退化为内存。
- 本轮未改 `PrefsSettings` 的降级策略（记为已知局限），也未给任意 `addActionListener` 包装异常；这两条与既有 `runCatching` 吞错清单一起留在审查记录里，RC 之后的批次再按需处理。
