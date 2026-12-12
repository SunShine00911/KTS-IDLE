# 04: 按主题拆 KtsIdlePanelTest

**What to build:** `KtsIdlePanelTest.kt` 2985 行 / 172 用例 / 14 个私有 helper 拆成按主题的小类，共享一个 `PanelFixture` 基类。断言一条不改。

**Status:** done

## 结果

`KtsIdlePanelTest.kt` 拆成 7 个主题类 + 1 个共享基类，全部落在 `app/src/test/kotlin/ktsidle/app/`：

| 文件 | 用例 |
| --- | --- |
| `PanelSessionTest` | 35 |
| `PanelDocumentsTest` | 30 |
| `PanelFilesTest` | 31 |
| `PanelFindTest` | 23 |
| `PanelConsoleTest` | 13 |
| `PanelViewTest` | 26 |
| `PanelMenuTest` | 14 |
| 合计 | **172** |

- 切分用脚本按行号范围搬（`sed` 等价的切片），没有重打正文。逐行多重集比对：除 15 行 `private`→`internal` 与 7 个类闭合括号外，正文零漂移。
- 用例名集合逐一比对：172 对 172，无缺失、无新增、无重名。
- 断言条数比对：443 对 443，按 `assertEquals`/`assertTrue`/`assertFalse`/`assumeTrue`/`fail` 分类也逐类相等。
- 16 个 helper 搬进 `abstract class PanelFixture`，签名从 `private` 改成 `internal`——`protected` 会暴露签名里的 `internal` `FakeSession` 与 `ScriptDialogs.RunInputs`，编译器直接拒绝。同一模块内 `internal` 对子类可见，够用。
- `FakePrinter` 随打印用例进 `PanelMenuTest.kt`，仍是文件私有。
- 顺手修掉两处粘连的 KDoc：`/** Polls a flag … */` 本来悬在 `statusLine` 上方，已还给 `awaitAwaiting`；末尾那段 KDoc 与上一个函数之间补了空行。

**偏离**：29 个 `// ---- ticket NN` 分段注释没有原样搬。实测其中 1882 行之后的 14 个已经整体漂移一段（注释写的 ticket 描述的是下下一段的内容），搬进按主题切分的文件后会直接指错。改成每类内部的 `// ---- 这段在验什么` 小标题，ticket 账本交给 git 历史与 `.scratch/`。用例里真正有意 义的 `ADR-00xx` 引用（ADR-0024 / 0030 / 0032 / 0033 / 0039 / 0043 / 0046）逐字保留。


## 现象

文件里已经有 29 个 `// ---- ticket NN: ...` 分段注释，说明分主题这件事早就成立，只是没有被落成文件边界。后果：定位一个用例靠搜；一次编译单元里塞 172 个用例；任何共同修改都要在最长的那个文件里做。

## 要做的

- 新增 `app/src/test/kotlin/ktsidle/app/PanelFixture.kt`：`abstract class PanelFixture`，装现有的 14 个 helper（`session`、`withFile`、`drainEdt`、`onEdt`、`failing`、`panelWithArgs`、`promptArguments`、`promptInputs`、`panelWithStore`、`panelWithText`、`statusLine`、`awaitAwaiting`、`awaitAnswer`、`settle`），以及 `@TempDir lateinit var dir: File` 与 `direct` 执行器。
  helper 用 `protected`/`internal` 暴露，避免「只被一个子类用到」的那些在别处触发未使用告警。
- 按现有分段切成六个类，分段边界原样照搬，不改用例顺序、不改名字：

  | 新文件 | 覆盖的分段 |
  | --- | --- |
  | `PanelSessionTest` | ticket 02/13、ticket 11 状态栏、ticket 37、ADR-0046 §5 输入 |
  | `PanelDocumentsTest` | ticket 09 多文档、ADR-0033、ADR-0031 标签、ticket 04 行号与上下文条、ticket 05 缩放高度 |
  | `PanelFilesTest` | ticket 10 文件安全、ticket 32/33/34、ticket 40、ADR-0038 |
  | `PanelFindTest` | ticket 05 查找替换、ticket 39、ticket v5-04、ticket 01 Find in Files |
  | `PanelConsoleTest` | ticket 04 诊断跳转、ticket 03 多行 shell、ADR-0046 §6 折叠 |
  | `PanelMenuTest` | ticket 41 关于与帮助、ticket 03 上下文帮助、ticket 06 设置、ticket 07 打印、ticket v5-10 最近菜单、ticket 08 带参数运行 |

- 切分用脚本按行号范围搬（`sed -n 'a,bp'`），不重打正文——手工重打 2985 行只会制造新的差异。

## 不做

- 不改任何 `assertEquals`/`assertTrue` 的期望值与顺序。
- 不合并重复用例（同名不同段的两条「保存」用例各自保留）。
- 不把 `AcceptanceTest` 拆进来或拆出去。

## 验收

`./gradlew :app:fastTest --rerun-tasks` 通过；用例数仍为 703（`:app` 全量），JUnit 报告里的用例全名只是换了类前缀。

## Comments

- 2026-12-12：台账证据按实际归属归位，见 `.scratch/parity-evidence/issues/01-panel-suite-mapping.md`。注意上面「要做的」里的预排表是搬家前的估计，与结果不符：ticket 06 设置落在 `PanelViewTest`、v5-10 最近菜单落在 `PanelFilesTest`、08 带参数运行落在 `PanelSessionTest`，且实际是 7 个类不是 6 个。以「结果」表与那份映射为准。
