package dev.magnusv.venuslocal.server.api.auth

import java.nio.ByteBuffer
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Who may use the API. Programs send `Authorization: Bearer <API_TOKEN>`. A browser signs in once with
 * the token or the web password and gets a session cookie, since its event stream (`EventSource`) can't
 * send headers. With neither the API is open; then the first visitor of the web UI may choose the
 * password ([setPassword]), once.
 *
 * The web password is kept only as a hash, in [passwordFile]. `WEB_PASSWORD` from the environment is
 * hashed into it at start: it wins (and can't be changed in the page meanwhile), and keeps working
 * after the line is removed from `.env`. Otherwise the signed-in user may change it ([changePassword]).
 *
 * Sessions last [SESSION_LIFE] from their last use and survive restarts: only a hash of each is kept,
 * in [sessionsFile]. Wrong passwords are not rate-limited: each try costs a slow hash ([ROUNDS]),
 * which is what keeps guessing slow.
 */
class ApiAuth(
    private val token: String?,
    password: String?,
    private val sessionsFile: Path? = null,
    private val passwordFile: Path? = null,
    private val clock: () -> Instant = Instant::now,
) {
    private val sessions = ConcurrentHashMap<String, Instant>().also { it.putAll(load()) }
    private val random = SecureRandom()

    /** `pbkdf2-sha256$rounds$salt$hash`, or null while no web password exists. */
    @Volatile private var passwordHash: String? = passwordFile?.let(::readPassword)

    init {
        if (password != null && passwordHash?.let { verify(password, it) } != true) {
            passwordHash = hashPassword(password)
            passwordFile?.let { write(it, passwordHash!!, replace = true) }
        }
    }

    /** Asked on every call: a password chosen in the page takes effect at once. */
    val required: Boolean get() = token != null || passwordHash != null

    /** Until the web password exists: the first visit (or the installer) chooses it, also next to a token. */
    val canSetPassword: Boolean get() = passwordHash == null

    val passwordSet: Boolean get() = passwordHash != null

    /** `WEB_PASSWORD` is set: `.env` decides the password. */
    val passwordLocked: Boolean = password != null

    /**
     * `Authorization: Bearer <API_TOKEN>`, or the web password in its place: the app has one field for
     * either, so choosing a password in the web page doesn't lock the app out. A password once checked
     * is remembered (as a hash, until it changes), since checking it is slow on purpose.
     */
    fun bearerOk(header: String?): Boolean {
        if (header == null || !header.startsWith("Bearer ")) return false
        val secret = header.removePrefix("Bearer ")
        if (token != null && constantEquals(secret, token)) return true
        val stored = passwordHash ?: return false
        val key = hash("$stored|$secret")
        if (key in checkedBearers) return true
        if (!verify(secret, stored)) return false
        checkedBearers += key
        return true
    }

    /** Hashes of bearer passwords already checked against the current password hash (a new password leaves them unmatched). */
    private val checkedBearers = ConcurrentHashMap.newKeySet<String>()

    /** Whether [session] is signed in; each use moves its expiry on. */
    fun sessionOk(session: String?): Boolean {
        if (session == null) return false
        val key = hash(session)
        val now = clock()
        val lastUsed = sessions[key] ?: return false
        if (Duration.between(lastUsed, now) > SESSION_LIFE) {
            sessions.remove(key)
            save()
            return false
        }
        // Only while it still exists: a password change that ended it a moment ago must not be undone.
        // Written at most hourly: the file is for surviving restarts, not for the exact minute.
        if (sessions.computeIfPresent(key) { _, _ -> now } == null) return false
        if (Duration.between(lastUsed, now) > Duration.ofHours(1)) save()
        return true
    }

    sealed interface SignIn {
        data class Ok(val session: String) : SignIn
        data object Wrong : SignIn
    }

    fun signIn(secret: String): SignIn {
        val right = (token != null && constantEquals(secret, token)) || passwordHash?.let { verify(secret, it) } == true
        return if (right) SignIn.Ok(newSession(clock())) else SignIn.Wrong
    }

    sealed interface SetPassword {
        data class Ok(val session: String) : SetPassword
        data object TooShort : SetPassword
        /** A password or token exists already (or another browser was quicker). */
        data object NotAllowed : SetPassword
    }

    /** The first visitor's password, while the API is open; signs that browser in. */
    @Synchronized
    fun setPassword(password: String): SetPassword {
        if (password.length < MIN_PASSWORD) return SetPassword.TooShort
        if (!canSetPassword) return SetPassword.NotAllowed
        val hashed = hashPassword(password)
        val file = passwordFile
        if (file != null && !write(file, hashed, replace = false)) return SetPassword.NotAllowed
        passwordHash = hashed
        return SetPassword.Ok(newSession(clock()))
    }

    sealed interface ChangePassword {
        data class Ok(val session: String) : ChangePassword
        data object TooShort : ChangePassword
        data object Wrong : ChangePassword
        /** No web password to change, or `WEB_PASSWORD` sets it. */
        data object NotAllowed : ChangePassword
    }

    /** Replaces the web password when [current] is right. Every session ends; the caller gets a new one. */
    @Synchronized
    fun changePassword(current: String, password: String): ChangePassword {
        val stored = passwordHash
        if (stored == null || passwordLocked) return ChangePassword.NotAllowed
        val now = clock()
        if (!verify(current, stored)) return ChangePassword.Wrong
        if (password.length < MIN_PASSWORD) return ChangePassword.TooShort
        val hashed = hashPassword(password)
        passwordFile?.let { write(it, hashed, replace = true) }
        passwordHash = hashed
        sessions.clear()
        return ChangePassword.Ok(newSession(now))
    }

    /** The other of two servers replaced the password file: that password counts from now on, and every session ends. */
    @Synchronized
    fun reloadPassword() {
        val file = passwordFile ?: return
        val now = readPassword(file) ?: return
        if (passwordLocked || now == passwordHash) return
        val first = passwordHash == null
        passwordHash = now
        if (!first) { sessions.clear(); save() }
    }

    private fun newSession(now: Instant): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val session = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        sessions[hash(session)] = now
        save()
        return session
    }

    /**
     * Owner-only from the start. [replace] writes a temporary file and moves it over, so a crash never
     * leaves half a hash; otherwise the file is created only if it doesn't exist yet (false when it did).
     */
    private fun write(file: Path, content: String, replace: Boolean): Boolean = try {
        Files.createDirectories(file.parent)
        val bytes = (content + "\n").toByteArray()
        if (replace) {
            val tmp = file.resolveSibling("${file.fileName}.tmp")
            Files.deleteIfExists(tmp)
            writePrivate(tmp, bytes)
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } else {
            writePrivate(file, bytes)
        }
        true
    } catch (_: FileAlreadyExistsException) {
        false
    }

    private fun writePrivate(file: Path, bytes: ByteArray) {
        val options = setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        val channel = if (file.fileSystem.supportedFileAttributeViews().contains("posix")) {
            Files.newByteChannel(file, options, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } else {
            Files.newByteChannel(file, options)
        }
        channel.use { it.write(ByteBuffer.wrap(bytes)) }
    }

    private fun hashPassword(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val b64 = Base64.getEncoder()
        return "pbkdf2-sha256\$$ROUNDS\$${b64.encodeToString(salt)}\$${b64.encodeToString(pbkdf2(password, salt, ROUNDS))}"
    }

    private fun verify(password: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2-sha256") return false
        val rounds = parts[1].toIntOrNull() ?: return false
        val b64 = Base64.getDecoder()
        return MessageDigest.isEqual(pbkdf2(password, b64.decode(parts[2]), rounds), b64.decode(parts[3]))
    }

    private fun pbkdf2(password: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded

    fun signOut(session: String?) {
        if (session != null && sessions.remove(hash(session)) != null) save()
    }

    /** Missing means no password yet; a file that can't be read stops the start rather than opening the API. */
    private fun readPassword(file: Path): String? = try {
        Files.readString(file).trim().ifEmpty { null }
    } catch (_: NoSuchFileException) {
        null
    }

    private fun load(): Map<String, Instant> = runCatching {
        Files.readAllLines(sessionsFile!!).mapNotNull { line ->
            val (key, at) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            key to Instant.parse(at)
        }.toMap()
    }.getOrDefault(emptyMap())

    @Synchronized
    private fun save() {
        val file = sessionsFile ?: return
        runCatching {
            Files.createDirectories(file.parent)
            val tmp = file.resolveSibling("${file.fileName}.tmp")
            Files.writeString(tmp, sessions.entries.joinToString("") { "${it.key} ${it.value}\n" })
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private fun hash(session: String): String =
        MessageDigest.getInstance("SHA-256").digest(session.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun constantEquals(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    companion object {
        const val COOKIE = "venus_session"
        /** Changes made with the session cookie must carry this header; another site can't add it without asking first. */
        const val CSRF_HEADER = "X-Requested-With"
        val SESSION_LIFE: Duration = Duration.ofDays(30)
        const val MIN_PASSWORD = 8
        const val ROUNDS = 210_000
    }
}
