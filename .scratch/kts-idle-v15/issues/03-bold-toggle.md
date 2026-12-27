# 03 正文粗体开关

**决策：** ADR-0073 决定 2

## 问题

底栏提示行固定粗体、字符串模板按 token 加粗之外全部常规，股不能像 IDLE 的 `font-bold` 那样整体加粗（台账 `延后`「粗体（font-bold）」）。

## 验收

- 新增 `app/src/main/kotlin/ktsidle/app/ui/TextBold.kt`，形状同 `TextSize` / `TextFace`：`Settings` 键 `text.bold`，默认 `false`；`set(value): Boolean` 只在真变化时持久化并通知订阅者，监听器失败写 `[text-bold] a listener failed: …` 且不阻断其余；`onChange` 返回退订句柄；`listenerCount()` 测试接缝；`Settings` 为 `null` 时仅内存。
- `EditorSettings` 增加 `fontBold: Boolean = false`；`SettingsForm` 加 `fontBoldBox`（`labels["settings.fontBold"]`，中文「粗体」/ 英文 `Bold`，两表同键），`current()` 带回；`assertFormAccessibility` 断言该勾选框有名字。
- `KtsIdlePanel` 构造参数增加 `textBold: TextBold = TextBold()`；`IdleFrame` 传 `TextBold(settings)`；`editorSettings()` / `applySettings()` 读写 `fontBold`（经 `textBold.set`），状态栏文案仍按既有「已保存 / 语言重启」规则。
- 作用面与即时生效：
  - `ScriptEditor` 构造参数加 `textBold`（默认值保持旧调用兼容）：`textPane` 的字体样式随开关取 `Font.BOLD` / `Font.PLAIN`，订阅 `textBold.onChange` 并加入 `unsubscribers`；行号栏（`followFont` 本身 PLAIN）与代码上下文条保持常规。提供 `internal fun fontBold(): Boolean` 测试缝。
  - `ConsoleView` 构造参数加 `textBold`；初始字体与 `applyTextSize()` 用同一开关，订阅变更；提供 `fontBold()` 测试缝。
  - `ReplInput` 构造参数加 `textBold`；输入框 `field` 跟随开关，`prompt` 保持既有 `Font.BOLD`；提供 `fontBold()` 测试缝。
  - 新打开的标签继承当前设置（`KtsIdlePanel` 建编辑器时传同一个 `textBold`）。
- 用例：
  - 新增 `TextBoldTest`：默认关；`set(true)` 落盘在 `text.bold`；重复设同一值不通知；坏监听器不连坐；退订后不再收到。
  - `SettingsFormTest`：勾选框随 `fontBold` 初值、改选后 `current()` 带回；既有位置构造 `EditorSettings(18, "Courier New", 8, false, false)` 按新字段位置更新。
  - `PanelViewTest`：`applySettings(EditorSettings(fontBold = true))` 后编辑器 / 控制台 / REPL 三处字体变粗，新开标签也粗；默认仍常规；再设回 `false` 三处恢复常规；字号、字体面与列宽断言不变。
  - `LanguageTest`：英文表单无障碍名同步加 `Bold`；两语文案键一致。
