# 02: 补全弹窗与两个触发

**What to build:** 一个候选弹窗 + `Ctrl+Space` 与 `.` 后 2000 ms 两个触发；编辑器与控制台底栏都能用（IDLE 的 Shell 也是 `EditorWindow`，补全对两者同时生效，`pyshell.py:870`）。

**Status:** done（2026-12-11：`.editor.Candidates` / `.editor.CompletionText` / `CompletionController` + `SwingCompletionView`、菜单两项、编辑器与底栏共用一套；`:app:test` 708 例全绿。**未完成一项**：§7 的中文 IME 实测需要真人按键，见 Comments）

## 现象

- 编辑器没有 `Ctrl+Space` 绑定，按下无动作；`.` 之后也没有任何反馈。
- `KotlinSyntax.KEYWORDS` 是 private（`KotlinSyntax.kt`），界面拿不到关键字表。
- 01 交付后 `KtsSession.complete(qualifier)` 能给出名字，但**没有任何东西把它变成一次按键的结果**。

## 要做的

### 1. 候选合成（纯逻辑，先测这个）

`app/src/main/kotlin/ktsidle/app/editor/Candidates.kt`：

- 输入：服务端名字表、关键字表、当前前缀。
- 规则：去重 → 前缀过滤（`startsWith`，先区分大小写，命不中再忽略大小写）→ 排序（忽略大小写，同长按字典序）→ 上限 **100**（多的在弹窗里滚动也读不完，IDLE 也有 `maxlines` 一类的量）。
- 前缀为空时给整张表；**原前缀本身不特殊对待**（补全不是展开词，ADR-0040 的循环语义不搬过来）。
- 纯函数，没有 Swing 依赖。

### 2. 弹窗

`CompletionWindow`：`JWindow` 里一个 `JScrollPane(JList)`。

- `setFocusableWindowState(false)`，**不吃焦点**，否则用户一按 `Ctrl+Space` 光标就离开编辑器。
- 位置按 `JTextComponent.modelToView2D(caret)` 算，落在光标左下；屏幕下沿放不下就翻到上方。
- 高度自适应，超过 12 行就滚动；宽度按最长候选算，封顶 320 px。
- 视觉：等宽字体，选中行用系统高亮色；**不做**图标、不做文档预览。

### 3. 触发

| 触发 | 行为 |
| --- | --- |
| `Ctrl+Space` | 强制打开；前缀为空也打开（列当前命名空间的全部名字） |
| 输入 `.`（或 `?.`）后 **2000 ms** 无输入 | 打开成员补全；限定符取光标前那截「标识符 + 属性链」 |
| 弹窗已开着时继续输入 | 按新前缀重算候选；候选为空则**关闭**，不响铃（与括号高亮的决定一致，ADR-0040） |

- 定时器用 `javax.swing.Timer`，2000 ms 与 IDLE 的 `popupwait`（`config-extensions.def:7`）同值；任何光标移动、任何非本次输入的文档变更、任何运行开始，都取消它。
- **门控**：`controller.state is SessionState.Ready` 且 `!controller.isBusy` 才发请求；否则什么都不做（状态栏不提示——补全是一个「顺手」动作，为它弹一句「会话未就绪」比不弹更吵）。
- 请求在 EDT 之外发出（`KtsSession.complete` 会阻塞到协议往返结束），回来时再 `runOnEdt` 画窗；两次请求之间用户可能已经移动光标，**回来时校验当前光标位置与限定符仍是发出时那个**，不是就丢弃。

### 4. 交互

- `Up`/`Down`/`PageUp`/`PageDown` 移选中项，`Enter` 提交，双击提交，`Esc` 关闭。
- 提交＝用候选替换「光标前的标识符」那一段；若候选以 `(` 结尾（不预期出现，纯防御）不自动补括号。
- 关闭后焦点回到原来的文本组件与光标位置。

### 5. 两个文本面

- 编辑器：`ScriptEditor` 的 `inputMap` 加 `Ctrl+Space`；`.` 的定时器挂在文档监听上。
- 控制台底栏：`ReplInput` 的 `JTextArea` 同样接一个；注意它已有 `Enter`/`↑↓`/`Esc`（`Esc` 在等输入时是结束输入），弹窗打开时这些键先由弹窗消费，弹窗关闭后恢复原语义。
- 两处共用同一个 `CompletionController`，避免出现「编辑器里能用、控制台里手感不同」的两套实现（ADR-0047 在查找上踩过这个坑，直接复用那条教训）。

### 6. 菜单项

编辑菜单加「显示补全」一项（IDLE 的 `S_how Completions` 在 Edit 菜单，`mainmenu.py:57`），加速键就写 `Ctrl+Space`。菜单是快捷键的唯一登记处（ADR-0031），别只在 `inputMap` 里绑一个隐形的键。

### 7. 已知风险：Ctrl+Space 与中文输入法

Windows 的中文 IME 普遍用 `Ctrl+Space` 切换中英文，按下时可能**先被系统吃掉**，应用根本收不到。IDLE 也绑这个键，但它是 Tk，IME 行为不同。

- 先实测一次（微软拼音 + 搜狗各一次），把结果写进 PR 描述。
- 若确实被截获：菜单项照留，另给一个不冲突的加速键（建议 `Ctrl+Shift+Space`），**不要**去抢 IME 的键——抢不过，还会让用户以为程序坏了。

### 8. 关键字

把 `KotlinSyntax.KEYWORDS` 从 private 改成 `internal`，或在 `Candidates` 里放一份由它导出的只读集合——**只开一个口**，别复制第二份词表。

## Q2（需要你定）

**只有一个候选时，要不要直接插入？**

- (a) 永远显示列表（哪怕只有一条）——与 IDLE 的 Ctrl+Space 行为一致，所见即所得。
- (b) 自动触发（`.` 之后）只有一条就直接插入；`Ctrl+Space` 仍显示列表。
- (c) 一律直接插入。

建议 **(b)**：自动弹的是「我大概知道要写什么」，一条就是答案，再让用户按一次 Enter 是白费；而 `Ctrl+Space` 是「让我看看有什么」，列表本身就是答案。

## 测试

- `CandidatesTest`：前缀过滤（大小写两轮）、去重、关键字合并、100 条截断、空前缀。
- `CompletionControllerTest`（无窗口）：`Ctrl+Space` 请求一次并显示；`.` 后 2000 ms 才请求；再输入改变前缀会重算；候选为空关闭；光标移动后回来的旧结果被丢弃；非 `Ready` 不请求。
- `KtsIdlePanelTest`（`FakeSession` 给固定候选表）：`Ctrl+Space` → Enter 插入正确文本；Esc 不改文本；`Ctrl+Space` 后移动光标再让结果回来 → 不显示。
- `ReplInputTest`：底栏同样插入，且 `Esc` 在非等待输入时关闭弹窗而不是清空。
- 不做 Robot 级用例：弹窗是 `JWindow`，headless 下不构造；测的是控制器与插入结果。

## 不做

- 不做模糊匹配（`grt` → `greeting`）、不按使用频率排序、不做文档预览、不补括号——IDLE 都没有，先不发明。
- 不缓存候选表；不预取。
- Tab 触发不在本单，见 04。

## Comments

### 2026-12-11 交付

**Q2 按建议 (b)。** 自动触发（`.` 之后）只有一个候选就直接插入并关窗；`Ctrl+Space` 永远显示列表，哪怕只有一条。分叉点在 `CompletionController.accept`：插入前还要求光标仍在发出请求的位置、限定符仍是那一个（`stillAt`），否则丢弃——弹窗晚到 200 ms 时用户已经在打字，这时候替他插入是替他做决定。

**落了什么。** 四层，各自可测：

- `app/src/main/kotlin/ktsidle/app/editor/Candidates.kt` —— 纯函数：去重（服务端名字在前，关键字补后）→ 前缀过滤（先区分大小写，一个都不中再忽略大小写重来）→ 排序（忽略大小写，同长按字典序）→ 上限 100。**不做**模糊匹配、不按频率排序。
- `app/src/main/kotlin/ktsidle/app/editor/CompletionText.kt` —— 从文本 + 光标算出 `qualifier` / `prefix` / 替换起点。用 `KotlinSyntax.literalMask` 判断光标是否在字符串或注释里；链里带 `(` 的（`foo().`）直接空，与 01 的「不求值」同一条边界。
- `CompletionController` + `CompletionView`（`SwingCompletionView`）—— 控制器不认识 Swing，`JWindow` 全在 view 里，所以 `CompletionControllerTest` 用一个记录用的假 view 就能测全部行为（headless 不构造 `JWindow`）。
- `KtsIdlePanel` —— 每个标签页一个控制器、底栏一个，`completionAction`（「显示补全」Ctrl+Space）进编辑菜单（ADR-0031：菜单是快捷键的唯一登记处）。两处共用同一个实现，这是 ADR-0047 在查找上踩过的坑。

**键位状态。** 弹窗打开时把 `UP` / `DOWN` / `PAGE_UP` / `PAGE_DOWN` / `Enter` / `Esc` 临时改写进文本组件的输入表，关窗时**逐条还原**（不是清空重绑），所以底栏原有的 `Esc`（等输入时结束输入）在弹窗关掉后语义不变——`ReplInputTest` 的 `completion in the footer inserts and Esc closes only the popup` 钉的就是这个。

**没做完的一项：§7 的中文 IME 实测。** `Ctrl+Space` 在微软拼音 / 搜狗上极可能被系统先吃掉。这需要真人在真机上按两次键，我这边起不了 IME，所以**没有**替它下结论，也**没有**先手加 `Ctrl+Shift+Space`（工单说清楚了：确认被截获再加，别去抢 IME 的键）。这一项留给 PR 描述，也是本单唯一没勾的验收项。

**测试。** `CandidatesTest` 6 例（大小写两轮、去重合并、空前缀排序、100 条截断、空命名空间只剩关键字）；`CompletionTextTest` 9 例（尾点、半截成员、裸前缀、空行、调用型链、字符串/注释内、反引号接收者、callee 的两种取法）；`CompletionControllerTest` 9 例（Ctrl+Space 一条也显示、`.` 等延时、续打重算前缀、空答案关窗、光标移走后旧答案丢弃、非 Ready 不问、Enter 替换、Esc 不动文本、字符串里不问）；`KtsIdlePanelTest` +4（插入、Esc 不改文本、光标移动后不显示、开调用提示时先关补全）；`ReplInputTest` +1。

