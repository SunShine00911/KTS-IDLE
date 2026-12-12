# KTS IDLE v9 — 规格：高亮粒度（补 `DEFINITION`，再补三类类型着色）

**Status:** 交付（2026-12-13），三单全绿。版本落点：`0.2.0-alpha.5`，与 v8 同批发（发行说明 2026-12-13 已写，尚未发标签）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0054](../../docs/adr/0054-highlight-granularity-and-probe-forms.md)，台账第 1 节「定义名单独配色（`DEFINITION` tag）」行

## Problem Statement

编辑器只染六类：关键字、字符串、字符、数字、注释、注解。函数名、类型名、类型参数全混在正文里。

读 IDLE 的 `colorizer.py` 时发现这不是「还能更好看」，而是**一处漏掉的对齐**：`config-highlight.def:15` 有 `definition-foreground`，`colorizer.py:373` 遇到 `def` / `class` 就把紧随的标识符打上 `DEFINITION` tag，每套主题都为它单列颜色。按 ADR-0044 的维护规则（「`对齐` 是结论，不是目标」），这一项当前落在 `补`，已从「Configure IDLE → Highlighting」行拆出。

另外三类（类型引用、类型参数、字符串模板）是**超出** IDLE 的，按 ADR-0044 的门做了显式豁免：它们服务的是同一个「一分钟看懂一段 Kotlin」场景。

## Solution

判据是 ADR-0054 决定 B：**词法 + 两个状态位**（上一个 token 是什么、上一个非空白字符是什么），不建语法树、不引入第二份 Kotlin 语法。

| # | 工单 | 现象 | 状态 |
| --- | --- | --- | --- |
| 01 | [声明名与类型名：`DECLARATION_NAME` / `TYPE_REF` / `TYPE_PARAMETER`](./issues/01-declaration-and-type-names.md) | 函数名、类名、类型名与正文同色 | `done`（2026-12-13） |
| 02 | [字符串模板：把 `${…}` 切成 `STRING_TEMPLATE`](./issues/02-string-templates.md) | 字符串是一整块绿，`${}` 里的表达式看不出边界 | `done`（2026-12-13） |
| 03 | [上色取色表与台账改判](./issues/03-paint-and-ledger.md) | 新 token 还没有颜色；台账那行仍是 `补` | `done`（2026-12-13） |

## 依赖与顺序

01 → 02 → 03。01 与 02 都改 `KotlinSyntax.tokenize` 的主循环，先后分开做；03 依赖前两单产生的 `TokenKind`。

## 范围之外

- **函数调用名不染色**：ADR-0054 决定 B 的第二条「不加」，与 ki 的明确分歧（`Foo(` 是构造器还是函数，词法器不知道）。
- **变量名不染色**：IDEA 默认也不染。
- **主题（4 套配色）**：台账仍 `延后`，与粒度是两件事。
- **增量着色**：现状是 250 ms 防抖后整篇重词法；本批不改变复杂度。
- **`${}` 内侧能补全**：掩码显式把 `STRING_TEMPLATE` 算作字面量（ADR-0054 Consequences），放它出来是另一个行为变化，要另立票。
- **ANTLR / PSI**：ADR-0054 `Considered options` 已排除。

## 完成标准

- [x] 三单的用例全绿，**且都是 `fastTest`**：新增用例不启动子进程，一律不打 `@Tag("process")`（ADR-0035）。
- [x] `./gradlew detekt :core:fastTest :app:fastTest` 绿；交付前跑一次 `./gradlew build`。
- [x] 台账「定义名单独配色（`DEFINITION` tag）」行从 `补` 改判 `对齐`，行尾附测试名与日期（03 内做）。
- [x] **发版那一轮**：`docs/releases/0.2.0-alpha.5.md` 的「已知变化」里写一句——函数名与类名开始单独配色（对齐 IDLE），另有类型名与 `${}` 两类超出 IDLE 的新颜色。（2026-12-13 写入，见该文第 4 节。）
