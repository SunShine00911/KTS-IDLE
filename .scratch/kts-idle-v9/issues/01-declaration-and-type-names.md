# 01: 声明名与类型名：`DECLARATION_NAME` / `TYPE_REF` / `TYPE_PARAMETER`

**Status:** done（2026-12-13，`KotlinSyntaxTest` +14；`:app:fastTest` 770、`:core:fastTest` 144、detekt 零报告、`./gradlew build` 绿 1m28s）
**来源:** [ADR-0054](../../../docs/adr/0054-highlight-granularity-and-probe-forms.md) 决定 B；IDLE `config-highlight.def:15`、`colorizer.py:373`；台账第 1 节「定义名单独配色（`DEFINITION` tag）」行
**Blocked by:** 无

## 要什么

`KotlinSyntax.tokenize` 增三类 token，全部由「上一个 token + 上一个非空白字符」两个状态位推出，不建语法树、不引入解析器依赖。

| 新类别 | 认法 |
| --- | --- |
| `DECLARATION_NAME` | `fun` / `class` / `interface` / `object` / `typealias` 之后紧跟的标识符 |
| `TYPE_REF` | 进入类型位置之后的标识符（含点链与泛型实参） |
| `TYPE_PARAMETER` | 声明头 `<…>` 里被声明的那个标识符 |

**进入类型位置的四个入口**

1. `:` —— 两个例外方向相反，别写成同一个判断：**Elvis 看前一个字符**（`a ?: b`，前一个非空白是 `?`），**`::` 看后一个字符**（`::foo` 的后一个字符是 `:`）。`@file:` 不在这里处理——它已被注解 token 整段吃掉，词法器走不到那个 `:`。
2. `as` / `as?` / `is` 关键字之后（跳过 `as` 后面可选的 `?`）。
3. 声明头里 `<` 与配对 `>` 之间（`fun <T> f()`、`class Box<T>`）。
4. `typealias NAME =` 之后的等号右侧，直到行尾。

**在类型位置里走多久**

吃标识符、`.`、`?`、`<`、`>`、`[`、`]`、空白与换行（类型可以折行），并且：

- `,` 只在尖括号深度 > 0 时继续（`Map<String, Int>` 继续；`f(x: Int, y: Int)` 在逗号处退出，否则 `y` 会被当成类型）。
- `(` 继续并把圆括号深度 +1，`)` 在深度 > 0 时继续并 −1，否则退出——`val h: (Int) -> Boolean` 要能走完，`fun f(x: Int) = 1` 的收括号要能让状态机开门。
- `->` 继续（函数类型的箭头）。
- `=`、`{`、`}`、`;` 退出。
- 关键字里只让 `in` / `out` 继续（`List<out T>` 的投影修饰），其余关键字退出——`val x: Int` 换行后遇到 `val` 必须停，否则下一行整行被染色。

**`=` 的两个角色要分清**：默认是退出；只有当「这次的声明关键字是 `typealias` 且它的名字已经被吃掉」时，`=` 才**开启**类型位置（`typealias Names = Map<String, Int>`）。这两个状态是两回事，别用「上一个字符是 `=`」这类判断糊过去。

**`TYPE_PARAMETER` 只认声明位**

只有紧跟在 `<` 或同一层 `,` 之后的那个标识符算 `TYPE_PARAMETER`；它 `:` 之后的界（`T : Comparable<T>`）算 `TYPE_REF`。

**已知近似，写进代码注释**：类型参数在**使用**处（`fun <T> f(x: T)` 的第二个 `T`）一律报 `TYPE_REF`，不做符号表。IDEA 会给它单独的颜色，那需要知道「这个名字是不是类型参数」——本批不做。

## 不做

- **`val` / `var` 的属性名**：变量名不染色（ADR-0054 决定 B）。
- **`import` 路径**：`import kotlin.collections.List` 不进类型位置。要染得先定「import 该不该压暗」，是另一个取舍。
- **函数调用名**：`println(` 里的 `println` 不染（ADR-0054 明确不加）。
- **`<` 当泛型的猜测**：非声明头的 `<` 一律当小于号（`if (a < b)` 不许出 `TYPE_PARAMETER`）。假阳性比漏染更伤。

## 用例

`KotlinSyntaxTest` 加**助记符**写法（抄 ki 的 `KotlinHighlighterTest`）：一个 `mnemonicOf(text)` 把每个 token 位置换成类别字母，未覆盖的字符原样保留。

字母表：`k`=KEYWORD、`s`=STRING、`c`=CHAR、`m`=COMMENT、`n`=NUMBER、`a`=ANNOTATION、`D`=DECLARATION_NAME、`T`=TYPE_REF、`P`=TYPE_PARAMETER（`$`=STRING_TEMPLATE 留给 02）。**没有 token 覆盖的字符原样保留**——所以参数名 `name` 在下面的期望串里还是 `name`，不是一串 `n`（`n` 是数字）。

```kotlin
assertEquals("kkk Ddddd(name: TTTTTT) = name", mnemonicOf("fun greet(name: String) = name"))
```

- 五个声明关键字各自带出 `D`：`fun` / `class` / `interface` / `object` / `typealias`（`enum class Foo` 的 `class` 也算）。
- **`object : Runnable` 没有名字**：`object` 之后第一个非空白不是标识符，「待认名字」当场作废，`Runnable` 是 `T` 而不是 `D`（`companion object {` 同理，判据一样）。
- `:` 进类型：`val x: Map<String, List<Int>>` 整条链与两层实参都是 `T`。
- 函数类型：`val h: (Int) -> Boolean` 里 `Int`、`Boolean` 都是 `T`。
- `as` / `as?` / `is` 进类型：`x as String`、`o as? Int`、`when (v) { is Int -> 1 }`。
- 两个例外：`a ?: b` 与 `::foo` 都不进类型（断言后面那个标识符不是 `T`）。
- `typealias Names = Map<String, Int>`：`Names` 是 `D`，右侧是 `T`。
- 声明头的 `<T>` 是 `P`；`fun <T : Comparable<T>> f(x: T)` 里界是 `T`，`x: T` 也是 `T`。
- 非声明头的 `<`：`if (a < b) c` 里没有 `P`。
- 参数名不是 `D`：`fun f(x: Int)` 的 `x` 无色。
- 折行类型：`val x:\n    Int` 里 `Int` 是 `T`。
- 字符串、注释、字符里的 `fun` / `:` 不进分类（`"fun a: b"` 整段是 `s`）。
- 既有不变量必须仍绿：tokens 有序、不重叠、在界内（`tokens are ordered non-overlapping and in bounds`）。

- 2026-12-13 交付：`TokenKind` 增三项；类型位置的状态收在私有 `TypePosition`（角度 / 圆括号 / 声明头 / 期望操作数），主循环只留「声明关键字 + 是否在类型里」两个局部量。
- 三条期望串最初写错（`List<Map<K, V>>` 里 K/V 是**类型位置上的名字**该是 `T`；`if` 是两字符不是三；`as?` 的 `?` 不是 token），逐条按实际输出改正——错的都是期望，不是实现。
- 复审发现一处真 bug：`class Box<T>` 的声明头在名字**之后**，而名字一被吃掉 `declaring` 就被清空，于是 `<` 认不出来。改成「名字吃完 `declaring` 不清，靠 `nameTaken` 区分」，`fun <T> f` 与 `class Box<T>` 两种顺序都成立。

## Comments

- **为什么不用「看到标识符就问它像不像类型」**：`:` 在 Kotlin 里几乎只出现在类型位置（三元不存在、命名实参用 `=`、标签用 `@`、`when` 分支用 `->`），所以「入口 + 退出集合」这套状态机够用，不需要知道任何名字的含义。漏洞只有三个：`?:`、`::`、`@file:`。前两个的判据方向相反（一个看前、一个看后），第三个由注解 token 提前吃掉——这是这张单里最容易写成「两个 `:` 都不进」却漏掉 `::` 第一只冒号的地方，用例里两种都钉。
- **逗号的规则是这张单里最容易写错的一行**：`Map<String, Int>` 与 `f(x: Int, y: Int)` 长得很像，区别只在尖括号深度。用例里两种都有。
- **换行要吃、关键字要停**：类型可以折行，而下一行开头的 `val` 必须让状态机关门。这条靠「关键字里只放行 `in`/`out`」实现，别用缩进或行首判断。
