# KTS IDLE v13-04 — 启动包带上 Java Access Bridge

**Status:** 已交付（2026-12-16）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）
**坐标系:** [ADR-0056](../../../docs/adr/0056-accessibility-tree.md) 决定 4

## Problem Statement

`distribution/build.gradle.kts` 的 `runtimeModules` 是按 `jdeps` 结果加人工判断列出的，没有 `jdk.accessibility`；Windows 启动器也没有传 `javax.accessibility.assistive_technologies`。结果打包后的程序虽然有 `AccessibleContext` 树，Windows 上的读屏器（经 Java Access Bridge）看不到它；JDK 21 文档也写明 JAB 默认不启用。

## Solution

- `runtimeModules` 列表加入 `"jdk.accessibility"`（JDK 21 该 jmod 含 `lib/javaaccessbridge.dll`、`lib/windowsaccessbridge-64.dll` 与 `bin/jabswitch.exe` 等；jlink 会把类与本地库放进镜像）。
- `windowsLauncher` 的窗口分支（`start ... javaw`）与控制台分支都加 `-Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge`；`unixLauncher` 不加（JAB 是 Windows 桥）。
- `checkBundle`：在现有 `--selftest` 之后，运行包内 `runtime/bin/java(.exe) --list-modules`（或直接检查模块列表输出）断言包含 `jdk.accessibility`；失败时打印缺失模块名并以非零退出。

## 不做

- 不调 `jabswitch` 改用户机器全局设置：启动器参数是包内、可随包走、可撤销的启用方式。
- 不把无障碍属性写进 `gradle.properties` 或全局 JVM 参数：只属于启动包入口。
- 不给 `.sh` 加 JAB 参数：非 Windows 平台没有这个桥。

## 用例

- `:distribution:checkBundle` 通过且输出里含模块断言结果（自检末行仍 `SELFTEST OK`）。
- 检查打包后的 `build/bundle/kts-idle/runtime`：存在 `bin/jabswitch.exe`（或对应类/库），启动器 `.bat` 两个 java 调用行都带 `-Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge`。
- 若 `guiSmoke` 可行，启动包窗口仍正常出现（默认启用 AccessBridge 不破坏启动）；否则至少 `checkBundle` 自检通过。
- manifest 的 `modules:` 行包含 `jdk.accessibility`（由 `runtimeModules` 自动带入）。

## Comments

- 已实现：`distribution/build.gradle.kts` 的 `runtimeModules` 加 `"jdk.accessibility"`（注释说明 jdeps 看不到该服务提供者模块）；`windowsLauncher` 窗口分支与控制台分支的 java 调用行都加 `-Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge`；`checkBundle` 增加 `doFirst` 用包内 `runtime/bin/java(.exe) --list-modules` 校验含 `jdk.accessibility@`，否则抛 `GradleException`。
- 机制核实（JDK 21 源码）：`Toolkit.loadAssistiveTechnologies()` 在非无头模式初始化时读系统属性并按名匹配 `AccessibilityProvider.getName()`，`com.sun.java.accessibility.AccessBridge` 正是该名，JAB 默认不启用。
- 验证：`:distribution:checkBundle` 通过，自检末行 `SELFTEST OK`；包内 `runtime/bin/jabswitch.exe`、`runtime/lib/javaaccessbridge.dll`、`runtime/lib/windowsaccessbridge-64.dll` 存在；`runtime/bin/java --list-modules` 含 `jdk.accessibility@21.0.13.1`；`bundle-manifest.txt` 的 `modules:` 行含 `jdk.accessibility`；批处理两处调用行均带该属性。
- 未跑 `guiSmoke`：启用 AccessBridge 不改变启动参数以外的启动路径，由 `--selftest`（含无头自检）与既有构建兜底。
