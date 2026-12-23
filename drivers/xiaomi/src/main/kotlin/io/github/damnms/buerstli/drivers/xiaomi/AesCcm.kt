package io.github.damnms.buerstli.drivers.xiaomi

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * AES-CCM (RFC 3610), built on plain AES because neither the JVM nor Android ships CCM.
 * Only what Xiaomi's brushes need: a 16-byte key, a 12-byte nonce, a short tag.
 */
internal object AesCcm {
    private const val BLOCK = 16

    /** The ciphertext, followed by the tag. */
    fun encrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray, tagSize: Int): ByteArray {
        val ccm = Ccm(key, nonce, tagSize)
        return ccm.crypt(plaintext) + ccm.tag(aad, plaintext)
    }

    /** The plaintext, or null if the tag doesn't match (wrong key or damaged frame). */
    fun decrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertext: ByteArray, tag: ByteArray): ByteArray? {
        val ccm = Ccm(key, nonce, tag.size)
        val plain = ccm.crypt(ciphertext)
        val expected = ccm.tag(aad, plain)
        var diff = 0
        for (k in tag.indices) diff = diff or (expected[k].toInt() xor tag[k].toInt())
        return if (diff and 0xFF == 0) plain else null
    }

    private class Ccm(key: ByteArray, private val nonce: ByteArray, private val tagSize: Int) {
        init {
            require(key.size == 16 && nonce.size in 7..13 && tagSize in 4..16 && tagSize % 2 == 0)
        }

        private val l = 15 - nonce.size
        private val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }

        private fun counterBlock(i: Int) = ByteArray(BLOCK).also { a ->
            a[0] = (l - 1).toByte()
            nonce.copyInto(a, 1)
            for (k in 0 until l) a[BLOCK - 1 - k] = (i ushr (8 * k)).toByte()
        }

        /** Counter mode, blocks 1, 2, … for the data; the same both ways. */
        fun crypt(data: ByteArray): ByteArray {
            val out = ByteArray(data.size)
            var offset = 0
            var counter = 1
            while (offset < data.size) {
                val stream = aes.doFinal(counterBlock(counter++))
                for (k in 0 until minOf(BLOCK, data.size - offset)) {
                    out[offset + k] = (data[offset + k].toInt() xor stream[k].toInt()).toByte()
                }
                offset += BLOCK
            }
            return out
        }

        /** CBC-MAC over B0, the associated data and the plaintext, masked with block 0. */
        fun tag(aad: ByteArray, plain: ByteArray): ByteArray {
            val b0 = ByteArray(BLOCK)
            b0[0] = ((if (aad.isNotEmpty()) 0x40 else 0) or (((tagSize - 2) / 2) shl 3) or (l - 1)).toByte()
            nonce.copyInto(b0, 1)
            for (k in 0 until l) b0[BLOCK - 1 - k] = (plain.size ushr (8 * k)).toByte()
            val header = if (aad.isEmpty()) ByteArray(0) else byteArrayOf((aad.size ushr 8).toByte(), aad.size.toByte()) + aad
            val macInput = b0 + padded(header) + padded(plain)
            var x = ByteArray(BLOCK)
            for (block in macInput.indices step BLOCK) {
                x = aes.doFinal(ByteArray(BLOCK) { (x[it].toInt() xor macInput[block + it].toInt()).toByte() })
            }
            val s0 = aes.doFinal(counterBlock(0))
            return ByteArray(tagSize) { (x[it].toInt() xor s0[it].toInt()).toByte() }
        }

        private fun padded(b: ByteArray) = if (b.size % BLOCK == 0) b else b + ByteArray(BLOCK - b.size % BLOCK)
    }
}
