package com.annguyen.staff

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

/**
 * Cau noi HTTPS Song Kenh (STAFF_MOBILE_APP_V70 & STAFF_WINAPP_RPC_V70) cho Android APK v8.8.0.
 * Tu xu ly chuyen huong HTTP 302 2 buoc (POST -> GET Location) va an URL may chu trong thong bao loi.
 */
class RpcSessionExpiredExceptionV88(message: String) : Exception(message)

object StaffRpcClientV88 {
    private const val CHANNEL_MOBILE = "STAFF_MOBILE_APP_V70"
    private const val CHANNEL_RPC = "STAFF_WINAPP_RPC_V70"
    private const val APP_VERSION_NAME = "8.8.0"
    private const val TIMEOUT_MS = 60_000

    /**
     * Goi nhanh Mobile Action (tryHandleStaffMobilePost_ + Z_880_UnifiedAuthRbacBridge + AUTH_8A).
     */
    fun postMobileAction(context: Context, action: String, params: JSONObject = JSONObject()): JSONObject {
        val body = JSONObject(params.toString())
        body.put("channel", CHANNEL_MOBILE)
        body.put("action", action)
        if (!body.has("deviceFingerprint")) {
            val fp = TrustedDeviceManager.getDeviceFingerprint(context)
            body.put("deviceFingerprint", fp)
            body.put("deviceId", fp)
        }
        if (!body.has("deviceModel")) body.put("deviceModel", TrustedDeviceManager.getDeviceModelLabel())
        if (!body.has("osVersion")) body.put("osVersion", TrustedDeviceManager.getOsVersionLabel())
        if (!body.has("appVersion")) body.put("appVersion", APP_VERSION_NAME)

        val endpoint = ArmoredEndpointVaultV88.resolveEndpointUrl(context)
        val raw = sendPostFollow302(endpoint, body.toString())
        val json = parseJsonSafe(raw)
        val status = json.optString("status", "").uppercase()

        // Cac trang thai hop le cua luong OTP & Poll QR
        if (status == "OTP_REQUIRED" || status == "OTP_REQUIRED_ON_TARGET" || status == "PENDING") {
            return json
        }
        if (!json.optBoolean("ok", false)) {
            val code = json.optString("errorCode", "")
            val err = sanitizeMessage(json.optString("error", "Yêu cầu không thành công."))
            if (code.contains("SESSION_EXPIRED", true) || code.contains("SESSION_REVOKED", true) || err.contains("SESSION_EXPIRED", true)) {
                throw RpcSessionExpiredExceptionV88(err)
            }
            throw Exception(err)
        }
        return json
    }

    /**
     * Goi truc tiep bat ky ham RPC nao tren kenh STAFF_WINAPP_RPC_V70 (WMS, AMIS, HR, Trusted Devices, RBAC).
     */
    fun invokeRpc(context: Context, method: String, vararg args: Any?): Any? {
        val arr = JSONArray()
        for (a in args) arr.put(a)
        val req = JSONObject().apply {
            put("channel", CHANNEL_RPC)
            put("rpcChannel", CHANNEL_RPC)
            put("wh_key", "__STAFF_WINAPP_RPC_V70__")
            put("method", method)
            put("args", arr)
        }
        val endpoint = ArmoredEndpointVaultV88.resolveEndpointUrl(context)
        val raw = sendPostFollow302(endpoint, req.toString())
        val outer = parseJsonSafe(raw)
        if (!outer.optBoolean("ok", false)) {
            val code = outer.optString("errorCode", "")
            val err = sanitizeMessage(outer.optString("error", "Lỗi thực thi RPC: $method"))
            if (code.contains("SESSION_EXPIRED", true) || code.contains("SESSION_REVOKED", true) || err.contains("hết hạn", true)) {
                throw RpcSessionExpiredExceptionV88(err)
            }
            throw Exception(err)
        }
        return outer.opt("result")
    }

    fun invokeRpcObject(context: Context, method: String, vararg args: Any?): JSONObject {
        val res = invokeRpc(context, method, *args)
        return when (res) {
            is JSONObject -> res
            is String -> try { JSONObject(res) } catch (_: Exception) { JSONObject().put("raw", res) }
            else -> JSONObject()
        }
    }

    /**
     * Goi kiem tra OTA Android APK tren kenh ANMAPK1 (com.annguyen.staff).
     */
    fun postRawPayload(context: Context, payload: JSONObject): JSONObject {
        val endpoint = ArmoredEndpointVaultV88.resolveEndpointUrl(context)
        val raw = sendPostFollow302(endpoint, payload.toString())
        return parseJsonSafe(raw)
    }

    private fun parseJsonSafe(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw Exception("Máy chủ trả về phản hồi rỗng.")
        return try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            throw Exception("Phản hồi máy chủ không đúng định dạng JSON hợp lệ.")
        }
    }

    private fun sendPostFollow302(endpointUrl: String, jsonUtf8: String): String {
        val bytes = jsonUtf8.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", "AnNguyenStaffMobile/8.8.0 (Android; DualEntityERP)")
            setFixedLengthStreamingMode(bytes.size)
        }

        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw Exception("Không nhận được đường dẫn phản hồi từ cổng đám mây.")
                return fetchRedirectGet(loc)
            }
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            return readStreamUtf8(stream, conn.contentEncoding)
        } catch (ex: Exception) {
            throw Exception("Lỗi kết nối mạng: " + sanitizeMessage(ex.message ?: ex.toString()))
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchRedirectGet(redirectUrl: String): String {
        var currentUrl = redirectUrl
        for (hop in 0 until 5) {
            val getConn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("User-Agent", "AnNguyenStaffMobile/8.8.0 (Android; DualEntityERP)")
            }
            try {
                val code = getConn.responseCode
                if (code in intArrayOf(301, 302, 303, 307, 308)) {
                    val next = getConn.getHeaderField("Location")
                    getConn.disconnect()
                    if (next.isNullOrBlank()) break
                    currentUrl = next
                    continue
                }
                val st = if (code in 200..299) getConn.inputStream else (getConn.errorStream ?: getConn.inputStream)
                return readStreamUtf8(st, getConn.contentEncoding)
            } finally {
                getConn.disconnect()
            }
        }
        throw Exception("Quá số lần chuyển hướng kết nối đám mây.")
    }

    private fun readStreamUtf8(stream: InputStream?, encoding: String?): String {
        if (stream == null) return ""
        val wrapped = if (encoding != null && encoding.contains("gzip", ignoreCase = true)) {
            GZIPInputStream(stream)
        } else {
            stream
        }
        BufferedReader(InputStreamReader(wrapped, StandardCharsets.UTF_8)).use { br ->
            val sb = StringBuilder()
            var line: String?
            while (br.readLine().also { line = it } != null) {
                sb.append(line).append('\n')
            }
            return sb.toString()
        }
    }

    fun sanitizeMessage(raw: String): String {
        return raw
            .replace(Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE), "[CloudGateway]")
            .replace(Regex("/[a-z]{5,7}/s/[A-Za-z0-9_\\-]+[^\\s\"'<>]*", RegexOption.IGNORE_CASE), "")
            .trim()
    }
}
