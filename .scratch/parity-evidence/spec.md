# 台账证据按新套件归位

**Status:** 01–03 已交付（2026-12-12）

## 问题

`docs/idle-parity.md` 的「证据」列用测试类名 + 用例数背书判定。tidy（ADR-0051）把 `KtsIdlePanelTest` 拆成七个主题套件后，台账里 14 行、14 处引用仍写着那个已不存在的类。读者按名字找不到出处，等于证据失效——这不是排版问题，是账目可核对性的问题。

不能盲替换：同一句里的用例分属不同套件（例如「字号 / 缩进」那条的设置对话框在 `PanelViewTest`，打印在 `PanelMenuTest`，最近文件在 `PanelFilesTest`），换错比不换更糟。

## 做法

1. 以拆分前的 172 个用例名为基准，逐个 grep 当前七个套件，得到「旧名 → 新套件」的全量归属（172/172，无缺失）。
2. 对台账每一条引用，按它描述的行为找到具体用例，再落到套件；不按「大概属于哪类」猜。
3. 顺带核对每条的用例数，数不对就改正——映射的同时做一次计数审计。
4. 历史记录（`.scratch` 旧工单、`docs/releases/`、已接受的 ADR）不回改；只改活文档与源码里仍在指导读者的注释。

## 不做

- 不改任何判定值（`对齐` / `补` / `延后` / `不做` / `已超`）。
- 不重写 `docs/idle-parity.md` 的其它列。
- 不动 `docs/adr/0051` 里对旧类名的引用——那篇正是在描述拆分本身。

## 验收

`grep -rn KtsIdlePanelTest docs/idle-parity.md app/src` 无命中；14 行引用的套件与用例逐一对应；两处计数错误（文件内查找 5→3、`SearchInFilesTest` 17→18）已改正；会话 / 文档 / 控制台三套件的面板级证据补进十行（见 02），状态栏 Ln/Col 一行补齐并改正一处与源码不符的括号（见 03），判定值一个未动。

## 工单

| # | 单 | 结果 |
| --- | --- | --- |
| 01 | [面板套件映射](./issues/01-panel-suite-mapping.md) | done |
| 02 | [会话 / 文档 / 控制台证据](./issues/02-session-document-console-evidence.md) | done |
| 03 | [状态栏 Ln/Col 证据](./issues/03-status-bar-evidence.md) | done |
