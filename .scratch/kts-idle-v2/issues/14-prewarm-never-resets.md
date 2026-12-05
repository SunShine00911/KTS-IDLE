# 14: 预热不重置会话

**What to build:** `prepare` 只填空闲会话，永不退役正在服务的执行进程（ADR-0026）。打开文件、保存文件都不再丢变量；上下文切换只由 Run 请求触发。

**Blocked by:** —（07、08 已交付）

**Status:** done

## 为什么单独一单

ADR-0024 要求「文档绑定磁盘之后（打开文件、或首次保存）就预热」，实现把预热送进 `ensureChild(requested)`——于是「预热」和「切上下文」走了同一条代码路径。三条触发都不在用户的运行意图里：

1. Ctrl+S 保存 → `KtsIdlePanel.writeTo` 调 `controller.prepare(path)`，接口默认 `args = emptyList()` → 上下文 `(path, [])` 与 `(path, [a,b])` 不符 → `retireChild` + 重建，变量全丢。
2. 「改完代码 → Run with Arguments」→ `documentForRun()` 先保存（触发第 1 条，用空 args 重建一次），随后 Run 用真 args 再重建一次。**每次热运行白付两次冷启动。**
3. Ctrl+O 打开 B → `loadScript` 无条件预热 → 把 A 的会话搬走，即使 B 一次都没跑。这与 ADR-0025「标签切换不触发 Reset」的意图相冲突。

## 任务

- [x] `ProcessSession.prepare`：`child` 活着直接返回；没有活进程但 `currentContext` 绑在别的文档时也返回；否则 `ensureChild(requested)`。
- [x] `KtsSession.prepare` / `SessionController.prepare` 的注释改成「只填空闲会话」，说明 `args` 只在会话为空时决定初始上下文。
- [x] `KtsIdlePanel.loadScript` / `writeTo` 的注释同步（行为不变）。
- [x] 不要为了这条给面板传 `args`：ADR-0026 已判定面板不需要知道当前 args。

## 验收

- [x] `SessionContract` 新增一条：以 `args` 跑出变量 → `prepare(另一份文档, [])` → 变量仍在，且期间没有任何含「重置」的 Notice。两个实现各跑一遍。
- [x] `ProcessSessionLifecycleTest`：预热另一份文档后 `childPid` 不变（证明没有重建，而不只是变量还在）。
- [x] 既有用例全绿：`contract - different arguments reset the session`、`contract - a different document resets the session` 必须仍然通过——本单只改预热，不改 Run 的上下文比对。

## Comments

**红测试确实是红的。** 先在 `SessionContract` 加那条契约，`ProcessSessionTest` 立刻失败在断言上（变量没了）；`InProcessSessionTest` 一直是绿的——`DefaultKtsSession.prepare` 是空实现，这正好说明这条契约描述的是会话语义，不是进程边界。

**判据用两条而不是一条。** 「变量还在」不足以证明没重建：`evaluate` 走的仍是同一个活进程，只要它没被杀就绿了。所以 `ProcessSessionLifecycleTest` 另外断言 `childPid` 前后相同——预热不许换进程，这才是本单真正的断言。

**`canPrewarm` 在锁内外各判一次。** 外层是为了不排队（预热跑在后台线程，排一次 4 秒的重建没有意义），锁内是为了正确：`stop()` 把 `child` 置空、`recover()` 重新 spawn，这两个窗口里外层的判断已经过期。

**死进程留下的绑定也算「有归属」。** 第一版只判「有没有活进程」，于是 Stop 之后、`recover()` 之前的一次 `prepare(B)` 会把 `currentContext` 从 A 挪到 B——变量本来就没了，但恢复出来的进程会绑到 B，用户下一次在 A 上 Run 又要重建一次。加上 `currentContext` 的判断之后这条路径也安静了。

**顺带消掉的代价没人要求，但它是同一处缺陷的另一半**：「改完代码 → Run with Arguments」原本每次两次重建（保存用空 args 预热一次，Run 用真 args 再建一次）。修完之后是零次，因为保存不再搬上下文，Run 的上下文又刚好相符。

测试：`SessionContract` 1 条 × 2 实现、`ProcessSessionLifecycleTest` 1 条；全仓 340 条，0 失败，1 跳过。
