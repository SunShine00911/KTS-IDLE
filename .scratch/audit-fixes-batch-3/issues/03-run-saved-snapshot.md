# 03-run-saved-snapshot

Status: ready-for-agent（已交付 2026-12-21）

## 要做什么

ADR-0063 决定 3：保存与写 scratch 的完成续接携带实际落盘的快照文本。

- 保存续接的结果对象携带 `outcome` 与快照 `original`（取消/失败为 null）；`deliverSave` 向所有等待者交付同一份落地结果（被更新请求合并的续接拿到最后落地那次写的快照）。
- `runScratch` 完成回传目标文件与写入的 `source`；`documentForRun` 的 `onReady` 多带一份执行文本：干净文档取当时 `tab.editor.text()`，脏文档/未命名文档取落盘快照。
- `startRun`、`runWithArguments` 与 `checkCurrentScript` 用该快照提交 `runScript` / `check`，不再在读完成回调里重新读缓冲区。
- CRLF 命名文件：执行快照为 LF 的 `original`，磁盘按 `tab.eol` 写回 `\r\n`。

## 验证

- `PanelAsyncIoTest`：F5 脏文档写盘在途时 `setScriptText` 输入新文本，完成后 `fake.scripts` 与磁盘都是旧快照，编辑器保留新文本并保持脏；检查（`checkCurrentScript`）同构；未命名 scratch 写盘在途时输入，`fake.scripts` 为旧快照。
- CRLF 命名文件写盘后：`fake.scripts` 为 LF 快照，磁盘字节仍为 CRLF。
- 既有 `PanelAsyncIoTest` 全部通过。

## Comments

- 2026-12-21：已随 ADR-0063 交付；测试落在新套件 `PanelRunSnapshotTest`（`PanelAsyncIoTest` 加入这些用例会触发 LargeClass，已同步更新 ADR-0063 的文件名）。
