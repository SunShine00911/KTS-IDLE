# KTS IDLE v6 — 规格：补全与调用提示（反射可及）

**Status:** 01–03 已交付（2026-12-11，`build` 绿、台账两行改判`对齐`）；04 已决策（2026-12-12，`resolved`：选 (c)，实现转 [v7-01](../kts-idle-v7/issues/01-tab-commits-open-completion.md)）。版本落点：`0.2.0-alpha.5`（发行说明 2026-12-13 已写，尚未发标签）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0044](../../docs/adr/0044-idle-source-is-the-scope-oracle.md)（IDLE 源码是范围上限）+ [ADR-0050](../../docs/adr/0050-reflection-scoped-completion.md)（本批的能力边界）
**前身:** v5（查找收口，随 `0.2.0-alpha.4` 在 JDK 21 基线上重发）

## Problem Statement

补全是台账里剩下的最常用、却完全没有的 IDLE 能力之一。它此前被两个理由挡着：ADR-0007 的「第一版不做」，以及台账那句「需要 K2 分析 API 拿到符号集」。

2026-12-11 的 spike（[补全与调用提示，到底要不要 K2](../../docs/spikes/2026-12-11-completion-and-calltip-spike.md)）把第二个理由证伪了一半：**IDLE 的补全本身不做类型分析**，它在用户子进程里对活命名空间反射（`idlelib/autocomplete.py:165-189, 223`）；我们缺的是「问一次命名空间」的通道，不是类型图。真需要 K2 的是扩展函数与类型感知——那部分继续延后。

三条实测决定了本批做法：

1. 宿主侧反射 + 一条新请求 = **0.35 ms/次**，不编译、不执行用户代码、不动会话历史。
2. 用 `Evaluate` 发探测表达式 = **233 ms/次**，且**不可回滚**：`history.pop()` 之后编译器记住的行号比历史多一行，下一次读变量直接越界。这条路必须在设计阶段就关掉，不能留给实现者「先凑合」。
3. 反射的成员质量在**用户自己的类型**上很干净（`data class Point` 5 条），在**库类型**上不合格（`String` 111 条，大半是 JDK 内部方法；扩展函数一条都没有）。

## Solution

四张单。三张实现、一张决策；只增不改：新增两条协议请求、升一次协议版本，不动磁盘格式、不动任何现有按键的语义（Tab 的归属单列决策，见 04）。

| # | 工单 | 现象 | 需要决策 | 状态 |
| --- | --- | --- | --- | --- |
| 01 | [协议 v7 的 Complete / CallTip 请求与宿主反射](./issues/01-complete-request.md) | 协议只有 4 种请求，界面拿不到候选；反射逻辑没有落脚点 | Q1（`args`/`__FILE__` 是否进候选） | `ready-for-agent` |
| 02 | [补全弹窗与两个触发](./issues/02-completion-window.md) | `Ctrl+Space` 无动作，`.` 后没有候选列表 | Q2（单候选是否直接插入） | `ready-for-agent` |
| 03 | [调用提示](./issues/03-call-tip.md) | 打 `greet(` 时看不到参数名 | Q3（重载显示几条） | `ready-for-agent` |
| 04 | [Tab 是否触发补全（只决策）](./issues/04-tab-trigger-decision.md) | IDLE 的 Tab 先试补全再缩进；我们的 Tab 已被 v5-08 钉成「补到下一档」 | 整个工单就是一个 Q | `resolved`：选 (c)（2026-12-12） |

## 依赖关系

- **01 → 02、01 → 03**：01 交付 `KtsSession.complete` / `callTip` 与协议往返，02、03 才谈得上调用。
- **02 → 04**：Tab 的选项里有一条是「弹窗打开时 Tab 插入选中项」，得先有弹窗才能量这条手指记忆。
- **03 与 02 互不阻塞**：都读 01 的同一套解析结果，但 03 不依赖弹窗。

## 范围之外

- **台账其余判错行**（`Strip Trailing Whitespace` 命令、Find in Files 的递归开关、Stack Viewer 的 locals 树、字体面、行号默认值、Run Customized 的 Restart、运行目录、文件编码）不塞进本批。它们需要各自的判定与（部分）ADR，和本批不是同一件事。
- **扩展函数与类型感知**：ADR-0050 已明确排除，触发条件在台账第 5 节。
- **调试器 / JDI**：另一个版本的事。
- **主题 / 键位 / 扩展机制**：与补全无关。
- **Tab 触发**：只有决策单 04，不做实现。

## 完成标准

- 每张单带用例；不起进程的不打 `@Tag("process")`，能进 `fastTest`。
- 协议改动带 `FramesTest`（新 kind 的编解码、未知 kind 的拒绝、版本号）；`PROTOCOL_VERSION` 升到 7，且**旧子进程 + 新父进程必须在握手时失败**，不留到第一次按键。
- 台账两行从`延后`改成`补`→交付后改`对齐`（附测试名与日期），Tab 行按 04 的结论改判。
- `./gradlew build` 绿：`:core`/`:app` 全绿、detekt 零报告、`allWarningsAsErrors` 开着；`:distribution:checkBundle` → `SELFTEST OK`。
