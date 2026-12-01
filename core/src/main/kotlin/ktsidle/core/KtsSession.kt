package ktsidle.core

import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.arguments.K2JVMCompilerArguments
import org.jetbrains.kotlin.cli.common.arguments.parseCommandLineArguments
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.config.Services
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.URLClassLoader
import java.nio.file.Files

/** Public seam for executing a script. UI code depends on this, never on compiler classes. */
interface KtsSession {
    fun executeScript(source: String): ExecutionResult
}

data class ScriptDiagnostic(val message: String, val line: Int? = null, val column: Int? = null)

data class ExecutionResult(
    val stdout: String,
    val stderr: String,
    val errors: List<ScriptDiagnostic> = emptyList()
)

class DefaultKtsSession : KtsSession {

    override fun executeScript(source: String): ExecutionResult {
        val workDir = Files.createTempDirectory("kts-idle-").toFile()
        try {
            val sourceFile = File(workDir, "__KtsIdleScript.kt")
            sourceFile.writeText(wrapScript(source))

            val classesDir = File(workDir, "classes").apply { mkdirs() }
            val collector = CollectingMessageCollector()
            val arguments = parseCommandLineArguments(
                K2JVMCompilerArguments::class,
                listOf(
                    "-classpath", System.getProperty("java.class.path"),
                    "-jvm-target", "21",
                    "-d", classesDir.absolutePath,
                    sourceFile.absolutePath
                )
            )
            val outcome = K2JVMCompiler().exec(collector, Services.EMPTY, arguments)
            if (outcome != ExitCode.OK || collector.hasErrors()) {
                return ExecutionResult(stdout = "", stderr = "", errors = collector.diagnostics)
            }

            return runCompiledScript(classesDir)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun runCompiledScript(classesDir: File): ExecutionResult {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err
        var errors: List<ScriptDiagnostic> = emptyList()
        try {
            System.setOut(PrintStream(out, true, "UTF-8"))
            System.setErr(PrintStream(err, true, "UTF-8"))
            URLClassLoader(arrayOf(classesDir.toURI().toURL()), DefaultKtsSession::class.java.classLoader).use { loader ->
                val scriptClass = loader.loadClass("__KtsIdleScript")
                scriptClass.getMethod("main", Array<String>::class.java).invoke(null, emptyArray<String>())
            }
        } catch (e: java.lang.reflect.InvocationTargetException) {
            val cause = e.targetException ?: e
            errors = listOf(ScriptDiagnostic("${cause::class.java.simpleName}: ${cause.message.orEmpty()}"))
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }
        return ExecutionResult(stdout = out.toString("UTF-8"), stderr = err.toString("UTF-8"), errors = errors)
    }
}

private fun wrapScript(source: String): String = buildString {
    appendLine("object __KtsIdleScript {")
    appendLine("  @JvmStatic fun main(args: Array<String>) {")
    appendLine(source)
    appendLine("  }")
    appendLine("}")
}

private class CollectingMessageCollector : MessageCollector {
    val diagnostics = mutableListOf<ScriptDiagnostic>()

    override fun clear() {
        diagnostics.clear()
    }

    override fun hasErrors() = diagnostics.isNotEmpty()

    override fun report(severity: CompilerMessageSeverity, message: String, location: CompilerMessageSourceLocation?) {
        if (severity == CompilerMessageSeverity.ERROR) {
            // The generated wrapper adds two lines before user source (ADR-0013).
            val userLine = location?.line?.let { (it - 2).coerceAtLeast(1) }
            diagnostics += ScriptDiagnostic(message, userLine, location?.column)
        }
    }
}
