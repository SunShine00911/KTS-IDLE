# Spec: 面板回涨后的第二批拆分——保存、scratch、补全接线搬出面板（行为不变）

**Status:** 已交付（2026-12-27）；版本落点：`0.2.0-rc.1`（发行说明 2026-12-27 已写）

**目标：** 把 ADR-0051 拆完之后 16 天里又长回 `KtsIdlePanel` 的三个有状态簇——异步保存与外部变更、scratch 生命周期、补全/调用提示接线——按 ADR-0067 搬成自持的协作对象，面板只留装配、门面与动作面，且**不改变任何行为**。

**基线（2026-12-27）：** `KtsIdlePanel.kt` 2,884 行（代码约 1,884、注释 729、空行 271），`fun` 行 174 条。ADR-0051 拆分收尾时为 2,046 行 / 133 个函数 / 1,293 行代码；`config/detekt/detekt.yml` 的豁免注释里的数字仍是当时的实测，已过期，由工单 04 一并改掉。

**判据：** 每一步之后 `./gradlew detekt :core:fastTest :app:fastTest` 通过，用例与基线一致（这一批不新增断言，靠既有用例守门）；不改快捷键、不改状态栏文案、不改协议字节、不改文件格式、不动公开 API 与测试接缝。

## 范围

| 阶段 | 内容 | 工单 |
| --- | --- | --- |
| A 保存 | 异步保存、另存、副本、控制台存盘、转存 UTF-8、外部变更检查、reload / 重开编码的 IO 与代际判定搬进 `SaveController` | 01 |
| B scratch | scratch 写入序号、在途计数、延迟删除队列、首次提示标志与全部删除路径搬进 `ScratchKeeper` | 02 |
| C 补全接线 | 补全与调用提示的构造/关闭、REPL 侧两个 `lazy` 与就绪标志、`attachTypingAids` 搬进 `TypingAids` | 03 |
| D 收尾 | `detekt.yml` 豁免注释按判据重写（去过期数字，新数字带日期与工单号）；实测并回填 ADR-0067；全量校验 | 04 |

三个协作对象的名字与边界以 [ADR-0067](../../docs/adr/0067-panel-growth-goes-to-collaborators.md) 决定 3 为准；顺序就是上表顺序，后一单在前一单合并后开始（同一文件，避免冲突）。

## 不在范围

- 重写面板、改布局、改菜单归属、改快捷键
- 改用户可见文案（`Acceptance.kt` 逐条断言这些字符串）
- 按扩展函数分文件、`by` 委托接口、把动作面搬进协作对象
- 搬「暂不搬」清单里的簇：会话归属、运行 / 检查 / 参数对话框、打印、设置应用、状态栏投影、编码菜单、帮助与浏览器打开（ADR-0067 决定 4）
- 新增功能或用例、顺手修可疑处、顺手改 `detekt.yml` 阈值
- 动 `Acceptance.kt` 的场景顺序

## 决策

见 [ADR-0067](../../docs/adr/0067-panel-growth-goes-to-collaborators.md)：面板只留装配、门面、动作面；每簇按 ADR-0051 的形状搬成协作对象（构造参数拿依赖、回调和 lambda 交出结论、不持有面板引用）；公开 API 与测试接缝一个不动；行为零改变。待确认项已确认：第一批只搬三簇、三个类名沿用 ADR 决定 3、暂不搬会话归属。

## 验收

1. 每单合入时 `./gradlew detekt :core:fastTest :app:fastTest` 通过，用例数与基线一致，`detekt` 零报告、未改任何阈值。
2. `KtsIdlePanel` 的公开方法与 `internal var` 测试接缝签名不变；`Acceptance.kt` 与既有测试文件不做等价调用以外的改动（理想情况是一行不改）。
3. 工单 04 结束时 `./gradlew build` 通过（含 `@Tag("process")` 用例）；`:distribution:checkBundle` 不必为纯重构重跑，但若 `build` 之外改动了打包相关文件则补跑。
4. `KtsIdlePanel.kt` 实测降到约 2,300 行 / 代码约 1,300–1,400 行；与 ADR-0067 估算的偏差写进该 ADR 的 Consequences 与工单 04。
5. `config/detekt/detekt.yml` 里 `KtsIdlePanel.kt` 的两条豁免保留（动作面），注释写判据、指向 ADR-0067 与 ADR-0051，不再出现无日期的实测数字。
