# KTS IDLE

![powered by deepseek](https://img.shields.io/badge/powered_by-deepseek-4D6BFE?style=flat-square&logo=deepseek&logoColor=white)

> 解压即用、能跑 `.kts` 也能当 Shell 用的 Kotlin 开发环境。

**当前版本：0.1.0-alpha.3（Kotlin 2.4.21）** · [发行说明](./docs/releases/0.1.0-alpha.3.md) · 预发布，功能未冻结 · 先读下面的[已知问题](#已知问题与局限)。

## 这是什么

对标 Python IDLE：不用装 JDK、不用建工程，打开一个 `.kts` 按 F5 就运行；窗口下半部分是同一个会话的 Shell，脚本里声明过的变量可以接着用。

它不是 IDE。没有工程模型、断点、补全、重构。它想覆盖的只是「打开一个文件 → 跑一遍 → 顺手在 Shell 里试两句」这条路径，并希望这条路径比装一个 IDE 更快。

## 快速开始

1. 解压 `kts-idle-0.1.0-alpha.3.zip` 到任意目录。脚本文件名含空格可以正常打开、运行。
2. Windows 双击 `bin\kts-idle.bat`；macOS / Linux 用 `bin/kts-idle`（见[平台](#平台与版本)）。
3. 文件 → 打开 → `examples/demo.kts`，按 **F5**。
4. 在控制台底部输入 `greeting` 回车——Shell 里能读到脚本里的变量。

首次运行约 4 秒（编译器初始化），状态栏会写明原因，不要当成卡死。

双击后如果窗口没有出现，先看日志 `~/.kts-idle/logs/app.log`（Windows：`C://Users//<你>//.kts-idle//logs//app.log`）；启动失败会弹窗给出这个路径。也可以在命令行里用 `bin\kts-idle.bat --console` 前台启动，直接看到输出。

常用键：`F5` 运行 · `Ctrl+F5` 带参数/标准输入运行 · `Ctrl+F9` 只编译不运行 · `Shift+F5` 停止 · `Ctrl+Shift+F5` 重启会话 · `Ctrl+R` 重置 · `Ctrl+Enter` 把选区/当前行发到 Shell · `Ctrl+F3` 用选中的词查找 · `Alt+F3` 在文件里查找 · `Shift+F1` 查光标下的词 · `Alt+2` 窗口满高 · `Ctrl+P` 打印 · `Ctrl+,` 设置 · `Alt+/` 展开词 · `F1` 查看全部快捷键。离线说明在帮助 → 使用说明。

## 能做什么

- **运行脚本**：`__FILE__` 是文档的真实路径，`args` 来自「带参数运行」对话框，参数跟着文档走（换标签不会串）。
- **共用会话**：脚本与 Shell 在同一个执行进程里，变量、函数跨请求可用；`Reset` 清空状态，`Stop` 杀掉进程并重建。
- **标准输入**：`Ctrl+F5` 的对话框里可以填一段文本，脚本的 `System.in` 原样先读到它；脚本跑到 `readLine()` 停下来时，光标会回到控制台底部的输入行（提示符变成 `?`），回车送一行、`Esc` 结束输入（之后的 `readLine()` 返回 `null`）。预置文本先读完才轮到你回答。输入跟着文档走，切标签不会串。
- **只编译**：`Ctrl+F9` 拿编译诊断，不执行，不动会话。
- **错误能点**：异常带类型、过滤后的栈帧，`file:line` 可点击跳到编辑器对应行。
- **依赖声明**：`@file:DependsOn("group:artifact:version")`，首次运行经阿里云 Maven 镜像解析，之后读 `~/.m2` 缓存。
- **多标签**：每标签独立的撤销、光标、脏标记、运行参数与标准输入；一个 home 只允许一个实例，重复启动会把文件交给已开的窗口。
- **字号**：`Ctrl+滚轮` 或 格式 → 放大/缩小/重置字号（`Ctrl+=` / `Ctrl+-` / `Ctrl+0`），对编辑器、行号、控制台、REPL 输入**同时**生效并记住；新开的标签不会回到出厂字号。
- **编辑**：词法高亮、行号（视图菜单可关）、按括号缩进（行首 `}`/`)` 自动归位）、括号配对高亮、查找/替换（`Ctrl+F3` 直接搜选中的词）、转到行、整块注释、Tab/Shift+Tab 缩进、`Home` 在缩进与行首之间切换、退格按缩进档、撤销按词合并、`Alt+/` 展开词。
- **查找在文件里**：`Alt+F3` 在整个目录里按通配符（默认 `*.kts`）搜，跳过隐藏目录与符号链接；结果边搜边出，双击跳到那一行。
- **看得见自己在哪一层**：`显示代码上下文`（视图菜单）在编辑器顶部钉一条外层块链，超过 15 层折叠最外层。
- **设置**：`Ctrl+,` 或视图 → 设置…，改字号、缩进宽度（2/4/8，默认 4）、行号、保存时去除行尾空白；与菜单勾选、`Ctrl+滚轮` 双向同步并记住。
- **打印**：`Ctrl+P` 或文件 → 打印…，未保存的文档也能打；正文不带行号，页眉文件名、页脚页码，长行在词边界折行。
- **窗口满高**：`Alt+2` 在满高与原来的矩形之间切换；宽度不动，避免笔记本上横过来太宽。

## 已知问题与局限

### 1. 单次运行的输出每路 8 MB，超出会截断

标准输出、标准错误各自最多回传 8 MB；超出时保留**已显示的部分**，并在末尾加一行「本次输出过长，已省略后续输出」。会话继续可用，返回值另按 1 MB 截断。

协议单帧的硬上限仍是 64 MB，正常路径撞不到；真撞到时提示是「超过协议单帧上限」，不再是误导人的「通信中断」。撞上截断通常意味着脚本在死循环里打印，先改脚本。

### 2. 相对路径按启动器的目录解析，不是脚本目录

`File("in.txt")` 找到的是执行进程的工作目录（启动器所在目录），不是 `.kts` 文件旁边。要读同目录文件，用 `__FILE__` 拼绝对路径。

这条是当前实现的选择，不是 JVM 的限制——执行进程由本程序拉起，完全可以让它的工作目录等于脚本目录。排在下一版处理（先要定无名文档该用哪个目录）。classpath 里的通配符与相对条目在拉起执行进程前已经展开成绝对路径，所以改工作目录不会再让子进程找不到自己的 jar。

### 3. 换行是平台的

Windows 上控制台输出的换行是 CRLF。把控制台内容复制去喂在线判题机时留意这一条。文件本身的行尾按打开时的原样保留（LF 还是 LF，CRLF 还是 CRLF），不会被这一条影响。

### 4. 只支持 UTF-8 文件

不是 UTF-8 的文件（GBK、GB18030、UTF-16、Big5……）**会被拒绝打开**，提示「这个文件不是 UTF-8」。这是有意的：早期版本按 UTF-8 强行解码会把坏字节换成 `�`，用户一保存就永久毁掉原文。无 BOM 且内容全是 ASCII 的 UTF-16 也在此列：它逐字节都是合法 UTF-8，解码结果却每个字符后面跟着一个 U+0000，打开一次再保存同样会毁文件。

先用别的工具转成 UTF-8 再打开。UTF-8 BOM 会在读取时去掉。

### 5. 没有的东西

范围的边界由 Python IDLE 的实现决定（ADR-0044）：它没有的，我们不做；它有的，尽量看齐；代价大的延后。逐项判定在 [`docs/idle-parity.md`](./docs/idle-parity.md)，那里每个「不做」都写了理由。

现在**不做**：工程/目录模型、多窗口（按 ADR-0025 用单窗口多标签）、Python 那套模块/路径浏览器。

**还没做，排在后面**：调试器（断点/单步/变量面板）、代码补全与调用提示、主题与键位配置。它们不是「永远不做」，是可做但代价大，各自需要先出一份 ADR 才动工。

`Alt+/` 展开词不是补全：它只用缓冲区里你已经写过的词做前缀替换，不查类型、不弹窗、不打断输入（ADR-0040）。

### 6. 依赖解析首次需要联网

`@file:DependsOn` 第一次要访问 Maven 镜像；离线环境下无法解析新依赖，已缓存的可以。

## 平台与版本

- **Windows 10/11 是唯一验证过的平台**：`.bat` 启动器、Job Object 防孤儿、`cmd /c` 的引号规则都只在这里有真实语义。`bin/kts-idle` 也存在，但 macOS / Linux 未经验证。
- 内置 JRE 21（jlink），**不需要**本机装 JDK 或设 `JAVA_HOME`。
- 产品版本与 Kotlin 版本分开走：`0.1.x` 绑定 Kotlin 2.4 线，编译器补丁升级不改变产品版本号。跨线（2.5）另行决策。`alpha` 期间可以加功能，但不做破坏性变更。
- 版本号与 Kotlin 版本的对应记在 `docs/adr/`，不在版本号字面里。

## 从源码构建

依赖与 Gradle 发行包走阿里云镜像，不使用官方源。

```bash
./gradlew build                 # 全部模块：编译、测试、detekt、编译器警告检查
./gradlew :app:run              # 启动桌面应用
./gradlew :core:fastTest        # 快档：跳过会起真进程的用例（约 37s）
./gradlew :app:fastTest         # 界面层快档（约 15s）
./gradlew test                  # 全量（约 3 分钟，含真进程用例）

# 启动包（jlink 需要本机 JDK 21，路径写在 local.properties 的 ktsidle.jlinkJdk）
./gradlew :distribution:bundle       # 产出 distribution/build/bundle/kts-idle/
./gradlew :distribution:checkBundle  # 在打包出的运行时里自检，不用外部 JDK
./gradlew :distribution:bundleZip    # 压缩成 distribution/build/dist/kts-idle-<版本>.zip
./gradlew :distribution:acceptance   # 解压到空目录，在净化环境里跑完整验收
./gradlew :distribution:guiSmoke     # 按双击路径起窗口再关掉（仅 Windows）
```

除测试之外，`build` 还会因两件事失败：Kotlin 编译警告（`allWarningsAsErrors`）与 detekt 的任何报告（`maxIssues: 0`）。

**验收要桌面会话**：`acceptance` 会真的开窗，用 `java.awt.Robot` 走完打开、运行、Reset。没有桌面就没有可点的东西，CI 默认不跑它（托管 runner 无交互桌面），只用手动触发的自托管 Windows 机器。

## 项目怎么运作

决策先于代码：不可逆的取舍先写进 `docs/adr/`，再落到规格与工单，最后实现；实现走红绿循环，收尾做双轴审查。

- `docs/adr/` — 架构决策记录（含版本策略、执行拓扑、协议版本）
- `docs/releases/` — 按版本记录的发行说明
- `.scratch/` — 规格与工单（本地 markdown 跟踪器）
- `GLOSSARY.md` — 项目统一语言
- `docs/agents/` — 给协作 Agent 的工作约定

## 远端

`https://github.com/SunShine00911/KTS-IDLE.git`

## 许可

[MIT](./LICENSE)，版权 2026 SunShine00911。
