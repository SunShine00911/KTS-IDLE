# 01: 格式 → 去除行尾空白（含文件尾多余空行）

**Status:** done（2026-12-12，`LineEditsTest` +5、`PanelViewTest` +3、`MenuBarTest` +1；`:app:fastTest` 714 例、`:core:fastTest` 132 例、detekt 零报告、`./gradlew build` 绿 1m31s）
**来源:** 台账复核第 1 条；IDLE `format.py:392-419` 的 `Rstrip`
**Blocked by:** 无

## 要什么

加一个菜单命令（格式 → 去除行尾空白），行为与 IDLE 的 `Rstrip.do_rstrip` 一致：

1. **逐行去尾**：每行去掉末尾的空格与 tab；行内不动。
2. **收尾空行**：若文档以换行结尾（IDLE 的判据是 `text.get('end-2c') == '\n'`），把文件尾连续的换行折叠到只剩一个；只由换行组成的文档会被清空（IDLE 的注释明确说这是 patchcheck.py 的行为，照做）。不以换行结尾的文档不碰尾部。
3. **一次撤销**：整篇修改是一个 undo 单元（IDLE 用 `undo_block_start/stop`；我们用 `applyTextEdit` 的既有路径）。
4. **没有变化就不动文档**：干净文档上执行命令不能把「已修改」标记点亮——IDLE 的注释也专门处理了这点。

不设快捷键：IDLE 也没给 `rstrip` 绑键（`config-keys.def` 里没有），菜单项即可。

## 不做

- 不做 Shell 分支：IDLE 的 `not hasattr(self.editwin, 'interp')` 是排除 Shell；我们的控制台只读（ADR-0019），没有这个入口。
- 不改保存时的去尾策略：那是另一条能力，台账里已单独判 `已超`，两者并存。

## 用例

- `LineEditsTest`：每行去尾、保留行内空白、无尾随换行的文档尾部不动、纯换行文档清空、干净文本原样返回（同引用，便于调用方判「没变」）。
- `PanelViewTest`：菜单项触发后文本正确、一次 Ctrl+Z 全量回退、干净文档不置脏。
- `MenuBarTest`：菜单项在「格式」下、无加速键。

## Comments

- **面板用例落在 `PanelViewTest`，不是本单预写的 `PanelMenuTest`。** 格式菜单里碰文档的三个命令（注释、缩进、反缩进）的既有面板用例都在 `PanelViewTest` 的「editing the selection」节，本单的「the whole document」接在它后面。`PanelMenuTest` 的类注释写明它管「不碰文档的菜单」（帮助、关于、上下文查词、打印），把改文本的命令放进去会破坏这个分界。又一张预排表与结果不符，按结果落。
- **IDLE 的 `Rstrip` 是实测确认的，不是照注释推的。** 用 3.15.2 的 Tk 跑 `do_rstrip` 的等价逻辑，得到：`"a\n\n\n"` → `"a\n"`、`"\n\n\n"` → `""`、`"a"` 不变、`"a\n \n\t\n"` → `"a\n"`（先逐行去尾再折叠）。`LineEdits.rstrip` 逐条对齐。
- **两条面板用例写时即绿，是护栏而非驱动。** 「一次撤销」由 `applyTextEdit` → `replaceWholeText` 的单个 `WholeTextEdit` 保证；「干净文档不置脏」由 `applyTextEdit` 的 `if (newText == text()) return false` 保证。它们在实现到位后写成，防的是将来把整篇替换拆成逐行编辑。`MenuBarTest` 那条同理（菜单项先加后写）。真正先红的四片是：编译失败（命令不存在）→ 命令生效、`rstrip` 三片（折叠 / 清空 / 同引用）。
- **命名分工**：`ScriptEditor.trimTrailingWhitespace` 仍是保存策略（只去行尾），`ScriptEditor.rstripDocument` 是命令（含文件尾）。两者不互相调用，避免哪天一改保存路径就悄悄改了命令的行为。
- **`LineEdits.rstrip` 的短路放在最外层**：任何「算完等于原文」的情况都返回入参本身，不以「是否以换行结尾」分叉，这样不带结尾换行的干净文件也是同引用。
- **Spec 轴与真实 `do_rstrip` 随机对拍 70 例零差异**（含 `"a"`、`"\n"`、`"a\n   "`、`"a  "`）。唯一差异是裸 `\r`：IDLE 的 `str.rstrip()` 会去，我们只去空格与 tab——按本单第 1 条「去掉末尾的空格与 tab」执行，且 `ScriptFiles` 加载时已归一化 `\r\n`，无实害。
- **评审后改的四处**：① `LineEdits` 的类注释原说「whole-line operations on the selection」，已改为「改写行的文本规则」，因为本单是整篇命令；② `rstrip` 的 KDoc 补上折叠、`\r` 的边界与「同引用」契约；③ `ScriptEditor` 的 KDoc 原说两者「不互相调用」，而纯函数层 `rstrip` 确实复用 `trimTrailingWhitespace` 的逐行规则，已改成「两个入口互不调用、逐行规则在 `LineEdits` 里共用」；④ 两条测试名改准（`keeps its tail` → `keeps its trailing blank lines`；`cleans the tab in front` → `cleans the document in front`），并在第一例补了「行内空白保留」的断言——原先只有内部空行间接覆盖。
- **留给用户的观察（未改）**：格式菜单里「去除行尾空白」（命令）与分隔线下的「保存时去除行尾空白」（勾选）只差两字，容易误点。勾选文案与设置对话框共用，改字要两处同时改并动 `SettingsFormTest` 的断言，属取舍，不擅自改。
- **`GLOSSARY.md` 补了一条术语**「去除行尾空白（Rstrip）」，写明命令与保存策略两个入口及 `rstrip*` / `trim*` 的命名分工——此前这个概念在表里没有，正是评审指出的语言缺口。
