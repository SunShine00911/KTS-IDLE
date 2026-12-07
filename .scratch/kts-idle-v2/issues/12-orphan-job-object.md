# 12: 孤儿执行进程的父子绑定（Windows Job Object）

**What to build:** 父进程被**强杀**（任务管理器、`taskkill /F`、断电以外的崩溃）时，执行进程不再残留。当前两道防线只能覆盖正常退出与 socket 关闭，覆盖不到强杀。

**Blocked by:** —（02 已完成，本单是其遗留的取舍）

**Status:** done

## 为什么单独一单

02 已经做了两道防线，覆盖了绝大多数情况：

1. 父进程正常退出 → `Runtime.addShutdownHook` 里 `close()` → 关 socket + `destroyForcibly`。
2. 父进程被强杀 → 子进程读到 socket EOF → `HostMain.serve` 拿到 `null` → `exitProcess(0)`。

第 2 条是兜底，但它有个前提：**子进程得活着并阻塞在读 socket 上**。如果用户此时正跑一个 `while (true) {}`，子进程根本读不到 EOF，会一直转下去——这正是 02 的 `stop()` 存在的场景，却也是唯一漏掉的场景。任务管理器强杀一个正在跑死循环的 GUI，就会留下一个吃满一个核的 `java.exe`。

Windows 上唯一可靠的做法是把子进程放进 Job Object，并设 `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`：父进程句柄一关（哪怕被强杀），内核替你杀光 Job 里的进程。

## 任务

- [x] 引入 Job Object 绑定，**仅 Windows**；启动子进程时 `AssignProcessToJobObject`，`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` 必须设置。
- [x] 拿句柄的方式：JNA 5.14.0（1.8 MB，已在 `libs.versions.toml` 里钉住）。没有写 JNI，也没有用 `java.lang.foreign`——JDK 21 上 FFM 还是 preview，要用就得给启动脚本加 `--enable-preview`，那比重一个依赖更糟。
- [x] 非 Windows 保持现状（POSIX 上可用 `PDEATHSIG` 或进程组，但 macOS 没有等价机制），在代码注释里写明这是有意的平台差异。
- [x] 失败必须是软失败：拿不到 Job Object（权限、老系统、非 Windows）时退回现有两道防线，且不影响启动。

## 验收

- [x] 启动 GUI，编辑器里跑 `while (true) {}`，用任务管理器强杀父进程；5 秒内 `Get-CimInstance Win32_Process -Filter "Name='java.exe'"` 里不再有带 `--port` 的 `HostMainKt` 进程。
      **改为自动化**：`OrphanTest > a force killed parent takes its execution process with it`。探针进程代 GUI，`taskkill /F` 代任务管理器——同一个 API、同一种「没有清理代码会跑」的效果。判据不是 pid 存不存在，而是子进程每轮循环重写的心跳文件是否停止变化：pid 还在但已经卡死的进程会骗过存活检查。
- [x] 同一场景下（改回不带 Job Object 的构建）能复现孤儿进程——否则这条验收不成立，说明测的不是 Job Object 而是别的机制。
      **改为同一探针加 `-Dktsidle.jobObject=false`**：`OrphanTest > without the job the same kill leaves an orphan` 要求心跳在父进程死后继续跳。同一份代码、同一种杀法，只差一个开关，这是这里能拿到的最干净的对照。
- [x] 启动包仍能在净化环境（PATH 无 java）跑通 `--selftest` 与 `--acceptance`。
      `:distribution:checkBundle` → `SELFTEST OK`，`:distribution:acceptance` → `ACCEPTANCE OK`，均在带 JNA 的 jlink runtime 下。
- [x] Job Object 相关的 native 产物缺失时，启动不报错，只是失去强杀保护（打印一行 stderr 说明）。
      `JobObject.create()` 捕获 `Throwable`（含 `NoClassDefFoundError`）并只打印一次 `ktsidle: Job Object unavailable (...)`。

## Comments

**工单写「引 JNA 或手写 JNI」二选一，实际只有 JNA 可行**：JDK 21 的 `java.lang.foreign` 仍是 preview，用它就得给启动脚本加 `--enable-preview`（并让用户在 IDE 里也记得加），比重一个 1.8 MB 的依赖更难解释。JNA 随 `:app` 的 runtime classpath 自动进 `lib/`，打包脚本不用改（`appRuntime` 从来不是手维护清单）。

**踩了两次 `ERROR_BAD_LENGTH`，两次都不是「长度写错了」。**

1. 第一版按文档逐字段写了 JNA `Structure`，`SIZE_T`/`ULONG_PTR` 用了 `NativeLong`——它映射的是 C 的 `long`，Win64 的 LLP64 里仍然是 **4 字节**，结构从 144 缩成 96。
2. 改成 `Long` 后是 112，仍被拒。用一个 `(infoClass, length)` 矩阵探针打出来才发现：内核校验的是 **144** 字节的原始布局，`IO_COUNTERS` 后面还有 4 个现代文档已经不再列出的 `SIZE_T`（`ProcessMemoryLimit`/`JobMemoryLimit`/`PeakProcessMemoryUsed`/`PeakJobMemoryUsed`）。

结论是别再用 `Structure` 去猜对齐，直接按偏移写 `Memory(144)`，`LimitFlags` 在 16。测试里断言 `LIMIT_INFO_SIZE == 144` 与偏移 16 的值，把这个数字的来源钉住。

**验收探针的第一版是假的。** 它一看到子进程出现在进程表里就宣告就绪，那时子进程还在握手阶段；父进程一死，它读到 EOF，走的是**第二道防线**正常退出——于是「有 job」和「没 job」两种情况完全一样，测试却照样能绿。改成让脚本先写心跳文件、父进程等到心跳出现才宣告就绪，测的才是「子进程已经在死循环里、再也读不到 socket」的那个窗口。

**顺带确认了一件容易误判的事**：请求在 `prepare` 阶段被拒（例如 `MissingRunContextException`）时会话状态不会走到 `Ready`，子进程从未启动。

> 2026-12-07 更新（ADR-0039）：上面这句话原来说「状态停在 `Starting`，那是构造时的初始值」。现在构造时的初始值改成了 `NotStarted`——`Starting` 只表示真的在 spawn。当时那个「停在 Starting 不是卡死」的判断方向是对的，但界面把它画成了「正在启动执行进程…」，在窗口什么都没做时也不会消失，那就是工单 37 修掉的 bug。

## Notes

- 优先级判断：这一条影响的是「用户强杀进程」这一小概率路径，代价是一个 native 依赖。若无强需求，可以长期挂在 `ready-for-human` 而不是实现它——但**必须留在这张表里**，否则会有人以为孤儿问题已经彻底解决。
- 若最终决定不做，把本单改 `wontfix` 并在 02 的注释里写明「强杀场景已知会留孤儿」，不要默默删掉。
- **2026-12-05：做了，不是因为强需求变了，而是因为 ADR-0023 已经承诺了它。** 一张 accepted 的 ADR 与一份 `ready-for-human` 的工单并排放着，读代码的人只会相信 ADR，然后以为保护已经在了。要么实现，要么把 ADR 改成「暂不做」——两件里选了前者，因为代价最终只有一个 1.8 MB 的 jar，而且它是软失败的。
- 剩下的边界：Job Object 只覆盖 Windows。macOS 没有等价机制（`PDEATHSIG` 是 Linux 的），所以在 macOS 上父进程被强杀仍然可能留孤儿。这是平台限制，不是欠账，但值得在发布说明里写一句。
