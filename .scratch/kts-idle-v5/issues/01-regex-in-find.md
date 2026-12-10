# 01: 查找/替换缺正则，连带丢 `\1` 组展开与编译错误定位

**What to build:** 查找条加第三个勾选 `正则`（默认关），非正则路径保持现状不变。

**Status:** done（2026-12-10）

**结果（按 Q1 三项落地，其中一项与 IDLE 不一致，见下）：**
1. `Search.Options.regex`（默认关）。`Search.find` 返回 `Result(ranges, error, compiled)`；正则路径先按原文编译（错误偏移落在用户实际打错的位置），再按整词包裹。
2. 替换走 `Search.expand`：`\0` 整段、`\1..\9` 组、`\\` → 一个反斜杠，其余反斜杠原样。`ScriptEditor.replaceAll(edits: List<Pair<IntRange, String>>)` 支持逐段不同替换文本，仍是**一次** `applyTextEdit`，所以 `Ctrl+Z` 一次撤回。
3. 编译失败写进计数位（`模式错误 @1：Unclosed group`），面板不抛异常；`SearchInFiles` 编译失败写进对话框状态栏，且**不读任何文件**（`scannedFiles = 0`）。
4. `FindBar` / `FindInFilesWindow` 各加第三个勾选 `正则`；查找条打开文件内查找时，把当前三个勾选作为种子传过去。

**与 IDLE 不一致的一处（已知差异，不改）：** IDLE 在「整词 + `(?i)foo`」时报 `global flags not at the start`，因为 Python 要求全局标志在模式最前、而整词包裹把 `\b(?:` 放在前面。Java 允许内联标志出现在模式中间，所以我们直接命中。这属于我们多给的能力，记进台账措辞，不人为复刻那条错误。

**决策（2026-12-10，用户确认，三项均按推荐）：**
1. **`\1` 只做 `\1..\9` 与 `\0`**，不做 `\g<name>` 命名组——那要自己解析 `m.expand` 的语法，日常重排用不到。
2. **整词 + 正则同用时自动包 `\b(?:pat)\b`**；仅当模式自带 `(?i)` 这类全局前缀时报错（IDLE `getcookedpat` 的原样行为）。不采用「两个勾选同选就禁用整词」，那会多一个交互状态。
3. **错误提示放计数位**，不新开一行红字——为一次报错把查找条从两行改三行不值。

## 现象

IDLE 的查找面板有三个并列勾选（`searchbase.py:172-176`）：

```
options = [(engine.revar, "Regular expression"),
           (engine.casevar, "Match case"),
           (engine.wordvar, "Whole word")]
```

我们做了后两个（`FindBar.kt:32-33` 的 `caseBox` / `wordBox`），第一个没有。`Search.kt` 顶部注释把这件事写成了设计选择：

> No regular expressions: the field is a search box, not a query language, and a user typing `(` should not get a syntax error.

这个理由只支持「默认关闭」——IDLE 的正则也是默认关的，用户不勾就不会有语法错误。它不支持「不存在」。

连带丢的两件，都在同一个勾选后面：

- **编译错误定位**（`searchengine.py:84-101`）：正则模式下先按**原样输入**编译一次，让 `re.PatternError.pos` 落在用户实际打错的位置；组合 `Whole word` 时若模式里带 `(?i)` 这类全局前缀，报专门提示（`global flags not at the start` → `global flags like (?i) cannot be used with the "Whole word" option`）。
- **替换的组展开**（`replace.py:108-118`）：`_replace_expand` 只在正则模式走 `m.expand(repl)`，也就是 `\1`；非法替换表达式就地报 `Invalid Replace Expression`。

我们的替换是字面量：`ScriptEditor.replace(range, replacement)`（`:422-430`）与 `replaceAll(ranges, replacement)`（`:436-444`）都只接受 `String`，`replaceAll` 用 `replaceRange` 逐段贴同一串替换文本，没有「按匹配展开」的位置。

后果：改脚本时最常用的两个动作——「把所有 `val x` 改成 `var x` 并保留后半句」、「把 `a.b(c)` 重排成 `b(a, c)`」——做不到，只能一个个手改。

## 要做的

- `Search.Options` 加 `regex: Boolean = false`；`findAll` 分两条路：`regex` 为假走现有 `indexOf`（一个字都不改），为真走 `Regex.findAll`，返回的区间必须仍是「不重叠、左到右」。
- `FindBar` 加第三个 `JCheckBox("正则")`，与另外两个一样触发 `onQueryChanged`；`SearchInFiles` / `FindInFilesWindow` 同步（它们共用同一套 `Options`，`FindInFilesWindow.kt:50-51`）。
- 编译失败不许抛到界面线程：捕获 `PatternSyntaxException`，把 `index`（字符偏移）与 `description` 放到查找条的计数位置（`FindBar.setCounter` 已有该位置），例如 `模式错误 @3: Unclosed group`。
- 替换改成「按匹配展开」：`replaceAll` 需要一个 `(MatchResult) -> String` 或等价的回调，而不是一个固定串。`\1` 是 Python 语法，Kotlin 侧要自己转成 `$1`（顺带处理 `\$`、`\\`），转换器单独可测。

## Q1（需要你定）

1. **`\1` 做到哪一步**：(a) 只支持 `\1..\9` 与 `\0`（够覆盖日常重排）；(b) 再支持 `\g<name>` 命名组（IDLE 靠 `m.expand` 天然支持，Kotlin 要额外解析）；(c) 先不做组展开，只做正则在查找侧生效——那样替换仍是字面量，价值砍半。
2. **`整词` 与 `正则` 同用**：IDLE 是把模式包成 `\b(?:pat)\b`（`getcookedpat`），并在模式自带全局前缀时报错。我们照做（自动包裹），还是在两个勾选同选时禁用「整词」并说明？
3. **错误提示落点**：计数位（最省事，不占版面）还是查找框下方一行红字（更显眼，但要把查找条从两行加到三行）？

我倾向 1(a)、2 自动包裹、3 计数位——理由都是「跟 IDLE 行为对齐且不加新控件」。

## 测试

- `SearchTest`（新或扩）：
  - `regex=false` 时 `(` 不报错，按字面找不到东西
  - `regex=true` 时 `\d+` 命中，区间不重叠（`aaa` 用 `a+` 得 1 段不是 3 段）
  - 非法模式 `(` → 不抛异常，错误信息带偏移 1
  - `整词` + `正则` 同用：`\bfoo\b` 的行为与手工包裹一致
- `FindBarTest`：勾选在界面与 `options()` 之间双向一致
- `KtsIdlePanelTest`：替换走 `\1` 后文本正确，且一次 `Ctrl+Z` 全撤回（沿用现有整体撤销）

## 不做

- 不做多行模式（`(?s)`）开关、不做替换预览——IDLE 都没有。
- 不改正则引擎本身：Java/Kotlin 的 `Regex` 与 Python `re` 在少数构造上不同（如 `\Z`、占有量词），这类差异记进台账措辞，不试图抹平。
