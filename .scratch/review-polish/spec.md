# KTS IDLE 审查打磨批 — 规格

**Status:** 已交付（2026-12-19）；版本落点：`0.2.0-beta.3`（发行说明 2026-12-20 已写）
**Decision:** [ADR-0059](../../docs/adr/0059-review-polish-batch.md)

## Problem Statement

2026-12-19 审查回报八处不严重但欠打磨的产品行为：编码常显被会话状态覆盖、以 UTF-8 重开 BOM 文件把 U+FEFF 留在缓冲区、`--acceptance` 默认偏好写真实注册表、Alt+F3/帮助重复新建窗口与搜索线程、打印每页重排全文、裸文件名跳转大小写规则与 `PathIdentity` 不一致、状态栏 Ln/Col 与栈帧 `at` 及部分对话框标题硬编码英文/混合写法。

## Solution

八张工单分别在状态栏、编码解码、偏好接线、窗口生命周期、打印缓存、路径比较与双语文案表落地；不改协议、不改文件格式、除补一个 `以 UTF-8 BOM 重新打开` 菜单项外不改菜单结构。

| 票 | 落点 | 一句话 |
| --- | --- | --- |
| [01](./issues/01-encoding-status-label.md) | `KtsIdlePanel` | 状态栏增加独立编码 label，会话状态变化不再覆盖 |
| [02](./issues/02-bom-reopen.md) | `ScriptEncoding`、`ScriptCodec`、文件菜单 | 显式 UTF-8 剥离 BOM；菜单补 UTF-8 BOM |
| [03](./issues/03-in-memory-preference-defaults.md) | 偏好类、`KtsIdlePanel`、`IdleFrame` | 默认内存 store，只有真实窗口接 `PrefsSettings` |
| [04](./issues/04-reuse-windows-and-lazy-worker.md) | `KtsIdlePanel`、`FindInFilesWindow/Panel`、`HelpWindow` | 复用窗口；搜索线程首次搜索才起 |
| [05](./issues/05-print-layout-cache.md) | `PrintDocument` | 分页结果按版面输入缓存 |
| [06](./issues/06-bare-filename-path-identity.md) | `KtsIdlePanel.revealInEditor` | 裸文件名比较走 `PathIdentity.same` |
| [07](./issues/07-catalog-remaining-strings.md) | `DiagnosticText`、`KtsIdlePanel`、`Main`、两份文案表 | 位置、栈帧、对话框标题进表 |
| [08](./issues/08-verification.md) | 测试、文档、台账 | 回归用例与快速/完整构建验证 |

## 完成标准

- [x] 状态栏独立 `encodingLabel`，会话状态变化与标签切换后仍显示当前标签编码。
- [x] `ScriptEncoding.rereadable` 含 `UTF8_BOM`；显式 UTF-8 重开 BOM 文件缓冲区不含 U+FEFF，保存不带 BOM；UTF-8 BOM 项保存写回 BOM。
- [x] 面板与偏好类默认内存 store；`IdleFrame` 显式注入 `PrefsSettings`；`--acceptance` 不写真实注册表。
- [x] Find in Files 复用窗口并重设字段；搜索线程懒创建；帮助窗口复用。
- [x] 多页打印只折行分页一次。
- [x] 裸文件名跳转在 Windows 折大小写，与 `PathIdentity` 一致。
- [x] 状态栏位置、中文栈帧、剩余对话框标题走双语表，中英键集相等。
- [x] `./gradlew build`、`:distribution:checkBundle` 通过；测试与文档同步。
