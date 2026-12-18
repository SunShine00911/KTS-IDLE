# KTS IDLE 审查打磨批 03 — 偏好对象默认内存，IdleFrame 接真实存储

Status: ready-for-agent（已交付 2026-12-19）

## 要做什么

`RunArguments`/`StandardInput`/`RecentFiles`/`SearchPreferences` 默认 `MemorySettings`；面板默认也用内存；`IdleFrame` 显式注入 `PrefsSettings`。

## 验证

`--acceptance` 与测试不写用户注册表；生产持久化路径不变。

## Comments

- 2026-12-19：已实现并随 ADR-0059 交付。
