# 02-save-state-machine

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P0-3/P0-4/P0-5/P1-13/P1-14/P2-18/P2-19：读写令牌拆分；`writesInFlight` 跳过外部修改检查与覆盖询问；关闭/退出在写期间键入时重问；`closeGeneration` 让第二次关窗取消第一次；`ScriptCodec.load` 前后 stamp 比对与大小上限，`applyOpened/applyReloaded/reopenAs` 用 `LoadedScript.stamp`；UTF-16 BOM 与端序不匹配报错；转存 UTF-8 的另存为保留编码并更新状态。

## 验证

`ScriptFilesTest`、`PanelAsyncIoTest`（含新增读写令牌、写期间键入、二次关窗取消、读取 stamp、自身写入、UTF-8 另存为用例）与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
