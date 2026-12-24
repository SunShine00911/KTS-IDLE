---
status: accepted
---

# 审查修复批（审计第五组）：安全调用链补全、折叠区尾行颜色归属与首行空行编辑边界

2026-12-24 对成品代码的只读审查又确认了 3 个现有测试体系覆盖不到的缺陷：写 `p?.x` 时补全与调用提示直接失效、无尾换行的 stderr 在普通通知关闭折叠区后以普通输出颜色显示、光标停在以空行开头的文件第 0 位时注释/缩进/反缩进会抛 `StringIndexOutOfBoundsException`。本批只修行为边界，不改协议、文件格式与 ADR-0050 的「反射可及」补全能力边界。

## 决定 1：安全调用 `?.` 在 `CompletionText` 归一化为普通 `.`

- `CompletionText` 新增 `normalize(chain)`：在反引号之外把 `?.` 改写为 `.`，并拒绝任何未跟随 `.` 的 `?` 与未闭合的反引号；反引号标识符内部的字符原样保留。
- `completionAt` 与 `calleeAt` 共用该归一化。于是 `p?.`、`p?.xy`、`p?.a?.xy`、`p?.greet(` 分别给出与普通点链一致的 `CompletionAt` 与 callee，Core 侧 `ScriptNamespaceSupport.segments` 的 `a.b.c` 语法不必扩展，也不引入执行用户代码的新路径。
- 非法链仍返回 null：`p?`、`p??.`、`foo()?.greet(`、`foo().greet(` 与字符串/注释内的文本。

## 决定 2：折叠区的 `pendingStyle` 随每一段无尾换行追加同步更新

- `FoldedRegions.append` 在把无换行的尾部文本追加到 `region.pending` 时同步写 `region.pendingStyle = style`，与遇到完整换行时的更新保持对称。
- `close()` 用 `pendingStyle` 为末行补齐 `\n` 时，stderr 末行因此仍是错误色；此前 `pendingStyle` 只在完整换行处更新，无尾换行的 `appendError("warn")` 会被随后的普通通知改成 `Output` 颜色。

## 决定 3：行范围起点在 `selectionStart == 0` 时直接为 0

- `LineEdits.lineRange` 的起点改为 `if (selectionStart <= 0) 0 else text.lastIndexOf('\n', selectionStart - 1) + 1`。
- 原实现在 `selectionStart == 0` 时仍从下标 0 向前找 `\n`；对以 `\n` 开头的文件得到 `start = 1`、`end = 0`，`1 until 0` 是 `IntRange(1, -1)`，`range.last + 1 == 0`，调用方 `substring(1, 0)` 抛 `StringIndexOutOfBoundsException`。空行本身无需注释/缩进，修后返回空范围且文档不变。

## Consequences

- 新增回归用例：`CompletionTextTest`（安全调用链补全、链式调用提示、反引号内 `?`、非法 `?` 与调用链）、`ConsoleViewTest`（无尾换行 stderr 颜色保持、2000 帧深层堆栈诊断渲染）、`LineEditsTest`（首行空行上的光标编辑）。
- 排除的候选与未决项：`Search` 的正则 Unicode 大小写折叠经测试确认正常；`KtsIdlePanel.saveCopyAs` 不补末尾换行是 `PanelFilesTest` 固化的策略差异，需产品语义决策而非直接按 bug 修；`ConsoleView.appendNextChunk` 在 2000 帧诊断下未溢出 EDT 栈，递归改迭代属后续可选优化。
