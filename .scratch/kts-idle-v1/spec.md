# KTS IDLE v1 — 规格

**Status:** done（2026-12-09 核对：v1 闭环已由 v2 沿用并扩展，见 `.scratch/kts-idle-v2/spec.md`）
**Tracker:** local markdown（见 `docs/agents/issue-tracker.md`）

## Problem Statement

想用 Kotlin Script 快速验证一个想法时，用户面前只有两种选择：打开完整 IDE 并自行安装 JDK/Kotlin，或者面对一个裸命令行 REPL。前者太重，后者缺少编辑、保存与回溯的体验。Python 用 IDLE 解决了这个问题，Kotlin Script 还没有对应的「开箱即用」入口。

## Solution

做一个桌面应用：下载解压后双击启动，内置精简 JRE 与 Kotlin 编译器；左侧编辑 `.kts` 脚本，右侧 REPL 控制台；运行脚本后变量留在同一会话里可继续探索；脚本可以自行声明 Maven 依赖。第一版对标 Python IDLE，不做 Notebook。

## User Stories

1. As a Kotlin user, I want to download the launch bundle and double-click it, so that I can start without installing a JDK or Kotlin.
2. As a user, I want the app to start without setting `JAVA_HOME`, so that setup is zero-configuration.
3. As a user, I want to open an existing `.kts` file, so that I can work on scripts I already have.
4. As a user, I want to save the script I am editing, so that my work persists.
5. As a user, I want Kotlin syntax highlighting in the editor, so that code is readable.
6. As a user, I want automatic indentation and line numbers, so that writing scripts feels like using an editor rather than a text box.
7. As a user, I want a run action for the current script, so that I can execute it without a terminal.
8. As a user, I want stdout and stderr shown in the app, so that I can see what my script produced.
9. As a user, I want compile and runtime errors shown clearly with location information, so that I can fix them.
10. As a user, I want to type an expression into the REPL and see its value and type, so that I can explore interactively.
11. As a user, I want variables defined by a script run to remain available in the REPL, so that I can continue exploring without re-running setup code.
12. As a user, I want an explicit Reset action, so that I can return to a clean session state.
13. As a user, I want `@file:DependsOn` declarations resolved from the configured Maven mirror (Aliyun, see ADR-0014), so that my script can use third-party libraries without external build files.
14. As a user, I want resolved dependencies cached locally, so that subsequent runs do not re-download them.
15. As a user, I want dependency resolution failures reported in the console, so that I can correct the coordinates.
16. As a user, I want an example `.kts` file shipped with the app, so that I can see a working script immediately after launch.
17. As a user, I want the end-to-end flow to work identically from the launch bundle, so that "out of the box" is verified rather than assumed.
18. As a contributor, I want execution logic behind a narrow interface, so that I can test it without starting the UI.

## Implementation Decisions

- **Modules**: `:core` (execution), `:app` (Swing UI), `:distribution` (jlink packaging). Gradle with Kotlin DSL and a version catalog. See ADR-0008, ADR-0010.
- **`:core` public surface**: a session abstraction exposing `executeScript(source)`, `evaluate(expression)`, and `reset()`; a result type carrying stdout/stderr, value and type, and structured errors; a dependency resolver. The UI depends only on these, never on compiler classes. See ADR-0002, ADR-0005, ADR-0006.
- **Compiler**: `kotlin-compiler-embeddable` 2.4.21 with Kotlin Scripting API; JVM target 21. See ADR-0002, ADR-0009, ADR-0010.
- **Session semantics**: script execution and REPL evaluation share one session; Reset clears in-memory state but leaves the on-disk dependency cache intact. See ADR-0005, ADR-0006.
- **Dependency resolution**: `@file:DependsOn` coordinates resolved against the configured Maven mirror (Aliyun by default, ADR-0014), cached under a user-level directory; failures surface as console diagnostics. See ADR-0006 and ADR-0014.
- **UI**: Swing with an editor pane and a console pane. Editor provides syntax highlighting, auto-indent and line numbers plus Run / Send-to-REPL / Reset actions; no smart completion in v1. See ADR-0003, ADR-0007.
- **Packaging**: jlink-generated JDK 21 runtime plus application, with a double-clickable launcher; no reliance on external JDK. See ADR-0004, ADR-0009.
- **Acceptance**: the end-to-end scenario in ADR-0012.

## Testing Decisions

- A good test asserts externally observable behaviour through the `:core` public interface: given script text, the returned output/error/value is correct. No assertions on compiler internals or UI component state.
- Primary tested module: `:core` (script execution, expression evaluation, session persistence and Reset, dependency resolution and cache reuse). `:app` gets a smoke test only. See ADR-0011.
- Prior art: none — greenfield. Use `kotlin-test` with JUnit 5 as the baseline.
- Prefer the highest seam: tests call the session interface directly; a throwaway CLI harness is acceptable for demoing early tickets before the UI exists.

## Out of Scope

- Notebook cells and inline rich output (tables, plots).
- Smart code completion and refactoring.
- Project/workspace management, build-system integration beyond `@file:DependsOn`.
- Remote kernels, plugin ecosystem, Kotlin auto-update.
- Installer with system integration (registry, file associations) — a launch bundle directory is enough for v1.

## Further Notes

- Spec location: `.scratch/kts-idle-v1/spec.md`; tickets: `.scratch/kts-idle-v1/issues/`.
- Ticket numbering is dependency order; blockers are listed in each ticket.
- Domain vocabulary comes from `GLOSSARY.md`; use it in ticket titles and test names.
