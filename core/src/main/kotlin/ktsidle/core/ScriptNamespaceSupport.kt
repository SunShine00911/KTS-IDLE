package ktsidle.core

import ktsidle.core.i18n.CoreText

import java.lang.reflect.AccessibleObject
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * The reflection half of [ScriptNamespace]: identifier chains, getter folding and the
 * "public member without tripping JPMS" access rule.
 *
 * A separate object because `TooManyFunctions` caps both `ScriptNamespace` and its file;
 * the split is by concern too — that object answers "what is a namespace", this one knows
 * how Java exposes a member.
 */
internal object ScriptNamespaceSupport {

    /** REPL plumbing, never a name the user typed: `res0` / `getRes0` are result slots. */
    private val MACHINE_NAME = Regex("(?:get)?[rR]es\\d+")

    /** The first overload plus a count, which is the v6 answer to "how many are there" (Q3). */
    fun signature(name: String, methods: List<Method>): String? {
        if (methods.isEmpty()) return null
        val first = methods.minWithOrNull(
            compareBy<Method>({ it.parameterCount }, { it.toGenericString() })
        ) ?: return null
        val base = CallTip.forMethod(name, first)
        val extra = methods.size - 1
        return if (extra > 0) CoreText.format("core.namespace.overloads", base, extra) else base
    }

    /**
     * The methods named [name], narrowed to public non-synthetic ones. Constructors and
     * Kotlin's `$default` bridges are not candidates: a user cannot type either.
     */
    fun methodsNamed(type: Class<*>, name: String): List<Method> =
        type.methods.filter {
            it.name == name &&
                Modifier.isPublic(it.modifiers) &&
                !Modifier.isStatic(it.modifiers) &&
                !it.isSynthetic &&
                !it.isBridge
        }

    /** Segments of an identifier chain, or null when it contains a call or an empty part. */
    fun segments(qualifier: String): List<String>? {
        val trimmed = qualifier.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parts = trimmed.split('.')
        if (parts.any { it.isEmpty() || it.contains('(') || it.contains(')') }) return null
        return parts.map(::unquote)
    }

    /** Backtick identifiers name a field as it is spelled inside the backticks. */
    private fun unquote(segment: String): String =
        if (segment.length >= 2 && segment.startsWith('`') && segment.endsWith('`')) {
            segment.substring(1, segment.length - 1)
        } else {
            segment
        }

    fun isMachineName(name: String): Boolean =
        name == "\$\$earlierScripts" || name == "main" || MACHINE_NAME.matches(name)

    /** `getX` → `x`; only `get`, because Kotlin keeps `isX` as the property name. */
    private fun getterProperty(name: String): String? {
        if (!name.startsWith("get") || name.length <= 3) return null
        return name.substring(3).replaceFirstChar { it.lowercase() }
    }

    /** The type and its superclasses, stopping before [Any] — its members are never the answer. */
    fun chainOf(type: Class<*>): Sequence<Class<*>> =
        generateSequence(type) { it.superclass }.takeWhile { it != Any::class.java }

    /** Every interface the type implements, transitively, nearest first. */
    fun interfacesOf(type: Class<*>): List<Class<*>> {
        val found = LinkedHashSet<Class<*>>()
        fun walk(current: Class<*>?) {
            if (current == null) return
            current.interfaces.forEach { walk(it); found += it }
            walk(current.superclass)
        }
        walk(type)
        return found.toList()
    }

    fun isZeroArgGetter(method: Method, name: String): Boolean =
        method.name == name && method.parameterCount == 0 && !Modifier.isStatic(method.modifiers)

    /** The handful of zero-argument methods Kotlin exposes as properties without `get`. */
    fun isMappedProperty(receiver: Any, name: String): Boolean = when (name) {
        "size" -> receiver is Collection<*> || receiver is Map<*, *> || receiver is CharSequence || receiver.javaClass.isArray
        "length" -> receiver is CharSequence || receiver.javaClass.isArray
        "name", "ordinal" -> receiver is Enum<*>
        else -> false
    }

    /**
     * Invokes [read] as-is first: a public member of a public class needs no `setAccessible`,
     * and on JDK 21 asking anyway is what a named module refuses. The second attempt serves
     * user classes with private fields, where the call is needed.
     */
    fun access(member: AccessibleObject, read: () -> Any?): Any? {
        runCatching { read() }.onSuccess { return it }
        return runCatching {
            member.isAccessible = true
            read()
        }.getOrNull()
    }

    /**
     * Folds a getter into its property (`getGreeting` → `greeting`) and drops a setter.
     * Fields are the user's `val`/`var`, so the property name is the one that appears in the
     * candidate list; `getGreeting` is Kotlin's plumbing.
     */
    fun addMethodName(into: MutableSet<String>, method: Method, properties: Set<String>) {
        val name = method.name
        if (name.startsWith("access$") || name.contains("\$default") || name.startsWith("lambda$")) return
        val property = getterProperty(name)
        if (property != null) {
            into += property
            return
        }
        if (name.startsWith("set") && name.length > 3) {
            val stripped = name.substring(3).replaceFirstChar { it.lowercase() }
            if (stripped in properties) return
        }
        into += name
    }
}
