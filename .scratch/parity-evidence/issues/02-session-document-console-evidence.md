# 02: 补上会话 / 文档 / 控制台三套件的台账证据

**What to build:** 给那些「行为由 `PanelSessionTest` / `PanelDocumentsTest` / `PanelConsoleTest` 钉住、台账却只写 `对齐` 或只引 ADR」的行补上用例证据。只补证据，不改任何判定。

**Status:** done（2026-12-12）

## 补了哪十行

| 台账行 | 补的证据 | 对应用例 |
| --- | --- | --- |
| New File | `PanelDocumentsTest` 2 | 新标签不动第一个、空白页再开只说一句 |
| Close Window / Exit IDLE | `PanelDocumentsTest` 5 | 关脏标签先问且取消保住原样、关整窗逐个问且取消即停、运行中退出另问、确认后继续、无运行不问 |
| Run Module（F5） | `PanelSessionTest` 1 | F5 把编辑器文本交给会话并显示输出 |
| Run Customized（Shift+F5） | `PanelSessionTest` 12 | 参数与 stdin 每文档各归各、保存后随迁、关标签留值、飞行中禁用 |
| Check Module（Alt+X） | `PanelSessionTest` 4 | 先存盘再编译磁盘上的文本、不可写时不查、查中禁用且 Stop 仍可用、Ctrl+F9 可达 |
| Restart Shell（Ctrl+F6） | `PanelSessionTest` 2 | 重启与重置是两条入口、空重启没有可取消的东西 |
| Go to File/Line | `PanelConsoleTest` 3 | 点帧跳行、别的文档的帧不跳错行、裸文件名也能找到标签 |
| 输出边跑边显示 / 运行中送 stdin | `PanelConsoleTest` 3 | 等待中的答案不被当 REPL 片段再求值、`Esc` 结束等待、等待态写在用户正在看的地方 |
| 超长输出折叠 | `PanelConsoleTest` 2 | 500 行折成可点提示、展开还原全部 |
| 运行前自动保存 | `PanelSessionTest` 1 | 脏文档先写到盘再跑 |

## 不补哪些

- **已有下层证据的行不叠床架屋**：流式输出、折叠、外部修改等行已经引了 `ChunkedStreamTest` / `ConsoleBufferTest` / `ConsoleViewTest`，只在缺面板层串联时补一两条，不重复列。
- **`PanelDocumentsTest` 的每标签撤销**没有加到 `Undo / Redo` 行：那行的主张是「按字符类合并」，每标签一份撤销史是文档模型的另一件事，硬塞会让证据与主张不对口。
- **状态栏 Ln/Col 那行**当时仍空着：它属于 `PanelViewTest` 的两例，不在本轮三套件内，已在下一单补齐（见 [03](./03-status-bar-evidence.md)）。

## 发现

- 这三套件此前在台账里一次没出现，不是拆分造成的：拆之前那些行也没引 `KtsIdlePanelTest`。属于「功能有测试、账上没记账」，与上一单的「名字过时」是两类问题。
- 补证据时逐条读了用例体，没有按名字猜：例如 `Restart Shell` 只取「重启是独立入口」与「空重启无可取消」，没把 `Stop` 的两例算进去。

## 验收

- 十个引用块里的 35 个用例名逐个 grep 命中（全 OK）。
- 判定列一个未改；`git diff` 只在既有 `对齐` / `已超` 后追加括号。
- 文档改动不影响构建；`:app:fastTest` 705 例仍绿（上一单已复跑，本单未改代码）。
