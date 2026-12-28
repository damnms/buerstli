package io.github.damnms.buerstli.drivers.sonicare

import kotlinx.coroutines.delay
import java.io.IOException

private const val PAIRING_RETRY_MS = 3_000L

/** Some models need pairing; the first attempts fail while Android asks the user. */
internal suspend fun withPairingRetry(attempts: Int = 4, block: suspend () -> Unit) {
    repeat(attempts - 1) {
        try {
            return block()
        } catch (_: IOException) {
            delay(PAIRING_RETRY_MS)
        }
    }
    block()
}
