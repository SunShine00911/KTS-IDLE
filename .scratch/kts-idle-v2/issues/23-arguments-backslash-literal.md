# 23: 反斜杠只在它能转义时转义

**What to build:** Windows 路径 `C:\temp` 必须原样成为参数 `C:\temp`，不被解析成 `C:temp`。

**Blocked by:** —

**Status:** done

## 为什么单独一单

`Arguments.parse` 把 `\` 后面的**任意**字符都当转义目标（`app/src/main/kotlin/ktsidle/app/Arguments.kt:36`）。于是：

| 用户输入 | 现在得到 | 应该得到 |
| --- | --- | --- |
| `C:\temp` | `C:temp` | `C:\temp` |
| `-Dlog=C:\logs\a.log` | `-Dlog=C:logsa.log` | `-Dlog=C:\logs\a.log` |
| `\\server\share` | `\servershare` | `\\server\share` |

这不是「取舍不同」，而是实现违反了它自己的 KDoc——那里写着「anything the parser 'helpfully' expands becomes a value the user never typed」，可现在删掉的正是用户敲进去的字符。第一轮审查记录过「测试已固化该语义」，固化的是一条错误的语义。

## 任务

- [x] 转义只在下一个字符属于 `"`、`'`、空白时生效；其余情况 `\` 作为字面量保留。
- [x] 引号内沿用同一规则（现状 `\` 的处理在引号分支之前，不要改变这个次序）。
- [x] 更新 KDoc：转义是「为引号无法表达的情形留的出口」，不是通用的 C 风格转义。
- [x] 改 `ArgumentsTest.backslash escapes quotes and itself`，补 Windows 路径与 UNC 路径用例。
- [x] 参数对话框不加额外提示：解析正确之后，那个实时预览（`ScriptDialogs.kt:44`）显示的就是用户输入的值，再提示「注意反斜杠」反而制造疑虑。

## 验收

- [x] `Arguments.parse("C:\\temp")` = `listOf("C:\\temp")`（Kotlin 字面量里是 `C:\temp`）。
- [x] `Arguments.parse("C:\\\\temp")` 保留为 `C:\\temp`——`\\` 不再折叠成单个反斜杠，理由见 Comments。
- [x] `a\ b` = `a b`、`a\"b` = `a"b`、`'a\'b'` = `a'b` 全部保持不变。
- [x] `a\` 仍保留为 `a\`。
- [x] 既有 11 条用例除被修正的那条外全绿。

## Comments

**`\\` 不能转义自身——这是写测试时才暴露的。** 第一版规则是「`\` 转义 `\`、引号、空白」，`C:\temp` 与 `a\ b` 都对了，但 `\\server\share` 变成了 `\server\share`：UNC 路径以两个反斜杠开头，而 `\\` 同时被当作「写一个反斜杠」的方式，两者不能共存。

于是规则收紧为**反斜杠不转义自身**：它只是引号的逃生口。后果是旧的 `C:\\temp` 写法不再折叠成一个反斜杠，而是原样保留两个（那是错误路径，用户会立刻看出来）。这是刻意的取舍：让 UNC 可写优先于兼容一条为了绕 bug 而学到的写法。工单验收里那条「旧写法继续有效」据此作废，已改成断言它**不**折叠。

`Arguments.parse` 的圈复杂度因此涨到 15，触发 `detekt` 的 `CyclomaticComplexMethod`。没有给规则开口子：把转义判定提取成 `startsEscape(text, index)`，既给规则起了名字，也把三个条件移出状态机。

测试：`ArgumentsTest` 14 条（11 旧 + 3 新，其中一条改名）。
