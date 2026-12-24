package com.annguyen.staff;

import android.content.Context;
import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * Tang truyen tai HTTPS Relay bao mat danh cho An Nguyen Staff Mobile v1.5.0_Official (Build 9).
 * - Chi chap nhan ket noi HTTPS, xu ly chuyen huong 302/303/307/308 cua Google Apps Script (POST -> GET).
 * - Khong chua URL goc dang chuoi tho (doc qua StaffConfig.getActiveRelayUrl / getActiveRelayToken).
 * - Cung cap Heartbeat kiem tra phien tu xa & phat hien ban cap nhat OTA moi tren Staff_Apk_Releases.
 */
public final class RelayApiClient {

    public static final String INTERNAL_DEMO_ACCESS_KEY = "ANM-DEMO-2026";

    private static final int CONNECT_TIMEOUT_MS = 18_000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 30_000;
    private static final int MAX_REDIRECT_HOPS = 5;

    private RelayApiClient() {
    }

    public static final class HeartbeatResult {
        public final boolean ok;
        public final boolean revoked;
        public final int latestOtaVersionCode;
        public final String latestOtaSemVer;
        public final String message;

        public HeartbeatResult(
                boolean ok,
                boolean revoked,
                int latestOtaVersionCode,
                String latestOtaSemVer,
                String message) {
            this.ok = ok;
            this.revoked = revoked;
            this.latestOtaVersionCode = latestOtaVersionCode;
            this.latestOtaSemVer = latestOtaSemVer == null ? "" : latestOtaSemVer.trim();
            this.message = message == null ? "" : message.trim();
        }
    }

    private static String readStreamUtf8(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() > 14 * 1024 * 1024) {
                throw new IOException("Response payload exceeded 14 MB safety limit.");
            }
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    public static JSONObject postJsonToRelay(Context ctx, JSONObject payload) throws IOException, JSONException {
        return postJsonToRelayWithTimeout(ctx, payload, DEFAULT_READ_TIMEOUT_MS);
    }

    public static JSONObject postJsonToRelayWithTimeout(
            Context ctx,
            JSONObject payload,
            int readTimeoutMs) throws IOException, JSONException {
        String targetUrl = StaffConfig.getActiveRelayUrl(ctx);
        if (targetUrl == null || !targetUrl.startsWith("https://")) {
            throw new IOException("Chỉ chấp nhận kết nối HTTPS bảo mật tới máy chủ An Nguyên.");
        }

        byte[] bodyBytes = (payload != null ? payload.toString() : "{}").getBytes(StandardCharsets.UTF_8);
        String currentUrl = targetUrl;
        String method = "POST";

        for (int hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
            URL url = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Chặn chuyển hướng không phải HTTPS: " + url.getProtocol());
            }

            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(Math.max(DEFAULT_READ_TIMEOUT_MS, readTimeoutMs));
            conn.setUseCaches(false);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "AnNguyenStaffMobile/" + StaffConfig.APP_SEMVER + " (Android)");
            conn.setRequestProperty("X-Relay-Token", StaffConfig.getActiveRelayToken(ctx));

            if ("POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bodyBytes.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(bodyBytes);
                    os.flush();
                } finally {
                    try {
                        os.close();
                    } catch (IOException ignored) {
                    }
                }
            }

            int status = conn.getResponseCode();
            if (status == HttpURLConnection.HTTP_MOVED_PERM
                    || status == HttpURLConnection.HTTP_MOVED_TEMP
                    || status == HttpURLConnection.HTTP_SEE_OTHER
                    || status == 307
                    || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("Máy chủ chuyển hướng HTTP " + status + " nhưng thiếu Location.");
                }
                URL nextUrl = new URL(url, location.trim());
                currentUrl = nextUrl.toString();
                method = "GET";
                continue;
            }

            InputStream stream = (status >= 200 && status < 400) ? conn.getInputStream() : conn.getErrorStream();
            String rawResp;
            try {
                rawResp = readStreamUtf8(stream);
            } finally {
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (IOException ignored) {
                    }
                }
                conn.disconnect();
            }

            String trimmed = rawResp.trim();
            if (trimmed.isEmpty()) {
                throw new IOException("Máy chủ trả về phản hồi rỗng (HTTP " + status + ").");
            }
            if (!trimmed.startsWith("{")) {
                throw new IOException("Phản hồi máy chủ không phải JSON hợp lệ (HTTP " + status + ").");
            }
            return new JSONObject(trimmed);
        }

        throw new IOException("Vượt quá số lần chuyển hướng HTTPS cho phép (" + MAX_REDIRECT_HOPS + ").");
    }

    public static HeartbeatResult checkSessionHeartbeat(
            Context ctx,
            SecureSessionStore.StaffSession sess,
            boolean isEn) {
        if (ctx == null || sess == null || sess.offlineDemoMode) {
            return new HeartbeatResult(true, false, 0, "", "");
        }
        try {
            JSONObject req = new JSONObject();
            req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
            req.put("action", "staff_mobile_heartbeat");
            req.put("sessionToken", sess.sessionToken.isEmpty() ? sess.portalSessionToken : sess.sessionToken);
            req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(ctx));
            req.put("deviceModel", SecureSessionStore.getDeviceModelLabel());
            req.put("osVersion", String.valueOf(Build.VERSION.RELEASE));
            req.put("appVersion", StaffConfig.APP_SEMVER);
            req.put("versionCode", StaffConfig.APP_VERSION_CODE);

            JSONObject resp = postJsonToRelayWithTimeout(ctx, req, 20_000);
            if (resp == null) {
                return new HeartbeatResult(false, false, 0, "", "");
            }

            String code = resp.optString("errorCode", resp.optString("code", ""));
            boolean isRev = resp.optBoolean("revoked", false)
                    || "SESSION_REVOKED".equalsIgnoreCase(code);
            if (isRev) {
                String msg = resp.optString("error", resp.optString("message",
                        isEn ? "This device session was revoked by Admin."
                                : "Phiên thiết bị này đã bị Quản trị viên thu hồi từ xa."));
                return new HeartbeatResult(false, true, 0, "", msg);
            }

            if (!resp.optBoolean("ok", false)) {
                return new HeartbeatResult(false, false, 0, "",
                        resp.optString("error", resp.optString("message", "")));
            }

            String renewedPortalTok = resp.optString("portalSessionToken", "");
            long newExpMs = resp.optLong("sessionExpiresAtMs", 0L);
            if (!renewedPortalTok.isEmpty() && newExpMs > System.currentTimeMillis()) {
                SecureSessionStore.updatePortalSessionToken(ctx, renewedPortalTok, newExpMs);
            }

            int latestVer = resp.optInt("latestOtaVersionCode", 0);
            String latestSem = resp.optString("latestOtaSemVer", "");
            return new HeartbeatResult(true, false, latestVer, latestSem, "OK");
        } catch (IOException | JSONException ex) {
            return new HeartbeatResult(false, false, 0, "", ex.getMessage());
        }
    }

    public static String formatVnd(long amount) {
        return String.format(Locale.US, "%,d", amount).replace(',', '.') + " đ";
    }
}
