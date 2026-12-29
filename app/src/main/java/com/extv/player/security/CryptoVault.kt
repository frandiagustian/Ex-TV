package com.extv.player.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM vault for protecting bundled playlists, local channel storage, and sensitive constants.
 */
object CryptoVault {

    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    // XOR-masked seed bytes (mask 0x5A) so the base key is never stored as plaintext in DEX.
    private val SEED_MASKED = intArrayOf(
        0x1F, 0x22, 0x0E, 0x2C, 0x77, 0x09, 0x3F, 0x39,
        0x28, 0x3F, 0x2E, 0x77, 0x0C, 0x3B, 0x2F, 0x36,
        0x2E, 0x77, 0x68, 0x6A, 0x68, 0x6C, 0x7B, 0x1B
    )

    // XOR-masked expected release certificate SHA-256 (mask 0x33).
    private val CERT_MASKED = intArrayOf(
        0x50, 0x51, 0x57, 0x55, 0x07, 0x02, 0x0A, 0x06,
        0x0A, 0x0A, 0x04, 0x51, 0x52, 0x0B, 0x55, 0x05,
        0x51, 0x51, 0x05, 0x05, 0x02, 0x03, 0x55, 0x03,
        0x52, 0x55, 0x00, 0x56, 0x57, 0x50, 0x06, 0x01,
        0x04, 0x03, 0x50, 0x07, 0x04, 0x52, 0x52, 0x05,
        0x50, 0x01, 0x07, 0x07, 0x0A, 0x52, 0x52, 0x56,
        0x51, 0x07, 0x51, 0x50, 0x02, 0x51, 0x55, 0x50,
        0x50, 0x07, 0x56, 0x01, 0x55, 0x04, 0x57, 0x0B
    )

    private val random = SecureRandom()

    fun expectedReleaseCertSha256(): String = unmask(CERT_MASKED, 0x33)

    fun unmask(masked: IntArray, key: Int): String {
        val sb = StringBuilder(masked.size)
        for (b in masked) {
            sb.append((b xor key).toChar())
        }
        return sb.toString()
    }

    private fun deriveKey(context: Context, useExpectedCert: Boolean): SecretKeySpec {
        val seed = unmask(SEED_MASKED, 0x5A)
        val cert = if (useExpectedCert) {
            expectedReleaseCertSha256()
        } else {
            getSigningCertSha256(context).ifEmpty { expectedReleaseCertSha256() }
        }
        val material = "$seed|${context.packageName}|$cert"
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    fun getSigningCertSha256(context: Context): String {
        return try {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return ""
            val sha = MessageDigest.getInstance("SHA-256").digest(certBytes)
            sha.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    fun encryptString(context: Context, plainText: String): ByteArray {
        return encryptWithKey(deriveKey(context, useExpectedCert = false), plainText.toByteArray(Charsets.UTF_8))
    }

    fun decryptString(context: Context, cipherBytes: ByteArray): String {
        val plain = decryptWithKey(deriveKey(context, useExpectedCert = false), cipherBytes)
        return String(plain, Charsets.UTF_8)
    }

    fun decryptBundledAsset(context: Context, cipherBytes: ByteArray): String {
        val plain = decryptWithKey(deriveKey(context, useExpectedCert = true), cipherBytes)
        return String(plain, Charsets.UTF_8)
    }

    private fun encryptWithKey(key: SecretKeySpec, plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_SIZE)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plain)
        val out = ByteArrayOutputStream(IV_SIZE + encrypted.size)
        out.write(iv)
        out.write(encrypted)
        return out.toByteArray()
    }

    private fun decryptWithKey(key: SecretKeySpec, data: ByteArray): ByteArray {
        require(data.size > IV_SIZE) { "Encrypted payload too short" }
        val iv = data.copyOfRange(0, IV_SIZE)
        val body = data.copyOfRange(IV_SIZE, data.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(body)
    }
}
