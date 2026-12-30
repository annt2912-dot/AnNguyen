package com.annguyen.staff

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Quan ly Dau van tay Thiet bi Android (APK88-...), Ma thiet bi (MB-XXXXXX),
 * va Phien dang nhap ANMSESS1 01 gio duoc ma hoa bang Android Keystore AES-256-GCM.
 */
object TrustedDeviceManager {
    private const val PREFS_NAME = "anm_staff_session_vault_v88"
    private const val KS_ALIAS = "anm_staff_sess_gcm_v88"

    private const val KEY_DEVICE_SEED = "dev_seed_v88"
    private const val KEY_MACHINE_CODE = "machine_code_mb"
    private const val KEY_LAST_EMAIL = "last_trusted_email"
    private const val KEY_SESS_BLOB = "sess_gcm_blob"
    private const val KEY_SESS_IV = "sess_gcm_iv"

    data class ActiveStaffSession(
        val sessionToken: String,
        val expiresAtMs: Long,
        val userEmail: String,
        val displayName: String,
        val staffId: String,
        val coreRole: String,
        val deptRoleV88: String,
        val departmentLabel: String,
        val legalEntity: String,
        val isRootAdmin: Boolean,
        val machineCode: String,
        val workspaceProfileJson: String
    ) {
        fun effectiveExpiresMs(): Long = maxOf(expiresAtMs, SlidingSessionTrackerV96.slidingExpiryMs)
        fun isExpired(): Boolean = System.currentTimeMillis() >= effectiveExpiresMs()
        fun remainingSeconds(): Long = ((effectiveExpiresMs() - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
    }

    @SuppressLint("HardwareIds")
    fun getDeviceFingerprint(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Exception) {
            ""
        }
        var installSeed = prefs.getString(KEY_DEVICE_SEED, null)
        if (installSeed.isNullOrEmpty()) {
            installSeed = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_SEED, installSeed).apply()
        }
        val hwComposite = if (androidId.length >= 8 && androidId != "9774d56d682e549c") {
            "AID|$androidId|${Build.BRAND}|${Build.BOARD}|${Build.MODEL}"
        } else {
            "SEED|$installSeed|${Build.BRAND}|${Build.MODEL}"
        }
        val digest28 = ArmoredEndpointVaultV88.sha256HexUpper(hwComposite).take(28)
        return "APK88-$digest28"
    }

    fun getDeviceModelLabel(): String {
        val brand = (Build.MANUFACTURER ?: "").trim()
        val model = (Build.MODEL ?: "Android").trim()
        val full = if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model".trim()
        return "$full (Android ${Build.VERSION.RELEASE ?: ""})".trim()
    }

    fun getOsVersionLabel(): String = "Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}"

    fun getSavedMachineCode(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MACHINE_CODE, "MB-••••••") ?: "MB-••••••"
    }

    fun saveMachineCode(context: Context, machineCode: String) {
        if (machineCode.isNotBlank()) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_MACHINE_CODE, machineCode.trim().uppercase()).apply()
        }
    }

    fun getLastTrustedEmail(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_EMAIL, "") ?: ""
    }

    fun saveAuthenticatedSession(context: Context, authRes: JSONObject) {
        val token = authRes.optString("sessionToken", "").trim()
        require(token.isNotEmpty()) { "Không nhận được khóa phiên ANMSESS1 từ máy chủ." }

        val expMs = authRes.optLong("sessionExpiresAtMs", System.currentTimeMillis() + 3600_000L)
        val curUser = authRes.optJSONObject("currentUser") ?: authRes.optJSONObject("user") ?: JSONObject()
        val wsProf = authRes.optJSONObject("workspaceProfile")
            ?: curUser.optJSONObject("workspaceProfile")
            ?: JSONObject()
        val trustedDev = authRes.optJSONObject("trustedDevice")

        val email = curUser.optString("email", authRes.optString("email", "")).trim().lowercase()
        val disp = curUser.optString("displayName", email).trim()
        val staffId = curUser.optString("staffId", "")
        val coreRole = curUser.optString("role", "CSKH").trim().uppercase()
        val deptRole = authRes.optString(
            "deptRoleV88",
            curUser.optString("deptRoleV88", wsProf.optString("deptRole", coreRole))
        ).trim().uppercase()
        val deptLabel = wsProf.optString("labelVn", curUser.optString("departmentLabel", deptRole))
        val entity = curUser.optString("legalEntity", "BOTH").trim().uppercase()
        val isRoot = curUser.optBoolean("isRootAdmin", coreRole == "ROOT_ADMIN")
        val mach = trustedDev?.optString("machineCode", "")?.takeIf { it.isNotBlank() }
            ?: getSavedMachineCode(context)

        val vaultJson = JSONObject().apply {
            put("sessionToken", token)
            put("expiresAtMs", expMs)
            put("userEmail", email)
            put("displayName", disp)
            put("staffId", staffId)
            put("coreRole", coreRole)
            put("deptRoleV88", deptRole)
            put("departmentLabel", deptLabel)
            put("legalEntity", entity)
            put("isRootAdmin", isRoot)
            put("machineCode", mach)
            put("workspaceProfile", wsProf)
        }

        val sk = getOrCreateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sk)
        val enc = cipher.doFinal(vaultJson.toString().toByteArray(StandardCharsets.UTF_8))
        val iv = cipher.iv

        val ed = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        ed.putString(KEY_SESS_BLOB, Base64.encodeToString(enc, Base64.NO_WRAP))
        ed.putString(KEY_SESS_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
        if (email.isNotEmpty()) ed.putString(KEY_LAST_EMAIL, email)
        if (mach.isNotEmpty() && !mach.contains("•")) ed.putString(KEY_MACHINE_CODE, mach)
        ed.apply()
    }

    fun loadValidSession(context: Context): ActiveStaffSession? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val blobB64 = prefs.getString(KEY_SESS_BLOB, null) ?: return null
        val ivB64 = prefs.getString(KEY_SESS_IV, null) ?: return null
        return try {
            val sk = getOrCreateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                sk,
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
            )
            val plain = cipher.doFinal(Base64.decode(blobB64, Base64.NO_WRAP))
            val obj = JSONObject(String(plain, StandardCharsets.UTF_8))
            val sess = ActiveStaffSession(
                sessionToken = obj.optString("sessionToken", ""),
                expiresAtMs = obj.optLong("expiresAtMs", 0L),
                userEmail = obj.optString("userEmail", ""),
                displayName = obj.optString("displayName", ""),
                staffId = obj.optString("staffId", ""),
                coreRole = obj.optString("coreRole", "CSKH"),
                deptRoleV88 = obj.optString("deptRoleV88", "CSKH"),
                departmentLabel = obj.optString("departmentLabel", ""),
                legalEntity = obj.optString("legalEntity", "BOTH"),
                isRootAdmin = obj.optBoolean("isRootAdmin", false),
                machineCode = obj.optString("machineCode", getSavedMachineCode(context)),
                workspaceProfileJson = (obj.optJSONObject("workspaceProfile") ?: JSONObject()).toString()
            )
            if (sess.sessionToken.isBlank() || sess.isExpired()) {
                clearSessionOnly(context)
                null
            } else {
                sess
            }
        } catch (_: Exception) {
            clearSessionOnly(context)
            null
        }
    }

    fun updateWorkspaceProfileInSession(context: Context, profileRes: JSONObject) {
        val cur = loadValidSession(context) ?: return
        val ws = profileRes.optJSONObject("workspaceProfile") ?: return
        val fakeAuth = JSONObject().apply {
            put("sessionToken", cur.sessionToken)
            put("sessionExpiresAtMs", cur.expiresAtMs)
            put("deptRoleV88", profileRes.optString("deptRoleV88", ws.optString("deptRole", cur.deptRoleV88)))
            put("workspaceProfile", ws)
            put("currentUser", JSONObject().apply {
                put("email", cur.userEmail)
                put("displayName", profileRes.optString("displayName", cur.displayName))
                put("staffId", cur.staffId)
                put("role", cur.coreRole)
                put("deptRoleV88", ws.optString("deptRole", cur.deptRoleV88))
                put("departmentLabel", ws.optString("labelVn", cur.departmentLabel))
                put("legalEntity", cur.legalEntity)
                put("isRootAdmin", cur.isRootAdmin)
            })
            put("trustedDevice", JSONObject().put("machineCode", cur.machineCode))
        }
        saveAuthenticatedSession(context, fakeAuth)
    }

    fun clearSessionOnly(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SESS_BLOB)
            .remove(KEY_SESS_IV)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val entry = ks.getEntry(KS_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (entry != null) return entry.secretKey

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KS_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }
}
