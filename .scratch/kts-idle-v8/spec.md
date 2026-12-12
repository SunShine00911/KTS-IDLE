# KTS IDLE v8 — 规格：台账三处「补」

**Status:** 三单已交付（2026-12-12，`build` 绿；`:app:fastTest` 735 例、`:core:fastTest` 132 例、detekt 零报告）。版本落点：`0.2.0-alpha.5`（发行说明 2026-12-13 已写，尚未发标签）。
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0044](../../docs/adr/0044-idle-source-is-the-scope-oracle.md)

## Problem Statement

2026-12-12 对台账做了一轮复核，六处判错里三处属于「IDLE 有、我们没有」且成本可控，按 ADR-0044 落 `补`。另外三处不在这里：`Restart shell` 判 `不做`（ADR-0005）、交互式栈树并入调试器那套大件、行号默认值保留我们的开并写明有意偏离。

三处共同的病根是「用 `对齐` 加括号糊过去」：命令被保存策略顶账、递归开关被一句「我们总是递归」顶账、字体面被字号顶账。本批把它们各自拆成一行，然后补上。

## Solution

| # | 工单 | 现象 | 状态 |
| --- | --- | --- | --- |
| 01 | [格式 → 去除行尾空白（含文件尾多余空行）](./issues/01-strip-trailing-whitespace-command.md) | 菜单里没有这个命令；保存策略只去行尾空格，不收尾空行 | `done`（2026-12-12） |
| 02 | [文件内搜索的递归开关（默认关）](./issues/02-recurse-toggle.md) | 恒递归，没有 IDLE 的 `Recurse down subdirectories` | `done`（2026-12-12） |
| 03 | [字体面：只列等宽字体](./issues/03-font-family.md) | `Font.MONOSPACED` 硬编码十处，换不了字体 | `done`（2026-12-12） |

## 依赖与顺序

互不依赖，可分别交付。02 有一个用户可见的默认值变化（见其工单的「注意」），发版说明里要点名。

## 范围之外

- **`Restart shell`**：台账已判 `不做`，理由写在第 1 节该行。
- **交互式栈树 / Auto-open**：调试器那套大件，不进本批。
- **行号默认值**：保留我们的「默认开」，台账记有意偏离，不动代码。
- **粗体**：按需，与字体面同源但改观感与行高，等有人提。

## 完成标准

- [x] 每张单带用例；不起进程的不打 `@Tag("process")`。
- [x] 台账三行从 `补` 改判 `对齐`（附测试名与日期）；对应模块表行同步。
- [x] `./gradlew detekt :core:fastTest :app:fastTest` 绿；交付前跑一次 `./gradlew build`。
- [x] **发版那一轮**：`docs/releases/0.2.0-alpha.5.md` 的「已知变化」里点名 02 的默认值——文件内搜索不再默认递归，同一次搜索的结果会比 alpha.4 少。（2026-12-13 写入，见该文的第 3 节与「已知问题」。）
