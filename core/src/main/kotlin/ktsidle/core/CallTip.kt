package ktsidle.core

import java.lang.reflect.Method
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.jvm.kotlinFunction

/**
 * One line of parameter hints for a call site (ticket v6-03).
 *
 * The formatting lives in the core because it is the only side that has the [KParameter]s:
 * Java reflection reports `arg0`, `arg1`, and a library method has no metadata at all. The
 * window only paints the finished string, which keeps it from growing a second opinion about
 * what a signature looks like.
 */
object CallTip {

    /**
     * A signature for [name] and [parameters], or null when there is no name to show.
     *
     * A function without parameters still gets its parentheses (`fun tick()`): the hint is
     * answering "how many arguments", and `fun tick` would not say that.
     */
    fun format(name: String?, parameters: List<KParameter>): String? {
        if (name == null) return null
        val body = parameters.mapIndexed { index, parameter ->
            val vararg = if (parameter.isVararg) "vararg " else ""
            val default = if (parameter.isOptional) " = …" else ""
            "$vararg${parameter.name ?: "arg$index"}: ${declaredType(parameter)}$default"
        }
        return "fun $name(${body.joinToString(", ")})"
    }

    /**
     * A `vararg` parameter's `KType` is `Array<T>`, but the signature the user sees is the
     * element type — `vararg items: String`, never `vararg items: Array<String>`.
     */
    private fun declaredType(parameter: KParameter): String {
        if (!parameter.isVararg) return render(parameter.type)
        val element = parameter.type.arguments.firstOrNull()?.type
        return element?.let(::render) ?: render(parameter.type)
    }

    /**
     * The signature of a reflected method. Kotlin metadata gives parameter names and
     * defaults; a Java method has neither, so it degrades to `name(...)` — the same retreat
     * IDLE takes when it cannot read `__doc__` (`calltip.py`).
     */
    fun forMethod(name: String, method: Method): String {
        val function = runCatching { method.kotlinFunction }.getOrNull() ?: return "$name(...)"
        // parameters[0] is the dispatch receiver (the script instance the function lives on).
        // Printing it would name a parameter the user never wrote.
        val parameters = function.parameters.drop(1)
        return format(name, parameters) ?: "$name(...)"
    }

    /** Kotlin's fully-qualified names read as noise in a one-line hint; simple names do not. */
    private fun render(type: KType): String {
        if (type.classifier is KTypeParameter) {
            val name = (type.classifier as KTypeParameter).name
            return name + if (type.isMarkedNullable) "?" else ""
        }
        val base = when (val classifier = type.classifier) {
            is KClass<*> -> classifier.simpleName ?: classifier.java.simpleName
            null -> type.toString().substringBefore('<')
            else -> type.toString()
        }
        val arguments = if (type.arguments.isEmpty()) {
            ""
        } else {
            type.arguments.joinToString(", ", "<", ">") { argument ->
                argument.type?.let(::render) ?: "*"
            }
        }
        return base + arguments + if (type.isMarkedNullable) "?" else ""
    }
}
