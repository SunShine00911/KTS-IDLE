# 02: 会话内表达式求值与重置

**What to build:** 用户在同一个交互会话里求值表达式，前一步定义的变量保持可用；执行显式 Reset 后变量清空、会话回到初始状态，而磁盘上的依赖缓存不受影响。

**Blocked by:** 01（执行核心的脚本执行闭环）

**Status:** done（2026-12-09 核对：清单四条全部勾选，`KtsSessionTest` / `SessionControllerTest` 覆盖，验收脚本里有「Reset 后变量不可见、缓存仍在」一步）

- [x] 表达式求值返回结果值及其类型
- [x] 先运行脚本再求值表达式时，脚本声明的变量可见
- [x] 连续多次求值共享同一会话状态
- [x] Reset 后先前变量不可见，且依赖缓存仍在磁盘上

## Comments

- 2026-12-01: 完成。`:core` 会话切到有状态的 `JvmReplCompiler` + `JvmReplEvaluator`，`executeScript` 与 `evaluate` 共用 REPL 历史；`reset()` 只丢弃内存引擎，磁盘依赖缓存不动。新增 5 个 JUnit 5 用例（`evaluate` 的值与类型、输出捕获、脚本变量可见、连续求值共享、Reset 清变量且依赖从失效仓库仍能解析——证明磁盘缓存保留），全套 12 个测试绿。
- 2026-12-01: Kotlin 2.4 的两个坑：REPL 片段需保留 `MainKtsScript` 的 `(args, scriptFile)` 构造参数，空 `scriptArgs` 不能覆盖它；编译诊断的行号嵌在消息末尾 `(Line_0.main.kts:2:14)`，需解析后映射回用户源码行。
