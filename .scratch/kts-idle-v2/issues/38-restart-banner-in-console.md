# 38: 重启在控制台留一条带时间的横幅

**What to build:** 每次执行进程被替换（Stop / Restart / 崩溃恢复 / 上下文切换），控制台写一条 `—— 重启 demo.kts  14:03:22 · 变量已清空 ——`，作为「这条线之前的会话已经没了」的边界。

**Blocked by:** —

**Status:** done

## 现象

重启会丢全部变量（GLOSSARY「停止」「重启」两条都强调过）。控制台里有原因通知（「已停止并重置会话，变量已清空」/「执行进程已退出（code 1），会话已重置」/「运行上下文已改变，会话已重置」），但没有任何**边界**：

- 事后翻记录，看不出哪一行属于旧会话、哪一行属于新会话；
- 看不出分界发生在几点（运行块有 `HH:mm:ss`，重启没有）；
- 看不出丢的是哪个文档的会话。

IDLE 每次重启写 `====== RESTART: demo.kts ======`（`pyshell.py:405-415`）。

## 决策

见 ADR-0039。横幅由 `SessionController` 在收到 `StateChanged(Restarting)` 时写一次；名字来自 `ProcessSession` 通过事件携带的 `discarded`（被丢弃的上下文名），因为 UI 侧在 `stop()` 之前已经把自己的会话标签清空了（`KtsIdlePanel.kt:1008-1011`）。

## 任务

- [ ] `RunBlocks.restart(name: String?, at: LocalTime)`：`—— 重启 <name>  HH:mm:ss · 变量已清空 ——\n`；`name == null` 时省掉名字段。前缀不能落进 `RunBlocks.BLOCK_START`。
- [ ] `SessionEvent.StateChanged` 增加 `discarded: String? = null`（默认值，既有构造点不用改）。
- [ ] `ProcessSession.setState` 带 `discarded` 参数；`replace()` 与 `openChild(initial = false)` 传入 `currentContext?.displayName`。
- [ ] `SessionController` 的监听器：`StateChanged` 且状态是 `Restarting` → `console.appendNotice(RunBlocks.restart(discarded))`。
- [ ] 保留既有原因通知（工单 02 要求 Stop 写明变量已清空，工单 06 靠它给被作废的运行收尾）。

## 验收

- [ ] `RunBlocksTest`：有名字 / 无名字两种横幅的精确文本。
- [ ] `SessionControllerTest`：`emit(StateChanged(Restarting, "demo.kts"))` → 控制台出现含「重启 demo.kts」与时间的一行；`stop()` 仍然先写「已停止并重置会话」。
- [ ] `ProcessSessionLifecycleTest`：Stop 之后收到的 `Restarting` 事件的 `discarded` 等于脚本名。
- [ ] 手工：跑一次脚本、`Ctrl+Shift+F5`，控制台出现「已停止…」+ 横幅两行，横幅在上，之后的新输出在横幅下面。

## 不做

- 不做 IDLE 的「View Last Restart」（跳回上一次重启位置）：控制台本身就在，跳转没有目标。
- 不给横幅加颜色或图标：它与运行头/结尾行同族，靠形状识别，不靠颜色抢注意力。

## Comments

实现与验收完成（2026-12-07，ADR-0039）。

- 横幅由 `SessionController` 的监听器写，不由 `stop()` / `restart()` 各写一次：Stop、Restart、崩溃恢复、上下文切换在核心里都收敛到 `StateChanged(Restarting)`，一条路径全覆盖，将来多一条重启路径也不会漏。
- 文档名走 `StateChanged.discarded`（默认 `null`，既有构造点不用改）。这是被落地时的顺序问题逼出来的：`stopRun()` 先 `forgetSession()` 再 `controller.stop()`（`KtsIdlePanel.kt:1008`），UI 侧的会话名在横幅要写时已经清空，只有 `ProcessSession.currentContext` 知道。
- 三个 `setState(Restarting)` 点（`replace()`、`openChild(initial = false)`、`onChildExit`）传的是同一个值，`setState` 只在状态变化时通知，因此一次重启只出一条横幅——`ProcessSessionLifecycleTest` 里那条 `assertEquals(listOf("lifecycle.kts"), discarded)` 守的就是「一条」。
- 横幅前缀「重启」不匹配 `RunBlocks.BLOCK_START`，不会被控制台当成空的运行块裁掉，`RunBlocksTest` 有一条专门守这件事。
