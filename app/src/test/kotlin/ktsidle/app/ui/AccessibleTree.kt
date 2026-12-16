package ktsidle.app.ui

import java.awt.Component
import java.awt.Container
import java.util.Collections
import java.util.IdentityHashMap
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleEditableText
import javax.accessibility.AccessibleRole
import javax.accessibility.AccessibleStateSet
import javax.accessibility.AccessibleText
import javax.swing.AbstractButton

/**
 * 无障碍树（ADR-0056）：从根组件沿真实组件层级建一棵只读的节点树，
 * 角色、名字、描述、状态、动作与文本全部读 [AccessibleContext]。
 *
 * 为什么沿组件层级而不是只走 `AccessibleContext.getAccessibleChild`：
 * Swing 的 `AccessibleJTabbedPane` 子节点只有页，不含自定义的 `tabComponent`
 * （标签栏的标题与关闭按钮在那里）；反过来不可见组件仍留在可访问子节点里。
 * 但有些控件只活在可访问子树里——`JMenu` 的菜单项不在它的组件子节点里——
 * 所以每个节点在组件子节点之外，再补上它尚未覆盖的、可访问子节点里属于 [Component] 的那些。
 * 节点属性仍只以 `AccessibleContext` 为事实源，不读任何私有字段。
 *
 * 规则：
 * - 组件自身或祖先 `isVisible == false` → 整棵子树跳过。
 * - 组件 `getAccessibleContext() == null` → 该组件本身不入树（装饰件），
 *   其可见子组件照常上提挂到最近的有 context 祖先。
 */
class AccessibleTree(root: Component) {

    val roots: List<AccessibleNode> = Walker().walk(root, ancestorVisible = true)

    /** 前序展开整棵树。 */
    fun all(): List<AccessibleNode> = roots.flatMap { it.all() }

    /** 按角色（可选再按名字）清点节点。 */
    fun all(role: AccessibleRole, name: String? = null): List<AccessibleNode> =
        all().filter { it.role == role && (name == null || it.name == name) }

    fun find(role: AccessibleRole, name: String): AccessibleNode? = all(role, name).firstOrNull()

    /** 同 [find]，但找不到时抛出带整棵树清单的断言错误，供测试直接定位缺哪一项。 */
    fun require(role: AccessibleRole, name: String): AccessibleNode =
        find(role, name) ?: throw AssertionError("没有 $role '${name}' 节点。当前树：\n${describe()}")

    fun describe(): String =
        if (roots.isEmpty()) "<空树>" else all().joinToString("\n") { it.describe() }
}

/** 一趟遍历的状态（已访问集合按身份判重）；每次 [AccessibleTree] 新建一个。 */
private class Walker {

    private val visited: MutableSet<Component> = Collections.newSetFromMap(IdentityHashMap<Component, Boolean>())

    fun walk(component: Component, ancestorVisible: Boolean): List<AccessibleNode> {
        if (!ancestorVisible || !component.isVisible || !visited.add(component)) return emptyList()
        val context: AccessibleContext? = component.accessibleContext
        val children = (component as? Container)?.components.orEmpty()
            .flatMap { walk(it, ancestorVisible = true) }
            .toMutableList()
        if (context != null) {
            val known = children.flatMap { it.all() }.mapTo(HashSet()) { it.component }
            for (child in accessibleChildComponents(context)) {
                if (child !in known) children += walk(child, ancestorVisible = true)
            }
        }
        return if (context == null) children else listOf(AccessibleNode(component, context, children))
    }

    private fun accessibleChildComponents(context: AccessibleContext): List<Component> =
        (0 until context.accessibleChildrenCount).mapNotNull { context.getAccessibleChild(it) as? Component }
}

/** 树里一个节点：组件本身供组件级操作，其余语义一律来自 [context]。 */
class AccessibleNode internal constructor(
    val component: Component,
    val context: AccessibleContext,
    val children: List<AccessibleNode>
) {

    val role: AccessibleRole? get() = context.accessibleRole

    val name: String? get() = context.accessibleName

    val description: String? get() = context.accessibleDescription

    val states: AccessibleStateSet get() = context.accessibleStateSet

    /** `AccessibleAction` 暴露的动作描述表（按钮/菜单项通常是本地化的「单击」）。 */
    val actions: List<String>
        get() {
            val action = context as? AccessibleAction ?: return emptyList()
            return (0 until action.accessibleActionCount).mapNotNull { action.getAccessibleActionDescription(it) }
        }

    /** 文本组件（`AccessibleText`）的全文；非文本组件为 null。 */
    val text: String?
        get() {
            val accessibleText = context as? AccessibleText ?: return null
            val count = accessibleText.charCount
            val editable = context as? AccessibleEditableText
            return when {
                count == 0 -> ""
                editable != null -> editable.getTextRange(0, count) ?: ""
                else -> (0 until count)
                    .mapNotNull { accessibleText.getAtIndex(AccessibleText.CHARACTER, it) }
                    .joinToString("")
            }
        }

    fun all(): List<AccessibleNode> = listOf(this) + children.flatMap { it.all() }

    /**
     * 触发节点：有 [AccessibleAction] 时按动作描述子串匹配（[actionName] 为 null 取 0 号），
     * 否则对按钮/菜单项调用 `doClick()`。返回是否真的触发。
     */
    fun invoke(actionName: String? = null): Boolean {
        val action = context as? AccessibleAction
        if (action != null && action.accessibleActionCount > 0) {
            val index = actionIndex(action, actionName)
            return if (index != null) action.doAccessibleAction(index) else false
        }
        val button = component as? AbstractButton
        return when (button) {
            null -> false
            else -> {
                button.doClick()
                true
            }
        }
    }

    fun describe(): String = "${role ?: "无角色"} '${name ?: ""}' (${component.javaClass.simpleName})"

    private fun actionIndex(action: AccessibleAction, actionName: String?): Int? {
        if (actionName == null) return 0
        return (0 until action.accessibleActionCount)
            .firstOrNull { action.getAccessibleActionDescription(it)?.contains(actionName) == true }
    }
}

/** `panel.accessibilityTree()`：建树入口的扩展形式。 */
fun Component.accessibilityTree(): AccessibleTree = AccessibleTree(this)
