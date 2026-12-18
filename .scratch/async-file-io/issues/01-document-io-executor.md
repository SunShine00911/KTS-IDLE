# 01: DocumentIo 执行器与提交守卫

**Status:** done（2026-12-18）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../../docs/adr/0058-file-io-off-the-edt.md) 决定 1、2、3

## What to build

新增 `app/src/main/kotlin/ktsidle/app/DocumentIo.kt` 作为文件 IO 的调度与交付协作对象；给 `EditorTab` 补请求号与编辑版本号，供后续两张票的守卫使用。

- `DocumentIo`：
  - 构造接收 `Executor`（默认 `defaultIoExecutor()`：`Executors.newSingleThreadExecutor`，线程名 `kts-io`，daemon）。
  - `fun <T> submit(work: () -> T, onDone: (Result<T>) -> Unit)`：把 `work` 提交到执行器；执行体用 `runCatching` 包住；结果经 `runOnEdt` 交给 `onDone`。执行器拒绝任务（如关闭）时也要把失败经 `runOnEdt` 交给 `onDone`，不得静默吞掉。
  - 不引用 `EditorTab`、Swing 控件或 `KtsIdlePanel`。
- `EditorTab` 增加：
  - `var ioRequest: Long = 0`（每标签单调递增的请求号；`fun nextRequest(): Long` 或面板内自增均可，命名沿用 GLOSSARY 无冲突）。
  - `var editRevision: Long = 0`（每次 `tabEdited` 自增；由面板在其 `tabEdited` 里维护，不放进编辑器）。
- 测试支持：`PanelFixture` 增加可手动推进的执行器双（如 `ManualExecutor`：`submit` 入队、`runNext()` / `runAll()` 在当前线程或后台线程执行），只放在测试源码里，不进生产接缝。

## 要做的

1. 实现 `DocumentIo` 与 `defaultIoExecutor()`，不接管 `kts-run`、不接入 `KtsIdlePanel` 行为。
2. `EditorTab` 加两个 `var` 与简短 KDoc（说明是异步 IO 守卫，非持久状态，关标签即丢弃）。
3. `PanelFixture` 加 `ManualExecutor`（队列、`pending()`、`runNext()`、`runAll()`、可选 `rejectAll()` 模拟执行器拒绝）。
4. 新增 `DocumentIoTest`：单线程 FIFO；`onDone` 在 EDT 上收到（记录 `SwingUtilities.isEventDispatchThread()`）；`work` 抛异常变成 `Result.failure` 而不是逃逸；执行器拒绝时 `onDone` 仍收到失败；`direct` 执行器下 `submit` 返回前回调已完成。用例不启动子进程，按 ADR-0035 不加 `@Tag("process")`。

## 验收

`./gradlew detekt :app:fastTest` 通过；既有用例数不减；新用例全绿。
