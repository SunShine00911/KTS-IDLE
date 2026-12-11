# KTS IDLE — Agent Guide

## Start here

Read these before exploring or changing anything:

- `GLOSSARY.md` — 项目统一语言，用它来命名概念
- `docs/agents/domain.md` — 领域文档消费规则
- `docs/agents/issue-tracker.md` — 议题写在哪里、怎么读写
- `docs/agents/triage-labels.md` — 分类角色的实际标签字符串
- `docs/adr/` — 已生效的架构决策；输出与 ADR 冲突时必须显式说明

## Working style

- **决策前置**：先 ADR，再 spec，再 tickets，最后实现。不要在决策未固化时写产品代码。
- **不替用户做决策**：按 `grilling` 的 frontier 方式，一轮问完当前可问的问题，每问给出推荐答案，然后等待回答。
- **事实自己查**：环境、文档、代码能查到的不要问用户；只有取舍才交给用户。
- **实现纪律**：每个 ticket 走 `tdd` 红—绿—重构；收尾用 `code-review` 做 Standards + Spec 双轴审查。
- **用例起真进程就打分**：任何新用例若会启动执行子进程，必须打 `@Tag("process")`，否则它会混进 `fastTest`，把 37 秒的快档变成三分钟（ADR-0035）。
- **发行说明的链接写绝对地址**：`docs/releases/*.md` 的正文会被原样贴成 GitHub Release 正文，那里的相对链接按 `/releases/tag/<tag>` 解析，一律 404。链接写成 `https://github.com/SunShine00911/KTS-IDLE/blob/v<版本>/...`，用发布版本自己的标签钉住。

## Agent skills

### Issue tracker

议题与规格以 markdown 文件存在仓库的 `.scratch/` 下（本地跟踪器）。See `docs/agents/issue-tracker.md`.

### Triage labels

使用五个标准角色标签：`needs-triage`、`needs-info`、`ready-for-agent`、`ready-for-human`、`wontfix`。See `docs/agents/triage-labels.md`.

### Domain docs

单上下文布局：根目录 `GLOSSARY.md` + `docs/adr/`。See `docs/agents/domain.md`.
