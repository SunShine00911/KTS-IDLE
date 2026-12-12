# 03: 上色取色表与台账改判

**Status:** done（2026-12-13，新建 `KotlinHighlighterTest` 9 条；台账改判 `对齐`；同一轮的 770 / 144 与 build 绿）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 B；IDLE `config-highlight.def:15`（`definition-foreground= #0000ff`）
**Blocked by:** 01、02

## 要什么

**取色表**（`KotlinHighlighter`）加四行。**不加进 `Palette`**：那个文件的类注释写明了理由——语法主题是一张要整体读的表，把六种 token 色一个个抽到调色板里，会让一张主题散成半张表。`Palette.INK` 仍是未分类文本的默认色。

| token | 颜色 | 依据 |
| --- | --- | --- |
| `DECLARATION_NAME` | `#0000FF` | 直接取 IDLE 默认主题的 `definition-foreground`——这一项是对齐，不是自选 |
| `TYPE_REF` | `#267F99` | 与 IDLE 无关，超出项。青，离关键字蓝（`#0033B3`）足够远，不与字符串绿撞 |
| `TYPE_PARAMETER` | `#7A3E9D` | 紫。比类型引用低一档存在感，避免 `List<Map<K, V>>` 里满屏跳色 |
| `STRING_TEMPLATE` | 字符串绿 + **加粗** | 同色加粗：模板里通常是变量名，靠字重区分而不新增色相，色板不膨胀 |

`STRING_TEMPLATE` 需要 `StyleConstants.setBold`，这是现有 `attributes(color)` 之外的第一个非颜色属性——加一个重载，别把 `applyTo` 写成分支堆。

**新测试 `KotlinHighlighterTest`**（`app/src/test/kotlin/ktsidle/app/editor/`）。`KotlinHighlighter` 至今没有测试，`applyTo` 的正确性全靠人眼。用 `DefaultStyledDocument`（纯内存，headless 可跑）断言：

- 每类 token 的起始偏移上 `StyleConstants.Foreground` 是对应值，`STRING_TEMPLATE` 另有 `StyleConstants.Bold`。
- 未被分类的文本是 `Palette.INK`（`applyTo` 先整篇刷 plain）。
- **幂等**：对同一文档连续 `applyTo` 两次，第二次不改变任何字符的属性（钉住「先刷 plain」这一步没被将来的人删掉）。
- 一次混合断言：`fun greet(name: String) = "hi ${name}"` 上，`greet` 是声明名色、`String` 是类型色、`${name}` 是加粗绿、`fun` 是关键字色。

**台账**（`docs/idle-parity.md` 第 1 节）

- 「定义名单独配色（`DEFINITION` tag）」行：`补` → `对齐（v9-03 绿，2026-12-1X）`，判定列补测试名 `KotlinHighlighterTest`，并把「我们还多染类型引用 / 类型参数 / 字符串模板三类」写进该行（超出项在这里留一句话就够，ADR-0054 已给豁免理由）。
- 模块表 `colorizer.py` 行**不动**：它的 `对齐（换实现）` 判的是着色调度（ADR-0054 Consequences）。

**发版说明**不进本单，见 spec 的完成标准最后一条。

## 不做

- **主题（4 套配色 + 自定义）**：仍 `延后`。
- **给 `ScriptEditor` 加端到端断言**：编辑器走的就是 `highlighter.applyTo(styledDocument)`，本单已直接测这一层；`ScriptEditorTest` 再测一遍是同一个断言写两处。
- **深色模式**：没有深色模式。

## 用例

- `KotlinHighlighterTest` 上述四条（可拆成 6–8 个 `@Test`）。
- `KotlinSyntaxTest` 01、02 的用例保持全绿（本单不改词法器）。
- 台账行改判后，`tools/idle_inventory.py` 的朴素字符串检查仍能过（它只查 IDLE 的英文标签是否在台账里出现；本单不删任何标签）。

- 2026-12-13 交付：取色表加四行；`attributes(color, bold)` 重载；`KotlinHighlighterTest` 9 条（含旧六色回归、两次 `applyTo` 不叠加、编辑后重绘不掉字重）。台账第 1 节该行 `补` → `对齐（v9-03 绿）`。
- 复审指出「幂等」那条对「先刷 plain」是假绿：文本不变时两次重绘本来就一样。已补 `repainting after an edit drops weight the text no longer earns` 真正钉住那一步（`$` 改成 `p`，花括号的粗体必须掉）。
- 加粗与台账「粗体（font-bold）」行的 `延后` 冲突，已核实并分开记：那条指整篇换粗体（IDLE `FontPage` 勾选），本条是按 token 给模板加粗。量过 Monospaced 12/13/16/20 pt 加粗前后 `charWidth`、`getHeight` 一致，几何不动；ADR-0054 加了同日期附注，台账那行同步写明这条例外。

## Comments

- **`#0000FF` 不是审美选择**：它是 IDLE 默认主题的 `definition-foreground`。换成「看起来更舒服的蓝」就等于把一个对齐项降级成自定义项，台账那行也就不该写 `对齐` 了。
- **`STRING_TEMPLATE` 用加粗而非新色相**：正文只有六种颜色时再加第七种，读起来像语法彩灯；而模板里的内容本就是「同一个表达式的一部分」，字重比色相更贴合「这是字符串里的代码」这件事。
