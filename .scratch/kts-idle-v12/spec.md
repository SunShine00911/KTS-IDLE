# KTS IDLE v12 — 规格：按文件自己的编码打开与写回

**Status:** 已交付（2026-12-13）：`ScriptFilesTest` 编码 9 条、`PanelFilesTest` 6 条、`MenuBarTest` 1 条；`:app:fastTest` 790、`:core:fastTest` 144（1 跳过）、detekt 零报告。版本落点：`0.2.0-alpha.6`（发行说明 2026-12-15 已写）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** 台账第 2 节「打开时按文件真实编码解码」行；IDLE `iomenu.py:126-176`、`[EditorWindow] encoding`

## Problem Statement

台账上这一项挂了一年 `待议`：ADR-0038 定的是「只支持 UTF-8，解码失败即拒绝打开」，中文用户的 GBK 旧 `.kts` 打不开。2026-12-13 出了 [ADR-0055](../../docs/adr/0055-open-and-save-in-the-files-own-encoding.md)，把「拒绝」降级为兜底：只认 GB18030 一个值顶住 GBK、UTF-8 解不开才问一次、写回按标签的编码、另给「以编码重新打开」与「转存为 UTF-8」两条不猜的出路。

ADR 只写决策不写代码。这个批次把它落地，理由与 v11 相同：ADR-0044 §2 要求 `补` 挂在某个版本或批次上。

## Solution

三张票，从内核往界面推：

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-encoding-core.md) | `ScriptEncoding`、`ScriptFiles` | 枚举 + 探测 + 带编码的读写 + 字节 round-trip |
| [02](./issues/02-open-and-save.md) | `EditorTab`、`KtsIdlePanel` | 打开时问一次、状态栏常显、保存按标签编码 |
| [03](./issues/03-reopen-and-convert.md) | 文件菜单 | 「以编码重新打开」只改解释，「转存为 UTF-8」才写盘 |

## 范围之外

- **编码记忆**（按路径/配置持久化）：ADR-0055 决定 4 已排除，与 ADR-0045 拒绝 sidecar 同理由。
- **Big5 / Shift-JIS / EUC-KR / UTF-32**：没有样本，枚举留缝不加值。
- **`查找在文件里` 的 GBK 文件**：那条路径没有用户可问，仍按「UTF-8 解不开即跳过」处理，日志里留一行。README 不必说明——它是扫描器的既有口径（`SearchInFiles.read` 的注释）。
- **发版**：本批不单独发；发行说明在发版那一轮合并写（同 v10/v11 的做法）。

## 完成标准

- [x] `ScriptFilesTest` 改判两条旧用例 + 新增编码用例；`PanelFilesTest`、`MenuBarTest` 各补编码相关断言。全部在快档内（不起子进程，**不打** `@Tag("process")`）。
- [x] detekt 零报告（为此把字节那一半拆成 `ScriptCodec`，不是把 `ScriptFiles` 加进 `TooManyFunctions` 豁免）。
- [x] 台账第 2 节那一行改判 `对齐` 并写测试名与日期；第 5 节删掉该行。
- [x] 交付前跑一次 `./gradlew build`。
