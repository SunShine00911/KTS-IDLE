package ktsidle.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Read-only view of the user-level Maven cache that backs `@file:DependsOn` (ADR-0006).
 * Exposed at the :core seam so cache reuse and Reset retention are observable without
 * reaching into compiler internals.
 */
interface DependencyCache {
    /** Cached jar for a `group:artifact:version` coordinate, or null when it is absent. */
    fun artifact(coordinate: String): Path?

    companion object {
        /** The Maven local repository used by the scripting host. */
        fun local(): DependencyCache =
            MavenLocalCache(Paths.get(System.getProperty("user.home"), ".m2", "repository"))
    }
}

internal class MavenLocalCache(private val root: Path) : DependencyCache {
    override fun artifact(coordinate: String): Path? {
        val parsed = MavenCoordinate.parse(coordinate) ?: return null
        val jar = root.resolve(parsed.repositoryPath)
        return jar.takeIf { Files.isRegularFile(it) }
    }
}
