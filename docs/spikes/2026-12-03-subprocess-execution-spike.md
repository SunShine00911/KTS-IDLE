# Spike：把执行挪到子进程

**日期**：2026-12-03
**问题**：v2 要不要把 Kotlin 会话放进子进程？（Q3' 的 (c) 分支）
**代码**：`build/spike/`（一次性验证，不属于产品源码，`./gradlew clean` 后即消失）
**结论**：**三项前提全部成立，建议走 (b) 子进程**，但 ADR 必须写死两条约束：启动预热、协议走 socket 而不是 stdio。

## 方法

- `SpikeChild`：一个长活子 JVM，用 `core` 的公开类 `DefaultKtsSession` 持有真实 Kotlin 会话，从 stdin 读 base64 编码的请求，回一行 `RESULT` 帧。
- `SpikeParent`：用**启动包自带的 jlink 运行时**拉起子进程，测量 spawn / 首次编译 / 热态 / 强杀 / 重启。
- `SpikeInProcess`：对照组，同一台机器、同一份 jar，进程内直接跑，量 `reset()`。

编译用的是包内 `javac 21.0.13.1`（`runtime/bin/javac.exe`），即子进程的三项前提里"自举"这一条顺带就验了。

## 实测

在同一台机器上连跑三次取中位，波动 < 3%。

| 指标 | 进程内（现状） | 子进程（spike） |
| --- | --- | --- |
| spawn → 引擎就绪 | 随 app 启动，另计 | **501 ms** |
| 首次编译 + 求值 | **3 828 ms** | **3 881 ms** |
| 热态单次往返 | 46 ms | **47 ms** |
| 显式 Restart / Reset | `reset()` 14 ms + 之后首次编译 296 ms | 502 ms + 3 839 ms = **4.3 s** |
| 硬停一个 `while (true) {}` | **做不到** | **0 ms**，进程终止且无回包 |

### 1. 硬停

发 `while (true) {}`，600 ms 后确认：进程仍活、**没有任何回包**（说明是真的阻塞在求值里，不是编译失败快速返回）。随后 `destroyForcibly()`，`waitFor` 立即返回，0 ms 终止。驱动线程全程没被阻塞。

这条是 spike 存在的理由，通过了。

### 2. 热态延迟

子进程热态 47 ms，进程内 46 ms。**跨进程的协议开销约 1 ms**，"子进程会慢"这个直觉在稳态不成立。

### 3. 自举

子进程用 `distribution/build/bundle/kts-idle/runtime/bin/java.exe` 启动，classpath 只有包内 `lib/*` 加 spike 自己的两个 class，没有任何外部 JDK。通过。

## 对成本模型的修正

我上一轮说"会话启动 4.6 秒"是错的，把它当成了每次重启都要付的固定税。真实结构是：

**3.9 秒是编译器类加载，每个 JVM 只付一次。** 进程内模式今天也在付——用户第一次按 F5 就是 3.8 秒空转。子进程模式可以把这笔钱挪到启动时：`main` 里直接 spawn 子进程并发一句 `1 + 1` 预热，用户读编辑器的那几秒里预热就完成了。之后第一次 F5 是 47 ms，比今天更快。

代价因此只剩两项：
- 应用启动 +0.5 s（spawn）。
- 显式 Restart / 崩溃恢复 4.3 s（进程内只需 0.3 s）。

这两项都可以接受，前提是 UI 要给反馈（见风险 4）。

## 遗留风险（写 ADR 时必须处理）

1. **协议不能走 stdio。** 脚本自己能写文件描述符 1，会直接把帧冲烂。IDLE 用的是 loopback TCP（`pyshell.py:55` `HOST = '127.0.0.1'`；`start_subprocess` 里 `listening_sock` + `accept`）。子进程方案应同样用本地 socket，stdout/stderr 单独走管道。
2. **孤儿子进程。** 父进程被强杀时子进程会留下。需要 Windows Job Object 或 `ProcessHandle.onExit` + shutdown hook 收尸。
3. **值只能过文本。** `ExecutionResult.value` 现在是活对象，跨进程后只剩 `toString()`。对标 IDLE 够用（IDLE 只显示 `repr`），但"变量面板展开对象"这类功能要另设序列化协议。
4. **崩溃恢复是 4.3 s 黑洞。** 必须显示"正在重建会话…"，否则用户会以为卡死。控制台历史要保留，不能跟着清空。
5. **Windows 上 `destroyForcibly` = `TerminateProcess`**，拿不到子进程的真实退出码。需要子进程在正常结束时通过协议回传，而不是读 `exitValue()`。

## 复现

```bash
cd D:/PROJECTS/KTS_IDLE
B=distribution/build/bundle/kts-idle
$B/runtime/bin/javac.exe -encoding UTF-8 -cp "$B/lib/*" -d build/spike/classes \
  build/spike/SpikeChild.java build/spike/SpikeParent.java build/spike/SpikeInProcess.java

$B/runtime/bin/java.exe -cp "build/spike/classes" SpikeParent "$(pwd)/$B" "$(pwd)/build/spike/classes"
$B/runtime/bin/java.exe -cp "$B/lib/*;build/spike/classes" SpikeInProcess
```

（`SpikeParent` 的参数要用相对路径之外的绝对路径时注意：包内 `javac.exe` 不认 `/d/...` 形式，编译时给相对路径。）
