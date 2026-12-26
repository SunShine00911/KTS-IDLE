# 04: 重写 detekt 豁免注释、实测回填 ADR-0067、全量校验

**Status:** ready-for-agent（已交付 2026-12-27）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0067](../../../docs/adr/0067-panel-growth-goes-to-collaborators.md) 决定 5、Consequences

## 结果

- **实测（2026-12-27）**：`KtsIdlePanel.kt` 2,356 行（粗口径代码约 1,520、注释 604、空行 232），`fun ` 行 149 条（基线 174）。临时撤掉 `TooManyFunctions` 与 `LargeClass` 里 `**/KtsIdlePanel.kt` 两条豁免跑 `:app:detekt`，报告：`TooManyFunctions 137/30`、`LargeClass 1439/600`（测完已恢复豁免并复核 `detekt` 零报告）。三个协作对象：`SaveController.kt` 507 行（代码约 339）、`ScratchKeeper.kt` 159 行（代码约 93）、`TypingAids.kt` 117 行（代码约 73）。
- **`config/detekt/detekt.yml`**：`TooManyFunctions` 与 `LargeClass` 两段注释按判据重写，删去 `KtsIdlePanel (133)`、`1,293 lines of code`、`2,306 → 2,047`、`(95)` 等无日期旧数字，改为「装配 + 门面 + 动作面」的判据 + 指向 ADR-0051 / 0067 + `Measured 2026-12-27 in ticket 04` 的实测值（137 个函数 / 1,439 行代码）。阈值未改，`KtsIdlePanel.kt` 两条豁免与其它豁免均未动。
- **ADR-0067 Consequences 回填**：实测 2,356 行 / detekt 1,439 行代码 / 137 函数；高于估算（约 2,300 行、1,300–1,400 代码行）的部分归因于留在面板的门面、接缝转调与三段构造接线（约 90 行）；函数数比 ADR-0051 的 133 多 4（三簇搬出约 43 个函数定义，v11–v14 的动作面添得更多）；另记了三簇最终入口与决定 3 文字的出入（`SavePrompts` 接口、`SaveDelivery` 升 `internal`、`ScratchKeeper` 的 `write/discard/releaseAll/drain`、`TypingAids` 的 `attach/enableRepl`）。ADR-0051 未改。
- **决定 1 复查**：面板剩余成员状态只有「暂不搬」名单里的会话归属（`sessionOwner` / `sessionOwnerName` / `sessionArgs`）、关闭代际（`closeGeneration` / `closeConfirmed`）、`awaitingInput`、`replHadFocus`、若干菜单复选项与窗口引用，没有第四个「只在一条路径读写且有跨调用状态」的簇。未搬。
- **全量校验**：`./gradlew detekt :core:fastTest :app:fastTest` 绿（`:core` 156 / 2 skipped、`:app` 951 / 0 failures，与基线一致）；`./gradlew build` 绿（exit 0；`:core:test` 233 / 2 skipped / 0 failures、`:app:test` 957 / 0 failures，含 `@Tag("process")` 用例）。


## What to build

三簇搬完后收尾：把 `config/detekt/detekt.yml` 里 `KtsIdlePanel.kt` 两条豁免的注释从「ADR-0051 当时的实测数字」改成判据式说明（指向 ADR-0051 / ADR-0067，新数字带测量日期与工单号）；实测并回填 ADR-0067 的 Consequences；跑全量校验，确认面板确实缩回到估算区间。不改阈值、不删两条豁免。

## 现象

`config/detekt/detekt.yml` 现在写着（约 38–44 行、59–63 行）：

- `TooManyFunctions` 段：`Swing panels are assembly points: KtsIdlePanel (133) ...`、`the panel still has 133 functions because every menu entry and key binding is one`——133 是 ADR-0051 拆分收尾时的数，之后 16 天没再动过，与现状（`fun ` 行 174 条）不符。
- `LargeClass` 段：`KtsIdlePanel is the window itself: 1,293 lines of code holding the menu tree, the key bindings and the assembly of every widget. ADR-0051 moved the collaborators out (2,306 → 2,047 lines) and what is left is the layout, which cannot leave without a rewrite.`——「剩下来的是布局」已不准确（剩下的是装配、门面与动作面），数字也停在 12 月 11 日。

## 要做的

1. **实测**（把数字的来源写进结果，方便复核）：
   - `wc -l` 与空行/注释/代码行的拆分：`KtsIdlePanel.kt` 的总行、代码行、注释行、空行；`fun ` 行数；顶层/成员私有字段数。
   - detekt 口径的函数数与代码行数：分别**临时**把 `**/KtsIdlePanel.kt` 从 `TooManyFunctions.excludes`、`LargeClass.excludes` 撤掉跑 `./gradlew detekt`，抄报告里的实测数字，随后把豁免恢复（与 ADR-0051 工单 05 的量法一致；detekt 的数字与 `grep` 口径不同，注释以 detekt 报告为准）。
2. **改 `config/detekt/detekt.yml` 两处注释**：
   - `TooManyFunctions`：删掉 `(133)` 与「仍然 133 个」的写法；写明判据——面板是装配点与动作面，每个菜单项、每个键绑定各一个函数，函数数就是用户可见动作数；豁免自 ADR-0051 起、由 ADR-0067 定为动作面的固定豁免；数字写成「measured <日期>（工单 04）：N 个函数，阈值 30」。
   - `LargeClass`：删掉「1,293 lines of code / 2,306 → 2,047 / 剩下来的是布局」的旧叙述；写明 ADR-0051 搬走 `FindController` / `TabSet`，ADR-0067 搬走 `SaveController` / `ScratchKeeper` / `TypingAids`，剩下的是装配、门面与动作面；数字写成「measured <日期>（工单 04）：N 行代码，阈值 600」。
   - `LongMethod` 段里 `buildMenuBar` 的说明仍成立，只检查有没有过期数字；没有就不动。
   - **不放宽任何阈值、不删除 `KtsIdlePanel` 的两条豁免、不动其它文件（`ScriptEditor.kt`、`Acceptance.kt`、`KotlinSyntax.kt` 等）的豁免与注释。**
3. **回填 `docs/adr/0067-panel-growth-goes-to-collaborators.md`**：
   - 在 Consequences 第一条（面板回到约 2,300 行、代码约 1,300–1,400 行的估算）旁追加实测：日期、实测总行/代码行/detekt 函数数、与估算的偏差；若偏出区间，写一句原因（例如有簇没搬干净或中途新长）。
   - 若三簇的最终名字/入口与 ADR 决定 3 的文字有出入（如 `ScratchKeeper` 的 `releaseAll` / `drain`），在 Consequences 记一笔，不改决定正文。ADR-0051 保持历史原样，不动。
4. **复查决定 1**：三簇搬完后过一遍 `KtsIdlePanel` 剩余字段，确认没有第 4 个「只在一条路径上读写、有跨调用状态、不在『暂不搬』名单」的簇。发现就只记录在工单结果里（名字 + 字段 + 行区间），**不顺手搬**。
5. **全量校验**：
   - `./gradlew detekt :core:fastTest :app:fastTest` 通过，用例数与基线一致，`detekt` 零报告（含临时撤豁免那两次之后恢复的配置）。
   - `./gradlew build` 通过（约 5 分钟，含 `@Tag("process")`），记录 `:core` / `:app` 用例数与耗时。
   - 纯重构不碰打包文件，`:distribution:checkBundle` 不必重跑；若顺手改了打包相关文件则补跑。

## 不做

- 不删、不放宽 detekt 豁免，不改 `thresholdInClasses: 30` / `LargeClass` 默认 600。
- 不改历史文档与已交付工单里的 `KtsIdlePanel.kt:<行号>` 引用（`docs/idle-parity.md:63`、`docs/spikes/2026-12-07-*.md`、`.scratch/` 旧工单等早已漂移，不在本批范围）。
- 不顺手搬第 4 簇、不新增用例、不改 `Acceptance.kt` 与既有测试。
- 不改任何文案、快捷键、协议或文件格式。

## 验收

`config/detekt/detekt.yml` 中 `KtsIdlePanel.kt` 的两条豁免仍在且注释无未带日期的旧数字；`docs/adr/0067-*.md` 的 Consequences 有带日期与工单号的实测；`./gradlew detekt :core:test :app:test`（或 `./gradlew build`）通过，`.scratch/panel-regrowth/` 四个工单的结果段落写全。
