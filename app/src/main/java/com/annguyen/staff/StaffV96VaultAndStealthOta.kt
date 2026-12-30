package com.annguyen.staff

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cam bien Duy tri Phien Tuong tac Lien tuc SESS_13A:
 * Moi khi nguoi dung cham/cuon man hinh, dong ho 60 phut tu dong truot ve phia truoc
 * va gui nhip gia han phien ngam moi 45 giay len may chu.
 */
object SlidingSessionTrackerV96 {
    @Volatile
    var slidingExpiryMs: Long = 0L
    @Volatile
    private var lastServerTouchRtMs: Long = 0L
    private val touchPool = Executors.newSingleThreadExecutor()

    private const val SLIDING_WINDOW_MS = 60L * 60L * 1000L
    private const val TOUCH_SERVER_INTERVAL_MS = 45_000L

    fun onUserInteraction(context: Context, sessionToken: String) {
        slidingExpiryMs = System.currentTimeMillis() + SLIDING_WINDOW_MS
        val nowRt = SystemClock.elapsedRealtime()
        if (sessionToken.isNotBlank() && (lastServerTouchRtMs == 0L || nowRt - lastServerTouchRtMs >= TOUCH_SERVER_INTERVAL_MS)) {
            lastServerTouchRtMs = nowRt
            val appCtx = context.applicationContext
            touchPool.execute {
                try {
                    val req = JSONObject().apply {
                        put("action", "apk96_touch_sliding_session")
                        put("sessionToken", sessionToken)
                        put("portalSessionToken", sessionToken)
                    }
                    StaffRpcClientV88.postRawPayload(appCtx, req)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun reset() {
        slidingExpiryMs = 0L
        lastServerTouchRtMs = 0L
    }
}

/**
 * Co so Du lieu Tam Ma hoa SQLite (GZIP + AndroidKeyStore AES-256-GCM) v9.6:
 * - Mail cong ty (@annguyenmed.vn): Tai san toan bo 15 NGAY gan nhat.
 * - Tat ca tai nguyen & phan khu nghiep vu khac: Luu tam vong doi 1 THANG (30 NGAY).
 */
class StaffLocalVaultDbV96 private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "anm_staff_v96_workstation.db", null, 1) {

    companion object {
        const val MAIL_PREFETCH_DAYS = 15
        const val MAIL_TTL_MS = 15L * 24L * 3600L * 1000L
        const val RESOURCE_30D_TTL_MS = 30L * 24L * 3600L * 1000L
        private const val KS_ALIAS = "anm_v96_sqlite_gcm_master"

        @Volatile
        private var instance: StaffLocalVaultDbV96? = null

        fun getInstance(ctx: Context): StaffLocalVaultDbV96 {
            return instance ?: synchronized(this) {
                instance ?: StaffLocalVaultDbV96(ctx.applicationContext).also { instance = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try { db.enableWriteAheadLogging() } catch (_: Exception) {}
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS snapshots_30d (" +
                "account_key TEXT NOT NULL, scope_key TEXT NOT NULL, data_hash TEXT NOT NULL, " +
                "enc_json TEXT NOT NULL, updated_ms INTEGER NOT NULL, expires_ms INTEGER NOT NULL, " +
                "PRIMARY KEY(account_key, scope_key))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS mail_15d (" +
                "account_key TEXT NOT NULL, comp_key TEXT NOT NULL, mailbox_email TEXT NOT NULL, " +
                "folder TEXT NOT NULL, message_id TEXT NOT NULL, date_ms INTEGER NOT NULL, " +
                "is_read INTEGER NOT NULL, has_body INTEGER NOT NULL, enc_header TEXT NOT NULL, " +
                "enc_body TEXT NOT NULL, expires_ms INTEGER NOT NULL, " +
                "PRIMARY KEY(account_key, comp_key))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS blobs_30d (" +
                "account_key TEXT NOT NULL, res_key TEXT NOT NULL, file_name TEXT NOT NULL, " +
                "mime_type TEXT NOT NULL, sha256_hex TEXT NOT NULL, enc_b64 TEXT NOT NULL, " +
                "expires_ms INTEGER NOT NULL, PRIMARY KEY(account_key, res_key))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun accountKey(email: String): String {
        return ArmoredEndpointVaultV88.sha256HexUpper("V96|" + email.trim().lowercase(Locale.US)).take(24)
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(KS_ALIAS, null)
        if (existing is SecretKey) return existing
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

    private fun encryptBytes(plain: ByteArray): String {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(plain) }
        val gz = bos.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(gz)
        val framed = ByteArray(1 + iv.size + ct.size)
        framed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, framed, 1, iv.size)
        System.arraycopy(ct, 0, framed, 1 + iv.size, ct.size)
        return Base64.encodeToString(framed, Base64.NO_WRAP)
    }

    private fun decryptBytes(b64: String): ByteArray {
        val framed = Base64.decode(b64, Base64.NO_WRAP)
        val ivLen = framed[0].toInt() and 0xFF
        val iv = framed.copyOfRange(1, 1 + ivLen)
        val ct = framed.copyOfRange(1 + ivLen, framed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        val gz = cipher.doFinal(ct)
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(gz)).use { gis ->
            val buf = ByteArray(4096)
            var n: Int
            while (gis.read(buf).also { n = it } != -1) out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun encryptUtf8(text: String): String = encryptBytes(text.toByteArray(StandardCharsets.UTF_8))
    private fun decryptUtf8(b64: String): String =
        if (b64.isEmpty()) "" else String(decryptBytes(b64), StandardCharsets.UTF_8)

    @Synchronized
    fun saveSnapshot30d(email: String, scope: String, hash: String, json: JSONObject) {
        try {
            val now = System.currentTimeMillis()
            val str = json.toString()
            val h = hash.ifBlank { ArmoredEndpointVaultV88.sha256HexUpper(str).take(32) }
            val cv = ContentValues().apply {
                put("account_key", accountKey(email))
                put("scope_key", scope.uppercase(Locale.US))
                put("data_hash", h)
                put("enc_json", encryptUtf8(str))
                put("updated_ms", now)
                put("expires_ms", now + RESOURCE_30D_TTL_MS)
            }
            writableDatabase.insertWithOnConflict("snapshots_30d", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {}
    }

    @Synchronized
    fun touchSnapshot30d(email: String, scope: String) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply { put("expires_ms", now + RESOURCE_30D_TTL_MS) }
        writableDatabase.update(
            "snapshots_30d", cv, "account_key=? AND scope_key=?",
            arrayOf(accountKey(email), scope.uppercase(Locale.US))
        )
    }

    @Synchronized
    fun loadSnapshot30d(email: String, scope: String): JSONObject? {
        val ak = accountKey(email)
        val sk = scope.uppercase(Locale.US)
        val now = System.currentTimeMillis()
        readableDatabase.query(
            "snapshots_30d", arrayOf("enc_json", "expires_ms"),
            "account_key=? AND scope_key=?", arrayOf(ak, sk), null, null, null
        ).use { c ->
            if (c.moveToFirst()) {
                if (now > c.getLong(1)) {
                    writableDatabase.delete("snapshots_30d", "account_key=? AND scope_key=?", arrayOf(ak, sk))
                    return null
                }
                return try { JSONObject(decryptUtf8(c.getString(0))) } catch (_: Exception) { null }
            }
        }
        return null
    }

    @Synchronized
    fun getKnownHashesJson(email: String): JSONObject {
        val out = JSONObject()
        val now = System.currentTimeMillis()
        readableDatabase.query(
            "snapshots_30d", arrayOf("scope_key", "data_hash"),
            "account_key=? AND expires_ms>?", arrayOf(accountKey(email), now.toString()),
            null, null, null
        ).use { c ->
            while (c.moveToNext()) out.put(c.getString(0), c.getString(1))
        }
        return out
    }

    @Synchronized
    fun upsertMailBatch15d(email: String, messages: JSONArray?, bodies: JSONObject?): Int {
        if (messages == null) return 0
        val ak = accountKey(email)
        val now = System.currentTimeMillis()
        val cutoff = now - MAIL_TTL_MS
        val existingBodies = HashMap<String, String>()
        readableDatabase.query(
            "mail_15d", arrayOf("comp_key", "enc_body"),
            "account_key=? AND has_body=1", arrayOf(ak), null, null, null
        ).use { c ->
            while (c.moveToNext()) existingBodies[c.getString(0)] = c.getString(1)
        }

        var cnt = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("mail_15d", "account_key=? AND (date_ms<? OR expires_ms<?)", arrayOf(ak, cutoff.toString(), now.toString()))
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val box = m.optString("mailboxEmail", "").trim().lowercase(Locale.US)
                val mid = m.optString("messageId", "").trim()
                if (box.isEmpty() || mid.isEmpty()) continue
                val ck = m.optString("compositeKey", "$box|$mid")
                val dMs = m.optLong("dateEpochMs", now).let { if (it > 0L) it else now }
                if (dMs < cutoff) continue
                val bObj = bodies?.optJSONObject(ck)
                val encB = when {
                    bObj != null -> encryptUtf8(bObj.toString())
                    existingBodies.containsKey(ck) -> existingBodies[ck] ?: ""
                    else -> ""
                }
                val cv = ContentValues().apply {
                    put("account_key", ak)
                    put("comp_key", ck)
                    put("mailbox_email", box)
                    put("folder", m.optString("folder", "INBOX").uppercase(Locale.US))
                    put("message_id", mid)
                    put("date_ms", dMs)
                    put("is_read", if (m.optBoolean("isRead", true)) 1 else 0)
                    put("has_body", if (encB.isNotEmpty()) 1 else 0)
                    put("enc_header", encryptUtf8(m.toString()))
                    put("enc_body", encB)
                    put("expires_ms", dMs + MAIL_TTL_MS)
                }
                db.insertWithOnConflict("mail_15d", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                cnt++
            }
            db.setTransactionSuccessful()
        } catch (_: Exception) {
        } finally {
            db.endTransaction()
        }
        return cnt
    }

    @Synchronized
    fun getCachedMailBodyKeys(email: String): JSONArray {
        val arr = JSONArray()
        val cutoff = System.currentTimeMillis() - MAIL_TTL_MS
        readableDatabase.query(
            "mail_15d", arrayOf("comp_key"),
            "account_key=? AND has_body=1 AND date_ms>=?",
            arrayOf(accountKey(email), cutoff.toString()), null, null, "date_ms DESC", "500"
        ).use { c ->
            while (c.moveToNext()) arr.put(c.getString(0))
        }
        return arr
    }

    @Synchronized
    fun queryMails15d(email: String, mailboxFilter: String, search: String): List<JSONObject> {
        val list = ArrayList<JSONObject>()
        val ak = accountKey(email)
        val cutoff = System.currentTimeMillis() - MAIL_TTL_MS
        val qLow = search.trim().lowercase(Locale.getDefault())
        val boxLow = mailboxFilter.trim().lowercase(Locale.US)
        val where = if (boxLow.isEmpty() || boxLow == "all") {
            "account_key=? AND date_ms>=?"
        } else {
            "account_key=? AND date_ms>=? AND mailbox_email=?"
        }
        val args = if (boxLow.isEmpty() || boxLow == "all") {
            arrayOf(ak, cutoff.toString())
        } else {
            arrayOf(ak, cutoff.toString(), boxLow)
        }
        readableDatabase.query("mail_15d", arrayOf("comp_key", "has_body", "enc_header"), where, args, null, null, "date_ms DESC", "250").use { c ->
            while (c.moveToNext()) {
                try {
                    val hdr = JSONObject(decryptUtf8(c.getString(2)))
                    hdr.put("compositeKey", c.getString(0))
                    hdr.put("_hasBody", c.getInt(1) == 1)
                    if (qLow.isNotEmpty()) {
                        val hay = (hdr.optString("subject") + " " + hdr.optString("from") + " " + hdr.optString("snippet")).lowercase(Locale.getDefault())
                        if (!hay.contains(qLow)) continue
                    }
                    list.add(hdr)
                } catch (_: Exception) {}
            }
        }
        return list
    }

    @Synchronized
    fun loadMailBody15d(email: String, compKey: String): JSONObject? {
        readableDatabase.query(
            "mail_15d", arrayOf("enc_body", "has_body"),
            "account_key=? AND comp_key=?", arrayOf(accountKey(email), compKey), null, null, null
        ).use { c ->
            if (c.moveToFirst() && c.getInt(1) == 1) {
                val eb = c.getString(0)
                if (!eb.isNullOrEmpty()) return try { JSONObject(decryptUtf8(eb)) } catch (_: Exception) { null }
            }
        }
        return null
    }

    @Synchronized
    fun saveMailBody15d(email: String, compKey: String, bodyObj: JSONObject) {
        try {
            val cv = ContentValues().apply {
                put("has_body", 1)
                put("is_read", 1)
                put("enc_body", encryptUtf8(bodyObj.toString()))
            }
            writableDatabase.update("mail_15d", cv, "account_key=? AND comp_key=?", arrayOf(accountKey(email), compKey))
        } catch (_: Exception) {}
    }

    @Synchronized
    fun saveResourceBlob30d(ctx: Context, email: String, resKey: String, fileName: String, mimeType: String, rawBytes: ByteArray): File {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "AnNguyen_Doc.pdf" }
        if (rawBytes.size <= 16 * 1024 * 1024) {
            try {
                val cv = ContentValues().apply {
                    put("account_key", accountKey(email))
                    put("res_key", resKey)
                    put("file_name", safeName)
                    put("mime_type", mimeType)
                    put("sha256_hex", ArmoredEndpointVaultV88.sha256HexUpper(rawBytes))
                    put("enc_b64", encryptBytes(rawBytes))
                    put("expires_ms", System.currentTimeMillis() + RESOURCE_30D_TTL_MS)
                }
                writableDatabase.insertWithOnConflict("blobs_30d", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (_: Exception) {}
        }
        val outFile = File(ctx.cacheDir, "v96_30d_$safeName")
        outFile.writeBytes(rawBytes)
        return outFile
    }

    @Synchronized
    fun openCachedResourceBlob30d(ctx: Context, email: String, resKey: String): Pair<File, String>? {
        val ak = accountKey(email)
        val now = System.currentTimeMillis()
        readableDatabase.query(
            "blobs_30d", arrayOf("file_name", "mime_type", "enc_b64", "expires_ms"),
            "account_key=? AND res_key=?", arrayOf(ak, resKey), null, null, null
        ).use { c ->
            if (c.moveToFirst()) {
                if (now > c.getLong(3)) {
                    writableDatabase.delete("blobs_30d", "account_key=? AND res_key=?", arrayOf(ak, resKey))
                    return null
                }
                return try {
                    val raw = decryptBytes(c.getString(2))
                    val f = File(ctx.cacheDir, "v96_30d_" + c.getString(0))
                    f.writeBytes(raw)
                    Pair(f, c.getString(1))
                } catch (_: Exception) { null }
            }
        }
        return null
    }

    @Synchronized
    fun purgeExpired15dAnd30d(): Pair<Int, Int> {
        val now = System.currentTimeMillis()
        val mailCutoff = now - MAIL_TTL_MS
        val db = writableDatabase
        val mDel = db.delete("mail_15d", "date_ms<? OR expires_ms<?", arrayOf(mailCutoff.toString(), now.toString()))
        val sDel = db.delete("snapshots_30d", "expires_ms<?", arrayOf(now.toString())) +
            db.delete("blobs_30d", "expires_ms<?", arrayOf(now.toString()))
        return Pair(mDel, sDel)
    }

    @Synchronized
    fun getVaultSummary(email: String): Triple<Int, Int, Int> {
        val ak = accountKey(email)
        val now = System.currentTimeMillis()
        val mailCut = now - MAIL_TTL_MS
        var mCnt = 0
        var sCnt = 0
        var bCnt = 0
        readableDatabase.rawQuery("SELECT COUNT(*) FROM mail_15d WHERE account_key=? AND date_ms>=?", arrayOf(ak, mailCut.toString())).use {
            if (it.moveToFirst()) mCnt = it.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*) FROM snapshots_30d WHERE account_key=? AND expires_ms>?", arrayOf(ak, now.toString())).use {
            if (it.moveToFirst()) sCnt = it.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*) FROM blobs_30d WHERE account_key=? AND expires_ms>?", arrayOf(ak, now.toString())).use {
            if (it.moveToFirst()) bCnt = it.getInt(0)
        }
        return Triple(mCnt, sCnt, bCnt)
    }
}

object V96VaultAndSyncManager {
    private val syncPool = Executors.newSingleThreadExecutor()

    fun kickOffBackgroundSync(context: Context, session: TrustedDeviceManager.ActiveStaffSession, companyId: String) {
        val appCtx = context.applicationContext
        SlidingSessionTrackerV96.onUserInteraction(appCtx, session.sessionToken)
        syncPool.execute {
            val vault = StaffLocalVaultDbV96.getInstance(appCtx)
            vault.purgeExpired15dAnd30d()
            try {
                val deltaReq = JSONObject().apply {
                    put("action", "apk96_smart_delta_sync")
                    put("account", session.userEmail)
                    put("sessionToken", session.sessionToken)
                    put("portalSessionToken", session.sessionToken)
                    put("activeEntity", companyId)
                    put("knownHashes", vault.getKnownHashesJson(session.userEmail))
                }
                val deltaRes = StaffRpcClientV88.postRawPayload(appCtx, deltaReq)
                if (deltaRes.optBoolean("ok", false)) {
                    val unch = deltaRes.optJSONArray("unchangedScopes")
                    if (unch != null) {
                        for (i in 0 until unch.length()) vault.touchSnapshot30d(session.userEmail, unch.optString(i))
                    }
                    val serverHashes = deltaRes.optJSONObject("serverHashes")
                    val upd = deltaRes.optJSONObject("updatedPayloads")
                    if (upd != null) {
                        val keys = upd.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val obj = upd.optJSONObject(k) ?: continue
                            vault.saveSnapshot30d(session.userEmail, k, serverHashes?.optString(k, "") ?: "", obj)
                        }
                    }
                }
            } catch (_: Exception) {}

            try {
                val mailReq = JSONObject().apply {
                    put("action", "apk96_mail_prefetch_15d")
                    put("account", session.userEmail)
                    put("sessionToken", session.sessionToken)
                    put("portalSessionToken", session.sessionToken)
                    put("daysWindow", StaffLocalVaultDbV96.MAIL_PREFETCH_DAYS)
                    put("maxBodiesPerBatch", 30)
                    put("cachedMessageIds", vault.getCachedMailBodyKeys(session.userEmail))
                }
                val mailRes = StaffRpcClientV88.postRawPayload(appCtx, mailReq)
                if (mailRes.optBoolean("ok", false)) {
                    vault.upsertMailBatch15d(
                        session.userEmail,
                        mailRes.optJSONArray("messages15d"),
                        mailRes.optJSONObject("prefetchedBodies")
                    )
                    val assigned = mailRes.optJSONArray("assignedMailboxes")
                    if (assigned != null) {
                        vault.saveSnapshot30d(session.userEmail, "ASSIGNED_MAILBOXES", "", JSONObject().put("items", assigned))
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun buildQuickV96Toolbar(activity: MainStaffWorkspaceActivity): View {
        val hsv = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            val py = dp(activity, 6)
            setPadding(0, py, 0, 0)
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(makeChip(activity, "✉️ Mail Công ty (15d)", "#0F4C68", "#FFFFFF") {
            activity.startActivity(Intent(activity, CompanyMailAndHubV96Activity::class.java).putExtra("EXTRA_TAB", 0))
        })
        row.addView(makeChip(activity, "📥 1 Kênh Upload", "#0E7A3E", "#FFFFFF") {
            activity.startActivity(Intent(activity, CompanyMailAndHubV96Activity::class.java).putExtra("EXTRA_TAB", 1))
        })
        row.addView(makeChip(activity, "📊 XML · BCTC/e-GP", "#6D28D9", "#FFFFFF") {
            activity.startActivity(Intent(activity, CompanyMailAndHubV96Activity::class.java).putExtra("EXTRA_TAB", 2))
        })
        row.addView(makeChip(activity, "🗂️ Kho WMS & Đệm 30d", "#0D6770", "#FFFFFF") {
            activity.startActivity(Intent(activity, CompanyMailAndHubV96Activity::class.java).putExtra("EXTRA_TAB", 3))
        })
        row.addView(makeChip(activity, "🔄 Kiểm tra cập nhật", "#EBF6F8", "#0F4C68") {
            AndroidOtaSelfUpdaterV88.checkUpdateInteractive(activity, silentIfUpToDate = false)
        })
        hsv.addView(row)
        return hsv
    }

    private fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun makeChip(ctx: Context, text: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
        return Button(ctx).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(ctx, 8).toFloat()
                setStroke(dp(ctx, 1), Color.parseColor("#A7D8E2"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(ctx, 6) }
            setOnClickListener { onClick() }
        }
    }
}

/**
 * Dich vu chay ngam moi 4 tieng (00:00, 04:00, 08:00, 12:00, 16:00, 20:00):
 * Kiem tra cap nhat an nguon & tu dong don Mail > 15 ngay + Tai nguyen > 30 ngay.
 */
class OtaFourHourJobServiceV96 : JobService() {
    companion object {
        private const val JOB_ID = 9604

        fun scheduleNextFourHourCheck(context: Context) {
            try {
                val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val now = Calendar.getInstance()
                val nextSlot = (now.clone() as Calendar).apply {
                    val nextHourBlock = ((get(Calendar.HOUR_OF_DAY) / 4) + 1) * 4
                    set(Calendar.MINUTE, 2)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (nextHourBlock >= 24) {
                        add(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                    } else {
                        set(Calendar.HOUR_OF_DAY, nextHourBlock)
                    }
                }
                val delayMs = (nextSlot.timeInMillis - System.currentTimeMillis()).coerceAtLeast(15L * 60L * 1000L)
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, OtaFourHourJobServiceV96::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 30L * 60L * 1000L)
                    .build()
                js.schedule(info)
            } catch (_: Exception) {}
        }
    }

    private val bg = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters?): Boolean {
        val appCtx = applicationContext
        scheduleNextFourHourCheck(appCtx)
        bg.execute {
            try {
                StaffLocalVaultDbV96.getInstance(appCtx).purgeExpired15dAnd30d()
                AndroidOtaSelfUpdaterV88.runSilentFourHourCheck(appCtx)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        scheduleNextFourHourCheck(applicationContext)
        return false
    }

    override fun onDestroy() {
        bg.shutdownNow()
        super.onDestroy()
    }
}

class OtaBootReceiverV96 : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val appCtx = context?.applicationContext ?: return
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            appCtx.cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".apk", ignoreCase = true)) f.delete()
            }
        }
        OtaFourHourJobServiceV96.scheduleNextFourHourCheck(appCtx)
    }
}
