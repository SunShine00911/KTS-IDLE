# 07-stream-fold-sync

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P1-12/P1-15/P2-17/P2-21/P3：`FoldedRegions.sync` 增量更新 pending、`close()` 给未换行输出补 `\n`、`safeCut` 避免切穿 region 且 `cutPrefix` 丢弃跨 cut 区块；`ConsoleView` 流分支按 32K 分片且不拆代理对；追加只在读者未选中且光标在末尾时跟随末尾。

## 验证

`ConsoleViewTest`（未换行结尾、无换行长行整行、选区/光标不被流输出抢走、十万行折叠、大输出分片）、`ConsoleBufferTest` 与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
