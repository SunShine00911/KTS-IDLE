# 25: 运行参数按文档记忆

**What to build:** 「运行参数」对话框的初始值来自当前文档，而不是上一次在任意标签里输入的值。

**Blocked by:** —

**Status:** done

## 现象

`RunArguments` 是一格全局设置（`app/src/main/kotlin/ktsidle/app/RunArguments.kt:12-14`，键 `run/args`），`runWithArguments()` 直接读它当初始值（`KtsIdlePanel.kt:562`）。于是：

1. 在 A 标签用 `--input a.txt` 跑一次；
2. 切到 B 标签按 Ctrl+Shift+F5；
3. 对话框预填的是 `--input a.txt`——B 从没这么跑过。

`Arguments.parse` 之后 `--input a.txt` 会真的发给 B 的进程。用户最可能的动作是直接按回车，于是 B 收到了 A 的参数。

## 决策

见 **ADR-0030**：参数属于文档（跟着 `EditorTab`），已保存文档按归一化路径持久化，未保存文档只在内存，持久化仓库自己维护最近 10 个文档的顺序。

## 任务

- [x] `EditorTab` 加 `runArguments: String = ""`，存原始文本（对话框要显示用户写的引号）。
- [x] `loadScript` 打开文件时从仓库读入该文档的参数；`addTab()`（新建未保存）保持空串。
- [x] `PathIdentity` 加 `identity(path: String): String`：绝对化、归一化、Windows 小写化；`RunContext.sameAs` 改用它，`same` 也收敛成 identity 比较（三处原本各写一遍）。
- [x] `RunArguments` 改成按文档：`of(file: File?)` / `remember(file: File?, text: String)`；`file == null` 不持久化。
- [x] 键 = `run/args/` + SHA-256(`identity`) 前 16 字节的十六进制（32 字符）。不用路径原文：`Preferences` 的 `/` 在 Unix 上是节点分隔符、Windows 上反斜杠会被转义（ADR-0030 有实测）。
- [x] `Settings` 加 `remove(key)`，`MemorySettings` 与 `PrefsSettings` 都实现（后者用 `Preferences.remove`）。
- [x] `RunArguments` 自维护 `run/args/order`（`identity` 字符串，换行分隔，上限 10）；`remember` 时更新顺序，淘汰的项按同样方式算出键后用 `remove` 删掉。
- [x] `remember(file, "")` 删键并把该文档从 `order` 移除——空文本等于「没有参数」，不占 LRU 名额。
- [x] `runWithArguments()` 的初始值改为当前标签的 `runArguments`；确认后写回标签并持久化。
- [x] `writeTo` 在首次保存 / Save As 成功后把当前参数写到新路径的键下；旧键不删。
- [x] 关闭标签不删持久化；`newScript()` 不继承上一个标签的参数。
- [x] 不迁移旧的 `run/args` 键：升级后参数从空开始（理由见 ADR 的 Consequences）。
- [x] 更新 `RunArguments` 的 KDoc：原文那句「one global memory rather than one per file」是被本 ADR 推翻的立场，不能留着。

## 验收

- [x] `KtsIdlePanelTest`：两个标签各输各的参数，来回切换后对话框初始值各归各的；B 从没跳过 A 的值。
- [x] `KtsIdlePanelTest`：未保存文档按 Ctrl+Shift+F5 不报错，参数留在内存；Save As 后同一文本再打开对话框仍是那组参数。
- [x] `KtsIdlePanelTest`：关闭一个有参数的标签再打开同一文件，参数回来。
- [x] `RunArgumentsTest`：同一路径的两种拼写（`./`、大小写，Windows 上）共享一格。
- [x] `RunArgumentsTest`：写第 11 个文档后，第 1 个的键已被 `remove`（用 `MemorySettings` 的键集合断言）。
- [x] `RunArgumentsTest`：`file == null` 时 `of` 返回空串，`remember` 不写任何键。
- [x] `RunArgumentsTest`：先记住一段文本再清空，键被删除且 `order` 里没有该项。
- [x] F5 的行为完全不变：`runCurrentScript()` 默认仍是 `emptyList()`。
- [x] 既有 350 条用例全绿；`--acceptance` 的「Run with Arguments」5 步仍过（它们每次都输入，不依赖记忆）。

## Comments

实现与验收全部完成，365 条用例 0 失败 1 跳过（POSIX JobObject），`--acceptance` 通过。

**几处按 ADR 落地的细节：**

- `runWithArguments()` 里读标签的时机在 `documentForRun()` **之后**——Save As 正是在那一步给未命名文档分配路径，参数必须落到它最终使用的那个路径的键下，否则会写进一个不存在的键（原来 `null` 直接跳过持久化）。
- `writeTo` 只在**重新绑定**时迁移参数（`val rebinding = !tab.isBoundTo(target)`，在 `tab.file = target` 之前算）。普通 Ctrl+S 不再重复写一次键，也不会把该文档在 `order` 里往前挪。
- `PathIdentity.identity(Path)` 不自己做绝对化归一，它信任 `of()` 的结果；`identity(String)` 才归一化。这样 `same` 的三个重载和 `RunContext` 用的是同一套折叠，而代价是调用方必须已经过 `of()`——`RunContext.of` 与面板都满足。

**两处超出工单的改动（都是为了可断言）：**

- `MemorySettings.keys()`：淘汰与删键只能通过「键还在不在」来验证，`get` 返回 `null` 分不清「没写过」和「删掉了」。
- `PathIdentity.same` 的三个重载收敛成 `identity(left) == identity(right)`。原先 `same(Path, Path)` 自己 `toString()` 再比，`same(String, String)` 再写一遍，与新增的 `identity` 是第三份拷贝。

**测试补了工单没列的 3 条**：取消对话框不改标签、`identity` 的三种折叠行为（三处 `identity` 用例在 `PathIdentityTest`）、`RunArgumentsTest` 的键形态（必须是 32 hex，不能是路径）。

**行为变化（升级后用户可见）：**

- 旧的 `run/args` 键不再读取，参数从空开始（ADR-0030 已把它写成一次性代价）。
- 重命名文件后跨重启丢参数（会话内不受影响，键跟着标签）。
- 未命名文档在 Save As 前关掉，参数随标签消失。
