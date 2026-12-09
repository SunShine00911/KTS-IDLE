# 20: GitHub Actions 跑构建、静态分析与打包

**What to build:** 每次 push / PR 在 Windows runner 上跑完 `build detekt bundle checkBundle`。

**Blocked by:** 18、19

**Status:** done（2026-12-09 核对：`.github/workflows/ci.yml` 已随 f1f0c52 交付，`build :distribution:bundle :distribution:checkBundle` 与手动触发的 acceptance job 都在）

## 任务

- [ ] `.github/workflows/ci.yml`：`windows-latest`、temurin 21、`actions/checkout@v4`、`actions/setup-java@v4`（带 `cache: gradle`）。
- [ ] 主 job：`./gradlew --no-daemon build detekt :distribution:bundle :distribution:checkBundle -Pktsidle.jlinkJdk="$env:JAVA_HOME"`。
- [ ] 第二个 job `acceptance`：`workflow_dispatch` 才触发，注释写明需要带桌面会话的 runner（ADR-0029），默认分支的 push 不跑。
- [ ] 失败时上传 `build/reports/detekt/` 与测试报告（`actions/upload-artifact`），省得去翻日志。
- [ ] README 的构建章节补一段：CI 绿 ≠ 验收通过，边界在哪。

## 验收

- [ ] `actionlint`（或本地 YAML 解析 + `gh workflow view`）无语法错误。
- [ ] 本地按 workflow 里的命令串跑一遍，退出码 0（等同于模拟 runner 的步骤）。
- [ ] `acceptance` job 不出现在 push 触发的执行计划里。

## Comments

**Windows 上必须写 `./gradlew.bat`。** PowerShell 里 `./gradlew` 指向那个无扩展名的 POSIX 脚本，会以「不是有效的 Win32 应用」失败；`bash` 才能跑 `./gradlew`。workflow 的默认 shell 是 pwsh，所以用 `.bat`。

**`checkBundle` 必须排在 `bundle` 之后**，因为它要在产出的运行时里编译并跑一个脚本；`build` 里没有包。

**acceptance job 用自托管标签**（`self-hosted, windows, x64, desktop`）而不是 `windows-latest`：托管 runner 没有交互桌面，跑必红。没有注册这样的 runner 时，这个 job 会显示为等待而不是失败——这是有意的：一个长期红的检查会被当成噪音，最后被忽略。

**验证边界**：本地没能真跑一次 GitHub Actions。做的是同一串命令的本地等价（`build`、`bundle`、`checkBundle` 全部通过，见工单 18 与 22 的 Comments）加上 YAML 结构解析（`name` / `concurrency` / `jobs.build.steps` / `jobs.acceptance.if` 都按预期解析）。远端首跑仍需人工看一眼。
