# 16: 查找条 Esc 从输入框可达

**What to build:** 查找条的 Esc 必须在输入框持有键盘时生效。

**Blocked by:** —

**Status:** done

## 为什么单独一单

`FindBar` 把 Esc 绑在面板自身的 `inputMap`（默认 `WHEN_FOCUSED`）。焦点始终在 `queryField` 上，Swing 从焦点组件向上只查祖先的 `WHEN_ANCESTOR_OF_FOCUSED_COMPONENT` 与 `WHEN_IN_FOCUSED_WINDOW` 映射，父面板的 `WHEN_FOCUSED` 永远轮不到——Esc 失效，用户只能去点「关闭」。当前没有测试覆盖 Esc。

## 任务

- [x] Esc 绑到 `queryField` 与 `replaceField` 的 `WHEN_FOCUSED` 映射。
- [x] 面板的 `WHEN_ANCESTOR_OF_FOCUSED_COMPONENT` 也绑一份，覆盖焦点落在复选框等子组件的情况。
- [x] 保留面板自身的 `WHEN_FOCUSED` 绑定（不碍事，且覆盖将来若有可聚焦的子区域）。
- [x] 新增 `FindBarTest`：按 Swing 的查表顺序断言 Esc 可达（不创建窗口，避免依赖桌面会话）。

## 验收

- [x] `FindBarTest`：`WHEN_ANCESTOR_OF_FOCUSED_COMPONENT` 下按键被执行 → `onClose` 触发。
- [x] `FindBarTest`：焦点在 `queryField`（`WHEN_FOCUSED`）时 Esc → `onClose` 触发。
- [x] `--acceptance` 的查找步骤仍全过（`ACCEPTANCE OK`，46 项）。

## Comments

**`JComponent.processKeyBinding` 是 `protected`**，测试调不到——这是工单原本的设想里没有算到的一步。改成把 Swing 的查表顺序**照抄一遍**：先 `field.getInputMap(WHEN_FOCUSED).get(stroke)`，再 `panel.getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(stroke)`，命中的那个键去各自的 `actionMap` 取动作。这段顺序本身就是缺陷的所在，照着它走比调用真函数更能说明「为什么原来不生效」；不需要窗口，也就不会因为 CI 没有桌面而误报。

**两个 `inputMap` 都要绑，不是重复。** 焦点在 `queryField` 时走字段自己的 `WHEN_FOCUSED`；焦点落到「区分大小写」复选框这类子组件时，走面板的 `WHEN_ANCESTOR_OF_FOCUSED_COMPONENT`。只绑面板（且仍是 `WHEN_FOCUSED`）是原来的 bug；只绑字段则漏掉复选框那一路。

测试：`FindBarTest` 2 条；`--acceptance` 查找/替换 4 步仍绿。
