# 02: 读路径搬离 EDT（打开 / 重载 / 重开）

**Status:** done（2026-12-18）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0058](../../../docs/adr/0058-file-io-off-the-edt.md) 决定 2、3、6

## What to build

把面板里所有 `ScriptFiles.load` 调用点移到 `DocumentIo`，在 EDT 上只保留「读前询问 / 读后询问与提交」。新增状态栏中间态文案 `panel.opening`。

## 要做的

1. 文案表 `messages_zh-CN.properties` / `messages_en-US.properties`（键集保持相等）：
   - `panel.opening=正在打开 {0}…` / `Opening {0}…`
2. `KtsIdlePanel` 注入 `DocumentIo`（构造参数，默认 `DocumentIo(defaultIoExecutor())`；`PanelFixture` 的现有构造在 `direct` 下自动内联，测试无需逐个改）。
3. `loadScript(file)`：
   - 开头「已绑定标签则选中并聚焦」保持同步。
   - 状态栏 `panel.opening`（`file.name`）→ 提交 `ScriptFiles.load(file, text = labels)`。
   - 完成回 EDT：
     - 再次查已绑定 `file` 的标签，有则选中并丢弃本次结果（在途重复打开合并）。
     - `UndecodableException` → 走 `openWithAskedEncoding`：`fallback == null` 与原逻辑相同；`encodingPrompt` 在 EDT 正常弹；选是后把 `ScriptFiles.load(file, fallback, labels)` 作为第二次异步读提交，失败处理同现有文案。
     - 其它失败 → 既有 `panel.openUnknownReason` + `reportError`，不留标签。
     - 成功 → 既有应用逻辑：占位空白标签的资格在**完成时**重新判断（`file == null && !isDirty && editor.text().isEmpty()`），否则 `addTab()`；绑定 `file/eol/encoding/savedText/lastKnown/runArguments/stdin`；`select`、标题、`recentFiles.remember`、`refreshRecentMenu`、`controller.prepare(file.absolutePath)`、`openedStatus`、聚焦。
4. `reload(tab)`：请求前保留 `tab.isDirty && !confirmDiscardPrompt(tab)` 的取消路径；记录 `tab.editRevision` 与请求号；提交 `ScriptFiles.load(file, tab.encoding, labels)`；完成时若标签已不在 `tabSet`、请求号过期、或 `editRevision` 已变则丢弃（不改内容、不改状态；状态栏回到「未重新加载」类既有文案或不动——选一个并在用例里钉住），否则应用现有 reload 提交与 `panel.reloaded` 文案。
5. `reopenAs(encoding)`：同上（`file == null` 与已 UTF-8 的前置判断仍在 EDT）；完成时同样检查标签存活、请求号、`editRevision`；失败文案与成功 `openedStatus` 保持现状。
6. 读完成后的 `tab.lastKnown = ScriptFiles.stamp(file)` 可留在完成回调里（元数据不在本票范围，见 ADR-0058 决定 6）。

## 用例（在 `PanelFilesTest` / `PanelDocumentsTest` 或新 `PanelAsyncIoTest`，用可控执行器）

- 慢读：`submit` 后 EDT 立即返回，状态栏是「正在打开 …」，任务未跑完前旧界面保持可用。
- 读完成回调在 EDT 上提交标签与状态栏。
- 延迟打开同一文件两次：只产生一个绑定标签，不出现两个缓冲区。
- 解码失败 → 延迟后弹编码询问（测试缝替换 `encodingPrompt`）→ 第二次读取异步完成。
- 读取期间占位标签被输入文字：完成后新建标签，不覆盖已输入内容。
- 重载 / 重开在读取期间用户编辑：结果丢弃，缓冲区仍是新输入且保持脏。
- 读取期间标签关闭：完成不崩溃、不建标签、不改状态栏。
- `direct` 执行器下既有 `PanelFilesTest` 全部原样通过（无 `onEdt` 包装的同步断言）。

## 验收

`./gradlew detekt :app:fastTest` 通过；`PanelFilesTest`、`PanelDocumentsTest`、`PanelSessionTest` 既有用例不改断言全绿；新用例覆盖上列竞态。
