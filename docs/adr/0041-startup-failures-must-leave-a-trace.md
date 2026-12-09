---
status: accepted
---

# 启动失败必须留痕：日志文件、全局异常处理、启动失败弹窗

双击没反应时，用户手里一条线索都没有。这不是一个 bug，是三个「失败被吞掉的地方」叠在一起。

## 现象与原因

1. **启动器用 `start javaw`**（`distribution/build.gradle.kts`）。`javaw` 不挂控制台，`System.err` 写进虚空；`start` 又立刻返回，批处理连 `%ERRORLEVEL%` 都拿不到。
2. **应用没有 `setDefaultUncaughtExceptionHandler`**。事件线程上的异常由 Swing 交回默认处理器，同样写 stderr——同样被吞。
3. **会话自己也在往 stderr 写**：监听器抛异常（`ProcessSession.notify`）和执行进程的 stderr（`drainChildError`）都只有 `System.err.println` 一条路。

三者叠加的结果：类缺失、端口占用、EDT 异常，用户看到的都是「双击了，没反应」，而支持者拿不到任何可读的东西。IDE 里的调试路径完全正常，因为它有控制台。

## 决定

**日志落在 `~/.kts-idle/logs/app.log`。**

- 位置跟 `instance.lock`、`scratch` 同一个 home（ADR-0034），用户要发日志时知道去哪找；写工作目录会因只读目录或启动目录不确定而失败。
- 2 MB 上限，超了滚成 `app.log.1`，只留一份。日志是给一次失败用的，不是审计。
- **`System.err` 整体 tee 进文件**，而不是给每个调用点加一个 logger。一处重定向就覆盖了核心里已经存在的所有 `System.err` 语句、执行进程 stderr 的转发、以及 Swing 默认的栈打印——这些代码不知道文件存在，也不需要知道。
- 核心里新增 `Log` 出口（默认仍是 stderr），`ProcessSession` 的 `log` 参数可以在测试里换成记录器。窗口启动时把 `System.err` 指向 tee，核心的默认出口自然跟着走。

**全局未捕获异常处理器**：记一条带时间戳的栈，然后仍然打印到 stderr（也就进了日志）。它不弹窗——窗口已经起来之后，一个覆盖在所有东西上的模态框比日志更烦人。

**启动失败弹窗**：`startWindow` 在事件线程上执行，整段包在 `runCatching` 里；失败时弹一个说明 + 日志绝对路径的对话框。弹窗自己失败（例如 look-and-feel 就是坏的那一环）只记日志，不再抛。

**`--console` 逃生口**：批处理把 `--console` 也送进 console 分支，应用忽略这个开关。当 JVM 在打开日志文件之前就死了（参数错误、运行时不完整），这是唯一还能看到话的地方。

## Considered options

- **把 `javaw` 换成 `java`**：排除。双击会带出一个常驻黑窗，这是启动器当初选 `javaw` 的理由；用一个每天都能看到的缺点换一个偶发问题的可诊断性，不划算。
- **只在失败时写日志**：排除。失败点可能在日志系统装好之前（静态初始化、JVM 参数），而且「只在失败时」需要先知道失败在哪——正是现在不知道的事。
- **启动时弹一个「日志在 XXX」的提示**：排除。正常启动时打扰所有人，只为少数失败服务。
- **把日志写进启动包目录**：排除。解压到 `Program Files` 时目录只读；而且同一台机器上多个副本会各写各的，用户还是不知道看哪个。

## Consequences

- 日志里会出现用户路径（`__FILE__`、脚本路径），这是诊断必需；README 说明位置与用途，不承诺脱敏。
- `AppLog.install()` 在 `main` 的第一行调用，`ProcessSession` 的 `log` 默认值才有着落。
- `--selftest` / `--acceptance` 不创建日志文件：它们本来就跑在终端里，stderr 可见，而且 ADR-0034 承诺自检不碰 home。全局处理器在这两种模式下仍会打印到 stderr。
- 日志打开失败时退化为只写 stderr，不阻止启动：不能因为记不下来就不跑。
- 已知不覆盖：JVM 在 `main` 之前退出（例如 `-Xmx` 太小、启动包缺 jar）。那时只有 `--console` 能看到 `Error: Could not find or load main class`。
