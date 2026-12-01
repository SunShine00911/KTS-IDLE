---
status: accepted
---

# 第一版界面使用 Swing

桌面界面用 Swing（JDK 自带），不用 Compose Desktop 或 JavaFX。理由：它最接近 Python IDLE 的轻量形态，不引入额外 UI 运行时，有利于控制分发体积；界面与执行核心之间保留窄接缝，日后可替换。

**Considered options**: Compose Desktop（观感现代，但依赖与体积明显增加）；JavaFX（控件生态成熟，但需额外运行时）。

**Consequences**: 界面层不得直接依赖编译器 API；所有交互必须经由执行核心接口，以便未来替换 UI 技术或增加 Notebook 视图。
