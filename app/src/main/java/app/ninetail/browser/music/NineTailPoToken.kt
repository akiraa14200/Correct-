/*
 * 9tail adaptation of Velune's PoTokenGenerator.
 * Upstream: https://github.com/nikhilvishwakarma00/Velune
 * Velune is licensed under GPL-3.0; retain attribution in redistributions.
 */
package app.ninetail.browser.music

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.security.SecureRandom

internal object NineTailPoToken {
    private const val TOKEN_VERSION: Byte = 0x22
    private const val MAGIC_HEADER: Byte = 0x0A
    private const val INNER_TAG: Byte = 0x38
    private const val TIMESTAMP_TAG: Byte = 0x02
    private val random = SecureRandom()

    fun generateContentToken(identifier: String, videoId: String): String {
        val key = ByteArray(16).also(random::nextBytes)
        val identifierBytes = identifier.toByteArray(Charsets.UTF_8)
        val stateBytes = videoId.toByteArray(Charsets.UTF_8)
        val encryptedId = ByteArray(identifierBytes.size) { i ->
            (identifierBytes[i].toInt() xor key[i % key.size].toInt()).toByte()
        }
        val timestampBytes = encodeLong(System.currentTimeMillis())
        val inner = ByteArrayOutputStream().apply {
            write(INNER_TAG.toInt())
            writeVarInt(stateBytes.size)
            write(stateBytes)
            write(TIMESTAMP_TAG.toInt())
            writeVarInt(timestampBytes.size)
            write(timestampBytes)
        }.toByteArray()
        val payload = ByteArrayOutputStream().apply {
            write(MAGIC_HEADER.toInt())
            writeVarInt(key.size)
            write(key)
            write(TOKEN_VERSION.toInt())
            writeVarInt(encryptedId.size)
            write(encryptedId)
            write(inner)
        }.toByteArray()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
    }

    private fun encodeLong(value: Long): ByteArray {
        val bytes = ByteArray(8)
        var current = value
        for (i in 0 until 8) {
            bytes[i] = (current and 0xFF).toByte()
            current = current shr 8
        }
        var length = bytes.size
        while (length > 1 && bytes[length - 1] == 0.toByte()) length--
        return bytes.copyOf(length)
    }

    private fun ByteArrayOutputStream.writeVarInt(value: Int) {
        var current = value
        while (current >= 0x80) {
            write((current or 0x80) and 0xFF)
            current = current shr 7
        }
        write(current and 0xFF)
    }
}
