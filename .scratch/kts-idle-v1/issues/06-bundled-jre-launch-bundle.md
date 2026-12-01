# 06: 内置 JRE 启动包

**What to build:** 用户拿到启动包目录后双击即可启动应用，无需安装 JDK 或设置 `JAVA_HOME`；启动后可完成编辑、运行与 REPL 求值。

**Blocked by:** 04（Swing 编辑器与运行入口）、05（REPL 控制台与会话联动）

**Status:** done（2026-12-01）

- [x] 构建产出包含 jlink 精简运行时与应用，目标为 JDK 21
- [x] 在未安装 JDK 的环境中双击启动器可正常进入界面
- [x] 启动包内的脚本执行与表达式求值行为与开发运行一致
- [x] 构建可复现，Kotlin 版本来自版本目录

## Comments

- 2026-12-01: 打包形态固化在 ADR-0021：jlink 精简运行时 + `lib/*.jar` 类路径启动器（不做 JPMS，因为 Kotlin 编译器与脚本宿主都是自动模块，jlink 无法链接）。
- 2026-12-01: 镜像由 JDK 21 构建，路径写在 `local.properties` 的 `ktsidle.jlinkJdk`（不入库）或用 `-P` 传入；版本不是 21 时构建直接失败，不静默回退到 Gradle 所在的 JDK 22（ADR-0009 的名义必须与实际一致）。JDK 取自清华 Adoptium 镜像。
- 2026-12-01: 模块清单由 `jdeps --print-module-deps` 得出（java.base/desktop/instrument/management/naming/scripting/jgss/sql/jdk.compiler/jdk.unsupported），再补 `java.compiler`、`java.xml`、`java.logging`、`jdk.zipfs` 这几个反射或动态加载会用到的模块。清单不够用时由 `checkBundle` 暴露，而不是让用户撞上。
- 2026-12-01: `--selftest` 是新增的无窗口自检入口：用真核心编译并运行脚本（`stdout=KTS-IDLE`、值 42），再 `evaluate("greeting.length")` 得 8。`checkBundle` 用包内运行时执行它，因此「脚本执行与表达式求值一致」这条验收有可重复的证据，不靠人眼。
- 2026-12-01: 无 JDK 环境验证：`env -i PATH=... runtime/bin/java -cp 'lib/*' ktsidle.app.MainKt --selftest` 退出码 0；双击 `bin/kts-idle.bat`（`javaw`，无控制台窗口）进入界面，编辑/控制台/`>>>` 输入/状态栏齐全。
- 2026-12-01: 可复现：所有 `Jar` 任务关闭时间戳并固定文件顺序，两次全量重建的 `bundle-manifest.txt` 逐字节一致（内容含 JDK 版本、模块清单、14 个 jar 的 SHA-256）。jlink 镜像本身带时间戳，因此目录不逐字节一致——这是 jlink 的既有限制，已在 ADR 记录。
- 2026-12-01: 体积实测 135MB（运行时 62MB + jar 73MB），压缩包 109MB，超出 ADR-0004 的 50–80MB 估计；主因是 `kotlin-compiler-embeddable` 单文件 58MB，已回填到 ADR-0004。
- 2026-12-01: 双轴 code-review 修正：
  - 注释原本声称模块清单「由 jdeps 得出」，实际是手抄；注释改为「2026-12-01 的 jdeps 输出 + 人工补四个反射模块」。
  - `checkBundle` 原来直接调 `runtime/bin/java`，等于没验证启动器；改为跑 `bin/kts-idle.bat --selftest`（Unix 跑 `bin/kts-idle`），启动器对 `--selftest` 走前台 `java`、其余走 `javaw`。
  - 提交进仓库的 JDK 绝对路径移到 `local.properties`（已 gitignore），解析顺序为 `-P` → `local.properties` → 报错；删掉未记录的环境变量入口。
  - `bundleZip` 也关时间戳、固定顺序；清单新增运行时目录的内容哈希（193 个文件），全量重建后清单与 zip 的 md5 均不变。
  - 主类名原来在四处重复，收进 `gradle.properties` 的 `ktsidle.mainClass`，`:app` 与两个启动器、自检都读它。
  - `%02x` 指定 `Locale.ROOT`；`.bat` 写入前断言全 ASCII（ADR 规定的约束现在由构建强制）。
  - `SelfTest` 两个失败分支合并；补一个「核心报错时必须返回 1」的用例。
- 2026-12-01: **坑**：Kotlin 构建脚本的块注释里，行尾反斜杠会让脚本在注释处静默结束——`bundle`/`checkBundle` 等任务凭空消失且不报错。jdeps 命令行因此不折行。
- 2026-12-01: 二轮 code-review 修正：
  - README 与工单里「路径见 gradle.properties」已过时，改为 `local.properties` / `-P`。
  - zip 丢掉可执行位：`bundleZip` 对 `bin/kts-idle` 设 0755（实测 zip 内 `0o100755`，`checkBundle` 跑构建目录抓不到这个问题）。
  - `bundle` 未声明 `mainClass`/`version`/`kotlinVersion`/`jdkVersion` 为输入，改主类后仍 UP-TO-DATE；已补，实测 `-Pktsidle.mainClass=...` 会重建并改写启动器。
  - `local.properties` 改用逐行读取，避免 `Properties.load` 把 Windows 反斜杠当转义。
  - 清单补 `kotlin:` 与 `bin:` 两个区段，此前「清单一致 ⇒ 内容一致」不含启动器；同时把 58MB jar 的哈希改成流式，不再整个读进堆。
  - `.bat` 的 ASCII 断言前移到位图拷贝之前；`SelfTest` 的诊断补上列号并改 ASCII（cmd 控制台按 OEM 代码页显示中文会乱码）。
- 2026-12-01: 证据边界：复选框 2 的「双击进入界面」目前是人工验证（`bin/kts-idle.bat` 传 `examples/demo.kts`，窗口标题 `demo.kts — KTS IDLE`，编辑器/控制台/`>>>`/状态栏齐全）；自动化只覆盖 `--selftest` 分支，`javaw`+Swing 路径没有自动证据，留给工单 07 的端到端场景。
- 2026-12-01: 新增测试 `SelfTestTest`（2 个），`:app` 64 个 + `:core` 22 个全绿。
