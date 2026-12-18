# 05: 验收等待、竞态用例归位、已知问题与全量校验

**Status:** done（2026-12-18）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../../docs/adr/0058-file-io-off-the-edt.md) 决定 2、6

## What to build

让真实执行器上的 `Acceptance` 能等待异步文件步骤；补齐竞态用例的归位与文档收尾；跑全量校验。

## 要做的

1. `Acceptance`：
   - 在 `loadScript` / `saveScript` / 关闭等步骤后等待对应状态落定（沿用现有轮询风格，例如等状态栏离开「正在打开 / 正在保存」或 `panel.ioIdle()` / 等待标题不含 `*`），不能只 `onEdt {}` 一次就断言。
   - 保留原有每一步的失败文案与退出码。
   - 可按需在面板加只读测试缝（如 `internal fun ioPending(): Boolean` 或 `awaitIdle(timeoutMs)`），不改变生产行为。
2. 测试归位：
   - 工单 01–04 的竞态用例整理进合适的套件（建议新 `PanelAsyncIoTest`，继承 `PanelFixture` 并持 `ManualExecutor`；不要混进只测单一主题的旧文件导致类过长越过 detekt）。
   - 确认所有新用例不起子进程、不联网，不带 `@Tag("process")`；若有用例起子进程则按 ADR-0035 打标签并确认不进快档。
   - 检查 `PanelFixture` 的 `direct` 执行器路径仍是所有旧套件的默认，防止新用例误用真后台线程造成 flaky。
3. 文档：
   - `README.md`「已知问题与局限」第 8 条改为「正文读写已离开界面线程；文件属性查询（`stamp` / `exists` / 最近文件清理）仍在界面线程，慢盘上切标签或切窗口仍可能短暂卡顿」。
   - 确认 `GLOSSARY.md` 若新增了稳定术语（如「正文 IO / 元数据 IO」「`DocumentIo`」）则补一行，否则不动。
   - 台账 `docs/idle-parity.md` 不动；不写发行说明（下一版 release 时统一写）。
4. 全量校验：
   - `./gradlew detekt :core:fastTest :app:fastTest`
   - `./gradlew build`（含 `@Tag("process")`、`allWarningsAsErrors`）
   - 记录实际用例数变化与耗时；若 `KtsIdlePanel` 行数越过 detekt 阈值，按 ADR-0051 拆到 `DocumentIo` / 新协作对象，不放宽阈值。

## 验收

`./gradlew build` 全绿、`detekt` 零报告；`--acceptance` 在启动包/本地均可完成（`./gradlew :distribution:checkBundle` 若环境允许）；README 与 ADR 索引一致。
