# 40: 最近文件剔除已经不存在的路径

**What to build:** 刷新「最近打开」菜单时，把磁盘上已经不存在的条目剔掉，并写回存储。

**Blocked by:** —

**Status:** done

## 现象

`RecentFiles.remember/forget` 只在打开与保存时被调用（`RecentFiles.kt:25-34`），`list()` 从不检查文件是否还在。删掉、改名、被 `git clean` 掉的脚本会一直躺在菜单里，点开才报「文件已不存在」。

删一个文件、再开一个，菜单里就会出现两条死条目，而且它们占着 10 条的名额。

IDLE 每次更新列表时逐个 `os.path.exists` 剔除，并限制 20 条（`editorlib/editor.py:966-975`）。

## 决策

剔除放在**读菜单的那一刻**（`refreshRecentMenu`），不放在 `list()` 里：

- `list()` 是纯存储读取，`RecentFilesTest` 的六条用例拿的都是没有真的建出来的路径（`build/tmp/recent-scripts/a.kts`），测的是顺序、去重、上限。让它开始查文件系统，这六条会一起变成「测存在性」。
- 名字叫 `prune()`，做一件事：`list()` → 过滤 `isFile` → 有变化才写回 → 返回过滤后的列表。写回是必需的，否则死条目永远占着名额，只是不显示。

`openRecent` 里那条「文件已不存在」的分支**保留**：菜单展开到点击之间文件可能被删，那是竞争，不是可以在刷新时修掉的状态。

## 任务

- [ ] `RecentFiles.prune(): List<File>`，有变化才 `save`。
- [ ] `KtsIdlePanel.refreshRecentMenu` 改用 `prune()`。
- [ ] 保持 `openRecent` 的缺失分支与它的提示不变。

## 验收

- [ ] `RecentFilesTest`：记住两个、删掉一个 → `prune()` 只返回活着的那个；新建一个 `RecentFiles` 读到的也只剩一个（写回生效）。
- [ ] `RecentFilesTest`：全部都在时 `prune()` 不改写存储（用 `MemorySettings` 的写入计数或对比原始字符串）。
- [ ] `KtsIdlePanelTest`：删掉文件后重建面板 → 菜单里没有它（既有用例测的是点击时剔除，新增一条测刷新时剔除）。

## 不做

- 不做后台线程预检：10 条 `isFile` 与菜单刷新同一个动作，拆成异步会让菜单先显示死条目再收起，比现在更晃。网络盘断开时的卡顿记在这里，真撞上再改成懒检查。
- 不自动清理「改名后的旧路径」：改名与删除在文件系统层面无法区分，都按「不存在」处理就够了。

## Comments

实现与验收完成（2026-12-07）。`RecentFiles.prune()`：`list()` → 过滤 `isFile` → 有变化才写回；菜单刷新时调用。

- **没有塞进 `list()`**：既有六条用例拿的都是没真的建出来的路径，测顺序、去重、上限；让 `list()` 开始查文件系统会把它们一起变成存在性测试。
- 新增的 `CountingSettings` 就是为「没变化不写回」这条断言准备的——只对比字符串证明不了没写，因为写回的内容与原来一样。
- `openRecent` 的缺失分支保留：菜单展开到点击之间文件可能被删，那是竞争，刷新时修不掉。
- 已知代价：网络盘断开时 10 次 `isFile` 可能卡住菜单刷新（与 IDLE 的 `os.path.exists` 同性质）。真撞上再改成懒检查。
