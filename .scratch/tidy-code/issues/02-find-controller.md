# 02: 把查找搬进 FindController

**What to build:** `KtsIdlePanel` 里的查找/替换/转到行一簇（7 个字段 + 约 200 行）搬进自持的 `FindController`，面板只保留转调的同名方法。

**Status:** done

## 结果

`FindController` 落在 `app/src/main/kotlin/ktsidle/app/FindController.kt`：7 个字段（`matches`/`index`/`compiled`/`error`/`query`/`inConsole`/`foundIn`）与 9 个方法搬走，`init` 里接管 `FindBar` 的 7 个回调，构造参数是「当前编辑器」「键盘是否在控制台」两个读值与「写到状态栏」「弹通知」两个出口——不持有面板引用。

面板保留 `showFind` / `hideFind` / `findSelection` / `findBarView` 四个同名转调，公开 API 与测试接缝未动。`detekt` + `:app:fastTest` 绿，703 例不变。


## 现象

面板里这七个字段只在查找路径上读写，却躺在主类里占着生命周期：

```kotlin
findMatches: List<IntRange>   // KtsIdlePanel.kt:111
findIndex: Int                // :112
findCompiled: Search.Compiled?// :115
findError: String?            // :118
findText: String              // :119
findInConsole: Boolean        // :1584
findSourceText: String        // :1737
```

动作侧共 14 个成员：`showFind`/`hideFind`/`findSelection`/`findNext`/`selectAllMatches`/`replaceCurrentMatch`/`replaceAllMatches`/`refreshMatches`/`ensureMatches`/`updateFindCounter`/`surface`/`refreshSourceFromFocus`/`focusInFindBar`/`preferredFocusInConsole`，加上 `wireFindBar`、`findBarView`、`openFindInFiles`、`openHit` 与 6 个 `find*Action`。

边界已经切得不错（`FindSurface`、`ConsoleFind`、`FindBar` 都在），缺的只是把「谁持有匹配列表」这件事从面板挪出去。

## 要做的

- 新增 `app/src/main/kotlin/ktsidle/app/FindController.kt`：

```kotlin
internal class FindController(
    private val bar: FindBar,
    private val surface: () -> FindSurface,      // 每次现建，切标签不会留在旧编辑器上
    private val consoleHasFocus: () -> Boolean,  // 测试接缝仍在面板上
    private val report: (String) -> Unit         // 状态栏只收一句话
)
```

- 搬走七个字段与十个私有方法；`report(...)` 取代 `statusLabel.text = ...`；`consoleHasFocus` 由面板注入，保留 `consoleHasFocus` 这个测试接缝。
- 面板保留 `showFind`/`hideFind`/`findSelection`/`findBarView` 等同名方法，函数体改为转调——172 个用例与 `Acceptance.kt` 一行不改。
- `findAction`/`replaceAction`/`findNextAction`/`findPreviousAction`/`findSelectionAction` 的构造留在面板（菜单与快捷键只在一处登记，ADR-0031），body 转调控制器。

## 不做

- 不动 `FindSurface` 的接口、不动 `Search` 的算法、不动 `FindBar` 的布局。
- 不把「转到行」搬进控制器：它只碰编辑器的光标，没有状态，搬过去只是换个地方读 `currentTab()`。留在面板。

## 验收

`./gradlew detekt :app:fastTest` 通过，703 例不变；`FindBarTest`、`KtsIdlePanelTest` 里查找相关的 30 余例逐条仍绿。
