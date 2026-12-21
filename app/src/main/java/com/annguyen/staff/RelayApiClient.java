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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.net.ssl.HttpsURLConnection;

/**
 * Ket noi HTTPS JSON toi Google Apps Script WebApp cua An Nguyen (Nang cap Giai doan 2.1 - v1.1.0):
 * - Tu dong xu ly HTTP 302/307 Redirect cua Google Apps Script WebApp -> GoogleUserContent Echo.
 * - Ho tro kiem tra thu hoi phien tu xa (SESSION_REVOKED) va che do Kiem thu Noi bo co kiem soat.
 * - Cung cap tron bo API nghiep vu Kinh doanh / CSKH / Ky thuat tai nha:
 *   1) fetchCsTechWorkspace         (Requests_Queue, Trial_Registry, Batch_Contracts, Serial_Warranty_Registry)
 *   2) submitOrEscalateLicenseRequest (Tao de nghi cap phep / Doi PC / Trinh Quan ly duyet kem [GIA_HD:...])
 *   3) lookupCustomerTaxId          (Kiem dinh Modulo-11 MST 10/13/12 so, Ma DVQHNS 7 so & tra cuu Phap nhan)
 *   4) uploadCustomerVoucherToDrive (Day anh BBNT / Tem Serial / Phieu thu vao Cong ty -> Nam -> Khach hang)
 */
public final class RelayApiClient {

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 25000;
    private static final int UPLOAD_READ_TIMEOUT_MS = 60000;
    private static final int MAX_REDIRECT_HOPS = 5;
    private static final long SNAPSHOT_SOFT_CACHE_TTL_MS = 90L * 1000L;
    private static final long MAX_DRIVE_VOUCHER_RAW_BYTES = 4500L * 1024L;

    public static final String INTERNAL_DEMO_ACCESS_KEY = "AnNguyen@2026";

    // Bo nho dem phien RAM theo tung phap nhan (giup chuyen An Nguyen <-> Nam Thanh tuc thi)
    private static final Map<String, StaffModels.CsTechWorkspaceSnapshot> sWorkspaceCache =
            new HashMap<String, StaffModels.CsTechWorkspaceSnapshot>();

    // Du lieu Kiem thu Noi bo co trang thai tren RAM (cap nhat ngay khi nhan vien bam Trinh Quan ly duyet)
    private static boolean sDemoSeeded = false;
    private static final List<StaffModels.LicenseRequestItem> sDemoRequests =
            new ArrayList<StaffModels.LicenseRequestItem>();
    private static final List<StaffModels.TrialRegistryItem> sDemoTrials =
            new ArrayList<StaffModels.TrialRegistryItem>();
    private static final List<StaffModels.BatchContractItem> sDemoBatches =
            new ArrayList<StaffModels.BatchContractItem>();
    private static final List<StaffModels.EquipmentWarrantyItem> sDemoWarranties =
            new ArrayList<StaffModels.EquipmentWarrantyItem>();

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

    private static String nowLocalHm() {
        return new SimpleDateFormat("HH:mm dd/MM", Locale.US).format(new Date());
    }

    private static String nowLocalIsoTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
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
            if (bos.size() > 10 * 1024 * 1024) {
                throw new IOException("Response payload exceeded 10 MB safety limit.");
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

    private static boolean isStage4ActionPendingOnServer(String code, String errText) {
        String c = code == null ? "" : code.trim();
        String e = errText == null ? "" : errText.trim();
        String low = e.toLowerCase(Locale.US);
        return e.contains("Missing Windows ID")
                || low.contains("unknown action")
                || low.contains("unsupported action")
                || "UNSUPPORTED_ACTION".equalsIgnoreCase(c);
    }

    private static boolean isRevokedResponse(JSONObject resp) {
        if (resp == null) {
            return false;
        }
        String code = resp.optString("code", resp.optString("errorCode", "")).trim();
        return resp.optBoolean("revoked", false)
                || "SESSION_REVOKED".equalsIgnoreCase(code)
                || "ACCOUNT_LOCKED".equalsIgnoreCase(code);
    }

    private static void attachSessionContext(
            Context ctx,
            JSONObject req,
            SecureSessionStore.StaffSession session,
            String entityOverride) throws JSONException {
        req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
        req.put("packageId", StaffConfig.APP_PACKAGE_ID);
        req.put("versionCode", StaffConfig.APP_VERSION_CODE);
        req.put("appVersion", StaffConfig.APP_SEMVER);
        req.put("deviceId", SecureSessionStore.getOrCreateDeviceInstallId(ctx));
        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride)
                : (session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);
        req.put("activeEntity", targetEntity);
        if (session != null) {
            req.put("staffId", session.staffId);
            req.put("account", session.account);
            req.put("role", session.role);
            if (!session.offlineDemoMode) {
                req.put("sessionToken", session.sessionToken);
            }
        }
    }

    // =========================================================================
    // Stage 1.2 Authentication & Remote Revocation Heartbeat
    // =========================================================================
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

                    invalidateCsTechCache();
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

            if (isRevokedResponse(resp)) {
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

            if (allowInternalTestFallback && isStage4ActionPendingOnServer(code, errText)) {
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
        String demoToken = "DEMO-S21-" + StaffConfig.sha256HexUpper(
                (account + "|" + resolvedRole + "|" + deviceId + "|" + nowUtcIso()).getBytes(StandardCharsets.UTF_8)
        ).substring(0, 24);

        invalidateCsTechCache();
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
                isEn ? "Signed in via Controlled Internal Test Mode (v1.1.0)."
                        : "Đăng nhập thành công ở Chế độ Kiểm thử Nội bộ (v1.1.0).",
                demoSession
        );
    }

    private static String deriveDisplayNameFromAccount(String account, String role, boolean isEn) {
        String lower = account.toLowerCase(Locale.US);
        if (lower.startsWith("quanly") || (StaffConfig.ROLE_MANAGER_ADMIN.equals(role) && lower.contains("@"))) {
            return isEn ? "An Nguyen Management" : "Ban Quản lý — An Nguyên";
        }
        if (lower.startsWith("ketoan") || (StaffConfig.ROLE_ACCOUNTANT.equals(role) && lower.contains("@"))) {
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
            attachSessionContext(ctx, req, session, session.activeEntity);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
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

    // =========================================================================
    // Stage 2.1 API 1: CSKH & Technical Workspace Snapshot + Session RAM Cache
    // =========================================================================
    public static synchronized void invalidateCsTechCache() {
        sWorkspaceCache.clear();
    }

    public static synchronized StaffModels.CsTechWorkspaceSnapshot getCachedCsTechSnapshot(String entityCode) {
        String norm = LegalInfo.normalizeEntityCode(entityCode);
        return sWorkspaceCache.get(norm);
    }

    private static synchronized void putCachedCsTechSnapshot(StaffModels.CsTechWorkspaceSnapshot snap) {
        if (snap != null && snap.ok) {
            sWorkspaceCache.put(snap.entityCode, snap);
        }
    }

    public static StaffModels.CsTechWorkspaceSnapshot fetchCsTechWorkspace(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String entityOverride,
            boolean forceRefresh,
            boolean isEn) {

        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride)
                : (session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);

        if (!forceRefresh) {
            StaffModels.CsTechWorkspaceSnapshot cached = getCachedCsTechSnapshot(targetEntity);
            if (cached != null && (System.currentTimeMillis() - cached.fetchedEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) {
                return cached;
            }
        }

        if (session != null && session.offlineDemoMode) {
            StaffModels.CsTechWorkspaceSnapshot demoSnap = buildDemoCsTechSnapshot(targetEntity, isEn);
            putCachedCsTechSnapshot(demoSnap);
            return demoSnap;
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_cstech_snapshot");
            attachSessionContext(ctx, req, session, targetEntity);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.CsTechWorkspaceSnapshot(
                        false,
                        true,
                        false,
                        targetEntity,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị Quản trị viên thu hồi."),
                        Collections.<StaffModels.LicenseRequestItem>emptyList(),
                        Collections.<StaffModels.TrialRegistryItem>emptyList(),
                        Collections.<StaffModels.BatchContractItem>emptyList(),
                        Collections.<StaffModels.EquipmentWarrantyItem>emptyList()
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    StaffModels.CsTechWorkspaceSnapshot demoSnap = buildDemoCsTechSnapshot(targetEntity, isEn);
                    putCachedCsTechSnapshot(demoSnap);
                    return demoSnap;
                }
                return new StaffModels.CsTechWorkspaceSnapshot(
                        false,
                        false,
                        false,
                        targetEntity,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        err.isEmpty() ? (isEn ? "Failed to load CS/Technical workspace." : "Lỗi tải dữ liệu CSKH & Kỹ thuật.") : err,
                        Collections.<StaffModels.LicenseRequestItem>emptyList(),
                        Collections.<StaffModels.TrialRegistryItem>emptyList(),
                        Collections.<StaffModels.BatchContractItem>emptyList(),
                        Collections.<StaffModels.EquipmentWarrantyItem>emptyList()
                );
            }

            List<StaffModels.LicenseRequestItem> requests =
                    StaffModels.parseLicenseRequestsArray(resp.optJSONArray("requestsQueue"));
            List<StaffModels.TrialRegistryItem> trials =
                    StaffModels.parseTrialRegistryArray(resp.optJSONArray("trialRegistry"));
            List<StaffModels.BatchContractItem> batches =
                    StaffModels.parseBatchContractsArray(resp.optJSONArray("batchContracts"));
            List<StaffModels.EquipmentWarrantyItem> warranties =
                    StaffModels.parseEquipmentWarrantiesArray(resp.optJSONArray("equipmentWarranties"));

            StaffModels.CsTechWorkspaceSnapshot liveSnap = new StaffModels.CsTechWorkspaceSnapshot(
                    true,
                    false,
                    false,
                    targetEntity,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    isEn ? "Synced live from Google Sheets." : "Đã đồng bộ trực tiếp từ hệ thống Google Sheets.",
                    requests,
                    trials,
                    batches,
                    warranties
            );
            putCachedCsTechSnapshot(liveSnap);
            return liveSnap;

        } catch (IOException | JSONException netEx) {
            StaffModels.CsTechWorkspaceSnapshot prev = getCachedCsTechSnapshot(targetEntity);
            if (prev != null) {
                return prev;
            }
            return new StaffModels.CsTechWorkspaceSnapshot(
                    false,
                    false,
                    false,
                    targetEntity,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    (isEn ? "Network error loading CS/Tech data: " : "Lỗi mạng khi tải dữ liệu CSKH/Kỹ thuật: ") + netEx.getMessage(),
                    Collections.<StaffModels.LicenseRequestItem>emptyList(),
                    Collections.<StaffModels.TrialRegistryItem>emptyList(),
                    Collections.<StaffModels.BatchContractItem>emptyList(),
                    Collections.<StaffModels.EquipmentWarrantyItem>emptyList()
            );
        }
    }

    // =========================================================================
    // Stage 2.1 API 2: Submit License Proposal or Escalate Ticket to Manager
    // =========================================================================
    public static StaffModels.TicketActionResult submitOrEscalateLicenseRequest(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String existingRequestId,
            String deviceCode,
            String winId,
            String mbId,
            String customerName,
            String taxId,
            String customerEmail,
            String customerPhone,
            String requestedTier,
            String expiryPolicy,
            String requestType,
            String oldDeviceCode,
            String batchCode,
            long customContractVnd,
            boolean escalateToManager,
            String staffNote,
            boolean isEn) {

        String cleanReqId = StaffModels.normalizeNfc(existingRequestId);
        String cleanDev = StaffModels.normalizeDeviceCode(deviceCode);
        String cleanCust = StaffModels.normalizeNfc(customerName);
        String cleanNote = StaffModels.normalizeMultilineNfc(staffNote);
        String entityCode = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        String staffActor = session != null ? session.account : "staff@annguyenmed.vn";

        if (cleanReqId.isEmpty() && (cleanDev.isEmpty() || cleanCust.isEmpty())) {
            return new StaffModels.TicketActionResult(
                    false,
                    false,
                    false,
                    "",
                    "",
                    isEn ? "Please enter both Customer/Clinic Name and Device Code (ANM-...)."
                            : "Vui lòng nhập Tên Phòng khám / Khách hàng và Mã thiết bị (ANM-...).",
                    null
            );
        }
        if (escalateToManager && cleanNote.isEmpty()) {
            return new StaffModels.TicketActionResult(
                    false,
                    false,
                    false,
                    cleanReqId,
                    "",
                    isEn ? "Please write a brief internal note before escalating to Manager."
                            : "Vui lòng nhập ghi chú vướng mắc / đề xuất trước khi bấm Trình Quản lý duyệt.",
                    null
            );
        }

        if (session != null && session.offlineDemoMode) {
            return applyDemoTicketMutation(
                    entityCode,
                    staffActor,
                    cleanReqId,
                    cleanDev,
                    winId,
                    mbId,
                    cleanCust,
                    taxId,
                    customerEmail,
                    customerPhone,
                    requestedTier,
                    expiryPolicy,
                    requestType,
                    oldDeviceCode,
                    batchCode,
                    customContractVnd,
                    escalateToManager,
                    cleanNote,
                    isEn
            );
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_submit_or_escalate_request");
            attachSessionContext(ctx, req, session, entityCode);
            req.put("requestId", cleanReqId);
            req.put("deviceCode", cleanDev);
            req.put("winId", StaffModels.normalizeNfc(winId));
            req.put("mbId", StaffModels.normalizeNfc(mbId));
            req.put("customerName", cleanCust);
            req.put("taxId", StaffModels.normalizeTaxOrDvqhns(taxId));
            req.put("customerEmail", StaffModels.normalizeNfc(customerEmail));
            req.put("customerPhone", StaffModels.normalizeNfc(customerPhone));
            req.put("requestedTier", StaffModels.normalizeTier(requestedTier));
            req.put("expiryPolicy", StaffModels.normalizeNfc(expiryPolicy));
            req.put("requestType", StaffModels.normalizeNfc(requestType));
            req.put("oldDeviceCode", StaffModels.normalizeDeviceCode(oldDeviceCode));
            req.put("batchCode", StaffModels.normalizeNfc(batchCode));
            req.put("customContractVnd", customContractVnd);
            req.put("escalateToManager", escalateToManager);
            req.put("staffNote", cleanNote);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.TicketActionResult(
                        false,
                        true,
                        false,
                        cleanReqId,
                        "",
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi."),
                        null
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    return applyDemoTicketMutation(
                            entityCode,
                            staffActor,
                            cleanReqId,
                            cleanDev,
                            winId,
                            mbId,
                            cleanCust,
                            taxId,
                            customerEmail,
                            customerPhone,
                            requestedTier,
                            expiryPolicy,
                            requestType,
                            oldDeviceCode,
                            batchCode,
                            customContractVnd,
                            escalateToManager,
                            cleanNote,
                            isEn
                    );
                }
                return new StaffModels.TicketActionResult(
                        false,
                        false,
                        false,
                        cleanReqId,
                        "",
                        err.isEmpty() ? (isEn ? "Request submission failed." : "Không gửi được phiếu lên máy chủ.") : err,
                        null
                );
            }

            invalidateCsTechCache();
            StaffModels.LicenseRequestItem updated =
                    StaffModels.LicenseRequestItem.fromJson(resp.optJSONObject("item"));
            String outId = resp.optString("requestId", updated != null ? updated.requestId : cleanReqId);
            String outStatus = resp.optString("status",
                    updated != null ? updated.status
                            : (escalateToManager ? StaffModels.STATUS_ESCALATED_MANAGER : StaffModels.STATUS_PENDING));
            String msg = resp.optString("message",
                    escalateToManager
                            ? (isEn ? "Escalated to Manager To-Do Inbox." : "Đã trình hồ sơ kèm ghi chú vào Hộp việc Quản lý.")
                            : (isEn ? "Saved license request to Requests_Queue." : "Đã ghi nhận phiếu đề nghị vào bảng Requests_Queue."));

            return new StaffModels.TicketActionResult(true, false, false, outId, outStatus, msg, updated);

        } catch (IOException | JSONException netEx) {
            return new StaffModels.TicketActionResult(
                    false,
                    false,
                    false,
                    cleanReqId,
                    "",
                    (isEn ? "Network error submitting request: " : "Lỗi mạng khi gửi phiếu: ") + netEx.getMessage(),
                    null
            );
        }
    }

    // =========================================================================
    // Stage 2.1 API 3: Fast Vietnam Tax ID / Budget Code (DVQHNS) Lookup
    // =========================================================================
    public static StaffModels.TaxLookupResult lookupCustomerTaxId(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String rawTaxOrDvqhns,
            boolean isEn) {

        StaffModels.TaxFormatCheck check = StaffModels.validateVietnamTaxOrDvqhns(rawTaxOrDvqhns, isEn);
        if (!check.valid) {
            return new StaffModels.TaxLookupResult(
                    false,
                    false,
                    false,
                    check.kind,
                    check.normalizedCode,
                    "",
                    "",
                    "",
                    "INVALID_FORMAT",
                    "LOCAL_MODULO11",
                    check.message
            );
        }

        if (session != null && session.offlineDemoMode) {
            return lookupDemoTaxDirectory(check, isEn);
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_lookup_tax_id");
            attachSessionContext(ctx, req, session, session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);
            req.put("taxId", check.normalizedCode);
            req.put("codeKind", check.kind);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.TaxLookupResult(
                        false,
                        true,
                        true,
                        check.kind,
                        check.normalizedCode,
                        "",
                        "",
                        "",
                        "SESSION_REVOKED",
                        "SERVER",
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi.")
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (isStage4ActionPendingOnServer(code, err)) {
                    return lookupDemoTaxDirectory(check, isEn);
                }
                return new StaffModels.TaxLookupResult(
                        false,
                        false,
                        true,
                        check.kind,
                        check.normalizedCode,
                        "",
                        "",
                        "",
                        code.isEmpty() ? "NOT_FOUND" : code,
                        "SERVER",
                        err.isEmpty()
                                ? (check.message + (isEn ? " (No matching entity found on server directory)."
                                : " (Chưa tìm thấy tên đơn vị trong danh bạ — có thể nhập tay tên pháp nhân)."))
                                : err
                );
            }

            String compName = resp.optString("companyNameUpper", resp.optString("companyName", ""));
            String addr = resp.optString("registeredAddress", resp.optString("address", ""));
            String rep = resp.optString("representative", "");
            String st = resp.optString("taxStatus", "ACTIVE");
            String src = resp.optString("source", "Customer_Directory / Registry");

            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    check.normalizedCode,
                    compName,
                    addr,
                    rep,
                    st,
                    src,
                    isEn ? "Tax ID verified & corporate profile retrieved."
                            : "Đã xác thực cấu trúc MST và điền thông tin pháp nhân."
            );

        } catch (IOException | JSONException netEx) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    check.normalizedCode,
                    "",
                    "",
                    "",
                    "OFFLINE_CHECKSUM_OK",
                    "LOCAL_MODULO11",
                    check.message + (isEn
                            ? " (Offline: network lookup unavailable, format checksum passed)."
                            : " (Mạng gián đoạn: cấu trúc mã số hợp lệ, bạn có thể nhập tay tên đơn vị).")
            );
        }
    }

    // =========================================================================
    // Stage 2.1 API 4: Upload Voucher Photo / PDF -> Entity / Year / Customer
    // =========================================================================
    public static StaffModels.DriveVoucherUploadResult uploadCustomerVoucherToDrive(
            Context ctx,
            SecureSessionStore.StaffSession session,
            StaffModels.DriveVoucherUploadRequest uploadReq,
            boolean isEn) {

        if (uploadReq == null || uploadReq.customerName.isEmpty() || uploadReq.fileBase64.isEmpty()) {
            return new StaffModels.DriveVoucherUploadResult(
                    false,
                    false,
                    false,
                    "",
                    "",
                    "",
                    0L,
                    isEn ? "Missing customer name or voucher image/file content."
                            : "Thiếu tên khách hàng hoặc chưa chụp/chọn tệp chứng từ."
            );
        }

        if (uploadReq.rawSizeBytes > MAX_DRIVE_VOUCHER_RAW_BYTES
                || uploadReq.fileBase64.length() > 6400000) {
            return new StaffModels.DriveVoucherUploadResult(
                    false,
                    false,
                    false,
                    "",
                    "",
                    "",
                    uploadReq.rawSizeBytes,
                    isEn ? "File exceeds 4.5 MB mobile Relay upload limit. Please use compressed JPEG photo."
                            : "Dung lượng tệp vượt ngưỡng an toàn 4,5 MB của cổng Relay. Vui lòng chọn chế độ ảnh nén JPEG."
            );
        }

        String previewFolder = uploadReq.buildTargetDriveTreePreview();

        if (session != null && session.offlineDemoMode) {
            String fakeDriveId = "DRV-DEMO-" + StaffConfig.sha256HexUpper(
                    (previewFolder + "|" + uploadReq.fileName + "|" + System.currentTimeMillis())
                            .getBytes(StandardCharsets.UTF_8)
            ).substring(0, 12);
            return new StaffModels.DriveVoucherUploadResult(
                    true,
                    false,
                    true,
                    fakeDriveId,
                    previewFolder,
                    "",
                    uploadReq.rawSizeBytes,
                    (isEn ? "[Test Mode] Simulated Drive routing into: "
                            : "[Kiểm thử Nội bộ] Đã mô phỏng định tuyến chứng từ vào thư mục Drive:\n")
                            + previewFolder + " / " + uploadReq.fileName
            );
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_upload_customer_voucher");
            attachSessionContext(ctx, req, session, uploadReq.entityCode);
            req.put("fiscalYear", uploadReq.fiscalYear);
            req.put("customerName", uploadReq.customerName);
            req.put("customerTaxId", uploadReq.customerTaxId);
            req.put("voucherType", uploadReq.voucherType);
            req.put("relatedCode", uploadReq.relatedCode);
            req.put("fileName", uploadReq.fileName);
            req.put("mimeType", uploadReq.mimeType);
            req.put("rawSizeBytes", uploadReq.rawSizeBytes);
            req.put("note", uploadReq.note);
            req.put("fileBase64", uploadReq.fileBase64);

            JSONObject resp = postJsonToRelayWithTimeout(ctx, req, UPLOAD_READ_TIMEOUT_MS);
            if (isRevokedResponse(resp)) {
                return new StaffModels.DriveVoucherUploadResult(
                        false,
                        true,
                        false,
                        "",
                        previewFolder,
                        "",
                        0L,
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi.")
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    String fakeDriveId = "DRV-PRE4-" + StaffConfig.sha256HexUpper(
                            (previewFolder + "|" + uploadReq.fileName).getBytes(StandardCharsets.UTF_8)
                    ).substring(0, 10);
                    return new StaffModels.DriveVoucherUploadResult(
                            true,
                            false,
                            true,
                            fakeDriveId,
                            previewFolder,
                            "",
                            uploadReq.rawSizeBytes,
                            (isEn ? "[Pre-Stage-4 Simulation] Ready to route into Drive folder: "
                                    : "[Mô phỏng trước GĐ 4] Đã kiểm tra gói tải lên hợp lệ cho nhánh Drive:\n")
                                    + previewFolder + " / " + uploadReq.fileName
                    );
                }
                return new StaffModels.DriveVoucherUploadResult(
                        false,
                        false,
                        false,
                        "",
                        previewFolder,
                        "",
                        0L,
                        err.isEmpty() ? (isEn ? "Google Drive upload failed." : "Không tải được chứng từ lên Google Drive.") : err
                );
            }

            String fileId = resp.optString("driveFileId", "");
            String folderPath = resp.optString("driveFolderPath", previewFolder);
            String link = resp.optString("webViewLink", "");
            long savedBytes = resp.optLong("uploadedBytes", uploadReq.rawSizeBytes);

            return new StaffModels.DriveVoucherUploadResult(
                    true,
                    false,
                    false,
                    fileId,
                    folderPath,
                    link,
                    savedBytes,
                    (isEn ? "Uploaded straight to Google Drive: " : "Đã lưu chứng từ vào đúng thư mục Google Drive:\n")
                            + folderPath
            );

        } catch (IOException | JSONException netEx) {
            return new StaffModels.DriveVoucherUploadResult(
                    false,
                    false,
                    false,
                    "",
                    previewFolder,
                    "",
                    0L,
                    (isEn ? "Network error uploading to Drive: " : "Lỗi mạng khi đẩy chứng từ lên Drive: ") + netEx.getMessage()
            );
        }
    }

    // =========================================================================
    // Controlled Pre-Stage-4 Demo Dataset (Stateful per Session)
    // =========================================================================
    private static synchronized void ensureDemoDataSeeded() {
        if (sDemoSeeded) {
            return;
        }
        sDemoSeeded = true;

        // 1. Sample Requests_Queue across An Nguyen & Nam Thanh
        sDemoRequests.add(new StaffModels.LicenseRequestItem(
                "REQ-261221-01",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-8C41-2B9E-7710",
                "64A91E12-88B1-4C19-9D1A-2219F0A1B771",
                "UUID-04991020-11AF-0912-8801-AC0900112233",
                "PK-MAT-SAIGON-Q3",
                "CÔNG TY TNHH PHÒNG KHÁM CHUYÊN KHOA MẮT ÁNH SÁNG",
                "0319261380",
                "bsminh@matanhsang.vn",
                "0903123456",
                StaffModels.TIER_PRO2,
                "",
                StaffModels.REQ_TYPE_NEW,
                StaffModels.STATUS_PENDING,
                14000000L,
                12500000L,
                "",
                "",
                "PERPETUAL",
                "2026-12-21 07:40",
                "2026-12-21 07:45",
                "[GIA_HD:12500000] Giá ưu đãi kèm máy khúc xạ tự động theo báo giá tháng 12.",
                "",
                "",
                ""
        ));

        sDemoRequests.add(new StaffModels.LicenseRequestItem(
                "REQ-261220-08",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-3F19-9A04-5521",
                "19F02C44-71E2-4A01-8B10-9910CC812301",
                "UUID-09881200-44BC-0102-7701-FF0100998877",
                "KHOA-MAT-PHONG3",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                "vttbyt@bvlinhxuan.vn",
                "0918222333",
                StaffModels.TIER_PRO1,
                StaffModels.TIER_PRO1,
                StaffModels.REQ_TYPE_REPLACE_PC,
                StaffModels.STATUS_ESCALATED_MANAGER,
                0L,
                0L,
                "HDL-AN-2026-005",
                "ANM-1A08-4D22-1190",
                "PERPETUAL",
                "2026-12-20 16:15",
                "2026-12-20 16:30",
                "Máy AIO phòng đo khúc xạ số 3 thay Mainboard bảo hành (0 đ).",
                "Đã đối chiếu biên bản kỹ thuật thay Mainboard H610M, kính trình GĐ duyệt đổi PC và thu hồi mã cũ ANM-1A08-4D22-1190.",
                "cskh@annguyenmed.vn",
                ""
        ));

        sDemoRequests.add(new StaffModels.LicenseRequestItem(
                "REQ-261219-04",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-F20E-F69F-6490",
                "89545138-A543-4E97-BDEA-F9545C58E788",
                "UUID-03560230-040F-0522-3906-DE0700080009",
                "DESKTOP-3I593JA",
                LegalInfo.AN_COMPANY_NAME_VI,
                LegalInfo.AN_TAX_ID,
                LegalInfo.AN_EMAIL_INFO,
                "0359061018",
                StaffModels.TIER_PRO1,
                "",
                StaffModels.REQ_TYPE_NEW,
                StaffModels.STATUS_APPROVED,
                0L,
                0L,
                "",
                "",
                "PERPETUAL",
                "2026-12-16 09:20",
                "2026-12-16 09:25",
                "Máy kỹ thuật & demo nội bộ Gigabyte H610M H V3 DDR4.",
                "",
                "",
                "ANM4.VkVSPTQKT1dORVI9QU5OR1VZRU4..."
        ));

        sDemoRequests.add(new StaffModels.LicenseRequestItem(
                "REQ-NT-261220-02",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "ANM-7D82-1C55-9034",
                "77B12090-4A31-41E2-9104-55A8B9012C44",
                "UUID-07712300-22DE-0411-9012-BB0400221100",
                "BV-MAT-TAYNAM-P1",
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "5901191207",
                "duan@viecam.vn",
                "0988776655",
                StaffModels.TIER_PRO2,
                "",
                StaffModels.REQ_TYPE_BATCH_SEAT,
                StaffModels.STATUS_WAITING_PAYMENT,
                14000000L,
                -1L,
                "HDL-NT-2026-009",
                "",
                "PERPETUAL",
                "2026-12-20 14:10",
                "2026-12-20 14:10",
                "Kích hoạt suất số 7 thuộc gói bàn giao thiết bị nhãn khoa cụm dự án.",
                "",
                "",
                ""
        ));

        // 2. Sample Trial_Registry
        sDemoTrials.add(new StaffModels.TrialRegistryItem(
                "TRL-2612-11",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-5E12-8B40-3319",
                "Phòng khám Mắt BS. CKII Trần Quốc Tuấn",
                "0909445566",
                StaffModels.TIER_PRO2,
                "2026-11-25",
                "2026-12-25",
                4,
                1,
                "EXPIRING_SOON",
                "Bác sĩ đang dùng thử bảng LogMAR & Worth 4 chấm trên màn hình 24 inch, hẹn thứ Tư chốt lên PRO2 vĩnh viễn."
        ));

        sDemoTrials.add(new StaffModels.TrialRegistryItem(
                "TRL-2611-29",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-9A77-0D14-6280",
                "Trung tâm Khúc xạ & Kính thuốc Minh Tâm",
                "0938112244",
                StaffModels.TIER_BASIC,
                "2026-11-18",
                "2026-12-18",
                -3,
                2,
                "EXPIRED",
                "Xin mở gia hạn dùng thử lần 2 thêm 7 ngày do phòng khám mới sửa xong phòng đo (cần trình Quản lý duyệt)."
        ));

        // 3. Sample Batch_Contracts (Multi-Seat)
        sDemoBatches.add(new StaffModels.BatchContractItem(
                "HDL-AN-2026-005",
                "0511/2026/HĐKT-ANM",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                StaffModels.TIER_PRO1,
                "PERPETUAL",
                10,
                7,
                1,
                "2027-11-05",
                "ACTIVE",
                "ANM-1A08-4D22-1190, ANM-2B11-6C01-8821, ANM-4C90-1E33-7742",
                "Gói 10 bộ Bảng Thị Lực Số PRO1 trang bị Khoa Mắt & Khoa Khám bệnh theo yêu cầu."
        ));

        sDemoBatches.add(new StaffModels.BatchContractItem(
                "HDL-NT-2026-009",
                "0912/2026/HĐNT-VCAM",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "5901191207",
                StaffModels.TIER_PRO2,
                "PERPETUAL",
                12,
                6,
                1,
                "2027-12-31",
                "ACTIVE",
                "ANM-7D82-1C55-9001, ANM-7D82-1C55-9002",
                "Hợp đồng lô 12 bản quyền PRO2 đi kèm cụm máy khám nhãn khoa."
        ));

        // 4. Sample Serial_Warranty_Registry (Ophthalmic Clinical Devices)
        sDemoWarranties.add(new StaffModels.EquipmentWarrantyItem(
                "BH-AN-2026-101",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "SN-CV26-884102",
                "Hệ thống Bảng Thị Lực Kỹ Thuật Số & Bộ thu nhận hình ảnh Clear View",
                "Clear View AIO-24",
                "An Nguyên Medical",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "0918222333",
                "0511/2026/HĐKT-ANM",
                "2026-11-12",
                24,
                "2028-11-12",
                692,
                "IN_WARRANTY",
                "AN_NGUYEN_0317818605 / 2026 / 1056421_BENH VIEN DA KHOA KHU VUC LINH XUAN",
                "Đã lưu BBNT và ảnh chụp tem Serial 03 máy tại Khoa Mắt."
        ));

        sDemoWarranties.add(new StaffModels.EquipmentWarrantyItem(
                "BH-AN-2026-044",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "SN-IV80-2025119",
                "Máy Chụp Cắt Lớp Võng Mạc Quang Học (OCT)",
                "iVue 80",
                "Optovue",
                "CÔNG TY TNHH PHÒNG KHÁM CHUYÊN KHOA MẮT ÁNH SÁNG",
                "0903123456",
                "186/2026/C25TAN",
                "2026-01-15",
                12,
                "2027-01-15",
                25,
                "EXPIRING_SOON",
                "AN_NGUYEN_0317818605 / 2026 / 0319261380_CONG TY TNHH PHONG KHAM CHUYEN KHOA MAT ANH SANG",
                "Sắp hết hạn bảo hành 12 tháng — nhắc kỹ thuật liên hệ kiểm tra định kỳ cuối kỳ."
        ));

        sDemoWarranties.add(new StaffModels.EquipmentWarrantyItem(
                "BH-NT-2026-019",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "SN-DRS-9920314",
                "Máy Chụp Hình Đáy Mắt Không Huỳnh Quang",
                "DRSplus",
                "Centervue / iCare",
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "0988776655",
                "0912/2026/HĐNT-VCAM",
                "2026-12-02",
                12,
                "2027-12-02",
                346,
                "IN_WARRANTY",
                "NAM_THANH_0318438162 / 2026 / 5901191207_CONG TY CO PHAN THUONG MAI VA DICH VU VIECAM",
                "Bàn giao đợt tháng 12/2026 kèm bộ hướng dẫn vận hành tiếng Việt."
        ));
    }

    private static synchronized StaffModels.CsTechWorkspaceSnapshot buildDemoCsTechSnapshot(
            String entityCode,
            boolean isEn) {

        ensureDemoDataSeeded();
        String normEntity = LegalInfo.normalizeEntityCode(entityCode);

        List<StaffModels.LicenseRequestItem> reqFiltered = new ArrayList<StaffModels.LicenseRequestItem>();
        for (StaffModels.LicenseRequestItem r : sDemoRequests) {
            if (normEntity.equals(r.entityCode)) {
                reqFiltered.add(r);
            }
        }

        List<StaffModels.TrialRegistryItem> trFiltered = new ArrayList<StaffModels.TrialRegistryItem>();
        for (StaffModels.TrialRegistryItem t : sDemoTrials) {
            if (normEntity.equals(t.entityCode)) {
                trFiltered.add(t);
            }
        }

        List<StaffModels.BatchContractItem> bcFiltered = new ArrayList<StaffModels.BatchContractItem>();
        for (StaffModels.BatchContractItem b : sDemoBatches) {
            if (normEntity.equals(b.entityCode)) {
                bcFiltered.add(b);
            }
        }

        List<StaffModels.EquipmentWarrantyItem> wrFiltered = new ArrayList<StaffModels.EquipmentWarrantyItem>();
        for (StaffModels.EquipmentWarrantyItem w : sDemoWarranties) {
            if (normEntity.equals(w.entityCode)) {
                wrFiltered.add(w);
            }
        }

        return new StaffModels.CsTechWorkspaceSnapshot(
                true,
                false,
                true,
                normEntity,
                nowLocalHm(),
                System.currentTimeMillis(),
                isEn ? "Controlled Internal Test Dataset (" + LegalInfo.getEntityShortName(normEntity) + ")."
                        : "Đang hiển thị bộ dữ liệu Kiểm thử Nội bộ (" + LegalInfo.getEntityShortName(normEntity) + ").",
                reqFiltered,
                trFiltered,
                bcFiltered,
                wrFiltered
        );
    }

    private static synchronized StaffModels.TicketActionResult applyDemoTicketMutation(
            String entityCode,
            String staffActor,
            String existingRequestId,
            String deviceCode,
            String winId,
            String mbId,
            String customerName,
            String taxId,
            String customerEmail,
            String customerPhone,
            String requestedTier,
            String expiryPolicy,
            String requestType,
            String oldDeviceCode,
            String batchCode,
            long customContractVnd,
            boolean escalateToManager,
            String staffNote,
            boolean isEn) {

        ensureDemoDataSeeded();
        invalidateCsTechCache();

        if (!existingRequestId.isEmpty()) {
            for (int i = 0; i < sDemoRequests.size(); i++) {
                StaffModels.LicenseRequestItem cur = sDemoRequests.get(i);
                if (existingRequestId.equalsIgnoreCase(cur.requestId)) {
                    StaffModels.LicenseRequestItem updated = escalateToManager
                            ? cur.withEscalation(staffNote, staffActor, customContractVnd)
                            : new StaffModels.LicenseRequestItem(
                            cur.requestId,
                            cur.entityCode,
                            cur.deviceCode,
                            cur.winId,
                            cur.mbId,
                            cur.pcName,
                            customerName.isEmpty() ? cur.customerName : customerName,
                            taxId == null || taxId.isEmpty() ? cur.taxId : taxId,
                            cur.customerEmail,
                            cur.customerPhone,
                            requestedTier == null || requestedTier.isEmpty() ? cur.requestedTier : requestedTier,
                            cur.currentTier,
                            cur.requestType,
                            cur.status,
                            cur.quotedAmountVnd,
                            customContractVnd >= 0L ? customContractVnd : cur.contractOverrideVnd,
                            cur.batchCode,
                            cur.oldDeviceCode,
                            cur.expiryPolicy,
                            cur.createdAt,
                            nowLocalIsoTimestamp(),
                            StaffModels.upsertContractPriceTag(staffNote.isEmpty() ? cur.internalNote : staffNote, customContractVnd),
                            cur.escalationNote,
                            cur.escalatedBy,
                            cur.issuedTokenPreview
                    );
                    sDemoRequests.set(i, updated);
                    return new StaffModels.TicketActionResult(
                            true,
                            false,
                            true,
                            updated.requestId,
                            updated.status,
                            escalateToManager
                                    ? (isEn ? "[Test Mode] Escalated " + updated.requestId + " to Manager Inbox."
                                    : "[Kiểm thử] Đã trình hồ sơ " + updated.requestId + " lên Hộp việc Quản lý.")
                                    : (isEn ? "[Test Mode] Updated request " + updated.requestId + "."
                                    : "[Kiểm thử] Đã cập nhật ghi chú hồ sơ " + updated.requestId + "."),
                            updated
                    );
                }
            }
        }

        String newId = "REQ-MOB-" + (10 + sDemoRequests.size() + 1);
        String newStatus = escalateToManager ? StaffModels.STATUS_ESCALATED_MANAGER : StaffModels.STATUS_PENDING;
        String normTier = StaffModels.normalizeTier(requestedTier);
        String normExp = (expiryPolicy == null || expiryPolicy.trim().isEmpty()) ? "PERPETUAL" : expiryPolicy.trim();
        long suggestedVnd = StaffModels.REQ_TYPE_REPLACE_PC.equalsIgnoreCase(requestType)
                ? 0L
                : StaffModels.getSuggestedKctPriceVnd(normTier, normExp);
        String internal = customContractVnd >= 0L
                ? StaffModels.upsertContractPriceTag(staffNote, customContractVnd)
                : staffNote;

        StaffModels.LicenseRequestItem created = new StaffModels.LicenseRequestItem(
                newId,
                entityCode,
                deviceCode,
                winId,
                mbId,
                "MOBILE-PROPOSAL",
                customerName,
                taxId,
                customerEmail,
                customerPhone,
                normTier,
                "",
                requestType,
                newStatus,
                suggestedVnd,
                customContractVnd,
                batchCode,
                oldDeviceCode,
                normExp,
                nowLocalIsoTimestamp(),
                nowLocalIsoTimestamp(),
                internal,
                escalateToManager ? staffNote : "",
                escalateToManager ? staffActor : "",
                ""
        );
        sDemoRequests.add(0, created);

        return new StaffModels.TicketActionResult(
                true,
                false,
                true,
                newId,
                newStatus,
                escalateToManager
                        ? (isEn ? "[Test Mode] Created & escalated " + newId + " to Manager."
                        : "[Kiểm thử] Đã tạo phiếu " + newId + " và trình Quản lý duyệt.")
                        : (isEn ? "[Test Mode] Created new queue ticket " + newId + "."
                        : "[Kiểm thử] Đã tạo phiếu đề nghị cấp phép mới " + newId + "."),
                created
        );
    }

    private static StaffModels.TaxLookupResult lookupDemoTaxDirectory(
            StaffModels.TaxFormatCheck check,
            boolean isEn) {

        String code = check.normalizedCode;
        if (LegalInfo.AN_TAX_ID.equals(code)) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    code,
                    LegalInfo.AN_COMPANY_NAME_VI,
                    LegalInfo.AN_REGISTERED_ADDRESS,
                    LegalInfo.AN_LEGAL_REP_VI,
                    "ACTIVE",
                    "Internal Legal Directory",
                    isEn ? "Matched An Nguyen corporate record." : "Khớp hồ sơ pháp nhân An Nguyên trong danh bạ nội bộ."
            );
        }
        if (LegalInfo.NT_TAX_ID.equals(code)) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    code,
                    LegalInfo.NT_COMPANY_NAME_VI,
                    LegalInfo.NT_REGISTERED_ADDRESS,
                    LegalInfo.NT_LEGAL_REP_VI,
                    "ACTIVE",
                    "Internal Legal Directory",
                    isEn ? "Matched Nam Thanh corporate record." : "Khớp hồ sơ pháp nhân Nam Thanh trong danh bạ nội bộ."
            );
        }
        if ("5901191207".equals(code)) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    code,
                    "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                    "Thành phố Pleiku, Tỉnh Gia Lai, Việt Nam",
                    "",
                    "ACTIVE",
                    "Customer_Directory (Demo)",
                    isEn ? "Found partner in Customer_Directory." : "Đã tìm thấy khách hàng trong Danh bạ nội bộ."
            );
        }
        if ("0319261380".equals(code)) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    code,
                    "CÔNG TY TNHH PHÒNG KHÁM CHUYÊN KHOA MẮT ÁNH SÁNG",
                    "Quận 3, Thành phố Hồ Chí Minh, Việt Nam",
                    "BS. Nguyễn Hoàng Minh",
                    "ACTIVE",
                    "Customer_Directory (Demo)",
                    isEn ? "Found clinic in Customer_Directory." : "Đã tìm thấy phòng khám trong Danh bạ nội bộ."
            );
        }
        if ("1056421".equals(code)) {
            return new StaffModels.TaxLookupResult(
                    true,
                    false,
                    true,
                    check.kind,
                    code,
                    "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                    "Phường Linh Xuân, Thành phố Hồ Chí Minh, Việt Nam",
                    "",
                    "ACTIVE",
                    "Public Hospital DVQHNS (Demo)",
                    isEn ? "Found hospital by 7-digit DVQHNS code." : "Đã tìm thấy bệnh viện công lập theo Mã ĐVQHNS 7 số."
            );
        }

        return new StaffModels.TaxLookupResult(
                true,
                false,
                true,
                check.kind,
                code,
                "",
                "",
                "",
                "CHECKSUM_VERIFIED",
                "Modulo-11 Validator (Test Mode)",
                check.message + (isEn
                        ? " (Not in local demo directory — live registry lookup activates in Stage 4)."
                        : " (Mã chưa có sẵn trong danh bạ mẫu — tra cứu tự động toàn quốc sẽ kết nối trực tiếp ở GĐ 4).")
        );
    }
}
