# 09: 最近打开只留 10 条，IDLE 留 21 条

**What to build:** 把 `RecentFiles` 的上限从 10 改成 21，与 IDLE 的字符表长度一致。

**Status:** done（2026-12-10，`RecentFilesTest` 绿）
**决策（2026-12-10，用户确认，按推荐）：** Q1 选 **(a) 21**。IDLE 的 21 不是挑出来的数，是 `ulchars`（`1-9` + `0` + `A-K`）的长度；老存储里最多 10 条，新条目往上加，**不需要迁移**。

## 现象

打开过 12 个脚本，第 11、12 个已经在「最近打开」里找不到了。IDLE 能留 21 个。

## 证据

IDLE `editor.py:967-968`：

```python
ulchars = "1234567890ABCDEFGHIJK"
rf_list = rf_list[0:len(ulchars)]
```

`len("1234567890ABCDEFGHIJK") == 21`（实测）。上限**就是这张字符表的长度**，没有配置键——21 不是挑出来的数，是 `1-9` + `0` + `A-K` 的必然结果：同一个字符既要当序号，又要在 21 条以内不重复。

我们 `RecentFiles.kt:15`：

```kotlin
private val limit: Int = 10
```

`KtsIdlePanel.kt:71` 用默认值构造，没有配置键。

**台账原写「Recent Files 级联（10 条…）」——那个 10 是我们自己的数字，被当成 IDLE 的行为了。**

## Q1（需要你定）：跟到 21，还是换个数

- **(a) 21（推荐）**：与 IDLE 一致，且理由可解释——序号表 `1-9 0 A-K` 刚好 21 个。改一个默认值，**不需要迁移**：老存储里最多 10 条，新条目往上加，超过 21 才淘汰。
- (b) 保持 10，只改显示（见 10）：条目少反而好选。但那样台账这一行得判 `不做` 并写理由，不能写 `对齐`——IDLE 有 21 条是事实。
- (c) 加配置键：多一个设置项，而 IDLE 自己都没给这个口子（`ulchars` 是硬编码）。

我倾向 (a)。若选 (b)，本工单关闭，台账行改判 `不做`。

## 要做的（若选 a）

- `RecentFiles.kt:15`：`limit: Int = 10` → `21`。
- 注释里写明 21 的来源（`ulchars` 长度），否则下一个人会以为是随手挑的数。

## 测试

- `RecentFilesTest`：连开 25 个文件 → `list().size == 21`，最新在前，第 22 个被挤掉。
- `RecentFilesTest`：老存储里有 3 条 → 再开一个变 4 条（回归，确认没有清空或重排）。
- `RecentFilesTest`：`remember` 已存在的路径 → 移到队首而不是新增（回归，与 limit 无关但同一段代码）。
- `KtsIdlePanelTest`：`recentItems().size` 与实际存入条数一致。

## 不做

- 不改存储格式（仍是 `Settings` 的 `recent/files` 键，`\n` 分隔）。
- 不做「清空最近列表」菜单项（IDLE 也没有）。
