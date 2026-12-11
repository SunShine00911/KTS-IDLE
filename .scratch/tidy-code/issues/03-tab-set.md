# 03: 把标签状态搬进 TabSet

**What to build:** 面板用四个并行集合维护标签（`documents`、`tabHeaders`、`completionByTab`、`callTipByTab`）外加一个 `JTabbedPane`，每次增删都要手工让五处保持一致。把这些集合与「按组件找标签 / 按下标找标签 / 同步标题」收进 `TabSet`。

**Status:** done

## 结果

`TabSet` 落在 `app/src/main/kotlin/ktsidle/app/TabSet.kt`：四个并行集合（`documents`/`tabHeaders`/`completionByTab`/`callTipByTab`）换成一张 `Map<EditorTab, Extras>`，「删了标签忘删三个映射」从可能的 bug 变成不可能。`cycleTab(step)` 删除，改 `cycle(1)` / `cycle(-1)`；`closeTab` 里四行删除合成 `forget(tab)`；`closeCompletions`/`closeCallTips` 合成 `closeAids()`。

关闭时三选一、`forgetSession`、`discardScratch`、补空标签这些**策略**仍留在面板——`TabSet` 只管集合与索引。`detekt` + `:app:fastTest` 绿，703 例不变。


## 现象

```kotlin
private val documents = mutableListOf<EditorTab>()            // KtsIdlePanel.kt:121
private val tabHeaders = mutableMapOf<EditorTab, TabHeader>() // :123
private val completionByTab = mutableMapOf<EditorTab, CompletionController>() // :126
private val callTipByTab = mutableMapOf<EditorTab, CallTipController>()      // :127
private val tabs = JTabbedPane()                              // :136
```

`addTab`（:320）一次写四处，`closeTab`（:553）一次删四处，`syncTabTitle`（:631）同时写 `setTitleAt`+`setToolTipTextAt`+header 的两处——漏一个就是标题不同步或控制器泄漏。`tabOf(component)`（:425）靠线性扫 `documents` 反查组件。

## 要做的

- 新增 `app/src/main/kotlin/ktsidle/app/TabSet.kt`，持有上述五个成员，提供：
  `add(tab)` / `remove(tab)` / `select(tab)` / `selectIndex(i)` / `current()` / `of(component)` / `indexOf(tab)` / `all()` / `size` / `forget(tab)` / `syncTitle(tab)` / `syncAllTitles()`。
  `TabHeader` 与两个 controller 的映射用同一张 `Map<EditorTab, TabExtras>` 存，避免「删了标签忘了删三个映射」。
- 面板保留 `tabCount()`/`tabTitles()`/`tabHeader(i)`/`selectedTabIndex()`/`currentTab()`/`selectTab(i)` 等测试接缝，函数体转调 `tabs.current()` 之类。
- **策略留在面板**：关闭时的三选一对话框、保存、`forgetSession`、`discardScratch`、以及「关掉最后一个标签要补一个空标签」的顺序全部不动——`TabSet` 只做集合与组件的一致性，不做决定。

## 不做

- 不把 `addTab` 里的编辑器构造（`ScriptEditor(textSize)` + 三个偏好）搬进 `TabSet`：那三行是面板对 `editorPreferences` 的解读，搬过去等于让 `TabSet` 认识偏好。
- 不动 `EditorTab` 的字段与语义。

## 验收

`./gradlew detekt :app:fastTest` 通过，703 例不变；标签相关的用例（`KtsIdlePanelTest` 的 ticket 09 / ADR-0033 / ADR-0031 段，`MenuBarTest`）逐条仍绿。
