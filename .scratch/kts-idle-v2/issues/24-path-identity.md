# 24: 路径比较统一走 PathIdentity

**What to build:** 同一份文件的不同大小写拼写，只能开一个标签、只能命中一个跳转、只占最近文件里的一格。

**Blocked by:** —

**Status:** done

## 为什么单独一单

`RunContext` 早就做了归一化：`toAbsolutePath().normalize()` 加 Windows 上 `ignoreCase`（`core/src/main/kotlin/ktsidle/core/RunContext.kt:30-37`）。但 app 层是四处各自为政的字符串相等：

| 位置 | 后果 |
| --- | --- |
| `KtsIdlePanel.kt:359` 打开去重 | `C:\Demo.kts` 与 `c:\demo.kts` 开出两个缓冲，改一份另一份不知道 |
| `KtsIdlePanel.kt:440` 覆盖检查 | 拼写不同即判定为「保存到新路径」，跳过「别人改过」的确认 |
| `KtsIdlePanel.kt:739` 诊断跳转 | 控制台点错误行没反应，因为 owner 匹配不上 |
| `RecentFiles.kt:25,31` | 最近文件出现两条同一文件的记录 |

同一个概念（「这是不是同一个文件」）有五种实现，其中一种是对的。修法不是把正确的那份复制五次，而是让 core 把它公开出来。

## 任务

- [x] core 新增 `PathIdentity`：`same(Path, Path)` 与 `same(String, String)`，绝对化 + 归一化 + Windows 忽略大小写。
- [x] `RunContext` 改用它，删掉自己那份 `pathsEqual` 与 `isWindows`。
- [x] 面板三处、`RecentFiles` 两处改用 `PathIdentity.same`（面板侧收成 `EditorTab.isBoundTo` 两个重载）。
- [x] `PathIdentity.same(String, String)` 对非法路径（`InvalidPathException`）退回字符串比较，不让一个坏路径把打开文件整个打断。
- [x] 新增 `PathIdentityTest`；`KtsIdlePanelTest` 加一条大小写重复打开（Windows 专用，非 Windows 跳过）。

## 验收

- [x] `PathIdentity` 认为 `./a/kts.kts` 与 `a/kts.kts` 相同（`@TempDir` 下构造）。
- [x] Windows 上 `C:\Demo.kts` 与 `c:\demo.kts` 相同；非 Windows 上不忽略大小写。
- [x] `KtsIdlePanelTest`：同一文件先按原拼写、再按全大写拼写 `loadScript`，标签数仍为 1。
- [x] `RecentFilesTest`：`remember` 两种拼写后，列表里只有一条。
- [x] 既有用例全绿（`RunContext` 的行为不变，只是换了实现位置）。

## Comments

**面板侧没有直接调 `PathIdentity`，而是给 `EditorTab` 加了 `isBoundTo`。** 三处调用点原本长这样：`documents.firstOrNull { it.file?.absolutePath == ... }`。换成 `PathIdentity.same` 会变成 `it.file?.let { f -> PathIdentity.same(f.absolutePath, ...) } == true`，读起来比原来更绕。`isBoundTo(File)` / `isBoundTo(String)` 把「这个标签是不是绑在那份文件上」这个真实问题命名了，调用点反而更短：`documents.firstOrNull { it.isBoundTo(file) }`。

**`InvalidPathException` 的降级不是防御性编程，有具体入口。** `revealInEditor` 的路径来自诊断里的 `path` 字段，那是 `__FILE__` 的派生值；脚本能拿到它，就也能把它改成别的东西。`Path.of` 在 Windows 上对 `<`、`|` 这类字符直接抛，不接住就是一个点错误行却崩窗口的动作。降级成字符串比较，最坏结果是「跳不到」，不是「打不开文件」。

**`SwallowedException` 是 detekt 抓到的。** 最初的写法是 `catch (invalid: InvalidPathException) { null }`，`invalid` 从头到尾没被读——规则报得对。改成 `runCatching { of(path) }.getOrNull()`：同样是吞，但意图写在方法名里，也免掉一个永远不用的绑定。

测试：`PathIdentityTest` 5 条、`RecentFilesTest` 6 条（+1）、`KtsIdlePanelTest` 69 条（+1，Windows 上执行）。
