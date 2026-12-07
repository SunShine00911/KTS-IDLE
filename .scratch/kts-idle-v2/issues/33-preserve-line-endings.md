# 33: 行尾按文件原样保留，保存补末尾换行

**What to build:** 缓冲区内部只留 `\n`；打开时记住文件的 CRLF/LF 约定，保存时按约定写回；保存前沿用「末尾没有换行就补一个」，且补在缓冲区里而不是只补在写出的字符串里。

**Blocked by:** —

**Status:** done

## 现象

LF 文件在 Windows 上编辑一次再保存，文件里既有 CRLF 又有 LF：读入不归一，回车插的却是裸 `\n`（`ScriptEditor` 的 `ktsidle.newline`）。`git diff` 会把整文件标成改动。

## 决策

见 **ADR-0038**：内部只 `\n`、记住约定、保存时转换；混合行尾按 CRLF 处理；新文档默认本平台约定。

## 任务

- [ ] `ScriptFiles.Eol`（`LF` / `CRLF`，`separator`、`detect(raw)`、`DEFAULT = LF`）。
- [ ] `ScriptFiles.read` 归一：`raw.replace("\r\n", "\n")`。
- [ ] `ScriptFiles.toDisk(text, eol)`：`\n` → 约定分隔符；`writeAtomically` 收一个 `eol` 参数（默认 `LF`，调用点显式传）。
- [ ] `EditorTab.eol: Eol`，`loadScript` 时 `Eol.detect(raw)`；新标签取 `Eol.PLATFORM`；Save As 沿用标签当前值。
- [ ] `writeTo`：`trimOnSave` 之后，若缓冲区不以 `\n` 结尾则**在文档末尾插入** `\n`（真实编辑，可撤销），再按 `tab.eol` 写盘。
- [ ] `ScriptFilesTest`：`Eol.detect` 四种输入（纯 LF、纯 CRLF、混合、无换行）；`toDisk` 往返一致；`toDisk` 不双写（`\r\n` 输入已是 CRLF 时不再加 `\r`）。
- [ ] `KtsIdlePanelTest`：打开 CRLF 文件 → 编辑一行 → 保存 → 磁盘上仍全是 CRLF（断言不含孤立 `\n`）；打开 LF 文件保存后不含 `\r`；保存后文件以 `\n`（或 `\r\n`）结尾。

## 验收

- [ ] 上面的测试各一条，全部断言磁盘字节而不是编辑器文本。
- [ ] 既有用例全绿：`ScriptFilesTest` 原有的原子写入用例改成显式传 `Eol.LF`。

## 不做

- 不做「保存时把 LF 转 CRLF」这类全局选项；行尾跟着文件走，不跟着平台走（新文件除外）。
- 不警告混合行尾：在状态栏说一句，不弹模态框。

## Comments

实现与验收完成（2026-12-07，ADR-0038）。缓冲区内只有 `\n`；`EditorTab.eol` 记住文件约定，`writeTo` 按它写盘。

**两处落地时的修正：**

- **新文档默认 LF，不是平台约定。** 第一版用 `Eol.PLATFORM`（Windows CRLF），结果同一份代码在 Windows 上写出的字节与 CI 不同，面板测试全部要按平台分叉。`.kts` 更多活在 git 里，改回 LF 并写进 ADR。
- **末尾换行先写盘、成功后才补进缓冲区。** 若先改缓冲区再写，一次失败的保存（只读文件）会把文档变成「已修改」，用户会以为自己的内容被动过。现在是 `diskText = text + "\n"` 写出去，写成功再 `ensureTrailingNewline()`，缓冲区与磁盘保持逐字节一致。

影响面：12 处既有断言更新为带 `\n` 的期望（都是「保存后读磁盘」这一类）；`checking saves the document first` 的 `fake.checks` 也随之带上换行——编译器拿到的文本与磁盘一致，正是 ADR-0024 要求的。
