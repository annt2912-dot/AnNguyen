package com.annguyen.staff

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Cap nhat Phien ban An Nguon v9.6.0 (Build 960 — Chu ky tu dong ngam moi 4 tieng):
 * - An 100% thong tin May chu, Link ket noi, Drive, CDN.
 * - Hien thi duy nhat 01 nut bam "Kiem tra cap nhat" gon sach tren giao dien.
 */
object AndroidOtaSelfUpdaterV88 {
    const val PACKAGE_ID = "com.annguyen.staff"
    const val CURRENT_VERSION_CODE = 960
    const val CURRENT_SEMVER = "9.6.0"
    const val CHECK_INTERVAL_HOURS = 4
    private const val NOTIF_CH_ID = "anm_staff_upd_v96"
    private val ioPool = Executors.newSingleThreadExecutor()

    fun checkUpdateInteractive(activity: Activity, silentIfUpToDate: Boolean = false) {
        ioPool.execute {
            try {
                val req = JSONObject().apply {
                    put("action", "check_android_ota")
                    put("packageId", PACKAGE_ID)
                    put("versionCode", CURRENT_VERSION_CODE)
                    put("semVer", CURRENT_SEMVER)
                }
                val res = StaffRpcClientV88.postRawPayload(activity, req)
                val remoteCode = res.optInt("versionCode", res.optInt("latestVersionCode", 0))
                val hasUpdate = (res.optBoolean("hasUpdate", false) || res.optBoolean("updateAvailable", false)) &&
                    (remoteCode == 0 || remoteCode > CURRENT_VERSION_CODE)
                activity.runOnUiThread {
                    if (activity.isFinishing) return@runOnUiThread
                    if (!hasUpdate) {
                        if (!silentIfUpToDate) {
                            Toast.makeText(
                                activity,
                                "✓ Đang sử dụng phiên bản mới nhất (v$CURRENT_SEMVER).",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        showStealthUpdateDialog(activity, res)
                    }
                }
            } catch (ex: Exception) {
                if (!silentIfUpToDate) {
                    val clean = StaffRpcClientV88.sanitizeMessage(ex.message ?: "Tạm thời chưa kiểm tra được phiên bản.")
                    activity.runOnUiThread {
                        if (!activity.isFinishing) {
                            Toast.makeText(activity, clean, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    fun runSilentFourHourCheck(context: Context) {
        try {
            val req = JSONObject().apply {
                put("action", "check_android_ota")
                put("packageId", PACKAGE_ID)
                put("versionCode", CURRENT_VERSION_CODE)
                put("semVer", CURRENT_SEMVER)
            }
            val res = StaffRpcClientV88.postRawPayload(context, req)
            val remoteCode = res.optInt("versionCode", res.optInt("latestVersionCode", 0))
            val hasUpdate = (res.optBoolean("hasUpdate", false) || res.optBoolean("updateAvailable", false)) &&
                (remoteCode == 0 || remoteCode > CURRENT_VERSION_CODE)
            if (hasUpdate) {
                val nextVer = res.optString("semVer", res.optString("latestVersion", "mới"))
                pushSystemUpdateNotification(context, nextVer)
            }
        } catch (_: Exception) {
        }
    }

    private fun pushSystemUpdateNotification(context: Context, nextVer: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    NOTIF_CH_ID,
                    "Cập nhật Phần mềm An Nguyên",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                nm.createNotificationChannel(ch)
            }
            val openIt = Intent(context, LoginOtpQuickActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            val pi = PendingIntent.getActivity(context, 9601, openIt, piFlags)
            val notif = NotificationCompat.Builder(context, NOTIF_CH_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Đã có phiên bản mới v$nextVer")
                .setContentText("Chạm để mở ứng dụng An Nguyên Staff và cập nhật tự động.")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(9601, notif)
        } catch (_: Exception) {
        }
    }

    private fun showStealthUpdateDialog(activity: Activity, manifest: JSONObject) {
        val nextVer = manifest.optString("semVer", manifest.optString("latestVersion", "mới"))
        val mandatory = manifest.optBoolean("isMandatory", manifest.optBoolean("mandatory", false))
        val notes = StaffRpcClientV88.sanitizeMessage(
            manifest.optString("notesVi", "Bản nâng cấp hiệu năng & bảo mật mới cho nhân sự An Nguyên · Nam Thanh.")
        )
        val sha256 = manifest.optString("sha256", manifest.optString("sha256Hex", "")).uppercase()
        val directUrl = manifest.optString("externalCdnUrl", manifest.optString("downloadUrl", "")).trim()
        val releaseId = manifest.optString("releaseId", "")

        val b = AlertDialog.Builder(activity)
            .setTitle(if (mandatory) "⚠️ Cập nhật Bắt buộc v$nextVer" else "📲 Đã có Phiên bản Mới v$nextVer")
            .setMessage("Đang dùng: v$CURRENT_SEMVER\nPhiên bản mới: v$nextVer\n\nNội dung nâng cấp:\n$notes")
            .setCancelable(!mandatory)
            .setPositiveButton("⬇️ Tải & Cập nhật") { _, _ ->
                downloadAndInstallApk(activity, releaseId, directUrl, sha256, nextVer)
            }
        if (!mandatory) {
            b.setNegativeButton("Để sau", null)
        }
        b.show()
    }

    private fun downloadAndInstallApk(
        activity: Activity,
        releaseId: String,
        directUrl: String,
        expectedSha256: String,
        semVer: String
    ) {
        Toast.makeText(activity, "⏳ Đang tải gói cập nhật v$semVer & xác thực chữ ký...", Toast.LENGTH_LONG).show()
        ioPool.execute {
            try {
                val outFile = File(activity.cacheDir, "AnNguyenStaff_Upd_v${semVer.replace('.', '_')}.apk")
                if (directUrl.startsWith("https://", ignoreCase = true)) {
                    val conn = (URL(directUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 60_000
                        readTimeout = 60_000
                        instanceFollowRedirects = true
                    }
                    conn.inputStream.use { input ->
                        FileOutputStream(outFile).use { out -> input.copyTo(out) }
                    }
                    conn.disconnect()
                } else if (releaseId.isNotBlank()) {
                    var offset = 0L
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val chunkReq = JSONObject().apply {
                                put("action", "download_android_ota_chunk")
                                put("packageId", PACKAGE_ID)
                                put("releaseId", releaseId)
                                put("offset", offset)
                                put("chunkSize", 524288)
                            }
                            val chunkRes = StaffRpcClientV88.postRawPayload(activity, chunkReq)
                            val b64 = chunkRes.optString("chunkBase64", "")
                            if (b64.isEmpty()) break
                            val slice = Base64.decode(b64, Base64.DEFAULT)
                            if (slice.isEmpty()) break
                            fos.write(slice)
                            offset += slice.size
                            if (chunkRes.optBoolean("eof", false)) break
                        }
                    }
                } else {
                    throw Exception("Gói cập nhật đang được đồng bộ, vui lòng thử lại sau ít phút.")
                }

                val rawBytes = outFile.readBytes()
                if (rawBytes.size < 16384) throw Exception("Gói cài đặt tải về chưa hoàn chỉnh.")
                if (expectedSha256.length == 64) {
                    val actual = ArmoredEndpointVaultV88.sha256HexUpper(rawBytes)
                    if (!actual.equals(expectedSha256, ignoreCase = true)) {
                        outFile.delete()
                        throw Exception("Mã kiểm định toàn vẹn SHA-256 không khớp!")
                    }
                }

                activity.runOnUiThread {
                    if (!activity.isFinishing) launchPackageInstaller(activity, outFile)
                }
            } catch (ex: Exception) {
                val clean = StaffRpcClientV88.sanitizeMessage(ex.message ?: "Không thể tải gói cập nhật.")
                activity.runOnUiThread {
                    if (!activity.isFinishing) {
                        Toast.makeText(activity, "❌ $clean", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun launchPackageInstaller(activity: Activity, apkFile: File) {
        val uri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        } else {
            Uri.fromFile(apkFile)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }
}
