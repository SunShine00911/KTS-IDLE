# Spec: 全仓代码整理（行为不变）

**目标：** 把 v1–v6 补丁式累积留下的整洁度问题收掉——面板过长、同一件事写两遍、样板散落、协议文件被补丁挤歪——且**不改变任何行为**。

**判据：** 拆分前后 `:core:fastTest` 132 例、`:app:fastTest` 703 例逐个仍绿；`detekt` 零报告；不改快捷键、不改状态栏文案、不改协议字节、不改文件格式。

## 范围

| 阶段 | 内容 |
| --- | --- |
| A 机械整理 | `Frames.kt` 结构还原；一个概念两个名字的 API 合并；`AbstractAction` 包装收敛；`JOptionPane.showOptionDialog` 样板收敛；颜色与状态栏样式归拢 |
| B 结构拆分 | 查找搬进 `FindController`；标签搬进 `TabSet`；`KtsIdlePanelTest` 按主题拆 |
| C 收尾 | 收窄 `config/detekt/detekt.yml` 里对面板与其测试类的豁免；全量校验 |

## 不在范围

- 重写面板、改布局、改菜单归属、改快捷键
- 改用户可见文案（`Acceptance.kt` 逐条断言这些字符串）
- 改协议版本或帧字段
- 新增功能或用例（这一批靠既有用例做守门人，不写新断言）
- 「顺手修好」看起来可疑但不是本批目标的东西

## 决策

见 [ADR-0051](../../docs/adr/0051-panel-split-by-collaborators.md)：拆协作对象，不按扩展函数分文件；公开 API 与测试接缝不动。

## 验收

1. `./gradlew detekt :core:fastTest :app:fastTest` 通过，用例数仍为 835。
2. `:core:test` 与 `:app:test`（含 `@Tag("process")`）通过——协议与执行进程相关的整理不能只靠快档证明。
3. detekt 豁免收窄且 `./gradlew detekt` 零报告：`LargeClass` 里 `KtsIdlePanelTest.kt` 与 `TooManyFunctions` 里 `SessionContract.kt` 两条已删，7 个新测试套件各自过关、不需要替补豁免。
4. `docs/adr/0051-*.md` 与本 spec 与本目录工单入库。

**第 3 条的原写法**是「`KtsIdlePanel.kt` 不再需要 `LargeClass` 豁免，且 `TooManyFunctions` 也能自己过（阈值 30）」。实测做不到：拆完面板仍有 133 个函数（阈值 30）、1,293 行代码（阈值 600），而这 133 个是「每个菜单项、每个键绑定各一个」的动作集。压下去需要重写窗口的装配方式（本 spec 的「不在范围」第一条），或把动作体搬进协作对象（`thresholdInObjects: 15` 比类阈值更紧，只是换个文件放豁免）。因此这两条豁免保留，注释改为实测数字，偏离记在 ADR-0051 的 Consequences 与该工单里。若要把面板压到阈值以下，另立工单与 ADR。
