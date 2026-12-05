package io.github.mangi.eta.agent.github

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/** All credential I/O runs as Eta, with no fallback to a privileged repair. */
internal class ProotGitHubCredentials(private val filesDir: Path, rootfs: Path) {
    private val relativeRoot = filesDir.relativize(rootfs).also { path ->
        require(path.nameCount > 0 && path.none { it.toString() in setOf("", ".", "..") })
    }

    fun write(login: String, credentials: String, ghHosts: String?) = withHome { base, home ->
        val configPath = Path.of(".gitconfig")
        val config = home.readConfig(configPath)
        val additions = buildString {
            if (!config.contains("credential \"https://github.com\"")) {
                append("\n[credential \"https://github.com\"]\n\thelper = store\n")
            }
            if (!config.lineSequence().any { it.trimStart().startsWith("email") }) {
                append("\n[user]\n\tname = $login\n\temail = $login@users.noreply.github.com\n")
            }
        }
        withGh(base, home, create = ghHosts != null) { gh ->
            val credentialsPath = Path.of(".git-credentials")
            val hostsPath = Path.of("hosts.yml")
            home.requireRegularOrMissing(credentialsPath)
            if (ghHosts != null) gh?.requireRegularOrMissing(hostsPath)
            // Replace inodes rather than opening legacy root-owned credentials for writing.
            // .gitconfig must be readable to preserve existing settings; otherwise fail closed.
            replace(base, home, configPath, config + additions)
            replace(base, home, credentialsPath, credentials)
            if (ghHosts != null && gh != null) replace(base, gh, hostsPath, ghHosts)
        }
    }

    fun clear() = withHome { base, home ->
        home.deleteIfPresent(Path.of(".git-credentials"))
        withGh(base, home, create = false) { it?.deleteIfPresent(Path.of("hosts.yml")) }
    }

    private fun withHome(action: (SecureDirectoryStream<Path>, SecureDirectoryStream<Path>) -> Unit) {
        Files.newDirectoryStream(filesDir).use { stream ->
            val base = stream as? SecureDirectoryStream<Path> ?: throw IOException("Secure directory operations unavailable")
            fun descend(dir: SecureDirectoryStream<Path>, index: Int) {
                if (index == relativeRoot.nameCount) {
                    dir.newDirectoryStream(Path.of("root"), NOFOLLOW_LINKS).use { action(base, it) }
                } else {
                    dir.newDirectoryStream(relativeRoot.getName(index), NOFOLLOW_LINKS).use { descend(it, index + 1) }
                }
            }
            descend(base, 0)
        }
    }

    private fun withGh(
        base: SecureDirectoryStream<Path>,
        home: SecureDirectoryStream<Path>,
        create: Boolean,
        action: (SecureDirectoryStream<Path>?) -> Unit,
    ) {
        openDirectory(base, home, Path.of(".config"), create).use { config ->
            if (config == null) action(null)
            else openDirectory(base, config, Path.of("gh"), create).use(action)
        }
    }

    private fun openDirectory(
        base: SecureDirectoryStream<Path>, parent: SecureDirectoryStream<Path>, name: Path, create: Boolean,
    ): SecureDirectoryStream<Path>? {
        try {
            return parent.newDirectoryStream(name, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            if (!create) return null
        }
        // Java's secure stream has no mkdirat. Stage under the app's filesDir, then move via dirfds.
        val staged = Files.createTempDirectory(filesDir, ".eta-gh-", mode("rwx------")).fileName
        var moved = false
        try {
            base.move(staged, parent, name)
            moved = true
        } finally {
            if (!moved) base.deleteDirectory(staged)
        }
        return parent.newDirectoryStream(name, NOFOLLOW_LINKS)
    }

    private fun SecureDirectoryStream<Path>.requireRegularOrMissing(name: Path): Boolean {
        val view = getFileAttributeView(name, BasicFileAttributeView::class.java, NOFOLLOW_LINKS)
        val attributes = try {
            view.readAttributes()
        } catch (_: NoSuchFileException) {
            return false
        }
        if (!attributes.isRegularFile) throw IOException("Not a regular file")
        return true
    }

    private fun SecureDirectoryStream<Path>.readConfig(name: Path): String {
        if (!requireRegularOrMissing(name)) return ""
        return newByteChannel(name, setOf(READ, NOFOLLOW_LINKS)).use { channel ->
            val bytes = Channels.newInputStream(channel).readNBytes(MAX_GIT_CONFIG_BYTES + 1)
            if (bytes.size > MAX_GIT_CONFIG_BYTES) throw IOException("Git configuration too large")
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        }
    }

    private fun replace(base: SecureDirectoryStream<Path>, dir: SecureDirectoryStream<Path>, name: Path, text: String) {
        val staged = Path.of(".eta-github-${UUID.randomUUID()}.tmp")
        val channel = base.newByteChannel(staged, setOf(CREATE_NEW, WRITE, NOFOLLOW_LINKS), mode("rw-------"))
        var moved = false
        try {
            channel.use {
                val bytes = ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8))
                while (bytes.hasRemaining()) it.write(bytes)
            }
            base.move(staged, dir, name)
            moved = true
        } finally {
            if (!moved) base.deleteIfPresent(staged)
        }
    }

    private fun SecureDirectoryStream<Path>.deleteIfPresent(name: Path) {
        try {
            deleteFile(name)
        } catch (_: NoSuchFileException) {
            // Already absent.
        }
    }

    private companion object {
        const val MAX_GIT_CONFIG_BYTES = 1024 * 1024
        fun mode(value: String) = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(value))
    }
}
