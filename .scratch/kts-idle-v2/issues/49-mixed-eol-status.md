# 49: 混合行尾在状态栏说明

**What to build:** `LoadedScript` 带 `mixedEol`，打开与重新加载时状态栏写「混合行尾，保存时会统一为 CRLF」。

**Blocked by:** —

**Status:** done

## 现象

ADR-0038 承诺「混合行尾在状态栏说明」，但 `Eol.detect` 只按 CRLF/LF 归一，打开时没有任何提示。用户在 `git diff` 里看到整文件改动时才知道发生过什么。

## 决策

实现承诺，不改 ADR。检测放在归一**之前**（归一后没有证据）；混合包括「CRLF + 裸 LF」「CRLF + 孤立 CR」「LF + 孤立 CR」。

## 任务

- [x] `LoadedScript.mixedEol`（默认 false，兼容既有构造点）。
- [x] `ScriptFiles.load` 用 `hasMixedEol` 在归一前判定。
- [x] `KtsIdlePanel.loadScript` / `reload` 写状态栏；未混合时只说「已打开 X」。

## 验收

- [x] `ScriptFilesTest`：纯 CRLF 不算混合；CRLF+LF 算；孤立 CR+CRLF 算。
- [x] `KtsIdlePanelTest`：混合文件打开后状态栏含「混合行尾」与「CRLF」；单一约定只说「已打开 lf.kts」。

## 不做

- 不弹模态框：这是文件的历史问题，不是此刻的操作。
- 不在每次保存后重复提示：混合状态在打开时已确定，保存即统一。
