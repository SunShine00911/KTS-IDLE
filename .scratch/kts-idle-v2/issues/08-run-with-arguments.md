# 08: Run with Arguments

**What to build:** `Run > Run with Arguments…` 打开一个单行输入框，按 shell 的直觉切分参数（支持单双引号），把结果作为运行上下文的一部分交给执行核心；上次用过的参数被记住。这是 S5 里 `args.size == 2` 的入口。

**Blocked by:** 07（参数要进握手，改参数才触发重置）

**Status:** done

## 任务

- [x] `Arguments.parse(text: String): List<String>` 加进 `:app`，纯函数、可单测：空白分隔；`"a b"` 与 `'a b'` 各自成为一个参数；`""` 产生一个空参数；反斜杠转义引号与反斜杠本身；未闭合的引号在末尾自动闭合而不是报错（用户的输入不该被拒绝，只需要可预期）。
- [x] 菜单 `Run > Run with Arguments…`（`Shift+F5`），对话框只有一个带历史提示的文本框，确定/取消；确定后立即运行当前文档。
- [x] 记住上次参数：`Preferences` 的 `run/args` 节点，按「全局上次」存（不同脚本共用一份，够用且不给每个文件建一份）。对话框打开时预填，并在下方用小字显示将要发出的参数个数。
- [x] 面板把参数一路传到执行核心：`runCurrentScript(args: List<String> = emptyList())` → `SessionController.runScript(source, path, args, onResult)` → `session.executeScript(source, path, args)`。
- [x] 参数与上次不同、或与执行进程上下文不符时，依赖 07 的重置路径；本工单**不要**另建判定。
- [x] 对话框打开时若文档未保存：先走保存流程，保存成功再开对话框；保存被取消就整个动作取消。
- [x] 菜单项在无文档焦点或运行中禁用（`SessionState.Busy/Restarting`）。

## 验收（对应 S5）

- [x] 对含 `println(args.size)` 与 `println(args.joinToString("|"))` 的脚本执行 Run with Arguments，输入 `a b`：控制台输出 `2` 与 `a|b`。
- [x] 输入 `"a b" c`：输出 `2` 与 `a b|c`。
- [x] 不改参数再 Run 一次：不出现「会话已重置」。
- [x] 改参数为 `x` 再 Run：出现「运行上下文已改变，会话已重置」，随后 `args.size` 为 `1`。
- [x] 关闭对话框（取消）：不运行、参数不变。
- [x] 重启应用后打开对话框：预填上次的 `x`。
- [x] `Arguments.parse` 的用例覆盖：空串、纯空白、`"a b"`、`'a b'`、`a "b c" d`、`"unterminated`、`a\\ b`。

## Notes

- 参数切分不要上 shell 解析器（引号、变量展开、重定向会一起进来）。只需要「按空白分组 + 引号保护」这一层，其余原样当字符串。
- 参数不是脚本内容，**不要**拼进源码，也不要走 `@file:` 注入；它只走握手。
- 记住的是原始文本而不是解析后的列表，这样用户下次打开看到的是自己写的引号形式。
- 对话框用 `JOptionPane.showInputDialog` 即可，不必自建 `JDialog`；但要设初值与标题「运行参数（按空白分隔，引号可保护空格）」。

## Comments

**`Shift+F5` 与 Stop 撞车。** 工单里写的 `Shift+F5` 在 02 就已经绑给 Stop，而且那条是「脚本卡死时唯一还能按的键」。改绑会把肌肉记忆和 S2 的结论一起推翻，所以 Run with Arguments 用 `Ctrl+F5`，Stop 不动。

**参数永远不拼进源码。** `Arguments.parse` 的结果只走 `executeScript(source, path, args)` 到握手。这样做的好处是「改参数」和「改文件」走同一条重置路径，不需要第二套判定；代价是第一次带参数运行时必然触发一次重建（`loadScript` 的预热用的是空参数）。

**空引用的一致性**：`""` 是一个真实的空参数（`a "" b` 得到三个），所以解析器用独立的 `started` 标记，而不是看 `StringBuilder` 是否为空。

**未闭合引号在末尾自动闭合**，末尾孤立的 `\` 原样保留——这两个选择都写成用例了。理由一样：用户的输入不做拒绝，只做可预期的读法。

**验收控制台的换行是 CRLF。** `println(args.size)` 的输出是 `2\r\na|b`，多行断言必须先去掉 `\r`，否则永远匹配不上。这一点只在 Windows 上暴露，正好是 S5 的运行环境。

**未覆盖：S5 的 Check 断言。** 规格里 S5 还要求「Check 只编译不执行」，但没有任何工单实现 Check（01–10、12 都没有），执行核心也没有「只编译」的入口。这不是 08 的遗漏，是工单切片的空洞，单独记在 `11-check-compile-only.md`。
