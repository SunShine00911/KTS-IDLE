package ktsidle.core

import ktsidle.core.i18n.CoreText

import java.lang.reflect.AccessibleObject
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.jetbrains.kotlin.cli.common.repl.IReplStageState

private const val EARLIER_SCRIPTS = "\$\$earlierScripts"

/** REPL plumbing, never a name the user typed: `res0` / `getRes0` are result slots. */
private val MACHINE_NAME = Regex("(?:get)?[rR]es\\d+")

/**
 * What a live session's namespace can answer without compiling or running anything
 * (ADR-0050).
 *
 * The session's REPL history is a chain of snippet instances, not one object: Kotlin 2.4
 * compiles every line into its own `Line_N_main`, and the previous instances hang off a
 * synthetic `$$earlierScripts` array. Walking `superclass` therefore sees only the last
 * line — the first spike did exactly that and found one name. This object is the one place
 * that knows the chain, so the rest of the core never has to.
 *
 * Everything here is best-effort: a qualifier that cannot be read, a package-private JDK
 * class that refuses reflection, an array with no members — all of them answer "nothing".
 * A completion popup that fails to open is a minor annoyance; an exception thrown out of a
 * keystroke handler is not.
 */
object ScriptNamespace {

    /** The child caps its answer so a runaway namespace cannot flood a frame (ticket v6-01). */
    const val MAX_NAMES = 500

    /**
     * Every snippet instance still alive, newest first.
     *
     * The pair's runtime shape (`Pair<KClass, instance>`) is not public API — the declared
     * history item is `EvalClassWithInstanceAndLoader`. That is why a test pins "a name from
     * line 1 is visible on line N": a Kotlin upgrade breaks that test first.
     */
    fun instances(state: IReplStageState<*>): List<Any> = runCatching {
        val top = (state.history.peek()?.item as? Pair<*, *>)?.second ?: return@runCatching emptyList()
        (listOf(top) + earlierScripts(top).asReversed())
            .distinctBy { System.identityHashCode(it) }
    }.getOrDefault(emptyList())

    private fun earlierScripts(instance: Any): List<Any> = runCatching {
        val field = instance.javaClass.declaredFields.firstOrNull { it.name == EARLIER_SCRIPTS }
            ?: return@runCatching emptyList()
        field.isAccessible = true
        (field.get(instance) as? Array<*>)?.filterNotNull() ?: emptyList()
    }.getOrDefault(emptyList())

    /**
     * Names for [qualifier]: the session's own declarations when it is empty, otherwise the
     * members of the value it resolves to. A call-style qualifier (`bump()`, `xs.filter { }`)
     * is empty on purpose: resolving it would execute user code (ADR-0050).
     */
    fun complete(instances: List<Any>, qualifier: String): List<String> {
        val trimmed = qualifier.trim()
        if (trimmed.contains('(') || trimmed.contains(')')) return emptyList()
        val names = if (trimmed.isEmpty()) {
            topLevel(instances)
        } else {
            val value = resolve(instances, trimmed) ?: return emptyList()
            members(value)
        }
        return names.take(MAX_NAMES)
    }

    /** Top-level names: fields (`val`/`var`), public methods (`fun`) and declared classes. */
    private fun topLevel(instances: List<Any>): List<String> {
        val names = LinkedHashSet<String>()
        instances.forEach { instance ->
            val type = instance.javaClass
            val fields = type.declaredFields.filter { !it.isSynthetic }
            val properties = fields.map { it.name }.toSet()
            fields.forEach { names += it.name }
            type.declaredMethods
                .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && !it.isBridge }
                .forEach { addMethodName(names, it, properties) }
            type.declaredClasses
                .filter { !it.isSynthetic }
                .mapNotNull { it.simpleName?.takeIf(String::isNotBlank) }
                .forEach { names += it }
        }
        return names.filterNot(::isMachineName).sorted()
    }

    /** Members of an already-resolved value, read without evaluating anything further. */
    fun members(value: Any): List<String> = runCatching {
        val type = value.javaClass
        if (type.isArray) return@runCatching emptyList()
        val names = LinkedHashSet<String>()
        val fields = chainOf(type)
            .flatMap { it.declaredFields.toList() }
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
        val properties = fields.map { it.name }.toSet()
        fields.filter { Modifier.isPublic(it.modifiers) }.forEach { names += it.name }
        // `methods`, not `declaredMethods`: inherited and interface methods are exactly what
        // makes `xs.size` answerable on a package-private `Arrays$ArrayList`.
        type.methods
            .filter { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) }
            .filter { !it.isSynthetic && !it.isBridge && it.declaringClass != Any::class.java }
            .forEach { addMethodName(names, it, properties) }
        names.filterNot(::isMachineName).sorted()
    }.getOrDefault(emptyList())

    /**
     * Resolves `a.b.c` to a value using fields and zero-argument accessors only. Null means
     * "not resolvable", which includes a call-style segment by design.
     */
    fun resolve(instances: List<Any>, qualifier: String): Any? = runCatching {
        val segments = segments(qualifier) ?: return@runCatching null
        if (segments.isEmpty()) return@runCatching null
        var current: Any? = lookupRoot(instances, segments.first()) ?: return@runCatching null
        for (segment in segments.drop(1)) {
            val receiver = current ?: return@runCatching null
            current = readMember(receiver, segment) ?: return@runCatching null
        }
        current
    }.getOrNull()

    /**
     * One signature for [callee], or null when the target is not something callable.
     *
     * A class name (`Point`, a declared data class) degrades to `Point(...)`: the constructor
     * parameters are not available from the class object, and an empty hint still tells the
     * user this is a call. A value or property answers null — there is no call to describe.
     */
    fun callTip(instances: List<Any>, callee: String): String? = runCatching {
        val segments = segments(callee) ?: return@runCatching null
        if (segments.isEmpty()) return@runCatching null
        val name = segments.last()
        if (segments.size > 1) {
            val receiver = resolve(instances, segments.dropLast(1).joinToString("."))
                ?: return@runCatching null
            return@runCatching signature(name, methodsNamed(receiver.javaClass, name))
        }
        for (instance in instances) {
            val methods = methodsNamed(instance.javaClass, name)
            if (methods.isNotEmpty()) return@runCatching signature(name, methods)
        }
        val declared = instances.asSequence()
            .flatMap { it.javaClass.declaredClasses.asSequence() }
            .firstOrNull { it.simpleName == name }
        declared?.let { "$name(...)" }
    }.getOrNull()

    /** The first overload plus a count, which is the v6 answer to "how many are there" (Q3). */
    private fun signature(name: String, methods: List<Method>): String? {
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
    private fun methodsNamed(type: Class<*>, name: String): List<Method> =
        type.methods.filter {
            it.name == name &&
                Modifier.isPublic(it.modifiers) &&
                !Modifier.isStatic(it.modifiers) &&
                !it.isSynthetic &&
                !it.isBridge
        }

    private fun lookupRoot(instances: List<Any>, name: String): Any? {
        for (instance in instances) {
            val field = instance.javaClass.declaredFields.firstOrNull { it.name == name } ?: continue
            val value = access(field) { field.get(instance) }
            if (value != null) return value
        }
        return null
    }

    /**
     * Reads `name` off [receiver]: field first, then `getX` / `isX` / `x`. The interface
     * fallback is what makes `listOf(1,2,3).size` work — the runtime class is
     * `java.util.Arrays$ArrayList`, not public, and JDK 21 refuses to make it accessible.
     */
    private fun readMember(receiver: Any, name: String): Any? {
        val type = receiver.javaClass
        val field = chainOf(type).flatMap { it.declaredFields.asSequence() }.firstOrNull { it.name == name }
        if (field != null) {
            val value = access(field) { field.get(receiver) }
            if (value != null) return value
        }
        val capitalised = name.replaceFirstChar { it.uppercase() }
        for (methodName in listOf("get$capitalised", "is$capitalised", name)) {
            val method = type.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }
                ?: chainOf(type).flatMap { it.declaredMethods.asSequence() }
                    .firstOrNull { it.name == methodName && it.parameterCount == 0 }
                ?: continue
            val callable = if (Modifier.isPublic(method.declaringClass.modifiers)) {
                method
            } else {
                interfacesOf(type).flatMap { it.methods.asSequence() }
                    .firstOrNull { it.name == methodName && it.parameterCount == 0 } ?: method
            }
            val value = runCatching { callable.invoke(receiver) }.getOrNull()
                ?: access(callable) { callable.invoke(receiver) }
            if (value != null) return value
        }
        return null
    }

    /**
     * Invokes [read] as-is first: a public member of a public class needs no `setAccessible`,
     * and on JDK 21 asking anyway is what a named module refuses. The second attempt serves
     * user classes with private fields, where the call is needed.
     */
    private fun access(member: AccessibleObject, read: () -> Any?): Any? {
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
    private fun addMethodName(into: MutableSet<String>, method: Method, properties: Set<String>) {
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

/** Segments of an identifier chain, or null when it contains a call or an empty part. */
private fun segments(qualifier: String): List<String>? {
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

private fun isMachineName(name: String): Boolean =
    name == EARLIER_SCRIPTS || name == "main" || MACHINE_NAME.matches(name)

/** `getX` → `x`; only `get`, because Kotlin keeps `isX` as the property name. */
private fun getterProperty(name: String): String? {
    if (!name.startsWith("get") || name.length <= 3) return null
    return name.substring(3).replaceFirstChar { it.lowercase() }
}

/** The type and its superclasses, stopping before [Any] — its members are never the answer. */
private fun chainOf(type: Class<*>): Sequence<Class<*>> =
    generateSequence(type) { it.superclass }.takeWhile { it != Any::class.java }

/** Every interface the type implements, transitively, nearest first. */
private fun interfacesOf(type: Class<*>): List<Class<*>> {
    val found = LinkedHashSet<Class<*>>()
    fun walk(current: Class<*>?) {
        if (current == null) return
        current.interfaces.forEach { walk(it); found += it }
        walk(current.superclass)
    }
    walk(type)
    return found.toList()
}
