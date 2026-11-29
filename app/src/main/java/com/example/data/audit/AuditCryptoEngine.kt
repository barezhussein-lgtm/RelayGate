package com.example.data.audit

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AuditSensitivePayload(
    val clientIp: String,
    val clientMac: String?,
    val target: String,
    val detail: String
)

/**
 * Local cryptographic engine for RelayGate's audit vault:
 * - Encrypts sensitive network fields (client IP, MAC, destination host, detail) with
 *   AES-256-GCM using a device-bound AndroidKeyStore key before writing to Room SQLite.
 * - Computes tamper-evident SHA-256 hash-chain digests linking consecutive audit records.
 */
object AuditCryptoEngine {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "relaygate_audit_vault_aes_v1"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val PAYLOAD_VERSION = "v1"

    const val GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000"

    @Volatile
    private var cachedKey: SecretKey? = null

    @Volatile
    var isHardwareKeystoreActive: Boolean = false
        private set

    private val secureRandom = SecureRandom()

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(this) {
            cachedKey?.let { return it }

            val keystoreKey = runCatching {
                val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
                val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
                if (existing != null) {
                    isHardwareKeystoreActive = true
                    existing
                } else {
                    val keyGen = KeyGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_AES,
                        KEYSTORE_PROVIDER
                    )
                    val spec = KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build()
                    keyGen.init(spec)
                    isHardwareKeystoreActive = true
                    keyGen.generateKey()
                }
            }.getOrNull()

            if (keystoreKey != null) {
                cachedKey = keystoreKey
                return keystoreKey
            }

            // Host JVM unit-test fallback (only when AndroidKeyStore provider is unavailable)
            val fallbackGen = KeyGenerator.getInstance("AES").apply {
                init(256, secureRandom)
            }
            val ephemeral = fallbackGen.generateKey()
            isHardwareKeystoreActive = false
            cachedKey = ephemeral
            return ephemeral
        }
    }

    fun encryptPayload(payload: AuditSensitivePayload): String {
        val plaintext = serializePayload(payload).toByteArray(Charsets.UTF_8)
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        if (isHardwareKeystoreActive) {
            // AndroidKeyStore with randomized encryption generates a fresh 12-byte IV automatically
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } else {
            val iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val ivBytes = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return "$PAYLOAD_VERSION:${toHex(ivBytes)}:${toHex(ciphertext)}"
    }

    fun decryptPayload(encoded: String): AuditSensitivePayload? {
        return runCatching {
            val parts = encoded.split(':')
            if (parts.size != 3 || parts[0] != PAYLOAD_VERSION) return null
            val ivBytes = fromHex(parts[1]) ?: return null
            val ciphertext = fromHex(parts[2]) ?: return null
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_BITS, ivBytes)
            )
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            deserializePayload(plaintext)
        }.getOrNull()
    }

    private const val SECRET_VERSION = "sec_v1"

    /**
     * Encrypts a sensitive preference string (such as the proxy auth password) with the
     * device-bound AndroidKeyStore AES-256-GCM key before persisting to DataStore.
     */
    fun encryptSecret(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        if (isHardwareKeystoreActive) {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } else {
            val iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val ivBytes = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "$SECRET_VERSION:${toHex(ivBytes)}:${toHex(ciphertext)}"
    }

    /**
     * Decrypts a preference secret encrypted with [encryptSecret].
     * Transparently preserves any legacy plaintext value until next save.
     */
    fun decryptSecret(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith("$SECRET_VERSION:")) return stored
        return runCatching {
            val parts = stored.split(':')
            if (parts.size != 3) return ""
            val ivBytes = fromHex(parts[1]) ?: return ""
            val ciphertext = fromHex(parts[2]) ?: return ""
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_BITS, ivBytes)
            )
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun computeEntryHash(
        previousHash: String,
        timestampMillis: Long,
        category: String,
        protocol: String,
        status: String,
        encryptedPayload: String,
        bytesTransferred: Long,
        latencyMs: Long?
    ): String {
        val canonical = buildString {
            append(previousHash)
            append('|')
            append(timestampMillis)
            append('|')
            append(category)
            append('|')
            append(protocol)
            append('|')
            append(status)
            append('|')
            append(encryptedPayload)
            append('|')
            append(bytesTransferred)
            append('|')
            append(latencyMs ?: -1L)
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return toHex(digest)
    }

    /**
     * Length-prefixed encoding avoids delimiter collisions with IPv6 colons, URLs, or arbitrary logs.
     */
    private fun serializePayload(p: AuditSensitivePayload): String {
        val fields = listOf(
            p.clientIp,
            p.clientMac.orEmpty(),
            p.target,
            p.detail
        )
        return buildString {
            for (field in fields) {
                append(field.length)
                append('#')
                append(field)
            }
        }
    }

    private fun deserializePayload(raw: String): AuditSensitivePayload? {
        val fields = mutableListOf<String>()
        var idx = 0
        while (idx < raw.length && fields.size < 4) {
            val sep = raw.indexOf('#', idx)
            if (sep <= idx) return null
            val len = raw.substring(idx, sep).toIntOrNull() ?: return null
            val start = sep + 1
            val end = start + len
            if (len < 0 || end > raw.length) return null
            fields.add(raw.substring(start, end))
            idx = end
        }
        if (fields.size != 4) return null
        return AuditSensitivePayload(
            clientIp = fields[0],
            clientMac = fields[1].ifBlank { null },
            target = fields[2],
            detail = fields[3]
        )
    }

    private val hexChars = "0123456789abcdef".toCharArray()

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
