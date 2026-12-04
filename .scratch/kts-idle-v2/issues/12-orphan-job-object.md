# 12: 孤儿执行进程的父子绑定（Windows Job Object）

**What to build:** 父进程被**强杀**（任务管理器、`taskkill /F`、断电以外的崩溃）时，执行进程不再残留。当前两道防线只能覆盖正常退出与 socket 关闭，覆盖不到强杀。

**Blocked by:** —（02 已完成，本单是其遗留的取舍）

**Status:** ready-for-human

## 为什么单独一单

02 已经做了两道防线，覆盖了绝大多数情况：

1. 父进程正常退出 → `Runtime.addShutdownHook` 里 `close()` → 关 socket + `destroyForcibly`。
2. 父进程被强杀 → 子进程读到 socket EOF → `HostMain.serve` 拿到 `null` → `exitProcess(0)`。

第 2 条是兜底，但它有个前提：**子进程得活着并阻塞在读 socket 上**。如果用户此时正跑一个 `while (true) {}`，子进程根本读不到 EOF，会一直转下去——这正是 02 的 `stop()` 存在的场景，却也是唯一漏掉的场景。任务管理器强杀一个正在跑死循环的 GUI，就会留下一个吃满一个核的 `java.exe`。

Windows 上唯一可靠的做法是把子进程放进 Job Object，并设 `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`：父进程句柄一关（哪怕被强杀），内核替你杀光 Job 里的进程。

## 任务

- [ ] 引入 Job Object 绑定，**仅 Windows**；启动子进程时 `AssignProcessToJobObject`，`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` 必须设置。
- [ ] 拿句柄的方式：JNA（新增依赖，约 1.5 MB）或手写 JNI（无依赖，需要为 x64 编一份 dll 或改用 `java.lang.foreign`）。二者都要在启动包里加上对应产物，并且不能破坏「解压即用、PATH 里没有 java 也能跑」这条验收。
- [ ] 非 Windows 保持现状（POSIX 上可用 `PDEATHSIG` 或进程组，但 macOS 没有等价机制），在代码注释里写明这是有意的平台差异。
- [ ] 失败必须是软失败：拿不到 Job Object（权限、老系统、非 Windows）时退回现有两道防线，且不影响启动。

## 验收

- [ ] 启动 GUI，编辑器里跑 `while (true) {}`，用任务管理器强杀父进程；5 秒内 `Get-CimInstance Win32_Process -Filter "Name='java.exe'"` 里不再有带 `--port` 的 `HostMainKt` 进程。
- [ ] 同一场景下（改回不带 Job Object 的构建）能复现孤儿进程——否则这条验收不成立，说明测的不是 Job Object 而是别的机制。
- [ ] 启动包仍能在净化环境（PATH 无 java）跑通 `--selftest` 与 `--acceptance`。
- [ ] Job Object 相关的 native 产物缺失时，启动不报错，只是失去强杀保护（打印一行 stderr 说明）。

## Notes

- 优先级判断：这一条影响的是「用户强杀进程」这一小概率路径，代价是一个 native 依赖。若无强需求，可以长期挂在 `ready-for-human` 而不是实现它——但**必须留在这张表里**，否则会有人以为孤儿问题已经彻底解决。
- 若最终决定不做，把本单改 `wontfix` 并在 02 的注释里写明「强杀场景已知会留孤儿」，不要默默删掉。
