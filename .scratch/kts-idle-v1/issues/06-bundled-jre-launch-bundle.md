# 06: 内置 JRE 启动包

**What to build:** 用户拿到启动包目录后双击即可启动应用，无需安装 JDK 或设置 `JAVA_HOME`；启动后可完成编辑、运行与 REPL 求值。

**Blocked by:** 04（Swing 编辑器与运行入口）、05（REPL 控制台与会话联动）

**Status:** ready-for-agent

- [ ] 构建产出包含 jlink 精简运行时与应用，目标为 JDK 21
- [ ] 在未安装 JDK 的环境中双击启动器可正常进入界面
- [ ] 启动包内的脚本执行与表达式求值行为与开发运行一致
- [ ] 构建可复现，Kotlin 版本来自版本目录
