# 10: 最近打开的菜单项只显示文件名，没有路径

**What to build:** 菜单项改成「序号 + 完整路径」，与 IDLE 一样。

**Status:** done（2026-12-10，`KtsIdlePanelTest` 绿）
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 照 IDLE：`1 C:\work\a\main.kts`**，完整路径 + 序号前缀，菜单变宽是这个功能的代价。序号**只做前缀、不绑 mnemonic**——Swing 的 `setMnemonic` 触发方式与 Tk 的 `underline` 不同，绑了按不出来比没绑更糟；真要绑先在 Windows LAF 下实测，记为待验证、不阻塞本单。

## 现象

`C:\work\a\main.kts` 和 `C:\work\b\main.kts` 都打开过，菜单里是两行一模一样的 `main.kts`。要区分只能逐个悬停读 tooltip。

## 证据

我们 `KtsIdlePanel.kt:887-891`：

```kotlin
files.forEach { file ->
    recentMenu.add(JMenuItem(action(file.name, null) { openRecent(file) }).apply {
        toolTipText = file.absolutePath
    })
}
```

`file.name` 是纯文件名；完整路径在 `toolTipText` 里——**要悬停才看得见**。

IDLE `editor.py:987-991`：

```python
for i, file_name in enumerate(rf_list):
    file_name = file_name.rstrip()
    callback = instance.__recent_file_callback(file_name)
    menu.add_command(label=ulchars[i] + " " + file_name,
                     command=callback, underline=0)
```

`file_name` 是从 `recent-files.lst` 读出的**绝对路径**（`:961` 写入时用 `os.path.abspath(new_file)`）。菜单项因此长这样：

```
1 C:\work\a\main.kts
2 C:\work\b\main.kts
```

`underline=0` 把第一个字符（序号）做成助记符。

## 为什么这不是小事

「最近打开」存在的理由就是回到一个刚用过的文件。同名不同目录时，纯文件名**恰好抹掉了唯一的区分信息**——而 tooltip 是「先怀疑、再逐个验证」的交互，扫描式阅读时读不到。IDLE 把路径直接印在菜单上不是懒，是因为路径是唯一不歧义的东西。

## Q1（需要你定）：路径怎么排

- **(a) 照 IDLE：`1 C:\work\a\main.kts`（推荐）**。完整路径 + 序号前缀。菜单会变宽——这是这个功能的代价，不是缺陷。
- (b) 文件名 + 缩略父目录：`1 main.kts — …\work\a`。菜单窄一些，但要多一层「省略到几级」的规则，截断后仍可能撞车，规则会持续生小 bug。
- (c) 保持现状（纯文件名 + tooltip），本工单关闭、台账判 `不做`。但那就等于承认「同名文件在菜单里分不出来」，与这个功能的目的是反的。

我倾向 (a)：Swing 菜单没有列对齐能力，(b) 的省略规则治不了撞车。

## 序号要不要也绑 mnemonic

IDLE 的 `underline=0` 让序号可以用键盘激活。Swing 对应的是 `JMenuItem.setMnemonic(KeyEvent.VK_1)`，但触发方式与 Tk 不同（Swing 的 mnemonic 一般要配合 Alt，或在菜单弹出时按字符，取决于 LAF）。

**建议只做序号前缀、不绑 mnemonic**：序号首先是给人数的（第 1 条、第 2 条），键盘激活是附带；绑了却按不出来，比没绑更糟。真要做，得先在 Windows LAF 下验证已展开菜单里的实际行为——记为待验证，不阻塞本工单。

## 要做的

- `refreshRecentMenu()` 里把 `action(file.name, ...)` 换成 `action("${indexLabel(i)} ${file.absolutePath}", ...)`。
- `indexLabel(i)`：`0..8` → `"1".."9"`，`9` → `"0"`，`10..20` → `"A".."K"`（与 `ulchars` 同序，配合 09 的 21 条）。
- 保留 `toolTipText`（无害，且路径被窗口截断时还能看到全貌）。
- 「（暂无）」那项不加序号。

## 测试

- `KtsIdlePanelTest`：两个不同目录的同名文件进列表 → 两项文本不相同，且各自含自己的父目录。
- `KtsIdlePanelTest`：第一项以 `"1 "` 开头，第二项以 `"2 "` 开头。
- `KtsIdlePanelTest`：第 10 项序号是 `"0"`，第 11 项是 `"A"`（若 09 选了 21）。
- `KtsIdlePanelTest`：列表为空时仍显示「（暂无）」且不带序号（回归）。

## 不做

- 不改存储（仍是路径列表），也不做 IDLE 的 `recent-files.lst` 纯文本格式。
- 不在菜单里显示「文件已删除」之类的状态——`prune()` 已经把死路径剔掉了。
