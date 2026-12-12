// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Utaloom Android 3d5f33a, recognition/VibraSignature.kt. See NOTICE.md.
package com.utaloom.recognition

/** Shazam-compatible signature generator. Input is never sent as raw audio. */
object VibraSignature {
    const val REQUIRED_SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 12
    const val MAX_PCM_BYTES = REQUIRED_SAMPLE_RATE * 2 * MAX_SECONDS

    /** Mono, signed 16-bit little-endian PCM at 16kHz, bounded to [MAX_SECONDS]. */
    @JvmStatic
    fun fromI16(samples: ByteArray): String = ShazamSignatureGenerator.fromI16(samples) {}

    internal fun fromI16(samples: ByteArray, checkCancelled: () -> Unit): String =
        ShazamSignatureGenerator.fromI16(samples, checkCancelled)
}
