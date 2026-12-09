# 51: 拉起执行进程前把 classpath 绝对化

**What to build:** `Classpath.absolutize` 把每个条目解析成绝对路径、按 JVM 规则展开 `*` 通配符；`ProcessSession` 用它替换原样的 `java.class.path`。

**Blocked by:** —

**Status:** done

## 现象

启动器传的是 `-cp "%APP_HOME%\lib\*"`，而 `System.getProperty("java.class.path")` 保留字面通配符。父进程把这个字符串直接交给子进程，子进程按**自己的** cwd 解析。现在两边 cwd 恰好相同所以能用；一旦按 README 已知问题 4 的计划把子进程 cwd 改成脚本目录，`HostMain` 就不在 classpath 上，每次运行都「无法启动执行进程」。spike 里标注过，代码没设防。

## 决策

在 spawn 前展开一次并缓存：相对条目按父进程 `user.dir` 解析，`*` 展开为该目录下的 jar（不递归、按名字排序，与 JVM 一致）。展开后为空则保留原字符串，让失败信息仍指向调用者给的路径。见 ADR-0023 的执行拓扑，本条是它的实现防线。

## 任务

- [x] `Classpath.absolutize(raw, baseDir)`。
- [x] `ProcessSession` 用 `by lazy` 缓存展开结果，`connect` 使用它。
- [x] 注释说明为什么现在必须做（cwd 一旦改变就会坏）。

## 验收

- [x] `ClasspathTest`：通配符展开为排序后的绝对 jar；相对条目按 baseDir 解析；绝对条目与顺序不变；目录不存在时保留原串。
- [x] 既有真进程用例全绿（`ProcessSession*`，默认 classpath 已是绝对路径，行为不变）。

## 不做

- 本期不改子进程工作目录：那是 README 已知问题 4 的独立决定（无名文档用哪个目录）。
- 不解析 manifest 的 `Class-Path`：启动器不用 fat jar。
