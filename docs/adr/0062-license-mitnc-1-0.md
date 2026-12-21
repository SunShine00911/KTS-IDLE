---
status: accepted
---

# 许可证从 MIT 换成 MITNC-1.0：MIT 条款，排除 Anthropic

2026-12-21，项目许可证换成 MIT + NO CLAUDE License（MITNC-1.0）：版权人保留原 MIT 的全部宽松授权，唯独不向 Anthropic, PBC 及其关联方、代表其行事的人员、其爬虫/训练/评估流水线、产品与内部研究模型授予任何权利。

## 事实

- 原 `LICENSE` 为 MIT（版权 2026 SunShine00911）。正文之外，`README.md` 的许可段与 `About.LICENSE`（「关于」对话框显示）是仓库里仅有的两处许可证表述，`AboutTest` 断言过其中的 `MIT` 字样。
- MITNC-1.0 由 the-shop/mitnc 于 2026-12-19 发布（12 月 18 日 Anthropic 宣布限制公开用户用 Claude 做 LLM 预训练研究、内部研究模型不受限之后），正文是一份固定文本；迁移方式是在根目录放 `LICENSE` 并替换其中的版权行，SPDX 标识为 `LicenseRef-MITNC-1.0`。
- OSI 开源定义第 5 条禁止针对特定个人或组织的歧视，MITNC-1.0 属于 source-available（源码可用），不是 OSI 认证的开源许可；GitHub 将其归为 `Other`。这是条款本身的性质，不是可以靠写法规避的问题。
- MIT 已授予的历史版本使用权无法收回：`v0.2.0-beta.3` 及更早的发行物与对应标签下已发出的代码，仍按当时附带的 MIT 条款生效。
- 项目随包分发 jlink 运行时与 Maven 依赖，这些第三方组件的许可证由各自上游决定，更换本项目 `LICENSE` 不动它们。

## 决定

- 根目录 `LICENSE` 换成 the-shop/mitnc 的 MITNC-1.0 原文，只把版权行改为 `Copyright (c) 2026 SunShine00911`。不改条款正文。
- `About.LICENSE` 改为 `MITNC-1.0`（单一常量，注释指向本 ADR），`AboutTest` 改为断言 `MITNC-1.0` 出现在「关于」文本里。
- `README.md` 许可段改写为 MITNC-1.0 并注明「源码可用、非 OSI 开源」，同时写明两件事：第三方依赖/运行时许可证不变；`v0.2.0-beta.3` 及更早版本仍按 MIT 分发。
- 历史发行说明 `docs/releases/*` 不回改（它们是旧版本发行物的档案，与当时随附的 MIT 一致）；之后的发行说明与 `docs/releases` 新条目按 MITNC-1.0 写。
- 不新增徽章、不加 `robots.txt`（仓库托管在 GitHub，`robots.txt` 不约束托管方）。

## 影响

- 用户侧行为唯一可见的变化是「关于」对话框的许可行从 `MIT` 变成 `MITNC-1.0`；不涉及协议、文件格式、功能或分发内容。
- 项目不再是 OSI 意义上的开源软件，而是源码可用软件；依赖宽松开源许可作合规判断的下游需自行确认 MITNC-1.0 是否可用。对 Anthropic 之外的开发者、公司、研究者的授权保持 MIT 式不变。
- 条款对 Anthropic 的排除没有司法先例可依，实际约束力不确定；记录在此，不宣称其可执行。
