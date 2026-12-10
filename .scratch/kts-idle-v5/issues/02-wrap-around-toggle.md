# 02: 环绕没有开关，永远绕回文件另一头

**What to build:** 查找条加 `环绕` 勾选（默认勾上，与 IDLE 一致）；关掉后到文件尾/头就停，不再绕回。

**Status:** done（2026-12-10）

**结果：** `Search.Options.wrap`（默认 `true`）+ `nextIndex(..., wrap)` / `indexAfter(..., wrap)` 在关掉时返回 `-1`；`FindBar` 第三个勾选 `环绕`（默认选中，`wrapBox`），取消会走 `onQueryChanged` 重算；面板 `findNext` 拿到 `-1` 时不移动、写「已到文件尾／文件开头，未环绕」，计数位保持 `3/3`。

`-1` 的两义按 Q1 前的约定分开：`nextIndex` 只在「当前索引无效」时把 `-1` 当输入（返回起始项），只在「关环绕且到端点」时把 `-1` 当输出——面板那侧先判空匹配表，再判返回值，两义不相遇。

用例：`SearchTest` 3 条（两端停住、中途照走、默认仍环绕）、`FindBarTest` 1 条（默认选中 + 取消后 `options().wrap`）、`KtsIdlePanelTest` 1 条（三处匹配、末处按 F3 不动且状态栏出提示）。

**遗留：** 反向首次按下仍落到 `findMatches.lastIndex`（不看光标），由 03 接手；03 的 `indexBefore` 也要带 `wrap`。

## 现象

IDLE 的环绕是一个勾选，默认开：

- `searchengine.py:32`：`self.wrapvar = BooleanVar(root, True)`——默认 `True`
- `searchbase.py:178-179`：`needwrapbutton` 为真时把 `Wrap around` 加进选项列表
- `searchengine.py:140-158`：`search_forward(text, prog, line, col, wrap, ok)`，`wrap` 一路传到 `ok` 分支

我们是常量：`Search.nextIndex`（`Search.kt:36-42`）用取模实现循环，没有「不环绕」的分支。

```
return if (forward) (index + 1) % matches.size else (index - 1 + matches.size) % matches.size
```

后果：想确认「文件里就这一处吗」时，按 F3 会若无其事地绕回第一处，用户以为还有第二处。IDLE 关掉环绕后会停住——这是唯一能靠按键确认「到头了」的方式（我们的 `计数 3/3` 能看出来，但要盯着看）。

## 要做的

- `Search.Options` 加 `wrap: Boolean = true`。
- `Search.nextIndex(matches, index, forward, wrap)`：`wrap=false` 且已到端点时返回 `-1`（与「还没有当前匹配」区分开——`-1` 目前兼两义，改成 `-1` 表示「没有下一个」时需要调用方先判断 `index in indices`，这点在实现时定清楚，别让 `-1` 同时表示两种情况）。
- `FindBar` 加 `JCheckBox("环绕")`，默认选中；`options()` 带上。
- 越界时给出可见反馈：计数位显示 `3/3` 不变 + 状态栏一句「已到文件尾，未环绕」。不要弹对话框。

## 测试

- `SearchTest`：
  - `wrap=false` 正向走到最后一个后再 `nextIndex` → `-1`
  - `wrap=false` 反向走到第一个后再 `nextIndex` → `-1`
  - `wrap=true` 时行为与今天完全一致（回归）
- `FindBarTest`：勾选框默认选中；取消后 `options().wrap == false`
- `KtsIdlePanelTest`：三处匹配、光标在最后一处，关环绕后按 F3 → 光标不动、状态栏出现提示

## 不做

- 不做「环绕时的提示音」（IDLE 用 `bell()`，我们用状态栏文案，音频开关是另一件事）。
- 不改 `F3` / `Shift+F3` 的键位。
