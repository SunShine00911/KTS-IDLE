# 21: 补 MIT 许可证

**What to build:** 仓库根目录有 `LICENSE`，声明 MIT。

**Blocked by:** —

**Status:** done

## 为什么

仓库有公开远端（`github.com/SunShine00911/KTS-IDLE`），但没有许可证。未声明版权在多数司法辖区等于保留所有权利：别人可以看，不能合法复用。用户选了 MIT。

## 任务

- [ ] 根目录 `LICENSE`，标准 MIT 正文，年份 2026，署名 `SunShine00911`。
- [ ] README 末尾加一行指向 LICENSE。
- [ ] 不在每个源文件头部加版权头：MIT 只要求分发时保留声明，逐文件头是 Apache-2.0 的习惯，对本项目是噪声。

## 验收

- [ ] `LICENSE` 与 SPDX 的 MIT 模板逐字一致（除年份与署名）。
- [ ] README 里的链接指向 `LICENSE`。
- [ ] GitHub 仓库首页识别为 MIT（推送后确认，本地无法验证）。

## Comments

正文与 SPDX 的 MIT 模板逐字一致，只填了年份与署名（`2026 SunShine00911`，与 `git remote` 的 owner 一致；没有用真名，因为仓库里本来就只有这个身份）。

README 末尾加了一节「许可」。没有给每个源文件加版权头：MIT 只要求分发时随附声明，逐文件头是 Apache-2.0 的习惯，对本项目是噪声。

GitHub 的许可证识别要在推送后确认，本地无法验证——这一条留在工单里没有勾。
