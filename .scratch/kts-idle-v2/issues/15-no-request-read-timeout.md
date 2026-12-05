# 15: 请求不设读超时，I/O 失败必杀子进程

**What to build:** 移除 5 分钟读超时（ADR-0027）；`IOException` 且子进程仍活着时，先 kill 再按崩溃恢复，避免旧进程与新进程并存。

**Blocked by:** —

**Status:** done

## 为什么单独一单

`requestTimeoutMs = 300_000` 被设成 `connection.soTimeout`。脚本跑超过 5 分钟，读超时抛 `SocketTimeoutException`（`IOException`）→ `onExchangeFailure` 的 `failure is IOException` 分支 → `onChildExit` 只置空不 kill → `recover()` 再 spawn。

后果三条：

1. 旧进程还在跑（死循环会一直烧核），新进程又起来——泄漏。
2. 父进程存活期间 Job Object 不会收拾它（那是父进程被强杀时的兜底）。
3. 报错文案是假的：`exitCodeOf` 对活着的进程 `waitFor(2s)` 超时后 `exitValue()` 抛异常，得到 `-1`，控制台说「执行进程已退出（code -1）」。

## 任务

- [x] 删除 `connection.soTimeout = requestTimeoutMs`；`requestTimeoutMs` 保留为测试 seam，默认 `0` 表示不设，只在注释里说明用途。
- [x] `onExchangeFailure`：先判 `isAlive`。`IOException` 且活着 → kill → 按崩溃恢复，文案「通信中断，已终止该进程」；已死 → 沿用「已退出（code N）」。
- [x] `onChildExit` 支持自定义提示，避免主动杀掉的进程被报成「退出（code 1）」。
- [x] 不要改 `startupTimeoutMs`：握手阶段的 `accept()` 仍要有上限，那是「起不来」而不是「跑得慢」。

## 验收

- [x] `ProcessSessionLifecycleTest` 新增：`ProcessSession(requestTimeoutMs = 1_500)` 跑 `Thread.sleep(5_000)` → 抛异常后，**旧 pid 已不在**，且状态回到 `Ready`。
- [x] 既有用例全绿：`stop unblocks an endless script`、`a crashed child is replaced without any user action`（后者仍要求提示里出现 `code 1`）。

## Comments

**第一次「绿」是假的，它证明的是启动被拖慢了。** 直接把 `requestTimeoutMs = 1_500` 加上去，红测试失败在 `start()`：`执行进程预热失败：Read timed out`——`soTimeout` 对**握手的预热**同样生效，而冷编译要 3.8 秒。也就是说这个 seam 原来的位置（`connect()` 末尾）把「请求的耐心」施加到了「启动」上，这在生产里也一样：`startupTimeoutMs` 是 60 s，`requestTimeoutMs` 是 300 s，恰好没暴露；一旦有人把请求预算调小，启动会先炸。

所以超时被拆成两段：握手与预热用 `startupTimeoutMs`（起不来就是起不来），预热成功后才把连接的 `soTimeout` 设成 `requestTimeoutMs`（默认 0 = 不设）。这正好也是 ADR-0027 的语义——请求的持续时间由用户和 Stop 决定，不由计时器决定。

**「必杀」的断言要落在 pid 上，不是异常类型上。** 修复前的代码同样抛 `SessionCrashedException`，所以 `assertThrows` 是绿的；真正红的是 `awaitDead(pid)`。这也说明为什么这条 bug 能活到审查：从调用方看，一切都「正常失败」了。

**`onChildExit` 加了一个 `message` 参数而不是新写一条路径。** 主动杀掉与自然退出的差异只有措辞，其余（置空、通知、恢复）完全一样；复制一份会在下一次改动时漏掉一边。

测试：`ProcessSessionLifecycleTest` 10 条全绿（原 8 + 预热 1 + 本单 1）。
