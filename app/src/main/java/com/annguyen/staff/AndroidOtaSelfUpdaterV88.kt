package com.annguyen.staff

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Tu Kiem Tra & Cap Nhat OTA Kenh Android APK Nhan Vien (ANMAPK1 — com.annguyen.staff).
 * Xac thuc ma bam SHA-256 truoc khi goi trinh cai dat he thong qua FileProvider.
 */
object AndroidOtaSelfUpdaterV88 {
    private const val PACKAGE_ID = "com.annguyen.staff"
    private const val CURRENT_VERSION_CODE = 880
    private const val CURRENT_SEMVER = "8.8.0"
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
                val hasUpdate = res.optBoolean("hasUpdate", false) || res.optBoolean("updateAvailable", false)
                activity.runOnUiThread {
                    if (activity.isFinishing) return@runOnUiThread
                    if (!hasUpdate) {
                        if (!silentIfUpToDate) {
                            Toast.makeText(
                                activity,
                                "🟢 Ứng dụng đang ở bản mới nhất (v$CURRENT_SEMVER).",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        showUpdatePromptDialog(activity, res)
                    }
                }
            } catch (ex: Exception) {
                if (!silentIfUpToDate) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Kiểm tra OTA: ${ex.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showUpdatePromptDialog(activity: Activity, manifest: JSONObject) {
        val nextVer = manifest.optString("semVer", manifest.optString("latestVersion", "mới"))
        val mandatory = manifest.optBoolean("isMandatory", manifest.optBoolean("mandatory", false))
        val notes = manifest.optString("notesVi", "Bản cập nhật tính năng & bảo mật mới cho App Nhân viên.")
        val sha256 = manifest.optString("sha256", manifest.optString("sha256Hex", "")).uppercase()
        val cdnUrl = manifest.optString("externalCdnUrl", manifest.optString("downloadUrl", "")).trim()
        val releaseId = manifest.optString("releaseId", "")

        val b = AlertDialog.Builder(activity)
            .setTitle(if (mandatory) "⚠ Cập nhật Bắt buộc v$nextVer" else "🚀 Đã có App Nhân viên v$nextVer")
            .setMessage("Phiên bản hiện tại: v$CURRENT_SEMVER\nBản mới: v$nextVer\n\nNội dung nâng cấp:\n$notes")
            .setCancelable(!mandatory)
            .setPositiveButton("⬇ Tải & Cài đặt") { _, _ ->
                downloadAndInstallApk(activity, releaseId, cdnUrl, sha256, nextVer)
            }
        if (!mandatory) {
            b.setNegativeButton("Để sau", null)
        }
        b.show()
    }

    private fun downloadAndInstallApk(
        activity: Activity,
        releaseId: String,
        cdnUrl: String,
        expectedSha256: String,
        semVer: String
    ) {
        Toast.makeText(activity, "⏳ Đang tải gói APK v$semVer & kiểm tra SHA-256...", Toast.LENGTH_LONG).show()
        ioPool.execute {
            try {
                val outFile = File(activity.cacheDir, "AnNguyenStaff_OTA_v${semVer.replace('.', '_')}.apk")
                if (cdnUrl.startsWith("https://", ignoreCase = true)) {
                    val conn = (URL(cdnUrl).openConnection() as HttpURLConnection).apply {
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
                    throw Exception("Chưa có đường dẫn tải gói APK trên kênh ANMAPK1.")
                }

                val rawBytes = outFile.readBytes()
                if (rawBytes.size < 16384) throw Exception("Tệp APK tải về không hợp lệ.")
                if (expectedSha256.length == 64) {
                    val actual = ArmoredEndpointVaultV88.sha256HexUpper(rawBytes)
                    if (!actual.equals(expectedSha256, ignoreCase = true)) {
                        outFile.delete()
                        throw Exception("Mã băm SHA-256 không khớp chữ ký máy chủ!")
                    }
                }

                activity.runOnUiThread {
                    launchPackageInstaller(activity, outFile)
                }
            } catch (ex: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "❌ Lỗi cập nhật OTA: ${ex.message}", Toast.LENGTH_LONG).show()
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
