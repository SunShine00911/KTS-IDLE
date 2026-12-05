# 25: 运行参数按文档记忆

**What to build:** 「运行参数」对话框的初始值来自当前文档，而不是上一次在任意标签里输入的值。

**Blocked by:** —

**Status:** ready-for-agent

## 现象

`RunArguments` 是一格全局设置（`app/src/main/kotlin/ktsidle/app/RunArguments.kt:12-14`，键 `run/args`），`runWithArguments()` 直接读它当初始值（`KtsIdlePanel.kt:562`）。于是：

1. 在 A 标签用 `--input a.txt` 跑一次；
2. 切到 B 标签按 Ctrl+Shift+F5；
3. 对话框预填的是 `--input a.txt`——B 从没这么跑过。

`Arguments.parse` 之后 `--input a.txt` 会真的发给 B 的进程。用户最可能的动作是直接按回车，于是 B 收到了 A 的参数。

## 决策

见 **ADR-0030**：参数属于文档（跟着 `EditorTab`），已保存文档按归一化路径持久化，未保存文档只在内存，持久化仓库自己维护最近 10 个文档的顺序。

## 任务

- [ ] `EditorTab` 加 `runArguments: String = ""`，存原始文本（对话框要显示用户写的引号）。
- [ ] `loadScript` 打开文件时从仓库读入该文档的参数；`addTab()`（新建未保存）保持空串。
- [ ] `PathIdentity` 加 `identity(path: String): String`：绝对化、归一化、Windows 小写化；`RunContext` 的比较也可以改用它，避免两处各自 `toString()`。
- [ ] `RunArguments` 改成按文档：`of(file: File?)` / `remember(file: File?, text: String)`；`file == null` 不持久化。
- [ ] 键 = `run/args/` + SHA-256(`identity`) 前 16 字节的十六进制（32 字符）。不用路径原文：`Preferences` 的 `/` 在 Unix 上是节点分隔符、Windows 上反斜杠会被转义（ADR-0030 有实测）。
- [ ] `Settings` 加 `remove(key)`，`MemorySettings` 与 `PrefsSettings` 都实现（后者用 `Preferences.remove`）。
- [ ] `RunArguments` 自维护 `run/args/order`（`identity` 字符串，换行分隔，上限 10）；`remember` 时更新顺序，淘汰的项按同样方式算出键后用 `remove` 删掉。
- [ ] `remember(file, "")` 删键并把该文档从 `order` 移除——空文本等于「没有参数」，不占 LRU 名额。
- [ ] `runWithArguments()` 的初始值改为当前标签的 `runArguments`；确认后写回标签并持久化。
- [ ] `writeTo` 在首次保存 / Save As 成功后把当前参数写到新路径的键下；旧键不删。
- [ ] 关闭标签不删持久化；`newScript()` 不继承上一个标签的参数。
- [ ] 不迁移旧的 `run/args` 键：升级后参数从空开始（理由见 ADR 的 Consequences）。
- [ ] 更新 `RunArguments` 的 KDoc：原文那句「one global memory rather than one per file」是被本 ADR 推翻的立场，不能留着。

## 验收

- [ ] `KtsIdlePanelTest`：两个标签各输各的参数，来回切换后对话框初始值各归各的；B 从没跳过 A 的值。
- [ ] `KtsIdlePanelTest`：未保存文档按 Ctrl+Shift+F5 不报错，参数留在内存；Save As 后同一文本再打开对话框仍是那组参数。
- [ ] `KtsIdlePanelTest`：关闭一个有参数的标签再打开同一文件，参数回来。
- [ ] `RunArgumentsTest`：同一路径的两种拼写（`./`、大小写，Windows 上）共享一格。
- [ ] `RunArgumentsTest`：写第 11 个文档后，第 1 个的键已被 `remove`（用 `MemorySettings` 的键集合断言）。
- [ ] `RunArgumentsTest`：`file == null` 时 `of` 返回空串，`remember` 不写任何键。
- [ ] `RunArgumentsTest`：先记住一段文本再清空，键被删除且 `order` 里没有该项。
- [ ] F5 的行为完全不变：`runCurrentScript()` 默认仍是 `emptyList()`。
- [ ] 既有 350 条用例全绿；`--acceptance` 的「Run with Arguments」5 步仍过（它们每次都输入，不依赖记忆）。

## Comments

待补。
