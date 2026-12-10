# 01: 另存为 / 复制另存不许静默覆盖

**What to build:** 目标文件已存在、且它不是本标签当前绑定的那个文件时，写入前问一次「覆盖 / 取消」。「另存为」与「保存副本」（`Save Copy As`）两条路径都要问。

**Status:** done（2026-12-10）

## Comments

**判定没有放进 `ScriptFiles`。** 存在性检查留在 `KtsIdlePanel.confirmReplace`：`writeAtomically` / `writeCopy` 是「写到这个路径」的原语，它们不该懂对话框。这也让无头测试继续只测文件语义。

**「另一个标签也开着它」只提示、不阻塞。** 那句话加在同一个对话框里，多问一次只会让用户多点一下，而不会让另一个标签里的内容变对——它本来就不会跟着变。

**验收未加步。** 本批的 `--acceptance` 只在既有场景后追加断言；这一步需要给 Acceptance 加模态应答，改的是验收驱动器而不是被测行为，留到批次收尾统一加，先记在这里。

## 现象

- `KtsIdlePanel.kt:723` `if (!tab.isBoundTo(target)) return true` —— 换成别的路径写就完全跳过检查。也就是说：覆盖自己那个文件会问，覆盖别人那个文件不问。恰好把该问的两种情况弄反了。
- `saveCopyAs()`（`KtsIdlePanel.kt:739-756`）直接调 `ScriptFiles.writeCopy`，连 `confirmOverwrite` 都没有调用过。
- `ScriptDialogs.kt:95` 的 `JFileChooser` 在保存模式下**不做**覆盖确认。Windows 的原生对话框会弹，Swing 的 `showSaveDialog` 只是返回一个 `File`，存在性由调用方负责——而调用方没接。

后果是「另存为 b.kts」把昨天的 b.kts 换成今天的内容，`writeCopy` 不更新 `lastKnown`，也没有撤销。

## 要做的

- 存在性判定放在 `writeTo` 与 `saveCopyAs` 两个入口，**不要**放进 `ScriptFiles`：`writeAtomically` 的原语是「写到这个路径」，它不该有对话框。
- 三种情况分开：
  1. `target` 就是本标签的绑定文件 → 沿用现有 `confirmOverwrite`（只比 `stamp`，磁盘没变就不问）。
  2. `target` 存在、但不是绑定文件 → 问「覆盖 / 取消」，默认按钮是「取消」。
  3. `target` 不存在 → 不问。
- 「另存为」与「保存副本」共用一个对话框函数，只有第一句措辞不同：「另存为会替换 b.kts」/「副本会替换 b.kts」。
- 若 `target` 等于另一个已打开标签的绑定文件，在同一对话框里追加一句提示：「它也开在另一个标签里，那个标签里的内容不会跟着变」。这句只是告知，不阻塞。
- 取消 → 返回 `false`，调用方按「没保存」处理：`saveDocumentAs` 返回 false、`closeTab` 不关窗、`documentForUntitled` 走「请先保存」那条。

## 测试

- `ScriptFilesTest` 不改（原语语义没变）。
- `KtsIdlePanelTest` 五条，弹窗走现有 modal 接缝，不新造一套：
  - 另存到已存在文件、选取消 → 磁盘内容不变、标签仍绑原文件、仍 dirty
  - 另存到已存在文件、选覆盖 → 磁盘是新内容、标签改绑
  - 另存到不存在文件 → 弹窗次数 0
  - 保存副本到已存在文件、选取消 → 副本内容不变、标签绑定不变
  - 保存到自己的绑定文件且磁盘未变 → 弹窗次数 0
- `--acceptance` 在 S6 保存分支后追加：「另存为到已有文件必须先出现确认」这一步（用 existing dialog seams 自动答「覆盖」）。

## 不做

- 不做「目标只读的预检查」：写失败已有对话框，再问一次只是噪音。
- 不做自动备份 / 改名保留旧文件：那是版本管理的职责，不是编辑器的。
