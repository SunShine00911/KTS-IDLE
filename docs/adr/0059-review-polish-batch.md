---
status: accepted
---

# 审查打磨批：编码常显独立标签、BOM 重开、内存默认、窗口复用、打印缓存、路径同一与文案进表

2026-12-19 的审查回报了八处「不严重但欠打磨」的产品行为。它们各自都能单独解释成一句「看起来能用，但用户会撞到」，共同点是：以前只在 happy path 上验收，补丁把状态挂在了会被下一次刷新覆盖的地方，或把默认值留在了测试不该碰的真实注册表上。本决定把它们收成一批，不改菜单结构（除补一个编码项）、不改协议、不改文件格式。

## 事实

- ADR-0055 要求状态栏常显编码，实现只在打开/重载时写一次 `statusLabel`；任何 `SessionState` 变化都会由 `showState` 重写同一 label，于是编码在一次运行/启动状态变化后消失。状态栏没有独立的编码 label。
- `ScriptEncoding.rereadable` 列了 UTF-8 / GB18030 / UTF-16LE / UTF-16BE，没有 UTF-8 BOM。以纯 UTF-8 显式重开一个带 UTF-8 BOM 的文件时，`ScriptCodec.decode` 只按所选编码的 `bom` 剥离；`UTF8.bom` 是空数组，结果 `EF BB BF` 被解成 U+FEFF 留在缓冲区首字符。保存仍会把 U+FEFF 编回 BOM，字节往返是保住的，但编辑器里多了一个不可见字符。
- `KtsIdlePanel` 的 `runArguments` / `standardInput` / `recentFiles` 默认构造使用 `PrefsSettings`；`--acceptance` 只注入了字号与编辑器偏好，其余走默认，跑一次验收会把临时参数、标准输入、最近文件写进用户真实注册表；`searchPreferences` 与 `DialogDirectories` 同类。
- 每次 `Alt+F3` 都新建 `FindInFilesWindow`，其 `FindInFilesPanel` 在构造时就 `Executors.newSingleThreadExecutor`；每次「帮助」都新建 `JDialog`。重复打开会叠窗口；Find in Files 每开一次还消耗一条搜索线程。
- `PrintDocument.print` 每页都调用 `pagesOf`，每次从 `text` 重新折行并切页：N 页文档做 O(N²) 的整篇工作。
- `revealInEditor` 的裸文件名分支直接比较 `it.file?.name == path`，在 Windows 上 `DEMO.kts` 与 `demo.kts` 不相等，与全仓 `PathIdentity`（Windows 大小写无关）不一致；控制台 `file.kts` 文本本身只匹配小写 `.kts` 扩展名，不含路径的 `DEMO.kts:5` 会走到这条分支。
- 状态栏位置 label 固定写 `Ln x, Col y`，栈帧固定写 `  at`，`confirmDiscardPrompt` / `reportError` / `reportNotice` / `askCloseChoice` 的对话框标题写死 `KTS IDLE`，`Main` 的已运行对话框写死 `KTS Idle`：中文界面里这些是混合写法，英文/中文界面都不能随文案表切换。

## 决定 1：编码是状态栏的独立 label，不与会话状态共用

- 状态栏右侧增加 `encodingLabel`，文本走 `panel.encodingStatus`（`编码：{0}` / `Encoding: {0}`），内容是当前标签的 `tab.encoding.label`。
- 在标签切换、打开（含已打开文件再次选中）、重载、重开、保存/另存/转存改变编码、新建/关闭标签时刷新；`refreshTabTitles()` 一并刷新，另有显式调用兜住「同一标签再次打开」这类不触发页签事件的路径。
- `statusLabel` 继续承担短暂消息与 `openedStatus`（保留既有「已打开 x.kts · UTF-8」与混合行尾提示），因此既有「打开后状态栏名字与编码」断言不退化；`showState` 覆盖 `statusLabel` 不再遮蔽编码，因为编码根本不在那里。

## 决定 2：BOM 是标记，不是正文字符；菜单补 UTF-8 BOM

- `ScriptEncoding.rereadable` 改为 `UTF8, UTF8_BOM, GB18030, UTF16LE, UTF16BE`。文件 → 以编码重新打开新增「以 UTF-8 BOM 重新打开」一项，选它记住 BOM，保存写回 `EF BB BF`。
- `ScriptCodec.decode` 的显式编码路径也剥离文件头标记：若所选编码自身带 BOM 且字节以其开头，剥它；若所选是纯 `UTF8` 而字节以 UTF-8 BOM 开头，也剥 UTF-8 BOM。后者的语义是「按无 BOM 的 UTF-8 重新解释」，缓冲区不再出现 U+FEFF，保存自然不再写 BOM；想保留 BOM 的用户选 `UTF-8 BOM` 项。
- 探测路径行为不变（BOM 决定编码并剥离）。该修订取代 ADR-0055 决定 3 的「子菜单四项」与决定 1 的显式 UTF-8 解码语义；ADR-0055 其余决定不变。

## 决定 3：偏好对象默认内存，只有 `IdleFrame` 接真实存储

- `RunArguments` / `StandardInput` / `RecentFiles` / `SearchPreferences` 的构造默认值由 `PrefsSettings` 改为 `MemorySettings()`；`KtsIdlePanel` 的相应默认参数也显式用内存实例（与字号、字体、编辑器偏好、语言偏好一致）。
- `IdleFrame`（唯一生产入口）显式把 `PrefsSettings` 传给 `RunArguments`、`StandardInput`、`RecentFiles`、`SearchPreferences`，并保留原有的字号/字体/编辑器/目录/语言注入。生产持久化行为不变；测试与 `--acceptance` 无论传不传 store 都不会写用户注册表。
- `LanguagePreference` 默认仍是 `PrefsSettings`，因为 `Main` 启动失败路径在窗口构造前用无参 `LanguagePreference().resolve()` 读用户语言；`IdleFrame` 也显式传 store。

## 决定 4：Find in Files 与帮助窗口复用；搜索线程按需创建

- `KtsIdlePanel` 持有一个 `findInFilesWindow` 引用；`displayFindInFiles` 默认实现若已有可显示窗口则调用 `reopen(request)`：`FindInFilesPanel.reseed` 更新目录/通配/查询/四个勾选，清空旧结果与状态，并通过递增 `searchGeneration` 丢弃上一代在途搜索的 batch/completion。没有可显示窗口才新建。
- `FindInFilesWindow` 关闭按钮与 Esc 改为隐藏（`HIDE_ON_CLOSE` / `isVisible = false`），不销毁面板；真正的 `dispose()`（属主关闭）仍调用 `panel.close()` 释放资源。
- `FindInFilesPanel` 的 `kts-find-in-files` 单线程执行器改为首次搜索时懒创建；后续搜索与重开复用同一条线程；`close()` 关闭并清空引用。
- `HelpWindow` 成为面板持有的可复用对象：第一次 `show(html)` 创建 `JDialog`，之后若对话框仍可显示则更新 `JEditorPane.text` 并 `toFront()`，不再叠新窗口；关闭释放后下一次再创建。

## 决定 5：打印按版面输入缓存分页

- `PrintDocument.pagesOf` 缓存结果；缓存键包含 `font`、可打印区 `x/y/width/height`、字体度量关键字段（height/ascent/descent/leading/maxAdvance）与一个宽度探针（`stringWidth("Mg ")`）。键相同直接返回已折行分页结果；换纸/换字体/换度量重算。
- `print` 每页仍调用 `pagesOf`，但同一打印任务只折行分页一次；`PrintDocument.layoutBuilds()` 作为测试接缝断言多页任务只构建一次。

## 决定 6：裸文件名用 `PathIdentity` 比较

- `revealInEditor` 的裸文件名分支改为 `PathIdentity.same(file.name, path)`，与 `isBoundTo` / `ranFrom` 及核心运行上下文同一套身份规则：Windows 折大小写，其它平台保持大小写敏感。

## 决定 7：状态位置、栈帧与剩余对话框标题进文案表

- 新增 `panel.position`（`行 {0}, 列 {1}` / `Ln {0}, Col {1}`），状态栏位置 label 的初始值与 `showCaret` 都从它取。
- 新增 `diagnostic.frameNoLocation`（` 位于 {0}` / ` at {0}`）、`diagnostic.framePrefix`（` 位于 {0}（` / ` at {0} (`）、`diagnostic.frameSuffix`（`）` / `)`）；`diagnostic.libraryFrame` 中文改为 `[库] 位于 {0}{1}`，英文不变。可点击的 file:line 片段保持为单独 segment，链接范围不变。
- 新增 `dialog.reloadDiscardTitle`、`dialog.errorTitle`、`dialog.noticeTitle`、`dialog.unsavedCloseTitle`、`main.alreadyRunningTitle`，替换 `KtsIdlePanel` 与 `Main` 中写死的 `KTS IDLE` / `KTS Idle`。中文标题按语义本地化（重新加载 / 错误 / 提示 / 未保存的修改 / KTS Idle 已在运行），英文侧照实翻译。
- ADR-0057 的已知边界中「用户帧的 at」一条由本决定收掉；帮助正文与语言下拉自称原样保留的边界不变。

## Consequences

- ADR-0055 的「子菜单四项」变为五项（多 UTF-8 BOM），显式 UTF-8 重开会剥离 BOM 且下次保存去掉 BOM；`ScriptFilesTest` 增加两条 BOM 用例，`PanelFilesTest` 增加一条重开 BOM 用例，`MenuBarTest` 的编码菜单列表同步。
- 状态栏多一个 `encodingLabel`；`PanelSessionTest` 新增「会话状态改变后编码标签仍在、切换标签跟随」用例；`positionText()` 在中文界面变为 `行 x, 列 y`，既有 `PanelViewTest` / `PanelFindTest` / `--acceptance` 断言同步。
- 四个偏好类默认内存；`IdleFrame` 显式接线真实 store。`--acceptance` 不再触碰真实注册表。
- Find in Files 关闭变隐藏，窗口重开走 `reseed`；`FindInFilesPanelTest` 增加「重设字段不启动线程」用例。帮助窗口复用目前只能靠代码审查与手工验证（无头测试不建 JDialog）。
- 打印分页只做一次；`PrintingTest` 增加多页 `layoutBuilds() == 1` 用例。
- 裸文件名大小写仅在 Windows 折；新增 Windows 条件用例（非 Windows 自动跳过）。
- 栈帧/标题文案进表；`DiagnosticTextTest` / `ConsoleViewTest` / `SessionControllerTest` / `LanguageTest` / `--acceptance` 的中文/英文断言同步。
