# 04-scratch-cleanup-on-exit

Status: ready-for-agent（已交付 2026-12-21）

## 要做什么

ADR-0063 决定 4：

- `discardScratchFile` 在忙或 `scratchPending > 0` 时不静默跳过，把路径登记到待删集合；`drainScratchDiscards()` 在控制器空闲与 `scratchPending` 归零时重试，只删没有活标签指向的路径（仍被使用则留待最后持有者关闭）。
- `closeAll` 确认关闭时登记全部标签的 `scratchPath` 并清空标签持有，立即尝试清理一次；退出时仍忙则由 `Main` 关闭钩子在 `session.close()` 之后 `Scratch.discard(Scratch.file(home))` 兜底。
- `Main` 拿到 `Claim.Held` 后顺手 `Scratch.discard(Scratch.file(home))`，清理上次异常退出残留的固定名临时文件。

## 验证

- `PanelAsyncIoTest`：运行中关闭未命名标签，运行结束后 scratch 文件被删除；忙时确认退出完成清理链后文件不再存在；共享路径仍被另一标签使用时不被误删。
- `ScratchTest`：启动清扫固定名文件，不误删 `.kts-idle` 内其它文件。
- 快档与完整构建通过。

## Comments

- 2026-12-21：已随 ADR-0063 交付；测试落在新套件 `PanelScratchCleanupTest` 与 `ScratchTest`。同时经审查补上：钩子仅在 `Claim.Held` 后注册（被拒绝的第二实例不删别人的 `temp.kts`）、确认关闭后在途 scratch 写入不启动运行、启动清扫收进 `Scratch.sweepLeftovers`。
