# KTS IDLE 异步文件 IO — 规格：文件读写离开 EDT

**Status:** 已交付（2026-12-18）；版本落点：`0.2.0-beta.3`（发行说明 2026-12-20 已写）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../docs/adr/0058-file-io-off-the-edt.md) 决定 1–6

## Problem Statement

打开、保存、重载与 F5 写 scratch 都在 EDT 上同步做文件 IO。慢盘或漫游配置上一次读写可以冻结整段窗口，连「正在保存」都画不出来。目标是把这些正文 IO 移到独立单线程后台执行器，完成回 EDT 提交，同时保持现有操作顺序（保存先于运行、询问先于写入）与 `direct` 测试执行器下的同步口径。

## Solution

新增协作对象 `DocumentIo` 承接单线程 `kts-io` 执行器与 EDT 交付；读路径与写路径各自带快照 / 请求号守卫；需要先保存的动作改为续接。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-document-io-executor.md) | `DocumentIo.kt`、`EditorTab.kt`、新测试执行器 | 独立单线程 `kts-io`、`submit`/回 EDT 交付、请求号与编辑版本号 |
| [02](./issues/02-read-path-off-edt.md) | `KtsIdlePanel` 读路径、两份文案表 | 打开 / 重载 / 重开搬离 EDT，含编码询问、占位标签、在途合并与过期丢弃 |
| [03](./issues/03-write-path-off-edt.md) | `KtsIdlePanel` 写路径、两份文案表 | 保存 / 另存 / 副本 / 控制台 / 转存 / scratch 写删搬离 EDT，按快照提交 |
| [04](./issues/04-continuations-and-close.md) | `KtsIdlePanel` 动作续接、`IdleFrame` | F5 / 检查 / 新建 / 关闭标签 / 退出 / 关窗在保存完成后继续 |
| [05](./issues/05-acceptance-tests-and-docs.md) | `Acceptance`、竞态用例、README | 真执行器验收等待、可控执行器竞态用例、已知问题改写、全量校验 |

## 范围之外

- **元数据 IO**：`ScriptFiles.stamp`、`target.exists()`、`RecentFiles.prune` 仍留在 EDT，写进 README 已知问题，下一票设计。
- **锁 / 模态交互变化**：保存期间不禁用编辑器或菜单，不弹模态框，不加进度条。
- **依赖与协议**：不引入协程或 `CompletableFuture`，不改协议版本、`.kts` 格式、设置键。
- **执行控制器**：`SessionController` 的运行 / 补全 / 调用提示仍走 `kts-run`，不并入 `kts-io`。
- **取消在途 IO**：没有取消按钮，已提交的写入会按 FIFO 完成；过期结果只丢弃提交不改磁盘。

## 完成标准

- [x] `DocumentIo` 持独立 `kts-io` 单线程 daemon 执行器；`submit` 的 `onDone` 一律经 `runOnEdt` 交付；`direct` 执行器下内联完成。
- [x] 读路径（`loadScript`、`openWithAskedEncoding`、`reload`、`reopenAs`）无 `ScriptFiles.load` 留在 EDT；编码询问在回 EDT 后弹出；重载 / 重开在读取期间被编辑则丢弃结果；重复打开合并。
- [x] 写路径（`writeTo`、`saveDocumentAs`、`saveCopyAs`、`saveConsoleAs`、`runScratch`、`discardScratch`）无 `writeAtomically` / `Scratch.write` / `Scratch.discard` 留在 EDT；用户写入期间编辑保持脏；过期的保存完成不提交界面状态。
- [x] F5、Ctrl+F5、Ctrl+F9、新建、关闭标签、关闭全部、退出、窗口关闭在需要保存时都等保存回调后再继续；`IdleFrame` 支持延迟 `dispose()`。
- [x] 新增文案键 `panel.opening`、`panel.saving`，中英文键集仍相等；中间态在状态栏可见，编辑与菜单仍可用。
- [x] `Acceptance` 在真执行器下等待异步文件步骤完成；新增可控执行器竞态用例覆盖 ADR-0058 决定 3、4 的各条守卫。
- [x] `./gradlew build` 全绿、`detekt` 零报告；`PanelFilesTest` / `PanelDocumentsTest` / `PanelSessionTest` 既有用例口径保持；README 已知问题更新；ADR 索引含 0058。


## 验证记录（2026-12-18）

- `./gradlew detekt :app:fastTest` 通过（detekt 零报告）。
- `./gradlew build` 全绿：`:core:test` 219 条（1 跳过）、`:app:test` 863 条，新增 `DocumentIoTest` 7 条、`PanelAsyncIoTest` 21 条。
- `./gradlew :distribution:checkBundle` 末行 `SELFTEST OK`；`AcceptanceTest` 在真执行器全量测试中通过（`Acceptance` 已加 `awaitIo` 与 `awaitConsole` 等待在途 IO）。
- README「已知问题」第 8 条改为正文 IO 已离 EDT、元数据查询仍在 EDT；GLOSSARY 补「正文 IO」「元数据 IO」两行。
- 末尾复查顺手修了 scratch 写失败时状态栏停留在「正在保存」的问题（恢复到写前文案）。
