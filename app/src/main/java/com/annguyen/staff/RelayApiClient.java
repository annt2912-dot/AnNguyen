package com.annguyen.staff;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.HttpsURLConnection;

/**
 * Ket noi HTTPS JSON toi Google Apps Script WebApp cua An Nguyen:
 * - Tu dong xu ly HTTP 302/307 Redirect cua Google Apps Script WebApp -> GoogleUserContent Echo.
 * - Ho tro kiem tra thu hoi phien tu xa (SESSION_REVOKED) va che do Kiem thu Noi bo co kiem soat
 *   truoc khi nang cap Code.gs o Giai doan 4.
 */
public final class RelayApiClient {

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 25000;
    private static final int MAX_REDIRECT_HOPS = 5;

    // Mat khau kiem thu noi bo co kiem soat (chi hoat dong khi bat cong tac Kiem thu Noi bo truoc GD 4)
    public static final String INTERNAL_DEMO_ACCESS_KEY = "AnNguyen@2026";

    private RelayApiClient() {}

    public static final class LoginResult {
        public final boolean ok;
        public final boolean revoked;
        public final boolean offlineDemo;
        public final String errorCode;
        public final String message;
        public final SecureSessionStore.StaffSession session;

        public LoginResult(
                boolean ok,
                boolean revoked,
                boolean offlineDemo,
                String errorCode,
                String message,
                SecureSessionStore.StaffSession session) {
            this.ok = ok;
            this.revoked = revoked;
            this.offlineDemo = offlineDemo;
            this.errorCode = errorCode == null ? "" : errorCode;
            this.message = message == null ? "" : message;
            this.session = session;
        }
    }

    public static final class HeartbeatResult {
        public final boolean ok;
        public final boolean revoked;
        public final boolean networkError;
        public final int latestOtaVersionCode;
        public final String latestOtaSemVer;
        public final String message;

        public HeartbeatResult(
                boolean ok,
                boolean revoked,
                boolean networkError,
                int latestOtaVersionCode,
                String latestOtaSemVer,
                String message) {
            this.ok = ok;
            this.revoked = revoked;
            this.networkError = networkError;
            this.latestOtaVersionCode = latestOtaVersionCode;
            this.latestOtaSemVer = latestOtaSemVer == null ? "" : latestOtaSemVer;
            this.message = message == null ? "" : message;
        }
    }

    private static String nowUtcIso() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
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
            if (bos.size() > 8 * 1024 * 1024) {
                throw new IOException("Response payload exceeded 8 MB safety limit.");
            }
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    public static JSONObject postJsonToRelay(Context ctx, JSONObject payload) throws IOException, JSONException {
        String targetUrl = StaffConfig.getActiveRelayUrl(ctx);
        if (!targetUrl.startsWith("https://")) {
            throw new IOException("Chi chap nhan ket noi HTTPS bao mat toi may chu An Nguyen.");
        }

        byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        String currentUrl = targetUrl;
        String method = "POST";

        for (int hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
            URL url = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Chan chuyen huong khong phai HTTPS: " + url.getProtocol());
            }

            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "AnNguyenStaffMobile/" + StaffConfig.APP_SEMVER + " (Android)");
            conn.setRequestProperty("X-Relay-Token", StaffConfig.getActiveRelayToken(ctx));

            if ("POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bodyBytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyBytes);
                    os.flush();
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
                    throw new IOException("May chu chuyen huong HTTP " + status + " nhung thieu Location.");
                }
                URL nextUrl = new URL(url, location.trim());
                currentUrl = nextUrl.toString();
                // Google Apps Script tra ket qua JSON qua GET tai cong Echo GoogleUserContent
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
                throw new IOException("May chu tra ve phan hoi rong (HTTP " + status + ").");
            }
            return new JSONObject(trimmed);
        }

        throw new IOException("Vuot qua so lan chuyen huong HTTPS cho phep (" + MAX_REDIRECT_HOPS + ").");
    }

    public static LoginResult loginStaff(
            Context ctx,
            String accountInput,
            String secretInput,
            String selectedRole,
            String selectedEntity,
            boolean allowInternalTestFallback,
            boolean isEn) {

        String account = accountInput == null ? "" : accountInput.trim();
        String secret = secretInput == null ? "" : secretInput.trim();
        String normRole = StaffConfig.normalizeRole(selectedRole);
        String normEntity = LegalInfo.normalizeEntityCode(selectedEntity);

        if (account.isEmpty() || secret.isEmpty()) {
            return new LoginResult(
                    false,
                    false,
                    false,
                    "EMPTY_CREDENTIALS",
                    isEn ? "Please enter both your staff email/ID and access key."
                            : "Vui lòng nhập đầy đủ Email / Mã nhân viên và Mật khẩu truy cập.",
                    null
            );
        }

        String deviceId = SecureSessionStore.getOrCreateDeviceInstallId(ctx);
        String deviceModel = SecureSessionStore.getDeviceModelSummary();

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_mobile_login");
            req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
            req.put("packageId", StaffConfig.APP_PACKAGE_ID);
            req.put("versionCode", StaffConfig.APP_VERSION_CODE);
            req.put("appVersion", StaffConfig.APP_SEMVER);
            req.put("account", account);
            req.put("secret", secret);
            req.put("requestedRole", normRole);
            req.put("requestedEntity", normEntity);
            req.put("deviceId", deviceId);
            req.put("deviceModel", deviceModel);

            JSONObject resp = postJsonToRelay(ctx, req);
            boolean ok = resp.optBoolean("ok", false);
            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String errText = resp.optString("error", resp.optString("message", "")).trim();

            if (ok) {
                String sessionToken = resp.optString("sessionToken", "").trim();
                if (!sessionToken.isEmpty()) {
                    String serverRole = StaffConfig.normalizeRole(resp.optString("role", normRole));
                    String serverEntity = LegalInfo.normalizeEntityCode(resp.optString("activeEntity", normEntity));
                    String allowedCsv = resp.optString("allowedEntities",
                            StaffConfig.ROLE_STAFF_TECH_CS.equals(serverRole)
                                    ? serverEntity
                                    : (LegalInfo.ENTITY_CODE_AN_NGUYEN + "," + LegalInfo.ENTITY_CODE_NAM_THANH));
                    String staffId = resp.optString("staffId", account);
                    String fullName = resp.optString("fullName", deriveDisplayNameFromAccount(account, serverRole, isEn));

                    SecureSessionStore.StaffSession liveSession = new SecureSessionStore.StaffSession(
                            staffId,
                            account,
                            fullName,
                            serverRole,
                            serverEntity,
                            allowedCsv,
                            sessionToken,
                            resp.optString("issuedAt", nowUtcIso()),
                            false
                    );
                    return new LoginResult(
                            true,
                            false,
                            false,
                            "OK",
                            isEn ? "Authenticated with An Nguyen Relay Server." : "Đăng nhập máy chủ An Nguyên thành công.",
                            liveSession
                    );
                }
            }

            if ("SESSION_REVOKED".equalsIgnoreCase(code) || "ACCOUNT_LOCKED".equalsIgnoreCase(code)
                    || resp.optBoolean("revoked", false)) {
                return new LoginResult(
                        false,
                        true,
                        false,
                        "SESSION_REVOKED",
                        errText.isEmpty()
                                ? (isEn ? "This staff account or device has been locked by Administrator."
                                : "Tài khoản hoặc thiết bị này đã bị Quản trị viên khóa truy cập.")
                                : errText,
                        null
                );
            }

            // Neu Code.gs hien tai chua nang cap len Giai doan 4 (tra ve Missing Windows ID / Unknown action)
            boolean serverNotUpgradedYet = errText.contains("Missing Windows ID")
                    || errText.toLowerCase(Locale.US).contains("unknown action")
                    || errText.toLowerCase(Locale.US).contains("unsupported action")
                    || "UNSUPPORTED_ACTION".equalsIgnoreCase(code);

            if (allowInternalTestFallback && serverNotUpgradedYet) {
                return tryBuildControlledDemoLogin(account, secret, normRole, normEntity, deviceId, isEn);
            }

            return new LoginResult(
                    false,
                    false,
                    false,
                    code.isEmpty() ? "AUTH_REJECTED" : code,
                    errText.isEmpty()
                            ? (isEn ? "Login rejected by server." : "Máy chủ từ chối thông tin đăng nhập.")
                            : errText,
                    null
            );

        } catch (IOException | JSONException netEx) {
            if (allowInternalTestFallback) {
                LoginResult demo = tryBuildControlledDemoLogin(account, secret, normRole, normEntity, deviceId, isEn);
                if (demo.ok) {
                    return demo;
                }
            }
            return new LoginResult(
                    false,
                    false,
                    false,
                    "NETWORK_ERROR",
                    (isEn ? "Cannot reach An Nguyen Relay Server: " : "Không kết nối được máy chủ An Nguyên: ")
                            + netEx.getMessage(),
                    null
            );
        }
    }

    private static LoginResult tryBuildControlledDemoLogin(
            String account,
            String secret,
            String selectedRole,
            String selectedEntity,
            String deviceId,
            boolean isEn) {

        if (!INTERNAL_DEMO_ACCESS_KEY.equals(secret)) {
            return new LoginResult(
                    false,
                    false,
                    false,
                    "DEMO_KEY_MISMATCH",
                    isEn ? "Backend Stage 4 API is not active yet. For Pre-Stage-4 testing, use access key: AnNguyen@2026"
                            : "Máy chủ chưa bật nhánh API Giai đoạn 4. Để đăng nhập Kiểm thử Nội bộ, dùng mật khẩu mẫu: AnNguyen@2026",
                    null
            );
        }

        String resolvedRole = selectedRole;
        String lowerAcc = account.toLowerCase(Locale.US);
        if (lowerAcc.startsWith("quanly") || lowerAcc.startsWith("admin") || lowerAcc.startsWith("giamdoc")) {
            resolvedRole = StaffConfig.ROLE_MANAGER_ADMIN;
        } else if (lowerAcc.startsWith("ketoan") || lowerAcc.startsWith("acc")) {
            resolvedRole = StaffConfig.ROLE_ACCOUNTANT;
        } else if (lowerAcc.startsWith("cskh") || lowerAcc.startsWith("kythuat") || lowerAcc.startsWith("kd")) {
            resolvedRole = StaffConfig.ROLE_STAFF_TECH_CS;
        }

        String allowedEntities = LegalInfo.ENTITY_CODE_AN_NGUYEN + "," + LegalInfo.ENTITY_CODE_NAM_THANH;
        String demoToken = "DEMO-S12-" + StaffConfig.sha256HexUpper(
                (account + "|" + resolvedRole + "|" + deviceId + "|" + nowUtcIso()).getBytes(StandardCharsets.UTF_8)
        ).substring(0, 24);

        SecureSessionStore.StaffSession demoSession = new SecureSessionStore.StaffSession(
                "NV-" + resolvedRole.substring(0, Math.min(4, resolvedRole.length())),
                account,
                deriveDisplayNameFromAccount(account, resolvedRole, isEn),
                resolvedRole,
                selectedEntity,
                allowedEntities,
                demoToken,
                nowUtcIso(),
                true
        );

        return new LoginResult(
                true,
                false,
                true,
                "OK_INTERNAL_DEMO",
                isEn ? "Signed in via Controlled Internal Test Mode (Stage 1.2)."
                        : "Đăng nhập thành công ở Chế độ Kiểm thử Nội bộ (Giai đoạn 1.2).",
                demoSession
        );
    }

    private static String deriveDisplayNameFromAccount(String account, String role, boolean isEn) {
        String lower = account.toLowerCase(Locale.US);
        if (lower.startsWith("quanly") || StaffConfig.ROLE_MANAGER_ADMIN.equals(role) && lower.contains("@")) {
            return isEn ? "An Nguyen Management" : "Ban Quản lý — An Nguyên";
        }
        if (lower.startsWith("ketoan") || StaffConfig.ROLE_ACCOUNTANT.equals(role) && lower.contains("@")) {
            return isEn ? "Accounting Department" : "Phòng Kế toán — An Nguyên";
        }
        if (lower.startsWith("cskh") || lower.startsWith("kythuat")) {
            return isEn ? "CS & Technical Team" : "BP. CSKH & Kỹ thuật";
        }
        int at = account.indexOf('@');
        return at > 0 ? account.substring(0, at) : account;
    }

    public static HeartbeatResult checkSessionHeartbeat(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean isEn) {

        if (session == null) {
            return new HeartbeatResult(false, true, false, 0, "",
                    isEn ? "No active session." : "Không có phiên đăng nhập.");
        }
        if (session.offlineDemoMode) {
            return new HeartbeatResult(
                    true,
                    false,
                    false,
                    StaffConfig.APP_VERSION_CODE,
                    StaffConfig.APP_SEMVER,
                    isEn ? "Internal Test Session active locally." : "Phiên Kiểm thử Nội bộ đang hoạt động bình thường."
            );
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_mobile_heartbeat");
            req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
            req.put("packageId", StaffConfig.APP_PACKAGE_ID);
            req.put("versionCode", StaffConfig.APP_VERSION_CODE);
            req.put("staffId", session.staffId);
            req.put("account", session.account);
            req.put("sessionToken", session.sessionToken);
            req.put("activeEntity", session.activeEntity);
            req.put("deviceId", SecureSessionStore.getOrCreateDeviceInstallId(ctx));

            JSONObject resp = postJsonToRelay(ctx, req);
            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            boolean revoked = resp.optBoolean("revoked", false)
                    || "SESSION_REVOKED".equalsIgnoreCase(code)
                    || "ACCOUNT_LOCKED".equalsIgnoreCase(code);

            if (revoked) {
                String msg = resp.optString("message", resp.optString("error", ""));
                return new HeartbeatResult(
                        false,
                        true,
                        false,
                        0,
                        "",
                        msg.isEmpty()
                                ? (isEn ? "Your mobile session was revoked remotely by Admin."
                                : "Phiên làm việc trên điện thoại này đã bị Quản trị viên thu hồi từ xa.")
                                : msg
                );
            }

            int latestCode = resp.optInt("latestApkVersionCode", StaffConfig.APP_VERSION_CODE);
            String latestVer = resp.optString("latestApkSemVer", StaffConfig.APP_SEMVER);
            return new HeartbeatResult(
                    true,
                    false,
                    false,
                    latestCode,
                    latestVer,
                    isEn ? "Session verified with An Nguyen Server." : "Phiên hợp lệ trên máy chủ An Nguyên."
            );
        } catch (IOException | JSONException e) {
            return new HeartbeatResult(
                    false,
                    false,
                    true,
                    0,
                    "",
                    (isEn ? "Offline / Temporary network issue: " : "Mạng tạm thời gián đoạn: ") + e.getMessage()
            );
        }
    }
}
