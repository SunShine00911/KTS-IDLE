package ktsidle.core

import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.jetbrains.kotlin.cli.common.repl.IReplStageState

private const val EARLIER_SCRIPTS = "\$\$earlierScripts"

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

    /** Members of an already-resolved value, read without evaluating anything further. */
    fun members(value: Any): List<String> = runCatching {
        val type = value.javaClass
        if (type.isArray) return@runCatching emptyList()
        val names = LinkedHashSet<String>()
        val fields = ScriptNamespaceSupport.chainOf(type)
            .flatMap { it.declaredFields.toList() }
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
        val properties = fields.map { it.name }.toSet()
        fields.filter { Modifier.isPublic(it.modifiers) }.forEach { names += it.name }
        // `methods`, not `declaredMethods`: inherited and interface methods are exactly what
        // makes `xs.size` answerable on a package-private `Arrays$ArrayList`.
        type.methods
            .filter { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) }
            .filter { !it.isSynthetic && !it.isBridge && it.declaringClass != Any::class.java }
            .forEach { ScriptNamespaceSupport.addMethodName(names, it, properties) }
        names.filterNot(ScriptNamespaceSupport::isMachineName).sorted()
    }.getOrDefault(emptyList())

    /**
     * Resolves `a.b.c` to a value using fields and zero-argument accessors only. Null means
     * "not resolvable", which includes a call-style segment by design.
     */
    fun resolve(instances: List<Any>, qualifier: String): Any? = runCatching {
        val segments = ScriptNamespaceSupport.segments(qualifier) ?: return@runCatching null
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
        val segments = ScriptNamespaceSupport.segments(callee) ?: return@runCatching null
        if (segments.isEmpty()) return@runCatching null
        val name = segments.last()
        if (segments.size > 1) {
            val receiver = resolve(instances, segments.dropLast(1).joinToString("."))
                ?: return@runCatching null
            return@runCatching ScriptNamespaceSupport.signature(
                name,
                ScriptNamespaceSupport.methodsNamed(receiver.javaClass, name)
            )
        }
        for (instance in instances) {
            val methods = ScriptNamespaceSupport.methodsNamed(instance.javaClass, name)
            if (methods.isNotEmpty()) return@runCatching ScriptNamespaceSupport.signature(name, methods)
        }
        val declared = instances.asSequence()
            .flatMap { it.javaClass.declaredClasses.asSequence() }
            .firstOrNull { it.simpleName == name }
        declared?.let { "$name(...)" }
    }.getOrNull()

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
                .forEach { ScriptNamespaceSupport.addMethodName(names, it, properties) }
            type.declaredClasses
                .filter { !it.isSynthetic }
                .mapNotNull { it.simpleName?.takeIf(String::isNotBlank) }
                .forEach { names += it }
        }
        return names.filterNot(ScriptNamespaceSupport::isMachineName).sorted()
    }

    /**
     * Stops at the newest instance that declares [name], even when its value is null: a later
     * `val x: String? = null` shadows an earlier non-null `x` instead of falling back to it.
     */
    private fun lookupRoot(instances: List<Any>, name: String): Any? {
        for (instance in instances) {
            val field = instance.javaClass.declaredFields.firstOrNull { it.name == name } ?: continue
            return ScriptNamespaceSupport.access(field) { field.get(instance) }
        }
        return null
    }

    /**
     * Reads `name` off [receiver]: an existing field wins even when its value is null; only
     * when no field exists does the property-getter fallback run. The interface fallback is
     * what makes `listOf(1,2,3).size` work — the runtime class is `java.util.Arrays$ArrayList`,
     * not public, and JDK 21 refuses to make it accessible.
     */
    private fun readMember(receiver: Any, name: String): Any? {
        val field = ScriptNamespaceSupport.chainOf(receiver.javaClass)
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { it.name == name }
        if (field != null) return ScriptNamespaceSupport.access(field) { field.get(receiver) }
        return readAccessor(receiver, name)
    }

    /**
     * Property getters only: `getX`, `isX`, and the boolean form `isX` written as the
     * property name itself. A bare-name fallback invoked whatever zero-argument method
     * happened to carry the segment's name — `t.join.` hung the host, `f.delete.` deleted
     * a file. Methods that Kotlin maps to a property without a getter prefix (`size`,
     * `length`, enum `name`/`ordinal`) are listed explicitly, never guessed.
     */
    private fun readAccessor(receiver: Any, name: String): Any? {
        for (methodName in accessorNames(receiver, name)) {
            val method = findGetter(receiver.javaClass, methodName)
            val value = if (method == null) null else invokeGetter(receiver, method)
            if (value != null) return value
        }
        return null
    }

    private fun accessorNames(receiver: Any, name: String): List<String> {
        val capitalised = name.replaceFirstChar { it.uppercase() }
        val names = mutableListOf("get$capitalised", "is$capitalised")
        if (name.length > 2 && name.startsWith("is") && name[2].isUpperCase()) names += name
        if (ScriptNamespaceSupport.isMappedProperty(receiver, name)) names += name
        return names
    }

    private fun findGetter(type: Class<*>, methodName: String): Method? =
        type.methods.firstOrNull { ScriptNamespaceSupport.isZeroArgGetter(it, methodName) }
            ?: ScriptNamespaceSupport.chainOf(type).flatMap { it.declaredMethods.asSequence() }
                .firstOrNull { ScriptNamespaceSupport.isZeroArgGetter(it, methodName) }

    private fun invokeGetter(receiver: Any, method: Method): Any? {
        val callable = if (Modifier.isPublic(method.declaringClass.modifiers)) {
            method
        } else {
            ScriptNamespaceSupport.interfacesOf(receiver.javaClass).flatMap { it.methods.asSequence() }
                .firstOrNull { ScriptNamespaceSupport.isZeroArgGetter(it, method.name) } ?: method
        }
        return runCatching { callable.invoke(receiver) }.getOrNull()
            ?: ScriptNamespaceSupport.access(callable) { callable.invoke(receiver) }
    }
}

/**
 * The snippet instances this one replaced: Kotlin keeps them in a synthetic
 * `$$earlierScripts` field, newest first once reversed.
 */
private fun earlierScripts(instance: Any): List<Any> = runCatching {
    val field = instance.javaClass.declaredFields.firstOrNull { it.name == EARLIER_SCRIPTS }
        ?: return@runCatching emptyList()
    field.isAccessible = true
    (field.get(instance) as? Array<*>)?.filterNotNull() ?: emptyList()
}.getOrDefault(emptyList())
