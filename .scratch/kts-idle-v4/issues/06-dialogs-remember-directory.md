# 06: 打开 / 另存对话框不记目录

**What to build:** 文件对话框从「上次用过的地方」开始，而不是每次都从系统默认目录。

**Status:** done（2026-12-10）

## Comments

**起点优先级照决策实现，没有为了「更聪明」改顺序。** 上次目录压过当前文件目录，是因为用户刚在这堆文件里干过活；而「文档在哪就从哪开始」在打开第二个目录的文件时反而更绕。

**只记目录，不记文件。** `remember` 取 `parentFile`，并且只在它仍是目录时写入——一个指向已拔掉的移动盘或已删目录的记忆会在 `start` 里被跳过，退回下一档。

**`ScriptDialogs` 的两个入口都改成接收 `DialogDirectories`**，顺带把「保存对话框预选文件名」从 `File("script.kts")`（相对路径，落在 JVM 工作目录）改成起点目录下的 `current?.name ?: script.kts`。

**面板默认值仍是内存版**，与 `TextSize` / `EditorPreferences` 的约定一致：测试与 `--acceptance` 不写用户注册表，`IdleFrame` 才传 `PrefsSettings`。

## 现象

- `ScriptDialogs.kt:22-32`：`chooseScriptToOpen` 与 `chooseScriptToSave` 每次都 `chooser(...)` → `JFileChooser()`，从不设 `currentDirectory`。
- `:95` 的 `chooser()` 只设了 `dialogTitle` 与 `fileFilter`。`chooseScriptToSave` 设了 `selectedFile`（`current ?: File("script.kts")`），但那是文件，不是目录；`script.kts` 这种相对路径落在 JVM 的工作目录，对本项目的启动器来说就是安装目录。

后果：文档在 `D:\work\proj\a.kts`，按「另存为」从「文档」开始，用户每次都要重走一遍目录树；「打开」同样。

IDLE 的做法是两件事：对话框用当前文件所在目录作起点，并且复用同一个对话框对象（同一进程内保留上次位置）。我们两件都没做。

## 决策（Q4，2026-12-10）：落盘记上次目录，打开与另存共用一个槽

- 存进现有 `Settings`（`PrefsSettings` 落盘，测试用 `MemorySettings`），键 `dialogs/last-dir`。
- 起点优先级固定为：**上次目录（仍存在）→ 当前标签文件所在目录 → 用户主目录**。
- 「打开」与「另存」共用同一个槽：用户的心理是「我在这堆文件里干活」，而模板与输出分处两地是少数情况，为此多记一个键不值。
- 记住的时机是「选完文件之后」，不是「对话框打开时」——取消不该改变下次的起点。

- 起点优先级需要明确定义并写进代码注释，例如：上次目录 → 当前标签文件所在目录 → 用户主目录。
- 落盘就放进现有 `Preferences` 存储（`RecentFiles` 已经这么做，见 ADR-0043 一带的 Settings 体系），键名例如 `dialogs.lastDir`；不新建一套配置机制。
- 记住的是**目录**，不是文件；记住之前要校验它还存在（目录可能被删/被移动/在可移动磁盘上），不存在就退回下一优先级，不要弹错。
- 「打开」与「另存」是否共用一个记忆槽，也是一个要写清楚的决定：共用更符合「我在这堆文件里干活」的直觉，分开更符合「模板放一处、输出放另一处」。默认建议共用，但这条要在工单里写明而不是默认。

## 测试

- `ScriptDialogs` 现在是 `object` + 静态方法，测起来需要接缝：把「起点目录」抽成一个可替换的 provider，测试断言 provider 的选择逻辑，不真的弹窗。
- `ScriptDialogsTest` 或并入 `ScriptFilesTest`：上次目录不存在时退回当前文件目录；两者都不存在时退回主目录。
- 落盘版加一条：写入后重建 provider，读到的是同一个目录。

## 不做

- 不做「每个文件记住自己的目录」（per-file sidecar 已被 ADR-0045 排除，同一理由）。
- 不做最近目录列表 / 书签。
