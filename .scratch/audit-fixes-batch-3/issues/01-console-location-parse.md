# 01-console-location-parse

Status: ready-for-agent（已交付 2026-12-21）

## 要做什么

ADR-0063 决定 1：`LocationText.find` 从控制台文本解析 `file:line[:col]` 时不许抛异常。行、列两组数字改用 `toIntOrNull()`；任一组解不出、行 < 1、列 < 1 都作废整个候选匹配（列号溢出不要退化成只认行号）；不在正则里限制位数，只用 `toIntOrNull` 整串拒绝溢出。用 `PATTERN.findAll(text).firstNotNullOfOrNull` 跳过无效候选，继续找后面的有效位置。`reveal` 对超出文档行号的 clamp 行为保持不变。

## 验证

- 新增 `LocationTextTest`：`demo.kts:12` / `demo.kts:12:5` 命中；`2147483647` 有效、`2147483648` 拒绝；14 位行号、14 位列号拒绝；`:0`、`:1:0` 拒绝；无效在前 + 有效在后命中后者；两个有效取第一个。
- `ConsoleViewTest`：输出 `failed at demo.kts:99999999999999` 后 `refreshAt` 不抛且「转到」置灰；同类型有效行仍可启用。
- `./gradlew detekt :app:fastTest`（或快档）通过。

## Comments

- 2026-12-21：已随 ADR-0063 交付；`LocationTextTest`（新）与 `ConsoleViewTest` 溢出回归通过。
