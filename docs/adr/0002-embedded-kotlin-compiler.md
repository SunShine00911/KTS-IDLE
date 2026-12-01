---
status: accepted
---

# 执行核心基于嵌入式 Kotlin 编译器

脚本与表达式的执行由 `kotlin-compiler-embeddable` + Kotlin Scripting API 承担，而不是调用本机 `kotlinc` 或封装 KShell。理由：编译器随应用打包才能满足「开箱即用」，同时保留对依赖声明（`@file:DependsOn`）与会话状态的控制权。

**Considered options**: 外部 `kotlinc` 进程（实现最简单，但要求用户自行安装 Kotlin）；封装 KShell（原型最快，但接口受 Kotlin 版本约束）；Kotlin Jupyter Kernel（适合 Notebook，但链路最长且超出第一版范围）。

**Consequences**: 执行核心必须作为独立模块，通过窄接口向界面暴露「执行脚本 / 求值表达式 / 重置会话 / 解析依赖」，并在该接缝上做测试。
