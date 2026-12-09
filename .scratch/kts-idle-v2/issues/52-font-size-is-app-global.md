# 52: 字号是全局设置，不是每个面板各自的

**What to build:** `Ctrl+滚轮` 调出来的字号对**整个窗口**生效并落盘：已打开的所有标签、之后新建的标签、控制台、REPL 输入一起变；`格式` 菜单提供放大/缩小/重置，`Ctrl+=` / `Ctrl+-` / `Ctrl+0`；状态栏回显「字号 N pt」。

**Status:** done

## 任务

- [x] 新增 `TextSize`（`ktsidle.app.ui`）：clamp 8–40、`secondary = size - 1`、`adjust/reset/set`、`onChange`、经 `Settings` 读写 `text.size`。
- [x] `ScriptEditor` 接受共享 `TextSize`，删掉自己的 `fontSizeValue`；`adjustFontSize` 变成转发，`fontSize` 读共享值。
- [x] `ConsoleView`、`ReplInput` 接受同一个 `TextSize`：控制台正文与 REPL 输入/提示符用 `secondary`，并在变化时重设字体。
- [x] 控制台支持 `Ctrl+滚轮`（普通滚轮仍只滚动）。
- [x] `KtsIdlePanel` 构造一个 `TextSize` 并传给 console / repl / 之后每个 `EditorTab`；`IdleFrame` 用 `TextSize(PrefsSettings)` 构造，落盘只在这里发生。
- [x] `格式` 菜单加「放大字号 / 缩小字号 / 重置字号」（`Ctrl+=` / `Ctrl+-` / `Ctrl+0`），每次改动状态栏回显「字号 N pt」。

## 验收

- [x] 两个标签共享字号：在一个标签里 `Ctrl+滚轮` 放大，切到另一个标签字号相同。
- [x] 之后新建的标签继承当前字号，不是 14。
- [x] 控制台与 REPL 输入的字号跟着变，且比正文小 1 pt。
- [x] 关掉重开（新的 `TextSize` 读同一个 `Settings`）字号还是上次的。
- [x] 滚到 40 再滚一次不会溢出；`Ctrl+0` 回到 14。
- [x] 菜单三个入口都在，快捷键与 `帮助 → 快捷键…` 里列出的键一致。

## Comments

**为什么是共享对象而不是「保存到设置里，新建时读一次」。** 后者看似够用，但「读取时机」会变成第二个需要记住的约定：控制台在窗口构造时就建好了，新标签在任意时刻创建，改字号时已经存在的那些怎么办？共享实例把这些时序问题整个消掉——只有一个值，谁看都是同一个。

**为什么保留 −1 的层次。** 当前编辑器 14、控制台 13，是「代码是主角」的排版选择。若统一成同一个绝对值，控制台会比今天大一号，输出反而比代码抢眼。`secondary` 让一个旋钮既统一又保层次。

**参数默认值是内存实例，不是 `PrefsSettings`。** 单测里随手 `ConsoleView()` 不该往用户注册表写字号；`KtsIdlePanel` 的默认值同理。落盘只发生在 `IdleFrame` 显式传 `TextSize(PrefsSettings)` 的那一处，`--acceptance` 也就自然不碰注册表。

**状态栏必须回显。** 滚轮改字号是「没有对话框的配置」：不写一行字，用户无法确认到底是生效了还是滚了个寂寞，也看不到 40 pt 的上限已经顶住。
