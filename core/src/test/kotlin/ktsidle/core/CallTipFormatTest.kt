package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Signature formatting for call tips (ticket v6-03); no session, no Swing. */
class CallTipFormatTest {

    /**
     * Real functions, so the parameters are real [kotlin.reflect.KParameter]s. They are read
     * through reflection, never called, so every parameter looks unused to the linter.
     */
    @Suppress("UnusedParameter")
    private object Signatures {
        fun plain(a: Int, b: String) = Unit
        fun withDefault(times: Int = 1) = Unit
        fun varargs(vararg items: String) = Unit
        fun generic(value: List<String>) = Unit
        fun <T> identity(value: T): T = value
        fun empty() = Unit
    }

    private fun parameters(name: String) = Signatures::class.members
        .first { it.name == name }
        .parameters
        .drop(1)

    @Test
    fun `plain parameters keep their names and simple types`() {
        assertEquals("fun plain(a: Int, b: String)", CallTip.format("plain", parameters("plain")))
    }

    @Test
    fun `a default value is marked without being evaluated`() {
        assertEquals("fun withDefault(times: Int = …)", CallTip.format("withDefault", parameters("withDefault")))
    }

    @Test
    fun `vararg keeps its keyword`() {
        assertEquals("fun varargs(vararg items: String)", CallTip.format("varargs", parameters("varargs")))
    }

    @Test
    fun `generic arguments print simple names`() {
        assertEquals("fun generic(value: List<String>)", CallTip.format("generic", parameters("generic")))
    }

    @Test
    fun `a type variable prints its declared name`() {
        assertEquals("fun identity(value: T)", CallTip.format("identity", parameters("identity")))
    }

    @Test
    fun `no parameters still shows the parentheses`() {
        assertEquals("fun empty()", CallTip.format("empty", parameters("empty")))
    }

    @Test
    fun `a null name has no tip`() {
        assertNull(CallTip.format(null, parameters("plain")))
    }
}
