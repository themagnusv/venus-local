package dev.magnusv.venuslocal.server.hub.peer

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * What two servers say to each other, sealed with a key both make from PEER_SECRET (AES-256-GCM).
 * They exchange the battery's backup, with its Wi-Fi password, and the integrations' tokens over plain
 * HTTP, so being able to open a message is also the proof of who sent it. A reply is bound to the
 * request it answers: an old one can't be passed off as new.
 */
class PeerSeal(secret: String) {
    private val key = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(secret.toCharArray(), "venus-local peer v1".toByteArray(), ROUNDS, 256)).encoded,
        "AES",
    )
    private val random = SecureRandom()

    fun sealRequest(plain: ByteArray): ByteArray = seal(plain, REQUEST)

    fun openRequest(sealed: ByteArray): ByteArray? = open(sealed, REQUEST)

    fun sealReply(plain: ByteArray, sealedRequest: ByteArray): ByteArray = seal(plain, replyTo(sealedRequest))

    fun openReply(sealed: ByteArray, sealedRequest: ByteArray): ByteArray? = open(sealed, replyTo(sealedRequest))

    private fun seal(plain: ByteArray, context: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce, context).doFinal(plain)
    }

    /** Null when it wasn't sealed with this secret, or for something else. */
    private fun open(sealed: ByteArray, context: ByteArray): ByteArray? {
        if (sealed.size < NONCE + TAG_BITS / 8) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(sealed, NONCE), context).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray, context: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
        updateAAD(context)
    }

    private companion object {
        const val NONCE = 12
        const val TAG_BITS = 128
        const val ROUNDS = 100_000
        val REQUEST = "request".toByteArray()

        fun replyTo(sealedRequest: ByteArray) = "reply".toByteArray() + Arrays.copyOf(sealedRequest, NONCE)
    }
}
