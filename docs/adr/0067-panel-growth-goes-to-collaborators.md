---
status: accepted
---

# 拆完还会长：新长出的状态簇继续按协作对象搬出，面板只留装配

ADR-0051 在 2026-12-11 把查找与标签拆成 `FindController` / `TabSet`，面板从 2,306 行降到 2,046 行，并在 `config/detekt/detekt.yml` 的豁免注释里记下当时的实测：133 个函数、1,293 行代码。之后 16 天、16 个提交，文件回到 **2,884 行**（代码约 1,884、注释 729、空行 271），`fun` 行 174 条。新长的 838 行不是散装补丁，是五簇有自己状态的东西直接写回了面板：

- 异步保存与外部变更（ADR-0058 / 0061 / 0063）：`saveCallbacks`、`writesInFlight`、`PendingWrite`、`SaveDelivery`、`beginWrite` / `commitWrite` / `endWrite` / `deliverSave`、`checkExternalChange`、`reload` / `applyReloaded`、读写请求序号，大致占 798–1440 行区间的大半。
- scratch 生命周期与延迟删除（ADR-0033 / 0063）：`scratchSequence`、`scratchPending`、`scratchDiscards`、`scratchNoticeShown` 与 `runScratch` / `discardScratch*` / `drainScratchDiscards` / `scratchHeldBy`（约 1636–1750 行）。
- 补全与调用提示的接线（ADR-0050 / 0053 / 0066）：`completionFor`、`callTipFor`、`activeCompletion`、`activeCallTip`、`closeCompletions`、`closeCallTips`、`closeTypingAids`，以及 REPL 侧的两个 `lazy` 与 `replAidsReady`。
- 会话归属：`sessionOwner`、`sessionOwnerName`、`sessionArgs` 与 `rememberSession` / `forgetSession` / `refreshSessionLabels`。
- 帮助、快捷键与浏览器打开：`openHelp`、`openShortcuts`、`contextHelp`、`openInBrowser` 及三个测试接缝。

这些簇都满足 ADR-0051 自己的判据——「这一簇有没有自己的状态」。问题不在判据，在 ADR-0051 把拆分当成了一次收尾：它只记录了那一次搬走了什么，没有写下「后面再长出来怎么办」，于是再长出来的簇顺手进了面板，detekt 豁免注释里的实测数字也随之过期。本 ADR 不改 ADR-0051 的拆分方式（协作对象，不是扩展函数分文件）与零行为改变的要求，只把「拆完还会长」定成规则，并点名第一批要搬的三簇。实现、用例与验收由后续工单承接，本 ADR 不动代码。

## 决定

1. **ADR-0051 的判据升级为持续规则。** 从本 ADR 起，往面板里加功能前先问一句：这簇状态是不是只在一条路径上读写？是，就做成协作对象，面板只留构造与回调接线；不是，才留在面板。不再接受「先写进面板，以后再拆」——16 天的账已经说明「以后」不会自己来。

2. **面板只留三类东西。** 装配（构造子部件、布局 `editorArea`、状态栏）、身份与门面（公开 API 与测试接缝，函数体转调）、动作面（`Action` 定义、菜单树、快捷键登记）。第三类继续保留 detekt 的 `TooManyFunctions` / `LargeClass` 豁免：那是「每个菜单项、每个键绑定各一个函数」的数量，删不掉；前两类不再充当豁免理由。

3. **第一批三个协作对象**（本 ADR 只定边界与名字）：
   - **`SaveController`**，最高优先。持有 `saveCallbacks`、`writesInFlight`、`PendingWrite`、`SaveDelivery`、读写请求序号，搬 `beginWrite` / `commitWrite` / `endWrite` / `deliverSave`、`checkExternalChange`、`reload` / `applyReloaded`。对话框、状态栏文案、当前标签与「窗口是否在关闭」以构造回调和 lambda 注入，不持有面板引用（与 `FindController` 同形）。理由：增长最快、状态最分散，而且异步写入、外部变更、关闭前等待三条路径共用的正是 `writesInFlight` 与请求序号。
   - **`ScratchKeeper`**。持有 `scratchSequence`、`scratchPending`、`scratchDiscards`、`scratchNoticeShown`，搬 `runScratch` / `discardScratch*` / `drainScratchDiscards` / `scratchHeldBy`；「是否忙、窗口是否已关闭、还有哪些标签指着这条路径」以 lambda 注入。`Scratch` 对象（路径、单次写入、清扫）不动。
   - **`TypingAids`**。拥有补全与调用提示的构造和关闭（`completionFor` / `callTipFor` / `activeCompletion` / `activeCallTip` / `closeCompletions` / `closeCallTips` / `closeTypingAids`），以及 REPL 侧的两个 `lazy` 与 `replAidsReady`；每个标签自己的 aids 仍归 `TabSet`。这一簇最小，排在最后。

4. **暂不搬的簇，留在面板并写清理由。** 会话归属（三个字段、三个函数，搬出去只换来一个更小的类）、运行 / 检查 / 参数对话框（本质是动作体，与 `SessionController` 已有分界）、打印、设置应用、状态栏投影、编码菜单、帮助与浏览器打开。它们要么是动作面，要么只在少数几处读写且没有跨调用状态可搬；真长出状态时再按决定 1 处理。

5. **每搬一簇的验收线照旧**：行为零变化、公开 API 与测试接缝一个不动、快档全绿再提交；协作对象不持有面板引用；`internal` 只留给测试接缝，不留给「拆文件」。`detekt.yml` 的豁免注释改为写判据并指向本 ADR；若要记数字，必须带测量日期与该次工单号，不复用旧数字——ADR-0051 留下的 2,047 / 1,293 / 133 已在 2026-12-27 过期，随第一批收尾一并改掉。

## 不做

- **重写面板或改布局。** 与 ADR-0051 同一条边界：重新决定布局、菜单归属与快捷键等于把 v1–v14 的验收重跑一遍。
- **按扩展函数分文件。** 封装只降不升，根因（类太大）没动；见 ADR-0051 决定 2。
- **用 `by` 委托把面板拆成几个接口。** 调用方仍要经过巨大门面；见 ADR-0051「Considered options」。
- **把动作面搬进协作对象。** `thresholdInObjects: 15` 比类阈值更紧，那只是把豁免换个文件放。
- **顺手改文案、快捷键、协议、文件格式或修可疑处。** 行为零改变。
- **在本 ADR 里改代码。** 工单另出。

## Considered options

- **保持现状，只更新 detekt 注释里的数字。** 成本最低。但 16 天长回 838 行、且新簇全部落在面板，说明没有规则时「以后」不会来；每次审查都重新发现一次同一个问题。排除。
- **按文件切块（一次把面板分成三四个文件）。** 切出来的仍是同一个类，只是看不见彼此，封装还得放宽到 `internal`。排除，理由同 ADR-0051。
- **只把最大的一段整剪出去，不定义协作对象。** 异步保存若带着字段剪走，就是 `SaveController`；若只剪函数体、字段留面板，等于把状态和动作拆散。没有中间态可走。排除。
- **现在一次搬完五簇，包括会话归属。** 会话归属只有三个字段，搬出去得到的类比它还小，收益是负的；写进「暂不搬」比硬凑一个 `SessionOwner` 更诚实。排除。

## Consequences

- **面板回到约 2,300 行上下，代码约 1,300–1,400 行；实测略高于估算。** 估算写于 2026-12-27（保存与外部变更约 450–500 行、scratch 约 115 行、typing aids 约 60 行）。实测（2026-12-27，工单 04）：`KtsIdlePanel.kt` 总行 **2,356**（粗口径代码约 1,520、注释 604、空行 232）；detekt 口径 **1,439 行代码**（阈值 600）、**137 个函数**（阈值 30）。比估算多出的部分主要是留在面板的公开门面、测试接缝转调与三段构造接线（`save` / `scratchKeeper` / `typing`，约 90 行）——这正是 ADR-0051 定的「门面留在面板」，不是没搬干净。函数数 137 比 ADR-0051 时的 133 多 4：三簇共搬出约 43 个函数定义（`SaveController` 23、`ScratchKeeper` 8、`TypingAids` 12，含私有方法与接缝转调），但 16 天里 v11–v14 的动作面添得更多。三个新协作对象：`SaveController` 507 行（代码约 339）、`ScratchKeeper` 159 行（代码约 93）、`TypingAids` 117 行（代码约 73）。
- **三簇的最终入口与决定 3 的文字略有出入**：`SaveController` 的对话框依赖收成一个 `SavePrompts` 接口（面板匿名对象逐条现读接缝），而不是散落的构造 lambda；`SaveDelivery` 从 `private` 升为 `internal`（控制器签名要暴露它）；`ScratchKeeper` 对外是 `write` / `discard` / `releaseAll` / `drain` 四个入口（对应原 `runScratch` / `discardScratch` / `closeAll` 里的三步 / `drainScratchDiscards`）；`TypingAids` 用 `attach(tab)` / `enableRepl()` 对应原 `attachTypingAids` / init 三行，并把 `replCompletionVisible` / `replCallTipVisible` 的判断一并收走，面板只留转调。
- **「改保存要读哪几个文件」变成可回答的问题**：保存读 `KtsIdlePanel` + `SaveController`（+ `DocumentIo` / `ScriptDialogs`）；scratch 读面板 + `ScratchKeeper`；补全接线读面板 + `TypingAids` + `TabSet`。代价是装配关系要看构造函数。
- **`SaveController` 可以不经过 Swing 窗口单测**：写请求代际、回调延续、外部变更判定都在它自己的状态里，现有 `PanelFiles*` 系列仍是端到端守门人。
- **detekt 两条豁免从「拆不动只好留」变成「动作面的固定豁免」**，注释改写成判据并指向本 ADR，数字带测量日期与工单号（工单 04 改完，不再有无日期的旧数字）。
- **本 ADR 不作机器强制。** 没有规则能在编译期禁止往面板加字段；靠审查时对照决定 1。若之后仍反复往面板塞状态（两次以上），再考虑用架构测试或把面板的字段清单写进审查清单。
