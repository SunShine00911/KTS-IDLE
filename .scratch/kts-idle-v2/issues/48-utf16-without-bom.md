# 48: 无 BOM 的纯 ASCII UTF-16 按「不是 UTF-8」拒绝

**What to build:** 严格解码成功后，若结果含 U+0000 就抛 `NotUtf8Exception`，说明疑似无 BOM 的 UTF-16；ADR-0038 末尾「UTF-16 一律拒绝」改成实际依据。

**Blocked by:** —

**Status:** done

## 现象

`[Text.Encoding]::Unicode`（UTF-16LE，无 BOM）写出的纯 ASCII 脚本是 `v\0a\0l\0…`，逐字节都是合法 UTF-8，`UTF8Encoding(throwOnInvalidBytes)` 接受它，得到一串含 NUL 的文本。它会被打开、编辑，保存时按 UTF-8 + NUL 写回，文件两边都读不了。

## 决策

见 **ADR-0038** 的 2026-12-08 补充：Kotlin 源码不可能含 U+0000，含 NUL 即拒绝。不做编码探测、不转码。

## 任务

- [x] `NotUtf8Exception` 增加 `detail`（默认「疑似 GBK/GB18030」），消息带具体原因。
- [x] `load` 在剥 BOM 之后检查 `'\u0000'`。
- [x] ADR-0038 的「已知不覆盖」与 Consequences 同步。

## 验收

- [x] `ScriptFilesTest`：UTF-16LE 无 BOM 的 `val a = 1` → `NotUtf8Exception`，消息含 `U+0000` 与 `UTF-16`。

## 不做

- 不做 BOM 探测、不做自动转码：ADR-0038 已排除。
- 不检查其它控制字符：NUL 是「这不是文本」的确证，其余字符可能是合法内容。
