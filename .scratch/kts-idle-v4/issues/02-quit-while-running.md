# 02: 脚本还在跑时关窗要先问

**What to build:** 执行进程还在跑（`isBusy`）时关窗或按「退出」，先问一次「脚本还在运行，退出会终止它并丢弃会话里的变量」；取消则窗口不动。

**Status:** done（2026-12-10）

## Comments

**没有在确认之后另写一次杀进程。** 关窗 `dispose()` 之后 JVM 结束，`Main` 里那条 `kts-session-close` 钩子已经在关会话（ADR-0023）。再调一次 `session.close()` 只是把同一条路径写第二遍，早晚不一致。

**顺序写进代码而不是只写进工单。** `confirmQuit()` 先问运行、再问脏标签；理由记在它的注释里：脏标签可以一个个取消，被杀掉的脚本不能。

**`waitingForInput` 从 `private` 变成 `internal`**，只为了让测试能证明「等输入」与「正在跑」的措辞确实分开了。它本来就是控制器的回调，没有新的调用者。

## 现象

- `IdleFrame.kt:34-39` 的 `windowClosing` 只有 `panel.confirmCloseAll()`，它 `KtsIdlePanel.kt:496-512` 只遍历脏标签。跑着的脚本不是「脏标签」。
- `dispose()` 之后没有别的窗口，AWT 自动收尾 → `Main.kt:126` 注册的 `kts-session-close` 钩子无条件 `session.close()`。执行进程被 kill，没有机会说一句「等等」。
- 菜单「退出」走 `KtsIdlePanel.kt:1888` 的 `requestCloseThroughWindow()`，也是同一条路，所以两条入口都得管。

后果：跑了十分钟的脚本、或者正卡在 `readLine()` 等输入时按 Ctrl+Q，进程直接消失。控制台文字还在，但会话、变量、正在等的那行输入全没了，而且用户没有做过「我知道我要丢掉它」的决定。

## 决策（Q2，2026-12-10）

**一个阻塞式确认框**：「脚本还在运行 / 脚本正在等输入」+「退出会终止它，脚本里的变量与未完成的输入全部丢弃」+「退出并终止 / 取消」，默认焦点「取消」。

- 只有一个模态框，不做「运行中」「等输入」两连问；措辞按 `awaitingInput` 换一句（区分成本为零，收益是用户知道脚本不是跑飞了，而是在等他回答）。
- 不提供「等它跑完」第三选：那等于取消，多一个按钮只是让对话框看起来有退路。
- 「退出」菜单与窗口 × 共用同一条路径：`requestCloseThroughWindow()` 已经会派发 `WINDOW_CLOSING`，不需要第二个入口。

## 实现要点（范围定下后）

- 判定放 `KtsIdlePanel`（它知道 `isBusy` 与 `awaitingInput`），`IdleFrame` 只负责在 `windowClosing` 里照旧调一次、按返回值决定 `dispose`。
- 顺序：先问运行，再问脏标签；或反过来？——**先问运行**：它是「马上要发生、且不可逆」的那一个，脏标签还可以取消保存对话框。反过来会让用户先做一串保存决定，最后才被告知脚本其实一直在跑。
- 确认退出后走现有 Stop 路径（`controller.stop()` 或 `session.close()`），不要新写一条杀进程的代码——两套杀法早晚不一致。
- 取消必须零副作用：窗口不 dispose、脚本继续跑、焦点回到编辑器。

## 测试

- `KtsIdlePanelTest`：`FakeSession` 置 busy → `confirmCloseAll` 之前的运行确认返回「取消」→ 窗口未 dispose、`session.close` 调用次数 0。
- 同一场景选「退出」→ `session.close` 调用一次、随后才走到脏标签流程。
- 不 busy 时：零弹窗，与现状一致（防止把这条变成每次关窗都弹）。

## 不做

- 不做「关窗时等脚本自然跑完再退出」：会让关窗变成一个可能永远不返回的动作，比杀掉更糟。
- 不改 Stop 语义（ADR-0023）：确认退出就是 Stop，变量照样丢，文案必须写明。
