package com.annguyen.staff

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Kho giai ma Endpoint tren RAM bang AES-256-CBC + PBKDF2-HMAC-SHA1 (12.000 vong)
 * & Ghi de tuy chinh ma hoa bang Android Keystore AES-256-GCM.
 * Khong chua chuoi URL may chu dang van ban ro trong ma nguon hoac tep nhi phan APK.
 */
object ArmoredEndpointVaultV88 {
    private const val PBKDF2_PHRASE = "ANM86-DUAL-ERP-0317818605-0318438162-WORKSTATION"
    private const val PBKDF2_ROUNDS = 12000
    private const val KEYSTORE_ALIAS = "anm_ep_override_v88_key"
    private const val PREFS_NAME = "anm_armored_ep_v88"
    private const val KEY_ENC_EP = "ep_gcm_b64"
    private const val KEY_ENC_IV = "ep_iv_b64"

    private val SALT_16 = byteArrayOf(
        0x41, 0x4E, 0x4D, 0x38, 0x36, 0x53, 0x41, 0x4C,
        0x54, 0x30, 0x33, 0x31, 0x37, 0x38, 0x31, 0x38
    )

    private val IV_16 = byteArrayOf(
        0x30, 0x33, 0x31, 0x38, 0x34, 0x33, 0x38, 0x31,
        0x36, 0x32, 0x4E, 0x54, 0x49, 0x56, 0x38, 0x36
    )

    private val DEFAULT_SEALED_ENDPOINT = intArrayOf(
        0x34, 0x50, 0x1A, 0xBE, 0x42, 0x83, 0x5C, 0x35, 0xE1, 0xE0, 0x62, 0x87, 0x40, 0xFF, 0xD9, 0x96,
        0x06, 0x8A, 0x55, 0xC8, 0xFE, 0x8A, 0x31, 0xE5, 0x66, 0xB5, 0x05, 0x93, 0x83, 0xAE, 0x5D, 0xD3,
        0xB4, 0x61, 0xEC, 0xE8, 0xBA, 0x4A, 0xEE, 0xF2, 0x43, 0x47, 0xB9, 0x0F, 0xF4, 0x43, 0xE5, 0x5B,
        0xB1, 0x94, 0xF2, 0x73, 0x22, 0x6A, 0x36, 0xF8, 0x81, 0x15, 0x87, 0xF9, 0x9C, 0x00, 0x36, 0x9E,
        0x0E, 0x08, 0xE7, 0x44, 0x3D, 0xA9, 0xC1, 0xFB, 0x93, 0x74, 0x99, 0x88, 0xC5, 0x42, 0xD9, 0x3E,
        0x91, 0x11, 0x4F, 0x0C, 0x8E, 0x26, 0x0A, 0x55, 0xF8, 0xB0, 0xFA, 0x42, 0x0C, 0x96, 0xA7, 0xE1,
        0x0F, 0xFA, 0xEB, 0x6A, 0x14, 0x21, 0x77, 0x45, 0xBC, 0xB6, 0x41, 0x05, 0xD0, 0xA0, 0x93, 0x1E,
        0xCD, 0xFA, 0xF6, 0x80, 0x44, 0x0B, 0x87, 0xFC, 0x1A, 0xEE, 0xF6, 0x65, 0xE5, 0xBC, 0xCD, 0xCD
    ).map { it.toByte() }.toByteArray()

    @Volatile
    private var cachedEndpointRam: String? = null

    fun resolveEndpointUrl(context: Context): String {
        val ram = cachedEndpointRam
        if (!ram.isNullOrEmpty()) return ram

        // 1. Uu tien Endpoint tuy chinh da ma hoa bang Android Keystore (neu IT Admin cap nhat)
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val encB64 = prefs.getString(KEY_ENC_EP, null)
            val ivB64 = prefs.getString(KEY_ENC_IV, null)
            if (!encB64.isNullOrEmpty() && !ivB64.isNullOrEmpty()) {
                val plain = decryptWithKeystore(
                    Base64.decode(encB64, Base64.NO_WRAP),
                    Base64.decode(ivB64, Base64.NO_WRAP)
                ).trim()
                if (plain.startsWith("https://", ignoreCase = true)) {
                    cachedEndpointRam = plain
                    return plain
                }
            }
        } catch (_: Exception) {
        }

        // 2. Giai ma goi AES-256-CBC niêm phong mac dinh tren RAM
        val unsealed = decryptDefaultSealedBlob()
        cachedEndpointRam = unsealed
        return unsealed
    }

    fun saveCustomEndpointOverride(context: Context, httpsUrl: String) {
        val clean = httpsUrl.trim()
        require(clean.startsWith("https://", ignoreCase = true)) {
            "Địa chỉ cổng kết nối bắt buộc bắt đầu bằng https://"
        }
        val secretKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ct = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
        val iv = cipher.iv
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENC_EP, Base64.encodeToString(ct, Base64.NO_WRAP))
            .putString(KEY_ENC_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .apply()
        cachedEndpointRam = clean
    }

    fun clearCustomEndpointOverride(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        cachedEndpointRam = null
    }

    fun hasCustomOverride(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_ENC_EP, null).isNullOrEmpty()
    }

    fun getEndpointFingerprintShort(context: Context): String {
        return sha256HexUpper(resolveEndpointUrl(context)).take(12)
    }

    fun sha256HexUpper(input: String): String {
        return sha256HexUpper(input.toByteArray(StandardCharsets.UTF_8))
    }

    fun sha256HexUpper(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(md.size * 2)
        for (b in md) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16).uppercase())
        }
        return sb.toString()
    }

    private fun decryptDefaultSealedBlob(): String {
        val spec = PBEKeySpec(PBKDF2_PHRASE.toCharArray(), SALT_16, PBKDF2_ROUNDS, 256)
        val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        val keyBytes = skf.generateSecret(spec).encoded
        val aesKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey, IvParameterSpec(IV_16))
        val plain = cipher.doFinal(DEFAULT_SEALED_ENDPOINT)
        return String(plain, StandardCharsets.UTF_8).trim()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val existing = ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun decryptWithKeystore(cipherBytes: ByteArray, iv: ByteArray): String {
        val secretKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val out = cipher.doFinal(cipherBytes)
        return String(out, StandardCharsets.UTF_8)
    }
}
