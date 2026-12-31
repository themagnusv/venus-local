package dev.magnusv.venuslocal.server.hub.peer

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.Base64

/**
 * The small files both servers keep the same: the batteries' backups (a battery restores the one it
 * fetches, so an old one would bring old settings back), captured replies, the page's settings and
 * the web password's hash. The one changed last wins.
 */
internal class PeerFiles(
    private val dir: Path,
    /** Files this server must not take, e.g. the password while `.env` sets it. */
    private val keeps: (name: String) -> Boolean = { false },
    /** A file came from the other server and is in place. */
    private val taken: (name: String) -> Unit = {},
) {
    /**
     * A server that has never recorded a battery only just joined: its files are what it made up at its
     * start, so they count as the oldest there are, whatever their date.
     */
    @Volatile var newcomer = false

    fun marks(): List<FileMark> = names().mapNotNull { name ->
        runCatching { FileMark(name, changedAt(name), hash(Files.readAllBytes(dir.resolve(name)))) }.getOrNull()
    }

    /** Changes with any change to a file; cheap enough to look at every second. */
    fun stamp(): String = names().joinToString { name -> "$name=${runCatching { Files.getLastModifiedTime(dir.resolve(name)) }.getOrNull()}" }

    /** Files here that are newer than the other server's, or that it doesn't have. */
    fun newerThan(theirs: List<FileMark>): List<FileContent> {
        val known = theirs.associateBy { it.name }
        return marks().filter { mine -> known[mine.name]?.let { it.hash != mine.hash && mine.at > it.at } ?: true }
            .mapNotNull { runCatching { FileContent(it.name, it.at, Base64.getEncoder().encodeToString(Files.readAllBytes(dir.resolve(it.name)))) }.getOrNull() }
    }

    fun take(files: List<FileContent>) {
        for (file in files) {
            if (!isShared(file.name) || keeps(file.name)) continue
            val target = dir.resolve(file.name)
            val content = Base64.getDecoder().decode(file.content)
            // It may have changed here since the request went out.
            if (Files.exists(target) && (changedAt(file.name) >= file.at || hash(Files.readAllBytes(target)) == hash(content))) continue
            Files.createDirectories(target.parent)
            val temp = Files.createTempFile(target.parent, "peer", ".tmp", *OWNER_ONLY)
            try {
                Files.write(temp, content)
                Files.setLastModifiedTime(temp, FileTime.fromMillis(file.at))
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
            taken(file.name)
        }
    }

    private fun changedAt(name: String): Long = if (newcomer) 0 else Files.getLastModifiedTime(dir.resolve(name)).toMillis()

    private fun names(): List<String> = TOP.filter { Files.isRegularFile(dir.resolve(it)) } + FOLDERS.flatMap { folder ->
        val path = dir.resolve(folder)
        if (!Files.isDirectory(path)) emptyList()
        else Files.list(path).use { files -> files.map { "$folder/${it.fileName}" }.filter(::isShared).sorted().toList() }
    }

    companion object {
        const val SETTINGS = "settings.json"
        const val PASSWORD = "web-password"
        private val TOP = listOf(SETTINGS, PASSWORD)
        private val FOLDERS = listOf("backups", "captured")
        private val SHARED = Regex("^(settings\\.json|web-password|backups/[0-9A-Za-z]{8,64}\\.txt|captured/[a-z-]{1,40}\\.http)$")
        private val OWNER_ONLY = arrayOf(PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))

        /** Only these names, so what comes over the network can't be written anywhere else. */
        fun isShared(name: String) = SHARED.matches(name)

        private fun hash(content: ByteArray) = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    }
}
