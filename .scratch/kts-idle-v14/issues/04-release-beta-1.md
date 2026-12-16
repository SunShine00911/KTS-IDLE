# KTS IDLE v14-04 — 合并发版 0.2.0-beta.1（v13 + v14）

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0057](../../../docs/adr/0057-language-choice-and-message-catalogs.md)；含 v13 [ADR-0056](../../../docs/adr/0056-accessibility-tree.md) 的合并交付

## Problem Statement

v13（无障碍树）与 v14（多语言）都未发版；用户要求两批一起发 `0.2.0-beta.1`，并以此版本宣告 `0.2.0` 线不再新增功能模块，后续重点找 bug、修 bug。需要把版本号、发行说明、README、术语表、ADR 索引与规格验证记录一并落盘，并产出可下载的启动包。

## Solution

- `build.gradle.kts` 的 `version` 从 `0.2.0-alpha.6` 改为 `0.2.0-beta.1`。
- 发行说明 `docs/releases/0.2.0-beta.1.md`：合并 v13 无障碍树（ADR-0056）与 v14 多语言（ADR-0057）；记录安装、兼容性（协议仍 v7、新增配置键 `ui/language`）、已知问题、台账口径与校验数字；所有仓库链接写成 `https://github.com/SunShine00911/KTS-IDLE/blob/v0.2.0-beta.1/...` 绝对地址。
- `README.md`：当前版本、发行说明链接、zip 名、功能列表加界面语言、已知问题新增「界面语言」一条、构建章节补测试区域固定说明；标注 `0.2.0` 线功能冻结。
- `docs/adr/0057-language-choice-and-message-catalogs.md` 与 `docs/adr/README.md` 索引；`GLOSSARY.md` 补语言选择、系统语言、回退语言、文案表四条术语。
- `.scratch/kts-idle-v14/spec.md` 与 4 张票；`docs/idle-parity.md` 不新增行（ADR-0044：多语言与无障碍树不是 IDLE 缺的新功能模块）。
- 提交并按仓库惯例打 annotated tag `v0.2.0-beta.1`；推送到 origin（SSH）；用 `gh` 建 GitHub 预发布并上传 `kts-idle-0.2.0-beta.1.zip`。

## 不做

- 不改 `docs/idle-parity.md` 判定行与计数。
- 不发布 `0.2.0` 正式版；`beta.1` 表示进入修 bug 阶段而非功能完成认定。
- 不重新打包 alpha.6 的旧 zip。

## 用例

无新增产品用例；发版前重新运行 `./gradlew build` 与 `:distribution:checkBundle :distribution:bundleZip`，结果写入验证记录。

## Comments

- 已交付：版本号、发行说明、README、GLOSSARY、ADR-0057 与索引、v14 规格与 4 张票。
- 校验：`./gradlew build` `BUILD SUCCESSFUL`（5m25s）；`:core:test` 219（1 跳过）、`:app:test` 827，合计 1046 条 0 失败；detekt 零报告；`:distribution:checkBundle` 末行 `SELFTEST OK`；包内 `runtime/bin/java --list-modules` 含 `jdk.accessibility@21.0.13.1`；`kts-idle-0.2.0-beta.1.zip` 为 116,568,165 字节（约 111 MB）；`bundle-manifest.txt` 前三行版本为 `kts-idle 0.2.0-beta.1`、`kotlin: 2.4.21`、`runtime: jlink JDK 21.0.13.1, 201 files, sha256=823dff97…`。
- 发布动作（提交、tag、推送、GitHub 预发布）记录见当日工作日志。
