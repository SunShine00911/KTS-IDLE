# 32: 非 UTF-8 文件拒绝打开，不再静默替换字符

**What to build:** `ScriptFiles.read` 用严格 UTF-8 解码；失败抛 `NotUtf8Exception`，界面说清楚原因并**不打开**，绝不写盘。顺带剥离 UTF-8 BOM。

**Blocked by:** —

**Status:** done

## 现象

打开一个 GBK 编码的 `.kts`，中文变成 `�`；按 Ctrl+S 之后原文件永久损坏。`readText(UTF_8)` 走 `REPLACE` 策略，坏字节静默变 U+FFFD。实测 11 字节 GBK → 6 个 U+FFFD → 再编码 23 字节，`Arrays.equals` 为 false。

## 决策

见 **ADR-0038**：只支持 UTF-8；不做编码选择、不做转码。BOM 读取时剥离、不写回。

## 任务

- [ ] `ScriptFiles.read` 改用 `Charsets.UTF_8.newDecoder().onMalformedInput(REPORT).onUnmappableCharacter(REPORT)`；`CharacterCodingException` 转成 `NotUtf8Exception(file)`（新类型，带文件名）。
- [ ] 解码成功后若首字符是 `\uFEFF` 则去掉。
- [ ] `loadScript` 捕获 `NotUtf8Exception`：`reportError` 说明「不是 UTF-8（疑似 GBK/GB18030），本版只支持 UTF-8」，**不建标签、不改 Recent、不预热**。
- [ ] 其它读取路径同样处理：外部修改后 `reload`、`--acceptance` 的打开步骤（后者若失败应报出同一个原因）。
- [ ] `ScriptFilesTest`：GBK 字节 → `NotUtf8Exception`；UTF-8 中文正常；带 BOM 的文件读出时首个字符不是 `\uFEFF`。

## 验收

- [ ] `ScriptFilesTest` 三条（上）。
- [ ] `KtsIdlePanelTest`：打开 GBK 文件 → 标签数不变、`reportError` 收到含「UTF-8」的消息、该路径没有进 Recent。
- [ ] 既有用例全绿（`ScriptFiles.read` 的调用方只有面板与 reload）。

## 不做

- 编码选择界面、自动猜测、GB18030 转码——ADR-0038 明确排除。
- 不把 BOM 写回：BOM 是编码标记，不是内容。

## Comments

实现与验收完成（2026-12-07，ADR-0038）。`ScriptFiles.load` 用 `CodingErrorAction.REPORT` 严格解码，`NotUtf8Exception` 带文件名与原始 `CharacterCodingException` 作为 cause（detekt 的 SwallowedException 要求）。`loadScript` 与 `reload` 两条读取路径都捕获它并只报告、不建标签。

BOM 在 `load` 里剥离（`startsWith('\uFEFF')`），ADR-0038 记了「不写回」的理由。
