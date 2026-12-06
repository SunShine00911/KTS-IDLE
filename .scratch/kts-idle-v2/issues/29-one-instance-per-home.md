# 29: 一个 home 只允许一个实例，第二个启动把请求交给它

**What to build:** `~/.kts-idle` 上的一把文件锁；持有它的进程是实例，第二个启动把 `RAISE` / `OPEN <path>` 交给它，然后退出。

**Blocked by:** —

**Status:** done

## 为什么单独一单

ADR-0033 的 Consequences 最后一句承认了它：单窗口的承诺只管到一个 JVM 内部。再点一次启动器就是第二个进程，两个窗口共用 `~/.kts-idle/temp.kts`，一方按 F5 就把另一方的脚本文本换掉，`__FILE__` 从此指向别人的代码；同一个文件还可能被两个窗口各存一次，后写覆盖前写。ADR-0015 的「单窗口」与 ADR-0033 的「随文档清理」都建立在「只有一个窗口」这个前提上，而这个前提至今没有执行者。

挡进程不是目的：会打架的是那个目录。所以锁挂在 home 上，和 Chrome 锁 profile、Eclipse 锁 workspace、Electron 锁 userData 同一个形状。

## 任务

- [x] ADR-0034：锁挂在 home 上；`FileLock` 而非 pid 文件 / 命名互斥体 / 固定端口；转交而非单纯拒绝。
- [x] `Instance.own(home)`：`~/.kts-idle/instance.lock` 上 `tryLock(1024, 1, exclusive)`；拿到者绑定 loopback 随机端口并把 pid/port/host/since 写进前 1KB。三种结果 `Claim.Held` / `Taken` / `Unavailable`，不抛异常。
- [x] 锁文件永不删除：Unix 上删掉重建会换 inode，两把锁同时成立。`Scratch.discard` 只删 `temp.kts`，`.kts-idle` 因锁文件非空而留下（逻辑不变）。
- [x] `Instance.handOver(home, command)`：读票据里的端口，300ms 连接超时、1.5s 读超时，成功条件是回 `OK`。票据过期或进程已崩 → false。
- [x] 协议两行：`RAISE` / `OPEN <path>` 一行进，`OK` / `NO` 一个词出；不认识的命令回 `NO` 且不执行。
- [x] `Main.startWindow`：先申请锁再建窗口（拒绝只花一个对话框，不会闪一个窗）；`Taken` → 转交 + 退出码（成功 0、失败 3）；`Unavailable` → stderr 一句照常启动。
- [x] 转交成功不弹框：窗口置前、脚本被打开就是回执；失败才弹框并写明持有者 pid。
- [x] `IdleFrame.accept`：`loadScript` + 置前（`toFront` + 一瞬置顶绕开 Windows 的前台限制）；路径已不存在时写状态栏而不是抛异常。
- [x] `--selftest` 不持锁（不碰 home）；`--acceptance` 用自己的临时 home（跑完即删），断言同一 home 第二实例被拒。
- [x] 不做每进程临时文件（只堵一处覆盖）、不做命名互斥体（要 JNA 或平台分支）、不做 `--new-instance`（等于给并排双开开后门）。

## 验收

- [x] `InstanceTest` 11 条：票据内容、同进程第二次申请被拒、关闭后可再取、崩溃留下的票据不是锁、无人时转交失败、带空格与中文的路径原样到达、`RAISE` 也到达、未知命令不执行、关闭后信箱停止、`discard` 不带走锁文件、`openCommand`/`pathIn` 往返。
- [x] 全量 421 用例 0 失败（core 121 + app 300，1 跳过）；detekt 绿。
- [x] acceptance 50 项断言 OK，其中新增「second instance is refused while this one holds the home」。
- [x] 手工双进程验证：启动包起一个窗口后，再执行 `bin/kts-idle examples/demo.kts`，第二个进程退出码 0，已有窗口打开该脚本并置前（见 Comments）。

## Comments

**为什么是 `FileLock`，不是 pid 文件。** pid 文件要求「这个 PID 还活着吗」的判断，于是有了强杀后残留锁的经典坑——IDEA 那类实现至今让用户手删 `lock`。文件锁的生命周期挂在内核的文件句柄上：进程怎么死，锁怎么没。磁盘上剩下的文件只是票据，不是主张，所以这一单里没有任何「残留清理」「超时」「要不要强抢」的代码。

**为什么锁一个字节。** Windows 的文件锁是强制性的：锁整个文件会让第二个进程连票据都读不到，对话框就只能说「已在运行」而说不出是谁。锁偏移 1024 起的 1 字节，票据写在前 1KB。

**为什么绑端口而不复用执行进程那条 loopback 协议。** 执行进程的协议服务的是「界面 ↔ 运行」，随会话重启而换连接；转交需要的是「启动器 ↔ 界面」，一生只连一次，一行请求一个词回复就够。共用会逼着转交路径去理解帧格式与版本号。

**为什么成功不弹框。** 双击 `.kts` 的人要的是文件被打开，不是一句「已交给另一个窗口」。模态框还会把这个进程钉在 EDT 上，自动化里就是一次挂死。
