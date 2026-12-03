package com.example.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Central Security & Hardening Guard for IRQ Download.
 * - Sanitizes external Intents/URLs against XSS/scheme injection (`javascript:`, `file://`, `data:`, `intent://`).
 * - Prevents SSRF to private/loopback IP ranges.
 * - Prevents path traversal in downloaded filenames.
 * - Encrypts sensitive session cookies at rest using Android Keystore AES-256-GCM.
 */
object SecurityGuard {

    private const val KEYSTORE_ALIAS = "irq_download_session_aes_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ENC_PREFIX = "ENC_GCM_V1:"

    fun sanitizeExternalUrl(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val cleaned = rawUrl.trim().replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
        val lower = cleaned.lowercase()
        if (lower.startsWith("javascript:") ||
            lower.startsWith("vbscript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("intent:")
        ) {
            return null
        }
        if (lower.startsWith("magnet:") || lower.startsWith("content://")) {
            return cleaned
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null
        }
        return if (isSafeNetworkUrl(cleaned)) cleaned else null
    }

    fun isSafeNetworkUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.trim() ?: return false
        if (host.isBlank() || uri.userInfo != null) return false
        val ipHost = host.removePrefix("[").removeSuffix("]")
        if (ipHost.contains(":")) {
            val address = runCatching { InetAddress.getByName(ipHost) }.getOrNull() ?: return false
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress || ipHost.startsWith("fc") || ipHost.startsWith("fd")) return false
        }

        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0.0.0.0" ||
            host.endsWith(".local") || host == "169.254.169.254"
        ) {
            return false
        }

        // Block raw private/loopback IPv4 literals (SSRF protection)
        val ipv4Match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
        if (ipv4Match != null) {
            val a = ipv4Match.groupValues[1].toIntOrNull() ?: return false
            val b = ipv4Match.groupValues[2].toIntOrNull() ?: return false
            if (a == 10 || a == 127 || a == 0) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 169 && b == 254) return false
        }
        return true
    }

    fun sanitizeFileName(rawTitle: String?): String {
        val base = rawTitle.orEmpty()
            .replace("..", "_")
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .trim()
            .trimStart('.')
            .take(60)
        return base.ifBlank { "Media_${System.currentTimeMillis()}" }
    }

    fun encryptSensitive(plainText: String): String {
        if (plainText.isBlank()) return plainText
        return runCatching {
            val key = getOrCreateAesKey() ?: return plainText
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault(plainText)
    }

    fun decryptSensitive(storedText: String): String {
        if (!storedText.startsWith(ENC_PREFIX)) return storedText
        return runCatching {
            val key = getOrCreateAesKey() ?: return ""
            val raw = Base64.decode(storedText.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (raw.size <= 12) return ""
            val iv = raw.copyOfRange(0, 12)
            val cipherBytes = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateAesKey(): SecretKey? {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGen.init(spec)
                keyGen.generateKey()
            }
        }.getOrNull()
    }
}
