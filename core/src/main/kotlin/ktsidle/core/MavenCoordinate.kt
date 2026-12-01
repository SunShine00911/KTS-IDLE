package ktsidle.core

/** A `group:artifact:version` coordinate; the only dependency grammar KTS IDLE accepts in v1. */
internal data class MavenCoordinate(
    val group: String,
    val artifact: String,
    val version: String
) {
    val jarFileName: String get() = "$artifact-$version.jar"

    /** Path inside a Maven repository, relative to its root. */
    val repositoryPath: String
        get() = "${group.replace('.', '/')}/$artifact/$version/$jarFileName"

    companion object {
        // Maven identifiers are letters, digits and . _ -; this also keeps repository
        // paths from escaping the cache root via separators.
        private val SEGMENT = Regex("[A-Za-z0-9._-]+")

        fun parse(value: String): MavenCoordinate? {
            val parts = value.split(':')
            if (parts.size != 3 || parts.any { !SEGMENT.matches(it) }) return null
            return MavenCoordinate(parts[0], parts[1], parts[2])
        }
    }
}
