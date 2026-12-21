# 02-edit-menu-console-focus

Status: ready-for-agent（已交付 2026-12-21）

## 要做什么

ADR-0063 决定 2：编辑菜单动词以键盘焦点所有者为唯一依据，把控制台输出文本域（`console.find.holdsKeyboard(owner)`）纳入二级输入。

- 焦点在控制台输出：复制取折叠感知选区（`ConsoleMenu.selectedCopyText()`）写剪贴板；全选作用于输出文本域；剪切/粘贴/撤销/重做是空操作，不得回退到 `currentTab().editor`。
- 焦点在 REPL 输入与查找栏字段的既有路由不变；焦点在编辑器或其余位置仍作用于编辑器。
- 为 headless 测试补焦点所有者与剪贴板写入接缝，暴露控制台选区复制/全选的测试入口。

## 验证

- 新用例以真实焦点所有者值（控制台输出、REPL、查找栏、编辑器）驱动撤销/重做/剪切/复制/粘贴/全选六个动词：编辑器正文与选区不变；控制台复制拼回折叠中段；全选选中整段输出；粘贴/剪切/撤销不落到脚本编辑器。
- `PanelMenuTest`、`ConsoleViewTest` 与快档通过。

## Comments

- 2026-12-21：已随 ADR-0063 交付；`KtsIdlePanel` 增 `editFocusOwner`/`writeClipboard` 接缝，`ConsoleMenu` 增 `selectAllOutput()`，`PanelMenuTest` 覆盖六个动词与无选区复制。
