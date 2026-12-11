# Spike：2.4.10 的 REPL 到底靠哪个组件活着

**日期**：2026-12-11（实测窗口 16:44–16:54，Asia/Shanghai）
**环境**：Temurin 21.0.13.1+2、Windows 10。取证材料是 Maven Central 的 `kotlin-compiler-2.4.10.jar`、`kotlin-scripting-compiler-{2.4.10,2.4.20,2.4.21,2.5.0}.jar`，以及 `kotlin-compiler-2.4.21.tgz` 解出的官方发行包。**不是**官方 2.4.10 发行 zip——GitHub 在这台机器上不通（curl 20 s 超时）。
**问题**：Slack `#education` 那条帖子里，JetBrains 答复「REPL 不再支持，它只在 K1 编译器下工作过」；可 2.4.10 实测还能跑。两个版本之间到底少了哪一个组件？

**一句话**：少的是 `kotlin-scripting-compiler.jar` 里的 `ScriptingCompilerConfigurationComponentRegistrar`——一个 K1 时代的 `ComponentRegistrar`。它被删了，而 `META-INF/services` 里指向它的那一行没删，于是 `-Xrepl` 成了一个指向空处的开关，报「no scripting plugin loaded」而不是「已移除」。

## 结论先行

三条，按证据强度排：

1. **换 jar 就换结果。** 同一个 2.4.10 编译器，只把 classpath 上的 scripting-compiler 从 2.4.10 换成 2.4.20，REPL 从「能跑」变成「no scripting plugin loaded」。这是干净的 A/B，其余变量一个没动。
2. **那个类只在 2.4.10 有。** `ScriptingCompilerConfigurationComponentRegistrar.class` 在 2.4.10 的 jar 里；2.4.20 / 2.4.21 的 jar 里没有，但服务清单照旧写着它；2.5.0 把那一行连同类一起清掉。
3. **它确实是 K1 路径。** 跑起来的 2.4.10 REPL 自己说：`REPL is not compatible with the Kotlin version 2.4.10, using '-language-version 1.9'`。

## 实测

### 1. 五组对照

固定条件：JDK 21、`kotlin-compiler-2.4.10.jar`、`-Xrepl`、stdin 喂 `1 + 1`、`-kotlin-home` 指向一个只放 stdlib / script-runtime / reflect 的假 home（不放的话连 `println` 都解析不了）。另外 classpath 上必须有 `kotlinx-coroutines-core-jvm.jar`，否则在 `KotlinCoreApplicationEnvironment` 初始化时就 `NoClassDefFoundError`，到不了 REPL。

| # | classpath 上的 scripting-compiler | 结果 |
| --- | --- | --- |
| A | `kotlin-scripting-compiler-2.4.10.jar` | 进 REPL，`res0: kotlin.Int = 2` |
| B | `kotlin-scripting-compiler-2.4.20.jar` | `error: unable to run REPL, no scripting plugin loaded` |
| C | 不放 | 同 B |
| D | 2.4.21 发行包 `lib\*` 全在 classpath | 同 B |
| E | 2.4.21 + `-Xplugin=kotlin-scripting-compiler.jar` | 同 B |

- **A 与 B 是这次唯一的干净对照**：同一枚编译器 jar，只换一个依赖。
- **D 说明「全都给它」也没用**：不是缺件，是接线没了。
- **E 说明接口不通**：`-Xplugin=` 把 jar 当编译器插件加载，走的是 `CompilerPluginRegistrar` 服务（2.4.x 里指向 `ScriptingK2CompilerPluginRegistrar`），这条路径不产生 REPL；REPL 要的是 `ComponentRegistrar` 服务里那个已经消失的类。两个接口不通用，所以强制加载也没用。

A 的完整输出：

```
Welcome to Kotlin version 2.4.10 (JRE 21.0.13.1+2-LTS)
Warning: this REPL implementation is deprecated and will be removed soon.
Warning: REPL is not compatible with the Kotlin version 2.4.10, using '-language-version 1.9'.
Type :help for help, :quit for quit
>>> res0: kotlin.Int = 2
>>> 
```

### 2. 静态对照（拆 jar）

| 版本 | `ScriptingCompilerConfigurationComponentRegistrar.class` | `META-INF/services/…ComponentRegistrar` 那一行 | `JvmStandardReplFactoryExtension.class` | jvm-host 的 `jvmhost/repl/` |
| --- | --- | --- | --- | --- |
| 2.4.10 | **有** | 有（指向它） | 有 | 有（8 个类） |
| 2.4.20 | **无** | 有（**悬空**） | 有 | 有 |
| 2.4.21 | **无** | 有（**悬空**） | 有 | 有 |
| 2.5.0 | 无 | 整行删除 | 无 | **整包删除**（jar 只剩 38 条目） |

2.4.20 / 2.4.21 的 jar 里，服务清单仍然写着 `org.jetbrains.kotlin.scripting.compiler.plugin.ScriptingCompilerConfigurationComponentRegistrar`，而那个类已经不在包里。`ServiceLoader` 要么抛 `ServiceConfigurationError`、要么被上层吞掉统一报成一句「no scripting plugin loaded」——两种路都注册不成。这就是「`-Xrepl` 明明还在，却不工作」的全貌：**没被摘掉的开关，配了一条没被摘掉的服务声明**。

2.5.0 不是简单删干净：`kotlin-scripting-compiler` 里出现了 `K2ReplCompiler` / `K2ReplCompilationState` / `ReplSnippetConfigurationCodec` 这一套 K2 专用件，`ComponentRegistrar` 服务行整行消失。也就是说 **REPL 的编译侧在 2.5 换了实现，嵌入侧（`jvmhost/repl`）却被删了**——KTS_IDLE 用的正好是后者。

### 3. 发行包的 classpath 只有 compiler.jar

2.4.21 的 `bin\kotlinc.bat`：

```
java ... -cp "%_KOTLIN_HOME%\lib\kotlin-preloader.jar" ^
  org.jetbrains.kotlin.preloading.Preloader -cp "%_KOTLIN_HOME%\lib\kotlin-compiler.jar!_ADDITIONAL_CLASSPATH!"
```

`lib\` 下其余 jar（含 `kotlin-scripting-compiler.jar`）**不在** classpath 上。所以「发行包里明明有这个 jar」不等于「编译器看得见它」。D 组（`java -cp lib\*`）才是这个方向上给足所有件的上界，而它依然失败。

## 组件链

```
-Xrepl（kotlin-compiler.jar）
  └─ ServiceLoader<ComponentRegistrar> 必须找到一个注册器
       └─ kotlin-scripting-compiler.jar : ScriptingCompilerConfigurationComponentRegistrar   ← 2.4.20 删除
            └─ 注册 ReplFactoryExtension = JvmStandardReplFactoryExtension
                 └─ kotlin-scripting-jvm-host.jar : JvmReplCompiler / JvmReplEvaluator       ← 2.5.0 整包删除
                      └─ kotlin-main-kts.jar : MainKtsScript（args / __FILE__）
                           └─ 以 -language-version 1.9 编译每个片段（K1 前端）
```

两处断点，隔了两个版本：**2.4.20 断在 CLI 的发现链上，2.5.0 断在库 API 上**。前者补 jar 修不回来（D/E 已验）；后者对 KTS_IDLE 是致命的。

## 对 KTS_IDLE 的含义

- 产品走的是链路下半段：`KtsSession.newEngine` 直接 `JvmReplCompiler(configuration)` / `JvmReplEvaluator(...)`（`core/src/main/kotlin/ktsidle/core/KtsSession.kt:189`），不经过 `-Xrepl`，也不需要 `ComponentRegistrar`。所以 2.4.20 的 CLI 事故与产品无关，2.4.21 上构建与用例照旧。
- 但 2.5.0 把 `jvmhost/repl` 整包删掉，**产品在 2.5 上无法编译**。ADR-0049 的「锁 2.4」从主动选择变成既成事实。
- 2.5.0 的 `kotlin-scripting-jsr223` 还在，是唯一留着的交互式入口；但它是另一条正在拆的站台，且 JSR-223 本身在 2024 年的退役名单上。
- 上游的措辞值得记一笔：`-Xrepl` 不是「移除」，而是「误留」（Ksenia：*present in 2.4.x by mistake*）。对使用者而言这个区别很贵——**报错说缺插件，人会去找 jar**，而这条路上所有能补的 jar 都不管用。

## 复现

A 组（B/C 组只需换掉中间那个 jar，D 组改用发行包 `lib\*`，E 组加 `-Xplugin`）：

```bash
# 假 kotlin-home：只放三个 jar，避免 "unable to find kotlin-stdlib.jar"
mkdir -p /tmp/kh2410/lib
cp kotlin-stdlib-2.4.10.jar        /tmp/kh2410/lib/kotlin-stdlib.jar
cp kotlin-script-runtime-2.4.10.jar /tmp/kh2410/lib/kotlin-script-runtime.jar
cp kotlin-reflect-2.4.10.jar       /tmp/kh2410/lib/kotlin-reflect.jar

echo '1 + 1' | java -cp "kotlin-compiler-2.4.10.jar:scripting-libs/*:kotlin-scripting-compiler-2.4.10.jar:kotlinx-coroutines-core-jvm.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Xrepl -kotlin-home /tmp/kh2410
```

`scripting-libs/*` 是 `kotlin-scripting-common`、`kotlin-scripting-jvm`、`kotlin-scripting-jvm-host`、`kotlin-main-kts` 四个 2.4.10 的构件（Maven Central 的 `kotlin-compiler` 构件是 fat jar，但不含 scripting 插件）。Windows 上分隔符换成 `;`。

## 未做的事

- **官方 2.4.10 发行 zip 没取到**（GitHub 不通），所以「发行包里 REPL 开箱可用」这一步来自 Slack 里用户的报告，不是我本地复现的。我复现的是 Maven 版编译器 + 手工补齐的 jar；发行包内 `kotlin-compiler.jar` 是否自带这个注册器，未验证。这不影响「缺的是哪个组件」这个结论（A/B 已收敛），只影响「发行包长什么样」的描述。
- **2.4.20 编译器 jar 的单独跑测没做完**：下载跑到 39 MB 时取消。A/B 已把变量收敛到那一个类上，单独跑只是重复确认。
- **2.5.0 的 `K2ReplCompiler` 新链路能否被外部调用方复用**（即绕过 `jvmhost/repl`）没评估。这是「要不要留后门」那条路的第一步，动它之前需要单独一份 spike。
- **`kotlin-scripting-jsr223` 的会话能力**（历史、`__FILE__`、stdout 捕获）没实测。

## 参考

- Slack `#education` 帖（MHTML 快照，2026-12-11 存）：JetBrains 答复「REPL is no longer supported. It only worked with the K1 compiler」，以及用户侧 2.4.10 仍可用的报告。
- <https://programming-books.arslexis.io/essential/kotlin/interactive-shell-vy99mw>：在 2.4.21 上复现同一错误，并给出 `kotlin -e`、`.main.kts`、JSR-223 等替代路线的实测。
- <https://kotlinlang.org/docs/compatibility-guide-22.html>：2.1 警告、2.2 opt-in、2.4 移除的弃用时间表。