package io.github.damnms.buerstli.drivers.xiaomi

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The keys of one login ("standard auth") with a brush that is already set up: derived from the
 * brush's token and one random number of each side, new for every connection. See docs/XIAOMI.md.
 */
internal class MiLoginKeys(token: ByteArray, private val appRandom: ByteArray, private val brushRandom: ByteArray) {
    private val brushKey: ByteArray
    private val appKey: ByteArray
    private val brushIv: ByteArray
    private val appIv: ByteArray

    init {
        val okm = hkdf(token, salt = appRandom + brushRandom, info = "mible-login-info".toByteArray(), length = 40)
        brushKey = okm.copyOfRange(0, 16)
        appKey = okm.copyOfRange(16, 32)
        brushIv = okm.copyOfRange(32, 36)
        appIv = okm.copyOfRange(36, 40)
    }

    /** True if the brush knows the same token. */
    fun isBrushProof(proof: ByteArray): Boolean = MessageDigest.isEqual(hmac(brushKey, brushRandom + appRandom), proof)

    /** Proves to the brush that Bürstli knows the token. */
    fun appProof(): ByteArray = hmac(appKey, appRandom + brushRandom)

    /** A message to the brush: counter (2 bytes, little-endian), ciphertext, tag. */
    fun seal(counter: Int, plain: ByteArray): ByteArray =
        counterBytes(counter) + AesCcm.encrypt(appKey, nonce(appIv, counter), NO_AAD, plain, TAG)

    /** A message from the brush, or null if it is too short, damaged or not from this login. */
    fun open(body: ByteArray): Opened? {
        if (body.size <= COUNTER + TAG) return null
        val counter = (body[0].toInt() and 0xFF) or ((body[1].toInt() and 0xFF) shl 8)
        val plain = AesCcm.decrypt(
            key = brushKey,
            nonce = nonce(brushIv, counter),
            aad = NO_AAD,
            ciphertext = body.copyOfRange(COUNTER, body.size - TAG),
            tag = body.copyOfRange(body.size - TAG, body.size),
        ) ?: return null
        return Opened(counter, plain)
    }

    class Opened(val counter: Int, val plain: ByteArray)

    private companion object {
        const val COUNTER = 2
        const val TAG = 4
        val NO_AAD = ByteArray(0)

        fun counterBytes(counter: Int) = byteArrayOf(counter.toByte(), (counter ushr 8).toByte())

        /** The side's 4-byte prefix, 4 zero bytes, the counter as 4 bytes (little-endian). */
        fun nonce(iv: ByteArray, counter: Int) = iv + ByteArray(4) + counterBytes(counter) + ByteArray(2)

        fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(key, "HmacSHA256"))
                doFinal(data)
            }

        /** HKDF-SHA256 (RFC 5869). */
        fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
            val prk = hmac(salt, secret)
            var okm = ByteArray(0)
            var block = ByteArray(0)
            var i = 1
            while (okm.size < length) {
                block = hmac(prk, block + info + byteArrayOf(i++.toByte()))
                okm += block
            }
            return okm.copyOf(length)
        }
    }
}
