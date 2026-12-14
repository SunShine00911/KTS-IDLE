# KTS IDLE v12-01 — 编码内核：枚举、探测、带编码的读写

**Status:** 已交付（2026-12-13）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0055](../../../docs/adr/0055-open-and-save-in-the-files-own-encoding.md) 决定 1 与决定 2

## Problem Statement

`ScriptFiles` 现在只有一条路：严格 UTF-8 解码，失败抛 `NotUtf8Exception`；写盘一律 `StandardCharsets.UTF_8`。ADR-0055 要求四个编码（UTF-8、UTF-8 BOM、UTF-16LE、UTF-16BE）加 GB18030，且**读也必须走 GB18030**——GBK 与 GB18030 的映射有 100 处不同（`A6D9`：GBK 给 U+E78D、GB18030 给 U+FE10），按 GBK 读、按 GB18030 写会让字节在第一次保存时漂一次。

## Solution

1. 新枚举 `ScriptEncoding`：`UTF8`、`UTF8_BOM`、`UTF16LE`、`UTF16BE`、`GB18030`，每个值带 `label`、`charset`、`bom`（`ByteArray`）。
2. `load(file, encoding: ScriptEncoding? = null)`：`null` 走探测（BOM → 严格 UTF-8 → 含 U+0000 拒 → GB18030 试解），指定值按该编码硬解；`LoadedScript` 多一个 `encoding` 字段。
3. `NotUtf8Exception` → `UndecodableException`，多一个 `fallback: ScriptEncoding?`：GB18030 解得开而用户还没确认时，它就是那个候选。文案不再说「本版只支持 UTF-8」。
4. `write` / `writeAtomically` 多一个 `encoding` 参数（默认 `UTF8`），编码器 `REPORT`；编不出抛 `UnencodableException`（点名码位），文件不动。

## 不做

- 不在探测里做统计式猜测（ADR-0055 决定 4）。
- 不为 UTF-16 做「无 BOM 也可猜」：那条仍靠 U+0000 拒绝。
- 不把 `Charset` 直接存进标签（枚举可穷举，菜单要能列出来）。

## 用例

- 改写：`a gbk file is refused ...` → 抛 `UndecodableException` 且 `fallback == GB18030`；无 BOM 的 UTF-16 仍拒且 `fallback == null`。
- 新增：点名 fallback 后 GBK 文件能开；GBK 存回去字节不变；`A6D9` 这类映射不同的一对双向稳定；UTF-16LE+BOM 与 UTF-8+BOM 打开后存回字节不变；恰好是合法 UTF-8 的 GBK 字节开机即被读成 UTF-8（并可用 GB18030 改判）；孤立代理项让保存抛 `UnencodableException` 且文件不动。

## Comments

- **`TooManyFunctions` 逼出了 `ScriptCodec`。** 第一版把探测与编码全塞进 `ScriptFiles`，函数数到 17，撞上「对象上限 15」。拆法不是加豁免，而是按「路径 vs 字节」分：`ScriptFiles` 管路径、mtime、原子写；`ScriptCodec` 管 bytes ↔ text；异常升成顶层 `UndecodableException` / `UnencodableException`（它们描述的是字节，不是文件）。这是第二次被阈值逼出协作对象（v11 的 `ViewportScroll` 是第一次），理由同 ADR-0051。
- **`SwallowedException` 两条，两种解法。** 探测里的解码失败是**预期**的（参数名 `expected` 正好落在 `detekt.yml` 的允许名单里，注释说明白「null 就是答案」）；编码失败的异常则带进 `UnencodableException` 的 cause——那条是真的「换了个异常继续抛」，不该丢。
- **`ByteArray` 没有 `startsWith`。** stdlib 有 `contentEquals`、`startsWith` 只给 `CharSequence`/`IntArray` 之类，于是自备了一个 `internal fun ByteArray.beginsWith`（BOM 比较要两处用）。
- **`ScriptEncoding` 是枚举不是 `Charset`。** 菜单要能枚举出四项、标签要能比较，`Charset` 两样都做不到；`bom` 字段让「有没有标记」和「按哪个 charset 解」分开表达。
- **一个编码值双向用，不是随便选的。** 实测 GBK 与 GB18030 在 100 个码位上映射不同（`A6D9`：GBK 给 U+E78D、GB18030 给 U+FE10）。读用 GBK、写用 GB18030 会让这 100 个字节在第一次保存时自己漂一次，所以标签只存一个值、读写都用它；用例 `a byte pair the two tables disagree on still round-trips` 把这条钉住。
