---
status: accepted
---

# 第一版做成 IDLE 式闭环

以 Python IDLE 为参照，第一版交付「编辑器 + REPL + 运行 `.kts` 脚本」的闭环，而不是 Jupyter 式 Notebook 或只有控制台的极简原型。理由：项目的起点就是对标 IDLE；IDLE 式闭环最小且完整，能先验证「开箱即用的 Kotlin 交互开发」这个命题。

**Considered options**: Notebook 优先（对标 Jupyter，但单元格持久化、输出渲染与内核协议会显著扩大范围）；极简 REPL（最快，但不足以称为「第二个 IDLE」）。

**Consequences**: Notebook 不是第一版的范围，但执行核心与界面之间要留出接缝，使后续增加单元格形态不必重写执行层。
