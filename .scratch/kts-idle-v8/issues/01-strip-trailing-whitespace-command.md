# 01: 格式 → 去除行尾空白（含文件尾多余空行）

**Status:** ready-for-agent（2026-12-12）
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
- `PanelMenuTest`：菜单项存在、触发后文本正确、一次 Ctrl+Z 全量回退、干净文档不置脏。
- `MenuBarTest`：菜单项在「格式」下、无加速键。
