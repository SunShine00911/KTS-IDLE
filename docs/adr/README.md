# Architecture Decision Records

每份 ADR 记录一个难以逆转的取舍。文件名格式：`NNNN-<kebab-case-title>.md`，从 `0001` 开始递增。

状态：`proposed` → `accepted` → `superseded`（由新 ADR 取代时，在旧 ADR 里注明取代者）。

当前 ADR：

- [0001 第一版做成 IDLE 式闭环](./0001-idle-shaped-first-version.md)
- [0002 执行核心基于嵌入式 Kotlin 编译器](./0002-embedded-kotlin-compiler.md)
- [0003 第一版界面使用 Swing](./0003-swing-for-first-interface.md)
- [0004 分发形态为内置精简 JRE 的启动包](./0004-bundled-jre-distribution.md)
- [0005 运行脚本与 REPL 共享同一会话](./0005-shared-session.md)
- [0006 联网解析脚本依赖并本地缓存](./0006-maven-dependency-resolution.md)
- [0007 第一版编辑器只做高亮、缩进、行号与运行入口](./0007-editor-capability-boundary.md)
- [0008 采用 Gradle Kotlin DSL 多模块结构](./0008-gradle-multimodule.md)
