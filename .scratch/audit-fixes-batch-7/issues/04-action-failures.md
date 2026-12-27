# 04 动作体异常带动作名入日志

**决策：** ADR-0068 决定 4

## 问题

`ktsidle.app.ui.action(name, accelerator, body)` 返回的 `AbstractAction` 在 `actionPerformed` 里直接 `body()`。菜单项、编辑器 `bindKey`、窗口 `bindWindowKey` 都经由它执行；动作体一旦抛出，异常沿 Swing 分派链逃到 EDT 的默认未捕获处理器，日志里只有 `uncaught in AWT-EventQueue-0` 与栈，不知道用户当时点的是哪个命令。

## 验收

- `ui/Actions.kt` 增加 `internal var actionFailed: (String, Throwable) -> Unit`，默认 `AppLog.report("action '<name>' failed", error)` 并 `error.printStackTrace()`（保持 `--console` 可见）。
- `actionPerformed` 用 `try/catch (Exception)` 包住 `body()`，失败交 `actionFailed`；`Error` 不拦，仍由全局处理器处理。
- 不弹窗（ADR-0041 的取舍，写进 README 已知问题第 9 节）。
- 回归用例：`ui/ActionsTest`「a throwing action body is reported under the action name and does not escape」。
