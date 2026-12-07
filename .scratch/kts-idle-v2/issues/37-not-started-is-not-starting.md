# 37: 未启动的执行进程不该显示「正在启动」

**What to build:** `SessionState` 增加 `NotStarted`，作为 `ProcessSession` 的初始状态；状态栏对它只说「就绪」，不再替一个没有发生的动作报进度。

**Blocked by:** —

**Status:** done

## 现象

启动程序、不打开任何文件：状态栏写「正在启动执行进程…（首次约 4 秒，编译器初始化）」，右端不定进度条一直转，**永远不停**。用户不动手，它就不消失。

根因不是超时，是初始值：`ProcessSession.currentState` 从构造起就是 `Starting`（`ProcessSession.kt:113`），而窗口构造末尾 `showState(session.state)`（`KtsIdlePanel.kt:251`）照实画了出来。ADR-0024 规定启动后不 spawn，只有 `prepare` / 请求才开子进程；不开文件就没有 `prepare`，`setState(Starting)` 不会被调用（状态没变化就不通知），于是没有任何事件来刷新这一行。

## 决策

见 ADR-0039。`NotStarted` = 没有执行进程，也没有人在起它；`Starting` 从此只表示子进程正在起，由 `openChild` 在真的 spawn 前设置。

不用界面侧定时器、不用「界面记一个 spawnRequested 标志」——理由写在 ADR 里。

## 任务

- [ ] `SessionState` 增加 `data object NotStarted`，更新接口注释（`Starting` 不再兼任初始值）。
- [ ] `ProcessSession.currentState` 初值改 `NotStarted`。
- [ ] `KtsIdlePanel.showState`：`NotStarted -> "就绪"`；`busyBar.isVisible` 只看 `Starting` / `Restarting`；`Restarting` 分支按 `is` 匹配（为工单 38 铺路时可与它一起改）。
- [ ] 全量跑一遍，确认没有别处拿 `Starting` 当「尚未开始」。

## 验收

- [ ] `ProcessSessionTest`：新建会话 `state == NotStarted`（不开进程，秒级）。
- [ ] `KtsIdlePanelTest`：`FakeSession` 初始 `NotStarted` → `statusText() == "就绪"`、`busyIndicatorVisible() == false`。
- [ ] `KtsIdlePanelTest`：发 `StateChanged(Starting)` → 状态栏含「4 秒」、进度条可见；再 `Ready` → 「就绪」、进度条隐藏（既有用例，确认未被改坏）。
- [ ] 跑起来看一眼：开窗后状态栏就一行「就绪」，不转圈。

## 不做

- 不在 `NotStarted` 时写「首次运行约 4 秒」的预告：提示要出现在动作开始的那一刻，而不是提前挂在启动画面上（ADR-0039）。
- 不改首次运行的 4 秒本身：那是 ADR-0002/0021 的结构性成本。

## Comments

实现与验收完成（2026-12-07，ADR-0039）。`SessionState` 加了 `NotStarted`，`ProcessSession` 初值改它；状态栏对 `NotStarted` 只说「就绪」，进度条只在 `Starting` / `Restarting` 出现。

落地时的两个确认：

- **`Starting` 仍然会到。** 第一次按 F5 或打开文件预热时，`openChild(initial = true)` 从 `NotStarted` 走进 `Starting`，状态真的变了，`setState` 会通知——以前 `Starting → Starting` 不算变化，所以连事件都没有。工单 27 的「首次约 4 秒 + 进度条」用例原样通过，提示没丢，只是挪到了该出现的时刻。
- **内存实现（`DefaultKtsSession`）仍然直接报 `Ready`。** 它没有子进程可起，冷启动成本为零，`NotStarted` 对它没有意义。
