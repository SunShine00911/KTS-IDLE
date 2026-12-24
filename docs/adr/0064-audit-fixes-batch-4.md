---
status: accepted
---

# 审查修复批（审计第四组）：单次替换的原子性、整词规则统一、流式尾部补发与控制台长行解析

2026-12-24 对成品代码的只读审查确认了 4 个现有测试覆盖不到的缺陷：单次替换在撤销栈里分成两步并会吞掉下一次键入、整词在查找条与文件内查找里存在三套互相矛盾的字母表、流式输出末尾不完整的 UTF-8 字节在运行结束时被静默丢弃、控制台右键解析长行时正则回溯可卡住 EDT。本批只修行为边界：不改协议字节布局、文件格式与界面结构。

## 决定 1：单次替换与其余程序化编辑一样是一次原子撤销

- `ScriptEditor.replace(range, replacement)` 改走 `replaceRangeRecorded(range.first, range.last - range.first + 1, replacement, labels["find.replace"])`：一次 `RangeEdit` 记录改前/改后文本，`typingRun` 清空，不再把 `remove` + `insertString` 作为两条 `DocumentEvent` 分别进撤销栈。
- 因此单次「替换」一次 Ctrl+Z 就撤回；替换文本恰为单个字符时，紧随其后的键入不会再被 `TypingRun` 吸收进同一条撤销记录。
- `FindController.replaceOne` 保持唯一入口不变；`replaceAll` 仍走 `applyTextEdit`。

## 决定 2：整词只有一套规则：`(?<![\p{L}\p{N}_$])(?:…) (?![\p{L}\p{N}_$])`

- `Search` 提供唯一的 `wholeWord(pattern)`：前后断言使用 Unicode 字母、数字、下划线与 `$` 组成的标识符字母表。`Search.compile` 的正则分支、`Search.literalMatches` 的字面量分支以及 `SearchInFiles.patternFor` 的字面量分支都调用它。
- 正则分支不再引入 `\b`：Java 的 `\b` 只认 ASCII 词字符，会让「正则 + 整词」搜 `变量`、`café` 等 Kotlin 合法标识符 0 命中，却让 `foo` 命中 `foo$`。
- 两个入口（查找条、Find in Files）、两种模式（字面量、正则）在非 ASCII 标识符与 `$` 上给出相同结果。

## 决定 3：运行结束时的残余不完整 UTF-8 字节按 U+FFFD 强制送出

- `ChunkedStream.finish()` 在 `drainAll()` 之后调用 `flushRemainder()`：把仍留在 `pending` 的字节按 `String(bytes, UTF_8)` 解码（产生 U+FFFD）经 `sink` 发送并清空，同样受每流字节上限约束；已经截断的流不再补发。
- 运行中 `flush()`/`drainAll()` 仍保留不完整字节等待后续写入补全；只有 `finish()` 是终点。这样 `System.out.write(0xE4)` 或进程被 Stop 切在多字节字符中间时，尾部不再静默丢失，与非流式回退路径的 `toString(UTF_8)` 行为一致。

## 决定 4：控制台位置解析消费前导分隔符，避免二次方回溯

- `LocationText.PATTERN` 改为 `(?:^|[\s"'()\[\]<>])([^\s"'()\[\]<>]+\.kts):(\d+)(?::(\d+))?`：候选前必须有一个分隔符（或行首），引擎在非分隔符位置立即失败，不再从长 token 的每个偏移重试整个候选。
- 匹配结果的捕获组编号不变，长 token 之后的合法 `file.kts:line` 仍能找到；`ConsoleMenu` 的右键状态判定因此不再在 60 KB 无空白单行上随长度平方变慢。

## Consequences

- 新增/更新用例：
  - `ScriptEditorEditingTest`（单次替换一次撤销、单字符替换不被后续键入吞并）、`PanelFindTest`（替换条「替换」按钮一次撤销）。
  - `SearchTest`（非 ASCII 标识符与 `$` 的整词跨字面量/正则用例）、`SearchInFilesTest`（同一文件内两种模式整词结果一致）。
  - `ChunkedStreamTest`（末尾截断多字节序列与孤立续字节补发 U+FFFD）。
  - `LocationTextTest`（10 万字符单 token 的耗时回归、长 token 后仍能解析位置）。
- 文案不新增：单次替换的撤销标签复用既有 `find.replace`。
- 不在本批：`Search` 的 `\b` 其他用法（如有）不在此列；`LocationText` 的解析范围与「第一个有效位置」语义不变。
