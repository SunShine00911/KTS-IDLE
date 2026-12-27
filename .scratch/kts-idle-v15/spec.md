# KTS IDLE v15 — 规格：feature 重启第一批（运行目录、Find Again 重锚、正文粗体、三处边界）

**Status:** 已决策（2026-12-28），待实现。版本落点：`0.2.1-rc.1`（预留，择机发；本轮不动 `build.gradle.kts`、不写发行说明）
**Decision:** [ADR-0072](../../docs/adr/0072-working-directory-follows-the-document.md)（运行目录）、[ADR-0073](../../docs/adr/0073-feature-restart-first-batch.md)（其余四项）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）

## Problem Statement

0.2.0 收尾后重启 feature 演进。从 0.2.0 的延后项、已知问题与台账里挑出四条「代价小、感知明显」的：

1. 相对路径按启动器目录解析而不是脚本目录（README 已知问题原第 2 节，已承诺「排在下一版处理」，ADR-0024 把 cwd 留成待新 ADR 的悬项）。
2. Find Again 在查找条开着、点去别处之后仍从上次命中的 `index` 往下走，不看新光标（台账 `延后`「Find Again 的第二个起点问题」）。
3. 字体粗体固定不可开（台账 `延后`「粗体（font-bold）」，属按需项）。
4. 已知问题第 10 节的三个小边界：`DocumentIo.submit` 只兜 `RuntimeException`、帧长度前缀中途断开按正常 EOF 处理、控制台分块追加抛错后已出队余量不重排队。

按 2026-12-28 的取舍，`按需小件` 里的「不可见字符」不成立：台账那行把 IDLE 的 `Toggle Tabs` 误写成「把 tab 显示成箭头」，真语义是缩进改用字面 tab（宽度固定 8），且撞上 ADR-0045 搁置的渲染列宽问题——本批只做粗体，`Toggle Tabs` 留在延后并改正台账事实。

## Solution

按 ADR-0072 与 ADR-0073 的决定实现，逐票 TDD（红—绿—重构），收尾做 Standards + Spec 双轴审查。不改协议字节布局（仍 v7）、文件格式、菜单结构与既有快捷键。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-working-directory.md) | `RunContext`、`KtsSession`、`ProcessSession`、`DefaultKtsSession`、`SessionController`、`KtsIdlePanel`、`SelfTest` + 测试 | 已保存脚本 cwd = 脚本所在目录；无名文档保持启动器目录 |
| [02](./issues/02-find-again-anchor.md) | `FindController`、`FindSurface`、`ScriptEditor`、`ConsoleFind`、`PanelFindTest` | `index` 只在当前匹配仍是选区时算数，否则从光标重锚 |
| [03](./issues/03-bold-toggle.md) | `ui/TextBold`、`SettingsDialog`、`KtsIdlePanel`、`IdleFrame`、`ConsoleView`、`ReplInput`、`ScriptEditor`、两语文案 + 测试 | 设置里「粗体」开关，作用于编辑器 / 控制台 / REPL 正文，默认关 |
| [04](./issues/04-document-io-throwable.md) | `DocumentIo`、`DocumentIoTest` | 执行器抛 `Error` 也交付失败并回落 `inFlight` |
| [05](./issues/05-frame-prefix-truncation.md) | `Frames`、核心两语文案、`FramesTest`、`ProtocolErrorNoticeTest` + 夹具 | 长度前缀 1–3 字节断开报「帧被截断」而不是执行进程退出 |
| [06](./issues/06-console-requeue.md) | `ConsoleView`、`ConsoleViewTest` | 追加抛错后未消费的余量放回队首，下一次排水继续 |
| [07](./issues/07-docs-and-ledger.md) | `README.md`、`docs/idle-parity.md`、ADR-0072 / 0073 验证行、本规格 | 文档与台账收尾、回填验证；发版另做 |

## Out of scope

- 其余 `延后`：调试器、主题 / 键位 / 扩展 / 帮助源、扩展函数与类型感知补全、`Format Paragraph`、`Toggle Tabs`、`Ctrl+C` 中断、Recent 助记符、元数据查询移出 EDT、补全词法遮罩缓存、界面语言热切换。
- 第 10 节剩下的边界：超 64 MB 单帧 / 请求的提示、日志写失败、已提交的保存不撤销、单实例转交失败只在日志、标准输入只服务主线程。
- 发版动作：升 `build.gradle.kts` 版本、写 `docs/releases/0.2.1-rc.1.md`、打包与打标在「择机发」时另做（发前须重跑 `:distribution:checkBundle`，cwd 动过自检）。

## 验收

1. 每票合并时 `JAVA_HOME="D:/Develop-envs/jdk-21.0.13.1+2" ./gradlew detekt :core:fastTest :app:fastTest` 通过；新用例先红后绿。
2. 第 07 票结束时 `./gradlew build` 通过；`:distribution:checkBundle` 末行 `SELFTEST OK`。
3. 协议仍 v7、`.kts` 格式不变；台账 Find Again / 粗体两行翻 `对齐` 并附用例名，计数随之为 `对齐 88 / 已超 7 / 不做 17 / 延后 14 / 补 0 / 待议 0`（§5 汇总 6 行）。
