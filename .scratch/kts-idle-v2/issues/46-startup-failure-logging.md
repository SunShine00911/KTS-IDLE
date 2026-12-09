# 46: 双击没反应时留下能读的线索

**What to build:** 应用把 stderr tee 进 `~/.kts-idle/logs/app.log`，安装全局未捕获异常处理器，启动失败弹窗给出日志路径；批处理支持 `--console` 前台启动。

**Blocked by:** —

**Status:** done

## 现象

双击 `bin\kts-idle.bat` 后既没有窗口也没有提示。三层叠加：启动器用 `start javaw` 吞掉 stderr；应用没有 `setDefaultUncaughtExceptionHandler`；会话把监听器失败与子进程 stderr 都写到 `System.err`。类缺失、端口占用、EDT 异常因此完全同形。

## 决策

见 **ADR-0041**：日志落在 `~/.kts-idle/logs/app.log`（2 MB 轮转一份），`System.err` 整体 tee；全局处理器只记日志不弹窗；`startWindow` 抛错时弹窗说明并给出日志绝对路径；`--console` 走批处理的 console 分支、应用忽略该开关。

## 任务

- [x] `AppLog.install` / `write` / `report` / `installUncaughtHandler`；`install` 幂等、失败退化为只写 stderr。
- [x] `main` 第一行安装日志与全局处理器，`--console` 从参数里剔除。
- [x] `startWindow` 包在 `runCatching` 里，失败走 `reportStartupFailure`；弹窗自身失败只记日志。
- [x] 核心里加 `Log` 接缝；`ProcessSession` 的 `System.err` 全部改走可替换的 `log`，spawn 失败在抛出前记栈。
- [x] 批处理：`--console` 走 console 分支。

## 验收

- [x] `:app:fastTest`、`:core:fastTest` 全绿（改变只为可诊断性，不新增用例）。
- [x] 启动日志文件在第一行写入带时间戳的启动标记；`report` 写出类型、消息、最多 20 帧 × 4 层 cause。

## 不做

- 不把 `javaw` 换成 `java`：双击会留一个常驻黑窗。
- 启动成功时不提示日志位置：只为失败服务。
