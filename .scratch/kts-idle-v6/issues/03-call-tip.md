# 03: 调用提示

**What to build:** 打 `greet(` 时在光标下方给一行参数提示：用户函数显示参数名与类型（kotlin-reflect），库函数退化成 `(...)`。

**Status:** ready-for-agent（2026-12-11）

## 现象

- 现在打 `greet(` 没有任何提示，参数名只能靠记忆或翻到定义处。
- IDLE 的 `calltip.py` 在 `(` 释放后按 `popupwait` 自动弹，`Ctrl+\` 强制弹，`)` 释放时刷新（`editor.py:270-271`）；我们两边都没有。

## 要做的

### 1. 取签名（core，01 已铺好路）

- 01 的 `KtsSession.callTip(callee)` 返回**已格式化**的一行（或 `null`）。
- 格式化在 core 侧做，因为它依赖反射拿到的 `KParameter`：
  - 用户函数：`fun greet(name: String, times: Int = …)`——参数名、类型、有默认值时加 `= …`（不要真的求默认值）。
  - 库函数 / 拿不到 kotlin 元数据：`greet(...)`。
  - 可变参数：`vararg items: String`。
  - 泛型只印声明上的类型变量名（`T`），不展开上界。
- 纯函数 `CallTip.format(name, parameters)` 单独可测。

### 2. 弹窗

`CallTipWindow`：`JWindow` + 一个 `JLabel`（单行，HTML 只为换行服务；不用 `JToolTip`，它的显示时机不受我们控制）。

- `setFocusableWindowState(false)`，不吃焦点、不抢键盘。
- 位置在光标那一行的下方；下方放不下翻到上方。宽度超屏就截断并加省略号。
- 只读、不可选中（选中会把焦点带走）。

### 3. 触发与关闭

| 事件 | 行为 |
| --- | --- |
| `Ctrl+\` | 强制显示（IDLE 的 `force-open-calltip`） |
| 输入 `(` 后 **2000 ms** 无输入 | 自动显示 |
| 弹窗开着时输入 `,` | 重新请求一次（参数位置变了，提示不变但可以让服务端将来做高亮；本版只是重取） |
| 输入 `)`、`Esc`、光标移出这一行、运行开始、切换标签 | 关闭 |
| 请求回来时限定符已经变了 | 丢弃 |

- 门控同 02：只在 `Ready` 且不在运行时请求。
- 与补全弹窗**互斥**：任一方打开时，另一方的触发先关掉对方（两个 `JWindow` 叠在光标处会互相遮挡）。
- 编辑菜单加「显示调用提示」一项（IDLE 的 `Show C_all Tip` 在 Edit 菜单，`mainmenu.py:59`），加速键 `Ctrl+\`；菜单是快捷键的唯一登记处（ADR-0031）。

### 4. 解析「callee」

- 光标前若紧跟 `(`，取 `(` 之前那截「标识符 + 属性链」；`greet(` → `greet`，`p.greet(` → `p.greet`。
- 链里含 `()`（`foo().greet(`）→ 不发请求（与 01 的「不求值」同一条边界）。
- 前缀是空白、运算符或字符串内 → 什么都不做（要复用 `KotlinSyntax` 的词法判断「光标是否在字符串/注释里」，别在字符串里弹提示）。

## Q3（需要你定）

**重载显示几条？**

- (a) 只显示第一条，末尾加 `（还有 N 个重载）`——最省版面，与 IDLE 的单行提示最接近。
- (b) 最多叠 3 行，每行一个重载。
- (c) 全部显示，超出滚动。

建议 **(a)**：v6 的目标是「能看见参数名」，不是「重载选择器」；真要选重载是签名的另一件事（IDLE 也没有）。

## 测试

- `CallTipFormatTest`（core，纯函数）：普通参数、默认值、`vararg`、泛型、无参数 `()`、`null` 名字。
- `ScriptNamespaceTest` +1：用户 `fun greet(name: String, times: Int = 1)` 的 `callTip("greet")` 含两个参数名且**不含**隐式接收者；`File(...)` 之类退化成 `(...)`。
- `KtsIdlePanelTest`：`Ctrl+\` 后弹窗模型可见；输入 `)` 后关闭；请求回来前光标已移走则不显示；补全弹窗开着时按 `Ctrl+\` 先关补全。
- 不做 Robot 级用例（同上，`JWindow` headless 不构造）。

## 不做

- 不做参数高亮（当前第几个参数）、不做签名里的 `@JvmOverloads` 展开、不做「跳到定义」——IDLE 也没有，且跳定义要编译器分析。
- 不解析源码文本里的 `fun` 声明：kotlin-reflect 给的参数名更准（多行签名、注释、字符串里的干扰都不用管）。
