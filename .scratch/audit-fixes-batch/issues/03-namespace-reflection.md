# 03-namespace-reflection

Status: ready-for-agent（已交付 2026-12-20）

## 要做什么

P0-6：`ScriptNamespace.readMember` 删除裸名无参方法回退，只保留 `getX`/`isX`/显式映射属性；断言补全不会执行用户类中的同名方法；反射辅助拆到 `ScriptNamespaceSupport` 满足函数预算。

## 验证

`ScriptNamespaceTest`（proof 标记证明 `act()` 未被调用，属性仍可解析）与快档/完整构建通过。

## Comments

- 2026-12-20：已随 ADR-0061 交付。
