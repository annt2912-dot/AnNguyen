package com.annguyen.staff;

import android.content.Context;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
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
 * Ket noi HTTPS JSON toi Google Apps Script WebApp cua An Nguyen (Nang cap Giai doan 3.1 - 3.3 - v1.2.0):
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
    private static final Map<String, StaffModels.AccountingWorkspaceSnapshot> sAccountingCache =
            new HashMap<String, StaffModels.AccountingWorkspaceSnapshot>();
    private static StaffModels.DualEntityExecutiveSnapshot sDualExecCache = null;

    // Du lieu Kiem thu Noi bo co trang thai tren RAM (cap nhat tuc thi giua CSKH - Ke toan - Quan ly)
    private static boolean sDemoSeeded = false;
    private static final List<StaffModels.LicenseRequestItem> sDemoRequests =
            new ArrayList<StaffModels.LicenseRequestItem>();
    private static final List<StaffModels.TrialRegistryItem> sDemoTrials =
            new ArrayList<StaffModels.TrialRegistryItem>();
    private static final List<StaffModels.BatchContractItem> sDemoBatches =
            new ArrayList<StaffModels.BatchContractItem>();
    private static final List<StaffModels.EquipmentWarrantyItem> sDemoWarranties =
            new ArrayList<StaffModels.EquipmentWarrantyItem>();
    private static final List<StaffModels.BankTransactionItem> sDemoBankTx =
            new ArrayList<StaffModels.BankTransactionItem>();
    private static final List<StaffModels.TaxLedgerKctItem> sDemoTaxLedger =
            new ArrayList<StaffModels.TaxLedgerKctItem>();
    private static final List<StaffModels.EinvoiceDraftItem> sDemoEinvoiceDrafts =
            new ArrayList<StaffModels.EinvoiceDraftItem>();
    private static final List<StaffModels.ContractReceivableItem> sDemoReceivables =
            new ArrayList<StaffModels.ContractReceivableItem>();
    private static final List<StaffModels.RevokedKeyItem> sDemoRevokedKeys =
            new ArrayList<StaffModels.RevokedKeyItem>();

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
    public static final class DeltaSyncReport {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean dataChanged;
        public final int flushedOutboxCount;
        public final int remainingOutboxCount;
        public final String summaryMessage;

        public DeltaSyncReport(
                boolean ok,
                boolean sessionRevoked,
                boolean dataChanged,
                int flushedOutboxCount,
                int remainingOutboxCount,
                String summaryMessage) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.dataChanged = dataChanged;
            this.flushedOutboxCount = flushedOutboxCount;
            this.remainingOutboxCount = remainingOutboxCount;
            this.summaryMessage = summaryMessage == null ? "" : summaryMessage;
        }
    }

    public static synchronized void hydrateMemoryCachesFromLocalDisk(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean isEn) {
        if (ctx == null || session == null) {
            return;
        }
        LocalSyncStore store = LocalSyncStore.getInstance(ctx);
        String acc = session.account;
        String ent = session.activeEntity;

        if (sDualExecCache == null) {
            LocalSyncStore.CachedSnapshotRecord rec = store.loadSnapshot(acc, LocalSyncStore.SCOPE_EXEC_DUAL);
            if (rec != null && rec.payloadJson != null) {
                StaffModels.EntityFinancialSummary an = StaffModels.EntityFinancialSummary.fromJson(
                        rec.payloadJson.optJSONObject("anNguyen"), LegalInfo.ENTITY_CODE_AN_NGUYEN);
                StaffModels.EntityFinancialSummary nt = StaffModels.EntityFinancialSummary.fromJson(
                        rec.payloadJson.optJSONObject("namThanh"), LegalInfo.ENTITY_CODE_NAM_THANH);
                sDualExecCache = new StaffModels.DualEntityExecutiveSnapshot(
                        true, false, false, rec.updatedHm, rec.updatedEpochMs,
                        isEn ? "Loaded from local encrypted vault." : "Đang hiển thị bản lưu cục bộ trên máy.",
                        an, nt
                );
            }
        }

        if (!sWorkspaceCache.containsKey(ent)) {
            LocalSyncStore.CachedSnapshotRecord rec = store.loadSnapshot(acc, LocalSyncStore.scopeCsTech(ent));
            if (rec != null && rec.payloadJson != null) {
                sWorkspaceCache.put(ent, parseCsTechSnapshotFromJson(
                        rec.payloadJson, ent, rec.updatedHm, rec.updatedEpochMs,
                        isEn ? "Loaded from local encrypted vault." : "Đang hiển thị bản lưu cục bộ trên máy."
                ));
            }
        }

        if (!sAccountingCache.containsKey(ent)) {
            LocalSyncStore.CachedSnapshotRecord rec = store.loadSnapshot(acc, LocalSyncStore.scopeAccounting(ent));
            if (rec != null && rec.payloadJson != null) {
                sAccountingCache.put(ent, parseAccountingSnapshotFromJson(
                        rec.payloadJson, ent, rec.updatedHm, rec.updatedEpochMs,
                        isEn ? "Loaded from local encrypted vault." : "Đang hiển thị bản lưu cục bộ trên máy."
                ));
            }
        }
    }

    private static StaffModels.CsTechWorkspaceSnapshot parseCsTechSnapshotFromJson(
            JSONObject resp, String ent, String hm, long epochMs, String msg) {
        return new StaffModels.CsTechWorkspaceSnapshot(
                true, false, false, ent, hm, epochMs, msg,
                StaffModels.parseLicenseRequestsArray(resp.optJSONArray("requestsQueue")),
                StaffModels.parseTrialRegistryArray(resp.optJSONArray("trialRegistry")),
                StaffModels.parseBatchContractsArray(resp.optJSONArray("batchContracts")),
                StaffModels.parseEquipmentWarrantiesArray(resp.optJSONArray("equipmentWarranties"))
        );
    }

    private static StaffModels.AccountingWorkspaceSnapshot parseAccountingSnapshotFromJson(
            JSONObject resp, String ent, String hm, long epochMs, String msg) {
        return new StaffModels.AccountingWorkspaceSnapshot(
                true, false, false, ent, hm, epochMs, msg,
                StaffModels.parseBankTransactionsArray(resp.optJSONArray("bankTransactions")),
                StaffModels.parseTaxLedgerKctArray(resp.optJSONArray("taxLedgerKct")),
                StaffModels.parseEinvoiceDraftsArray(resp.optJSONArray("einvoiceDrafts")),
                StaffModels.parseContractReceivablesArray(resp.optJSONArray("contractReceivables")),
                StaffModels.parseRevokedKeysArray(resp.optJSONArray("revokedKeys"))
        );
    }

    private static void harvestTaxProfilesToLocalCache(LocalSyncStore store, StaffModels.CsTechWorkspaceSnapshot snap) {
        if (store == null || snap == null) {
            return;
        }
        for (StaffModels.LicenseRequestItem r : snap.requests) {
            if (!r.taxId.isEmpty() && !r.customerName.isEmpty()) {
                store.cacheRawTaxDirectoryEntry("", r.taxId, r.customerName, "", "", "ACTIVE");
            }
        }
        for (StaffModels.BatchContractItem b : snap.batches) {
            if (!b.taxId.isEmpty() && !b.customerName.isEmpty()) {
                store.cacheRawTaxDirectoryEntry("", b.taxId, b.customerName, "", "", "ACTIVE");
            }
        }
    }

    private static String computeCanonicalCsTechHash(JSONObject resp) {
        String raw = String.valueOf(resp.optJSONArray("requestsQueue"))
                + "|" + String.valueOf(resp.optJSONArray("trialRegistry"))
                + "|" + String.valueOf(resp.optJSONArray("batchContracts"))
                + "|" + String.valueOf(resp.optJSONArray("equipmentWarranties"));
        return StaffConfig.sha256HexUpper(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String computeCanonicalAccountingHash(JSONObject resp) {
        String raw = String.valueOf(resp.optJSONArray("bankTransactions"))
                + "|" + String.valueOf(resp.optJSONArray("taxLedgerKct"))
                + "|" + String.valueOf(resp.optJSONArray("einvoiceDrafts"))
                + "|" + String.valueOf(resp.optJSONArray("contractReceivables"))
                + "|" + String.valueOf(resp.optJSONArray("revokedKeys"));
        return StaffConfig.sha256HexUpper(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String computeCanonicalExecHash(JSONObject resp) {
        String raw = String.valueOf(resp.optJSONObject("anNguyen"))
                + "|" + String.valueOf(resp.optJSONObject("namThanh"));
        return StaffConfig.sha256HexUpper(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static DeltaSyncReport runSmartOutboxAndDeltaSync(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean forceCheck,
            boolean isEn) {
        if (ctx == null || session == null) {
            return new DeltaSyncReport(false, false, false, 0, 0, "");
        }
        hydrateMemoryCachesFromLocalDisk(ctx, session, isEn);
        if (session.offlineDemoMode) {
            return new DeltaSyncReport(true, false, false, 0, 0,
                    isEn ? "Internal Test Mode active." : "Đang ở chế độ Kiểm thử Nội bộ.");
        }

        LocalSyncStore store = LocalSyncStore.getInstance(ctx);
        String acc = session.account;
        String ent = session.activeEntity;

        List<LocalSyncStore.OutboxEntry> pendingList = store.listPendingOutbox(acc);
        int flushed = 0;
        for (LocalSyncStore.OutboxEntry entry : pendingList) {
            try {
                JSONObject req = new JSONObject(entry.payloadJson.toString());
                req.put("action", entry.actionType);
                attachSessionContext(ctx, req, session, entry.entityCode);
                if (!entry.attachmentBlobName.isEmpty()) {
                    req.put("fileBase64", store.readOutboxEncryptedBlobBase64(ctx, entry.attachmentBlobName));
                }
                int timeout = LocalSyncStore.OUTBOX_UPLOAD_VOUCHER.equals(entry.actionType)
                        ? UPLOAD_READ_TIMEOUT_MS : DEFAULT_READ_TIMEOUT_MS;
                JSONObject resp = postJsonToRelayWithTimeout(ctx, req, timeout);
                if (isRevokedResponse(resp)) {
                    store.wipeAccountVault(ctx, acc);
                    invalidateAllWorkspaceCaches();
                    return new DeltaSyncReport(false, true, false, flushed, 0,
                            resp.optString("message", isEn ? "Session revoked." : "Phiên đã bị thu hồi."));
                }
                if (resp.optBoolean("ok", false)
                        || "DUPLICATE_IDEMPOTENCY".equalsIgnoreCase(resp.optString("code"))) {
                    store.removeOutboxEntry(ctx, entry);
                    flushed++;
                } else {
                    store.markOutboxRetryFailed(entry.rowId, resp.optString("message", "Server rejected"));
                }
            } catch (IOException | JSONException | GeneralSecurityException ex) {
                store.markOutboxRetryFailed(entry.rowId, ex.getMessage());
                break;
            }
        }

        boolean needCs = StaffConfig.ROLE_STAFF_TECH_CS.equals(session.role)
                || StaffConfig.ROLE_MANAGER_ADMIN.equals(session.role);
        boolean needAcc = StaffConfig.ROLE_ACCOUNTANT.equals(session.role)
                || StaffConfig.ROLE_MANAGER_ADMIN.equals(session.role);

        String localExecHash = store.getStoredSnapshotHash(acc, LocalSyncStore.SCOPE_EXEC_DUAL);
        String localCsHash = needCs ? store.getStoredSnapshotHash(acc, LocalSyncStore.scopeCsTech(ent)) : "";
        String localAccHash = needAcc ? store.getStoredSnapshotHash(acc, LocalSyncStore.scopeAccounting(ent)) : "";

        boolean execDiff = localExecHash.isEmpty() || flushed > 0;
        boolean csDiff = needCs && (localCsHash.isEmpty() || flushed > 0);
        boolean accDiff = needAcc && (localAccHash.isEmpty() || flushed > 0);

        try {
            JSONObject checkReq = new JSONObject();
            checkReq.put("action", "staff_sync_check");
            attachSessionContext(ctx, checkReq, session, ent);
            JSONObject known = new JSONObject();
            known.put("execDual", localExecHash);
            known.put("csTech", localCsHash);
            known.put("accounting", localAccHash);
            checkReq.put("knownHashes", known);

            JSONObject checkResp = postJsonToRelay(ctx, checkReq);
            if (isRevokedResponse(checkResp)) {
                store.wipeAccountVault(ctx, acc);
                invalidateAllWorkspaceCaches();
                return new DeltaSyncReport(false, true, false, flushed, 0,
                        checkResp.optString("message", ""));
            }
            if (checkResp.optBoolean("ok", false)) {
                JSONObject digests = checkResp.optJSONObject("syncDigests");
                if (digests != null) {
                    String srvExec = digests.optString("execDual", "");
                    String srvCs = digests.optString("csTech", "");
                    String srvAcc = digests.optString("accounting", "");
                    execDiff = !srvExec.isEmpty() && !srvExec.equalsIgnoreCase(localExecHash);
                    csDiff = needCs && !srvCs.isEmpty() && !srvCs.equalsIgnoreCase(localCsHash);
                    accDiff = needAcc && !srvAcc.isEmpty() && !srvAcc.equalsIgnoreCase(localAccHash);
                }
            } else if (isStage4ActionPendingOnServer(
                    checkResp.optString("code"), checkResp.optString("message"))) {
                execDiff = forceCheck || localExecHash.isEmpty();
                csDiff = needCs && (forceCheck || localCsHash.isEmpty());
                accDiff = needAcc && (forceCheck || localAccHash.isEmpty());
            }
        } catch (IOException | JSONException netEx) {
            int rem = store.getPendingOutboxCount(acc);
            return new DeltaSyncReport(false, false, false, flushed, rem,
                    isEn ? "Offline: displaying local encrypted data."
                            : "Đang ngoại tuyến: hiển thị dữ liệu mã hóa lưu trên điện thoại.");
        }

        boolean anyChanged = false;
        if (execDiff) {
            String before = store.getStoredSnapshotHash(acc, LocalSyncStore.SCOPE_EXEC_DUAL);
            StaffModels.DualEntityExecutiveSnapshot s = fetchDualEntityExecutiveSnapshot(ctx, session, true, isEn);
            if (s.sessionRevoked) {
                return new DeltaSyncReport(false, true, false, flushed, 0, s.message);
            }
            String after = store.getStoredSnapshotHash(acc, LocalSyncStore.SCOPE_EXEC_DUAL);
            anyChanged |= !before.equalsIgnoreCase(after);
        } else {
            store.touchSnapshotVerifiedNow(acc, LocalSyncStore.SCOPE_EXEC_DUAL);
        }

        if (csDiff) {
            String before = store.getStoredSnapshotHash(acc, LocalSyncStore.scopeCsTech(ent));
            StaffModels.CsTechWorkspaceSnapshot s = fetchCsTechWorkspace(ctx, session, ent, true, isEn);
            if (s.sessionRevoked) {
                return new DeltaSyncReport(false, true, false, flushed, 0, s.message);
            }
            String after = store.getStoredSnapshotHash(acc, LocalSyncStore.scopeCsTech(ent));
            anyChanged |= !before.equalsIgnoreCase(after);
        } else if (needCs) {
            store.touchSnapshotVerifiedNow(acc, LocalSyncStore.scopeCsTech(ent));
        }

        if (accDiff) {
            String before = store.getStoredSnapshotHash(acc, LocalSyncStore.scopeAccounting(ent));
            StaffModels.AccountingWorkspaceSnapshot s = fetchAccountingWorkspace(ctx, session, ent, true, isEn);
            if (s.sessionRevoked) {
                return new DeltaSyncReport(false, true, false, flushed, 0, s.message);
            }
            String after = store.getStoredSnapshotHash(acc, LocalSyncStore.scopeAccounting(ent));
            anyChanged |= !before.equalsIgnoreCase(after);
        } else if (needAcc) {
            store.touchSnapshotVerifiedNow(acc, LocalSyncStore.scopeAccounting(ent));
        }

        int rem = store.getPendingOutboxCount(acc);
        String msg;
        if (flushed > 0 && anyChanged) {
            msg = isEn ? ("Synced " + flushed + " queued item(s) & pulled new server changes.")
                    : ("Đã đồng bộ " + flushed + " mục chờ ngoại tuyến & cập nhật thay đổi mới từ máy chủ.");
        } else if (flushed > 0) {
            msg = isEn ? ("Synced " + flushed + " queued offline item(s) to server.")
                    : ("Đã đẩy thành công " + flushed + " mục chờ ngoại tuyến lên máy chủ.");
        } else if (anyChanged) {
            msg = isEn ? "Server changes detected — local vault updated."
                    : "Phát hiện thay đổi trên máy chủ — đã cập nhật dữ liệu mới.";
        } else {
            msg = isEn ? "Local data already matches server (0 KB redownloaded)."
                    : "Dữ liệu trên điện thoại đã khớp máy chủ (không phải tải lại).";
        }
        return new DeltaSyncReport(true, false, anyChanged, flushed, rem, msg);
    }

    public static synchronized void invalidateCsTechCache() {
        sWorkspaceCache.clear();
        sDualExecCache = null;
    }

    public static synchronized void invalidateAllWorkspaceCaches() {
        sWorkspaceCache.clear();
        sAccountingCache.clear();
        sDualExecCache = null;
    }

    public static synchronized StaffModels.DualEntityExecutiveSnapshot getCachedDualEntitySnapshot() {
        return sDualExecCache;
    }

    private static synchronized void putCachedDualEntitySnapshot(StaffModels.DualEntityExecutiveSnapshot snap) {
        if (snap != null && snap.ok) {
            sDualExecCache = snap;
        }
    }

    public static synchronized StaffModels.AccountingWorkspaceSnapshot getCachedAccountingSnapshot(String entityCode) {
        String norm = LegalInfo.normalizeEntityCode(entityCode);
        return sAccountingCache.get(norm);
    }

    private static synchronized void putCachedAccountingSnapshot(StaffModels.AccountingWorkspaceSnapshot snap) {
        if (snap != null && snap.ok) {
            sAccountingCache.put(snap.entityCode, snap);
        }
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

        hydrateMemoryCachesFromLocalDisk(ctx, session, isEn);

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
            LocalSyncStore csStore = LocalSyncStore.getInstance(ctx);
            String csScope = LocalSyncStore.scopeCsTech(targetEntity);
            String csAcc = session != null ? session.account : "";
            String csKnownHash = csStore.getStoredSnapshotHash(csAcc, csScope);
            req.put("action", "staff_cstech_snapshot");
            attachSessionContext(ctx, req, session, targetEntity);
            if (!csKnownHash.isEmpty()) {
                req.put("knownHash", csKnownHash);
            }

            JSONObject resp = postJsonToRelay(ctx, req);
            if (resp.optBoolean("ok", false) && resp.optBoolean("notModified", false)) {
                csStore.touchSnapshotVerifiedNow(csAcc, csScope);
                StaffModels.CsTechWorkspaceSnapshot unmod = getCachedCsTechSnapshot(targetEntity);
                if (unmod != null) {
                    return unmod;
                }
            }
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
            String csSrvHash = resp.optString("dataHash", "").trim();
            if (csSrvHash.isEmpty()) {
                csSrvHash = computeCanonicalCsTechHash(resp);
            }
            if (!csSrvHash.equalsIgnoreCase(csKnownHash)) {
                csStore.saveSnapshot(csAcc, csScope, csSrvHash, resp, liveSnap.fetchedAtHm);
            } else {
                csStore.touchSnapshotVerifiedNow(csAcc, csScope);
            }
            harvestTaxProfilesToLocalCache(csStore, liveSnap);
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
            try {
                JSONObject qPayload = new JSONObject();
                qPayload.put("requestId", cleanReqId);
                qPayload.put("deviceCode", cleanDev);
                qPayload.put("winId", StaffModels.normalizeNfc(winId));
                qPayload.put("mbId", StaffModels.normalizeNfc(mbId));
                qPayload.put("customerName", cleanCust);
                qPayload.put("taxId", StaffModels.normalizeTaxOrDvqhns(taxId));
                qPayload.put("customerEmail", StaffModels.normalizeNfc(customerEmail));
                qPayload.put("customerPhone", StaffModels.normalizeNfc(customerPhone));
                qPayload.put("requestedTier", StaffModels.normalizeTier(requestedTier));
                qPayload.put("expiryPolicy", StaffModels.normalizeNfc(expiryPolicy));
                qPayload.put("requestType", StaffModels.normalizeNfc(requestType));
                qPayload.put("oldDeviceCode", StaffModels.normalizeDeviceCode(oldDeviceCode));
                qPayload.put("batchCode", StaffModels.normalizeNfc(batchCode));
                qPayload.put("customContractVnd", customContractVnd);
                qPayload.put("escalateToManager", escalateToManager);
                qPayload.put("staffNote", cleanNote);
                String idem = LocalSyncStore.getInstance(ctx).enqueueOutboxAction(
                        ctx, staffActor, entityCode, LocalSyncStore.OUTBOX_SUBMIT_REQUEST, qPayload, "");
                return new StaffModels.TicketActionResult(
                        true, false, false,
                        cleanReqId.isEmpty() ? ("QUEUED-" + idem.substring(5, 11)) : cleanReqId,
                        escalateToManager ? StaffModels.STATUS_ESCALATED_MANAGER : StaffModels.STATUS_PENDING,
                        isEn ? "Offline: Saved encrypted request to local Outbox. Will auto-sync when online."
                                : "Đang mất mạng: Đã mã hóa & lưu phiếu vào Hàng đợi trên máy, tự động gửi ngay khi có sóng.",
                        null);
            } catch (GeneralSecurityException | JSONException | IOException qErr) {
                return new StaffModels.TicketActionResult(false, false, false, cleanReqId, "",
                        (isEn ? "Network error submitting request: " : "Lỗi mạng khi gửi phiếu: ") + netEx.getMessage(), null);
            }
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

            StaffModels.TaxLookupResult liveTaxRes = new StaffModels.TaxLookupResult(
                    true, false, true, check.kind, check.normalizedCode,
                    compName, addr, rep, st, src,
                    isEn ? "Tax ID verified & corporate profile saved locally."
                            : "Đã xác thực MST, điền pháp nhân & lưu vào danh bạ cục bộ."
            );
            LocalSyncStore.getInstance(ctx).cacheTaxProfile(liveTaxRes);
            return liveTaxRes;

        } catch (IOException | JSONException netEx) {
            StaffModels.TaxLookupResult localTax = LocalSyncStore.getInstance(ctx)
                    .lookupCachedTaxProfile(check.normalizedCode, isEn);
            if (localTax != null) {
                return localTax;
            }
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
            markDemoContractBbntUploadedIfMatched(uploadReq);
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
            try {
                JSONObject qMeta = new JSONObject();
                qMeta.put("fiscalYear", uploadReq.fiscalYear);
                qMeta.put("customerName", uploadReq.customerName);
                qMeta.put("customerTaxId", uploadReq.customerTaxId);
                qMeta.put("voucherType", uploadReq.voucherType);
                qMeta.put("relatedCode", uploadReq.relatedCode);
                qMeta.put("fileName", uploadReq.fileName);
                qMeta.put("mimeType", uploadReq.mimeType);
                qMeta.put("rawSizeBytes", uploadReq.rawSizeBytes);
                qMeta.put("note", uploadReq.note);
                String idem = LocalSyncStore.getInstance(ctx).enqueueOutboxAction(
                        ctx, session != null ? session.account : "", uploadReq.entityCode,
                        LocalSyncStore.OUTBOX_UPLOAD_VOUCHER, qMeta, uploadReq.fileBase64);
                return new StaffModels.DriveVoucherUploadResult(
                        true, false, false, "QUEUED:" + idem, previewFolder, "", uploadReq.rawSizeBytes,
                        isEn ? "Offline: Encrypted voucher in local Outbox. Will auto-upload when back online."
                                : "Đang mất mạng: Đã mã hóa & lưu ảnh chứng từ vào Hàng đợi trên máy, tự động tải lên Drive ngay khi có sóng.");
            } catch (GeneralSecurityException | JSONException | IOException qErr) {
                return new StaffModels.DriveVoucherUploadResult(false, false, false, "", previewFolder, "", 0L,
                        (isEn ? "Network error uploading to Drive: " : "Lỗi mạng khi đẩy chứng từ lên Drive: ") + netEx.getMessage());
            }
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

        seedStage3AccountingAndExecutiveDemoData();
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

    // =========================================================================
    // Stage 3.1 API: Dual-Entity Executive Snapshot (An Nguyen + Nam Thanh)
    // =========================================================================
    public static StaffModels.DualEntityExecutiveSnapshot fetchDualEntityExecutiveSnapshot(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean forceRefresh,
            boolean isEn) {

        hydrateMemoryCachesFromLocalDisk(ctx, session, isEn);

        if (!forceRefresh) {
            StaffModels.DualEntityExecutiveSnapshot cached = getCachedDualEntitySnapshot();
            if (cached != null && (System.currentTimeMillis() - cached.fetchedAtEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) {
                return cached;
            }
        }

        if (session != null && session.offlineDemoMode) {
            StaffModels.DualEntityExecutiveSnapshot demo = buildDemoDualEntitySnapshot(isEn);
            putCachedDualEntitySnapshot(demo);
            return demo;
        }

        try {
            String ent = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
            JSONObject req = new JSONObject();
            LocalSyncStore exStore = LocalSyncStore.getInstance(ctx);
            String exAcc = session != null ? session.account : "";
            String exKnownHash = exStore.getStoredSnapshotHash(exAcc, LocalSyncStore.SCOPE_EXEC_DUAL);
            req.put("action", "staff_executive_dual_snapshot");
            attachSessionContext(ctx, req, session, ent);
            if (!exKnownHash.isEmpty()) {
                req.put("knownHash", exKnownHash);
            }

            JSONObject resp = postJsonToRelay(ctx, req);
            if (resp.optBoolean("ok", false) && resp.optBoolean("notModified", false)) {
                exStore.touchSnapshotVerifiedNow(exAcc, LocalSyncStore.SCOPE_EXEC_DUAL);
                StaffModels.DualEntityExecutiveSnapshot unmod = getCachedDualEntitySnapshot();
                if (unmod != null) {
                    return unmod;
                }
            }
            if (isRevokedResponse(resp)) {
                return new StaffModels.DualEntityExecutiveSnapshot(
                        false,
                        true,
                        false,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi."),
                        null,
                        null
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    StaffModels.DualEntityExecutiveSnapshot demo = buildDemoDualEntitySnapshot(isEn);
                    putCachedDualEntitySnapshot(demo);
                    return demo;
                }
                return new StaffModels.DualEntityExecutiveSnapshot(
                        false,
                        false,
                        false,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        err.isEmpty() ? (isEn ? "Failed to load dual-entity snapshot." : "Không tải được tổng quan 2 pháp nhân.") : err,
                        null,
                        null
                );
            }

            StaffModels.EntityFinancialSummary an = StaffModels.EntityFinancialSummary.fromJson(
                    resp.optJSONObject("anNguyen"), LegalInfo.ENTITY_CODE_AN_NGUYEN);
            StaffModels.EntityFinancialSummary nt = StaffModels.EntityFinancialSummary.fromJson(
                    resp.optJSONObject("namThanh"), LegalInfo.ENTITY_CODE_NAM_THANH);

            StaffModels.DualEntityExecutiveSnapshot live = new StaffModels.DualEntityExecutiveSnapshot(
                    true,
                    false,
                    false,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    isEn ? "Synced live dual-entity figures." : "Đã đồng bộ trực tiếp số liệu 2 pháp nhân.",
                    an,
                    nt
            );
            String exSrvHash = resp.optString("dataHash", "").trim();
            if (exSrvHash.isEmpty()) {
                exSrvHash = computeCanonicalExecHash(resp);
            }
            if (!exSrvHash.equalsIgnoreCase(exKnownHash)) {
                exStore.saveSnapshot(exAcc, LocalSyncStore.SCOPE_EXEC_DUAL, exSrvHash, resp, live.fetchedAtHm);
            } else {
                exStore.touchSnapshotVerifiedNow(exAcc, LocalSyncStore.SCOPE_EXEC_DUAL);
            }
            putCachedDualEntitySnapshot(live);
            return live;

        } catch (IOException | JSONException netEx) {
            StaffModels.DualEntityExecutiveSnapshot prevExec = getCachedDualEntitySnapshot();
            if (prevExec != null) {
                return prevExec;
            }
            return new StaffModels.DualEntityExecutiveSnapshot(
                    false,
                    false,
                    false,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    (isEn ? "Network error syncing executive snapshot: " : "Lỗi mạng khi tải tổng quan 2 pháp nhân: ")
                            + netEx.getMessage(),
                    null,
                    null
            );
        }
    }

    // =========================================================================
    // Stage 3.2 API 1: Fetch Accounting Workspace (Bank_Transactions, Tax_Ledger_KCT,
    //                  Einvoice_Drafts 50-col KCT & Contract_Dossiers Receivables)
    // =========================================================================
    public static StaffModels.AccountingWorkspaceSnapshot fetchAccountingWorkspace(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String entityOverride,
            boolean forceRefresh,
            boolean isEn) {

        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride)
                : (session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);

        hydrateMemoryCachesFromLocalDisk(ctx, session, isEn);

        if (!forceRefresh) {
            StaffModels.AccountingWorkspaceSnapshot cached = getCachedAccountingSnapshot(targetEntity);
            if (cached != null && (System.currentTimeMillis() - cached.fetchedAtEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) {
                return cached;
            }
        }

        if (session != null && session.offlineDemoMode) {
            StaffModels.AccountingWorkspaceSnapshot demo = buildDemoAccountingSnapshot(targetEntity, isEn);
            putCachedAccountingSnapshot(demo);
            return demo;
        }

        try {
            JSONObject req = new JSONObject();
            LocalSyncStore acStore = LocalSyncStore.getInstance(ctx);
            String acScope = LocalSyncStore.scopeAccounting(targetEntity);
            String acAcc = session != null ? session.account : "";
            String acKnownHash = acStore.getStoredSnapshotHash(acAcc, acScope);
            req.put("action", "staff_accounting_workspace");
            attachSessionContext(ctx, req, session, targetEntity);
            if (!acKnownHash.isEmpty()) {
                req.put("knownHash", acKnownHash);
            }

            JSONObject resp = postJsonToRelay(ctx, req);
            if (resp.optBoolean("ok", false) && resp.optBoolean("notModified", false)) {
                acStore.touchSnapshotVerifiedNow(acAcc, acScope);
                StaffModels.AccountingWorkspaceSnapshot unmod = getCachedAccountingSnapshot(targetEntity);
                if (unmod != null) {
                    return unmod;
                }
            }
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingWorkspaceSnapshot(
                        false,
                        true,
                        false,
                        targetEntity,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi."),
                        Collections.<StaffModels.BankTransactionItem>emptyList(),
                        Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                        Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                        Collections.<StaffModels.ContractReceivableItem>emptyList(),
                        Collections.<StaffModels.RevokedKeyItem>emptyList()
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    StaffModels.AccountingWorkspaceSnapshot demo = buildDemoAccountingSnapshot(targetEntity, isEn);
                    putCachedAccountingSnapshot(demo);
                    return demo;
                }
                return new StaffModels.AccountingWorkspaceSnapshot(
                        false,
                        false,
                        false,
                        targetEntity,
                        nowLocalHm(),
                        System.currentTimeMillis(),
                        err.isEmpty() ? (isEn ? "Failed to load Accounting workspace." : "Lỗi tải phân khu Kế toán.") : err,
                        Collections.<StaffModels.BankTransactionItem>emptyList(),
                        Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                        Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                        Collections.<StaffModels.ContractReceivableItem>emptyList(),
                        Collections.<StaffModels.RevokedKeyItem>emptyList()
                );
            }

            StaffModels.AccountingWorkspaceSnapshot live = new StaffModels.AccountingWorkspaceSnapshot(
                    true,
                    false,
                    false,
                    targetEntity,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    isEn ? "Synced live accounting & KCT ledger." : "Đã đồng bộ sổ báo Có ACB/MB & sổ thuế KCT trực tuyến.",
                    StaffModels.parseBankTransactionsArray(resp.optJSONArray("bankTransactions")),
                    StaffModels.parseTaxLedgerKctArray(resp.optJSONArray("taxLedgerKct")),
                    StaffModels.parseEinvoiceDraftsArray(resp.optJSONArray("einvoiceDrafts")),
                    StaffModels.parseContractReceivablesArray(resp.optJSONArray("contractReceivables")),
                    StaffModels.parseRevokedKeysArray(resp.optJSONArray("revokedKeys"))
            );
            String acSrvHash = resp.optString("dataHash", "").trim();
            if (acSrvHash.isEmpty()) {
                acSrvHash = computeCanonicalAccountingHash(resp);
            }
            if (!acSrvHash.equalsIgnoreCase(acKnownHash)) {
                acStore.saveSnapshot(acAcc, acScope, acSrvHash, resp, live.fetchedAtHm);
            } else {
                acStore.touchSnapshotVerifiedNow(acAcc, acScope);
            }
            putCachedAccountingSnapshot(live);
            return live;

        } catch (IOException | JSONException netEx) {
            StaffModels.AccountingWorkspaceSnapshot prevAcc = getCachedAccountingSnapshot(targetEntity);
            if (prevAcc != null) {
                return prevAcc;
            }
            return new StaffModels.AccountingWorkspaceSnapshot(
                    false,
                    false,
                    false,
                    targetEntity,
                    nowLocalHm(),
                    System.currentTimeMillis(),
                    (isEn ? "Network error loading Accounting desk: " : "Lỗi kết nối mạng khi tải sổ Kế toán: ")
                            + netEx.getMessage(),
                    Collections.<StaffModels.BankTransactionItem>emptyList(),
                    Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                    Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                    Collections.<StaffModels.ContractReceivableItem>emptyList(),
                    Collections.<StaffModels.RevokedKeyItem>emptyList()
            );
        }
    }

    // =========================================================================
    // Stage 3.2 API 2: Manual Reconcile Bank Credit (ACB 359061018 / MB 363155969)
    // =========================================================================
    public static StaffModels.AccountingActionResult reconcileBankTransactionManual(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String txId,
            String targetRequestId,
            String targetDeviceCode,
            long customContractPriceVnd,
            boolean markNonLicenseIgnored,
            String accountantNote,
            boolean isEn) {

        String cleanTxId = StaffModels.normalizeNfc(txId);
        String cleanReqId = StaffModels.normalizeNfc(targetRequestId);
        String cleanDevCode = targetDeviceCode == null || targetDeviceCode.trim().isEmpty()
                ? "" : StaffModels.normalizeDeviceCode(targetDeviceCode);
        String cleanNote = StaffModels.normalizeMultilineNfc(accountantNote);

        if (cleanTxId.isEmpty()) {
            return new StaffModels.AccountingActionResult(
                    false, false, false, 0, "", "",
                    isEn ? "Missing Bank Transaction ID." : "Thiếu mã giao dịch ngân hàng (BTX-...)."
            );
        }
        if (!markNonLicenseIgnored && cleanReqId.isEmpty() && cleanDevCode.isEmpty()) {
            return new StaffModels.AccountingActionResult(
                    false, false, false, 0, cleanTxId, "",
                    isEn ? "Please select an open request or enter Device Code ANM-..."
                            : "Vui lòng chọn hồ sơ chờ kích hoạt hoặc nhập Mã thiết bị ANM-..."
            );
        }

        if (session != null && session.offlineDemoMode) {
            return applyDemoBankReconciliation(
                    session.activeEntity,
                    session.account,
                    cleanTxId,
                    cleanReqId,
                    cleanDevCode,
                    customContractPriceVnd,
                    markNonLicenseIgnored,
                    cleanNote,
                    isEn
            );
        }

        try {
            String ent = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
            JSONObject req = new JSONObject();
            req.put("action", "staff_reconcile_bank_tx");
            attachSessionContext(ctx, req, session, ent);
            req.put("txId", cleanTxId);
            req.put("targetRequestId", cleanReqId);
            req.put("targetDeviceCode", cleanDevCode);
            req.put("markNonLicenseIgnored", markNonLicenseIgnored);
            if (customContractPriceVnd >= 0L) {
                req.put("contractOverrideVnd", customContractPriceVnd);
            }
            req.put("accountantNote", cleanNote);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingActionResult(
                        false, true, false, 0, cleanTxId, "",
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi.")
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    return applyDemoBankReconciliation(
                            ent,
                            session != null ? session.account : "ketoan",
                            cleanTxId,
                            cleanReqId,
                            cleanDevCode,
                            customContractPriceVnd,
                            markNonLicenseIgnored,
                            cleanNote,
                            isEn
                    );
                }
                return new StaffModels.AccountingActionResult(
                        false, false, false, 0, cleanTxId, "",
                        err.isEmpty() ? (isEn ? "Bank reconciliation failed." : "Không thể khớp lệnh giao dịch.") : err
                );
            }

            invalidateAllWorkspaceCaches();
            String newSt = resp.optString("matchStatus",
                    markNonLicenseIgnored ? StaffModels.BANK_MATCH_IGNORED : StaffModels.BANK_MATCH_MANUAL);
            String msg = resp.optString("message",
                    isEn ? "Reconciled bank transaction " + cleanTxId + "."
                            : "Đã khớp lệnh thành công giao dịch " + cleanTxId + ".");
            return new StaffModels.AccountingActionResult(true, false, false, 1, cleanTxId, newSt, msg);

        } catch (IOException | JSONException netEx) {
            try {
                String qEnt = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
                JSONObject qBank = new JSONObject();
                qBank.put("txId", cleanTxId);
                qBank.put("targetRequestId", cleanReqId);
                qBank.put("targetDeviceCode", cleanDevCode);
                qBank.put("markNonLicenseIgnored", markNonLicenseIgnored);
                if (customContractPriceVnd >= 0L) {
                    qBank.put("contractOverrideVnd", customContractPriceVnd);
                }
                qBank.put("accountantNote", cleanNote);
                LocalSyncStore.getInstance(ctx).enqueueOutboxAction(
                        ctx, session != null ? session.account : "", qEnt,
                        LocalSyncStore.OUTBOX_RECONCILE_BANK, qBank, "");
                return new StaffModels.AccountingActionResult(true, false, false, 0, cleanTxId, "QUEUED_OUTBOX",
                        isEn ? "Offline: Queued bank reconciliation in local Outbox for auto-sync."
                                : "Đang mất mạng: Đã lưu lệnh đối soát vào Hàng đợi trên máy để tự đồng bộ khi có sóng.");
            } catch (GeneralSecurityException | JSONException | IOException qErr) {
                return new StaffModels.AccountingActionResult(false, false, false, 0, cleanTxId, "",
                        (isEn ? "Network error reconciling transaction: " : "Lỗi mạng khi khớp lệnh ngân hàng: ") + netEx.getMessage());
            }
        }
    }

    // =========================================================================
    // Stage 3.2 API 3: Push 50-Col KCT E-Invoice Draft(s) to einvoice.com.vn
    // =========================================================================
    public static StaffModels.AccountingActionResult pushEinvoiceKctDraftToCloud(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String draftId,
            boolean pushAllPendingInEntity,
            String updatedBuyerNameUpper,
            String updatedBuyerTaxId,
            String updatedBuyerAddress,
            String updatedBuyerEmail,
            boolean isEn) {

        String cleanDraftId = StaffModels.normalizeNfc(draftId);
        String cleanBuyerUpper = StaffModels.normalizeNfc(updatedBuyerNameUpper).toUpperCase(Locale.getDefault());
        String cleanBuyerTax = StaffModels.normalizeTaxOrDvqhns(updatedBuyerTaxId);
        String cleanAddr = StaffModels.normalizeNfc(updatedBuyerAddress);
        String cleanEmail = StaffModels.normalizeNfc(updatedBuyerEmail);

        if (!pushAllPendingInEntity && cleanDraftId.isEmpty()) {
            return new StaffModels.AccountingActionResult(
                    false, false, false, 0, "", "",
                    isEn ? "Missing E-Invoice Draft ID." : "Thiếu mã bản nháp hóa đơn KCT (EINV-...)."
            );
        }

        if (!cleanBuyerTax.isEmpty()) {
            StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(cleanBuyerTax, isEn);
            if (!chk.valid) {
                return new StaffModels.AccountingActionResult(
                        false, false, false, 0, cleanDraftId, "",
                        chk.message
                );
            }
        }

        String ent = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;

        if (session != null && session.offlineDemoMode) {
            return applyDemoPushEinvoiceDraft(
                    ent,
                    cleanDraftId,
                    pushAllPendingInEntity,
                    cleanBuyerUpper,
                    cleanBuyerTax,
                    cleanAddr,
                    cleanEmail,
                    isEn
            );
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_push_einvoice_kct_draft");
            attachSessionContext(ctx, req, session, ent);
            req.put("draftId", cleanDraftId);
            req.put("pushAllPending", pushAllPendingInEntity);
            if (!cleanBuyerUpper.isEmpty()) {
                req.put("buyerUnitName", cleanBuyerUpper);
            }
            if (!cleanBuyerTax.isEmpty()) {
                req.put("buyerTaxId", cleanBuyerTax);
            }
            if (!cleanAddr.isEmpty()) {
                req.put("buyerAddress", cleanAddr);
            }
            if (!cleanEmail.isEmpty()) {
                req.put("buyerEmail", cleanEmail);
            }

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingActionResult(
                        false, true, false, 0, cleanDraftId, "",
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi.")
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (SecureSessionStore.isInternalTestModeAllowed(ctx) && isStage4ActionPendingOnServer(code, err)) {
                    return applyDemoPushEinvoiceDraft(
                            ent,
                            cleanDraftId,
                            pushAllPendingInEntity,
                            cleanBuyerUpper,
                            cleanBuyerTax,
                            cleanAddr,
                            cleanEmail,
                            isEn
                    );
                }
                return new StaffModels.AccountingActionResult(
                        false, false, false, 0, cleanDraftId, "",
                        err.isEmpty() ? (isEn ? "Failed to push KCT draft to einvoice.com.vn."
                                : "Không đẩy được hóa đơn nháp KCT lên einvoice.com.vn.") : err
                );
            }

            invalidateAllWorkspaceCaches();
            int pushedCnt = Math.max(1, resp.optInt("pushedCount", 1));
            String msg = resp.optString("message",
                    isEn ? ("Pushed " + pushedCnt + " KCT 50-col draft(s) to einvoice.com.vn (ready for USB Token signature).")
                            : ("Đã ghi " + pushedCnt + " hóa đơn nháp 50 cột KCT lên web einvoice.com.vn (chờ cắm USB Token ký phát hành)."));
            return new StaffModels.AccountingActionResult(
                    true, false, false, pushedCnt, cleanDraftId, StaffModels.EINV_WEB_SAVED, msg
            );

        } catch (IOException | JSONException netEx) {
            try {
                JSONObject qEinv = new JSONObject();
                qEinv.put("draftId", cleanDraftId);
                qEinv.put("pushAllPending", pushAllPendingInEntity);
                if (!cleanBuyerUpper.isEmpty()) qEinv.put("buyerUnitName", cleanBuyerUpper);
                if (!cleanBuyerTax.isEmpty()) qEinv.put("buyerTaxId", cleanBuyerTax);
                if (!cleanAddr.isEmpty()) qEinv.put("buyerAddress", cleanAddr);
                if (!cleanEmail.isEmpty()) qEinv.put("buyerEmail", cleanEmail);
                LocalSyncStore.getInstance(ctx).enqueueOutboxAction(
                        ctx, session != null ? session.account : "", ent,
                        LocalSyncStore.OUTBOX_PUSH_EINVOICE, qEinv, "");
                return new StaffModels.AccountingActionResult(true, false, false, 0, cleanDraftId, "QUEUED_OUTBOX",
                        isEn ? "Offline: Queued KCT draft push in local Outbox for auto-sync."
                                : "Đang mất mạng: Đã lưu lệnh đẩy nháp hóa đơn KCT vào Hàng đợi trên máy để tự đồng bộ khi có sóng.");
            } catch (GeneralSecurityException | JSONException | IOException qErr) {
                return new StaffModels.AccountingActionResult(false, false, false, 0, cleanDraftId, "",
                        (isEn ? "Network error pushing KCT draft: " : "Lỗi mạng khi đẩy hóa đơn nháp lên einvoice.com.vn: ") + netEx.getMessage());
            }
        }
    }

    // =========================================================================
    // Stage 3.1 & 3.2 Stateful Demo Dataset & Mutations
    // =========================================================================
    private static synchronized void seedStage3AccountingAndExecutiveDemoData() {
        sDemoBankTx.clear();
        sDemoTaxLedger.clear();
        sDemoEinvoiceDrafts.clear();
        sDemoReceivables.clear();
        sDemoRevokedKeys.clear();

        // 1. Bank_Transactions (An Nguyen ACB/MB 359061018 & Nam Thanh MB 363155969)
        sDemoBankTx.add(new StaffModels.BankTransactionItem(
                "BTX-ACB-261221-01",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ACB",
                "359061018",
                12500000L,
                "PK MAT ANH SANG Q3 TT PHAN MEM BANG THI LUC SO GD 6355IBT1A98",
                "CONG TY TNHH PHONG KHAM CHUYEN KHOA MAT ANH SANG",
                "2026-12-21 08:22",
                StaffModels.BANK_MATCH_UNMATCHED,
                "",
                "",
                "GMAIL_ACB_BRIDGE",
                "Khách gõ tay nội dung chuyển khoản không kèm mã ANM-8C41-2B9E-7710 — khớp đúng số tiền thỏa thuận 12.500.000 đ."
        ));

        sDemoBankTx.add(new StaffModels.BankTransactionItem(
                "BTX-MB-261221-02",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "MB Bank",
                "359061018",
                8000000L,
                "BTL PRO1 2B116C018821 W77A102 M11B204 1056421",
                "BENH VIEN DA KHOA KHU VUC LINH XUAN",
                "2026-12-21 07:55",
                StaffModels.BANK_MATCH_AUTO,
                "REQ-261218-12",
                "ANM-2B11-6C01-8821",
                "WEBHOOK_MB_REALTIME",
                "Đã tự động kích hoạt 24/7 gói PRO1 và sinh bản nháp 50 cột KCT EINV-AN-2612-01."
        ));

        sDemoBankTx.add(new StaffModels.BankTransactionItem(
                "BTX-ACB-261220-09",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ACB",
                "359061018",
                47304000L,
                "BENH VIEN QUOC TE CARMEL TT TIEN VAT TU NHAN KHOA DOT 2 INV 588",
                "CT CP BENH VIEN QUOC TE CARMEL",
                "2026-12-20 15:40",
                StaffModels.BANK_MATCH_IGNORED,
                "",
                "",
                "GMAIL_ACB_BRIDGE",
                "Khoản thu vật tư thiết bị y tế chịu thuế GTGT 5% (không thuộc diện cấp Key phần mềm KCT)."
        ));

        sDemoBankTx.add(new StaffModels.BankTransactionItem(
                "BTX-NT-261221-01",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "MB Bank",
                "363155969",
                14000000L,
                "CTY CP TM VA DV VIECAM TT BAN QUYEN SUAT SO 7 BTL PRO2",
                "CONG TY CO PHAN THUONG MAI VA DICH VU VIECAM",
                "2026-12-21 09:05",
                StaffModels.BANK_MATCH_UNMATCHED,
                "",
                "",
                "WEBHOOK_MB_REALTIME",
                "Chuyển khoản thanh toán suất số 7 thuộc HDL-NT-2026-009 nhưng thiếu mã máy ANM-7D82-1C55-9034."
        ));

        sDemoBankTx.add(new StaffModels.BankTransactionItem(
                "BTX-NT-261219-05",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "MB Bank",
                "363155969",
                84000000L,
                "VIECAM THANH TOAN 06 SUAT DAU HOP DONG LO HDL NT 2026 009",
                "CONG TY CO PHAN THUONG MAI VA DICH VU VIECAM",
                "2026-12-19 14:18",
                StaffModels.BANK_MATCH_MANUAL,
                "HDL-NT-2026-009",
                "ANM-7D82-1C55-9001",
                "WEBHOOK_MB_REALTIME",
                "Đã đối soát đủ 06 suất PRO2 đợt 1 và lưu nháp hóa đơn KCT trên hệ thống."
        ));

        // 2. Einvoice_Drafts (50-Col Thai Son E-Invoice KCT Non-VAT Software Drafts)
        sDemoEinvoiceDrafts.add(new StaffModels.EinvoiceDraftItem(
                "EINV-AN-2612-01",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "2026-12-21 07:56",
                StaffModels.EINV_READY_EXCEL,
                "ANM261221-8821",
                "1",
                "C26TAN",
                "",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                "Phường Linh Xuân, Thành phố Hồ Chí Minh, Việt Nam",
                "tckt@bvlinhxuan.vn",
                "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — Gói Nâng cao 1 (PRO1) — Mã thiết bị: ANM-2B11-6C01-8821",
                1,
                8000000L,
                8000000L,
                "Thuế suất KCT (Không chịu thuế GTGT) — Chờ Kế toán bấm đẩy lên web einvoice.com.vn."
        ));

        sDemoEinvoiceDrafts.add(new StaffModels.EinvoiceDraftItem(
                "EINV-AN-2612-00",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "2026-12-18 11:20",
                StaffModels.EINV_WEB_SAVED,
                "ANM261218-4410",
                "1",
                "C26TAN",
                "00000591",
                "PHÒNG KHÁM CHUYÊN KHOA MẮT SÀI Gòn TÂN BÌNH",
                "0317818605",
                "Quận Tân Bình, Thành phố Hồ Chí Minh, Việt Nam",
                "ketoan@matsaigontb.vn",
                "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — Gói Cơ bản (BASIC) — Mã thiết bị: ANM-6A10-3C19-4410",
                1,
                4000000L,
                4000000L,
                "☁️ Đã ghi nháp thành công trên web einvoice.com.vn (chờ cắm USB Token ký cấp mã CQT)."
        ));

        sDemoEinvoiceDrafts.add(new StaffModels.EinvoiceDraftItem(
                "EINV-NT-2612-01",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "2026-12-19 14:25",
                StaffModels.EINV_READY_EXCEL,
                "NTM261219-9001",
                "1",
                "C26TNT",
                "",
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "5901191207",
                "Thành phố Pleiku, Tỉnh Gia Lai, Việt Nam",
                "ketoan@viecam.vn",
                "Bản quyền phần mềm Bảng Thị Lực Số — Gói Nâng cao 2 (PRO2) — Lô 06 thiết bị Đợt 1 (HDL-NT-2026-009)",
                6,
                14000000L,
                84000000L,
                "Thuế suất KCT — Sẵn sàng đẩy nháp 50 cột lên phân hệ E-Invoice Nam Thanh."
        ));

        // 3. Tax_Ledger_KCT (Separating KCT Revenue vs 0 VND Hardware Warranty PC Swaps)
        sDemoTaxLedger.add(new StaffModels.TaxLedgerKctItem(
                "KCT-2026-089",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "2026-12-21 07:55",
                "CAP_MOI_KCT",
                "REQ-261218-12",
                "ANM-2B11-6C01-8821",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                StaffModels.TIER_PRO1,
                8000000L,
                false,
                "EINV-AN-2612-01",
                StaffModels.EINV_READY_EXCEL,
                "Thu qua MB 359061018 (BTX-MB-261221-02) — Bản quyền phần mềm độc lập diện KCT."
        ));

        sDemoTaxLedger.add(new StaffModels.TaxLedgerKctItem(
                "KCT-2026-088",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "2026-12-19 10:15",
                "CAP_DOI_PC_BAO_HANH_0D",
                "REQ-261219-02",
                "ANM-4C90-1E33-7742",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                StaffModels.TIER_PRO1,
                0L,
                true,
                "",
                "KHONG_XUAT_HD_0D",
                "[CẤP ĐỔI PC HỎNG PHẦN CỨNG - THAY THẾ MÃ CŨ ANM-0F11-2D88-1004] Bảo hành thay SSD lỗi, không phát sinh doanh thu."
        ));

        sDemoTaxLedger.add(new StaffModels.TaxLedgerKctItem(
                "KCT-2026-087",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "2026-12-18 11:18",
                "CAP_MOI_KCT",
                "REQ-261218-03",
                "ANM-6A10-3C19-4410",
                "PHÒNG KHÁM CHUYÊN KHOA MẮT SÀI GÒN TÂN BÌNH",
                "0317818605",
                StaffModels.TIER_BASIC,
                4000000L,
                false,
                "EINV-AN-2612-00",
                StaffModels.EINV_WEB_SAVED,
                "Đã ghi nháp 00000591 trên einvoice.com.vn."
        ));

        sDemoTaxLedger.add(new StaffModels.TaxLedgerKctItem(
                "KCT-NT-2026-014",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "2026-12-19 14:20",
                "CAP_MOI_KCT",
                "HDL-NT-2026-009",
                "ANM-7D82-1C55-9001",
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "5901191207",
                StaffModels.TIER_PRO2,
                84000000L,
                false,
                "EINV-NT-2612-01",
                StaffModels.EINV_READY_EXCEL,
                "Kích hoạt 06 suất đầu Hợp đồng Lô 12 máy PRO2 (14.000.000 đ/máy KCT)."
        ));

        // 4. Contract_Dossiers Receivables & Missing BBNT Tracking
        sDemoReceivables.add(new StaffModels.ContractReceivableItem(
                "186/2026/C25TAN",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "CÔNG TY TNHH PHÒNG KHÁM CHUYÊN KHOA MẮT ÁNH SÁNG",
                "0319261380",
                "Cung cấp Hệ thống Khúc xạ & Bảng Thị Lực Số PRO2",
                148000000L,
                100000000L,
                48000000L,
                "2026-12-17",
                -4,
                true,
                false,
                StaffModels.DEBT_OVERDUE,
                "Đã lắp đặt & nghiệm thu máy tại Quận 3 nhưng Kỹ thuật chưa chụp đẩy BBNT có dấu đỏ lên Google Drive; quá hạn thanh toán đợt cuối 4 ngày."
        ));

        sDemoReceivables.add(new StaffModels.ContractReceivableItem(
                "0511/2026/HĐKT-ANM",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                "1056421",
                "Trang bị 10 Hệ thống Bảng Thị Lực Số Clear View AIO-24",
                215000000L,
                150000000L,
                65000000L,
                "2026-12-26",
                5,
                true,
                true,
                StaffModels.DEBT_DUE_SOON,
                "Đã lưu đủ BBNT & Tem Serial trên Drive; Kho bạc hẹn giải ngân 30% còn lại trước ngày 26/12/2026."
        ));

        sDemoReceivables.add(new StaffModels.ContractReceivableItem(
                "0912/2026/HĐNT-VCAM",
                LegalInfo.ENTITY_CODE_NAM_THANH,
                "CÔNG TY CỔ PHẦN THƯƠNG MẠI VÀ DỊCH VỤ VIECAM",
                "5901191207",
                "Cung cấp Cụm Thiết bị Nhãn khoa & 12 Suất PRO2",
                468000000L,
                350000000L,
                118000000L,
                "2026-12-27",
                6,
                true,
                false,
                StaffModels.DEBT_DUE_SOON,
                "Đã giao đợt 2 nhưng còn thiếu ảnh chụp BBNT bàn giao tại cơ sở Pleiku trên nhánh Drive Nam Thanh."
        ));

        // 5. Revoked_Keys sample
        sDemoRevokedKeys.add(new StaffModels.RevokedKeyItem(
                "REV-2026-019",
                LegalInfo.ENTITY_CODE_AN_NGUYEN,
                "ANM-0F11-2D88-1004",
                "BỆNH VIỆN ĐA KHOA KHU VỰC LINH XUÂN",
                StaffModels.TIER_PRO1,
                "2026-12-19 10:15",
                "quanly@annguyenmed.vn",
                "Hỏng ổ cứng SSD máy phòng đo số 1 — thu hồi để cấp đổi sang ANM-4C90-1E33-7742.",
                "ANM-4C90-1E33-7742"
        ));
    }

    private static synchronized void markDemoContractBbntUploadedIfMatched(
            StaffModels.DriveVoucherUploadRequest uploadReq) {
        if (uploadReq == null || !StaffModels.VOUCHER_BBNT.equalsIgnoreCase(uploadReq.voucherType)) {
            return;
        }
        ensureDemoDataSeeded();
        String normEnt = LegalInfo.normalizeEntityCode(uploadReq.entityCode);
        String custLower = uploadReq.customerName.toLowerCase(Locale.getDefault());
        String relLower = uploadReq.relatedCode.toLowerCase(Locale.getDefault());
        boolean changed = false;

        for (int i = 0; i < sDemoReceivables.size(); i++) {
            StaffModels.ContractReceivableItem cr = sDemoReceivables.get(i);
            if (!normEnt.equals(cr.entityCode) || cr.bbntUploaded) {
                continue;
            }
            boolean hit = (!relLower.isEmpty() && cr.contractNo.toLowerCase(Locale.getDefault()).contains(relLower))
                    || (!custLower.isEmpty() && cr.customerName.toLowerCase(Locale.getDefault()).contains(custLower))
                    || (!uploadReq.customerTaxId.isEmpty() && uploadReq.customerTaxId.equals(cr.customerTaxId));
            if (hit) {
                sDemoReceivables.set(i, new StaffModels.ContractReceivableItem(
                        cr.contractNo,
                        cr.entityCode,
                        cr.customerName,
                        cr.customerTaxId,
                        cr.projectTitle,
                        cr.totalContractVnd,
                        cr.collectedVnd,
                        cr.outstandingVnd,
                        cr.dueDateIso,
                        cr.daysUntilDue,
                        cr.handoverDelivered,
                        true,
                        cr.status,
                        cr.note + " [Đã bổ sung BBNT lên Google Drive lúc " + nowLocalHm() + "]"
                ));
                changed = true;
            }
        }
        if (changed) {
            invalidateAllWorkspaceCaches();
        }
    }

    private static synchronized StaffModels.EntityFinancialSummary computeDemoEntitySummary(String entityCode) {
        ensureDemoDataSeeded();
        String norm = LegalInfo.normalizeEntityCode(entityCode);
        boolean isNt = LegalInfo.ENTITY_CODE_NAM_THANH.equals(norm);

        long todayIn = 0L;
        long baseMonthIn = isNt ? 350000000L : 415304000L;
        int unmCnt = 0;
        long unmVnd = 0L;

        for (StaffModels.BankTransactionItem tx : sDemoBankTx) {
            if (!norm.equals(tx.entityCode)) {
                continue;
            }
            if (tx.txTimestamp.startsWith("2026-12-21")) {
                todayIn += tx.amountVnd;
            }
            if (tx.isActionRequired()) {
                unmCnt++;
                unmVnd += tx.amountVnd;
            }
        }

        int pendEinv = 0;
        int savedEinv = 0;
        for (StaffModels.EinvoiceDraftItem dr : sDemoEinvoiceDrafts) {
            if (!norm.equals(dr.entityCode)) {
                continue;
            }
            if (dr.isPendingCloudPush()) {
                pendEinv++;
            } else if (dr.isSavedOnEinvoiceWeb()) {
                savedEinv++;
            }
        }

        long dueSoonVnd = 0L;
        long ovdVnd = 0L;
        int ovdCnt = 0;
        int noBbntCnt = 0;
        for (StaffModels.ContractReceivableItem cr : sDemoReceivables) {
            if (!norm.equals(cr.entityCode)) {
                continue;
            }
            if (cr.isOverdue()) {
                ovdCnt++;
                ovdVnd += cr.outstandingVnd;
            } else if (cr.isDueSoon()) {
                dueSoonVnd += cr.outstandingVnd;
            }
            if (cr.isMissingBbntAfterHandover()) {
                noBbntCnt++;
            }
        }

        int openQ = 0;
        int escCnt = 0;
        int repCnt = 0;
        for (StaffModels.LicenseRequestItem r : sDemoRequests) {
            if (!norm.equals(r.entityCode)) {
                continue;
            }
            if (r.isActionablePending()) {
                openQ++;
            }
            if (StaffModels.STATUS_ESCALATED_MANAGER.equals(r.status)) {
                escCnt++;
            }
            if (r.isReplacePcFlow() && r.isActionablePending()) {
                repCnt++;
            }
        }

        int remSeats = 0;
        for (StaffModels.BatchContractItem b : sDemoBatches) {
            if (norm.equals(b.entityCode)) {
                remSeats += b.getRemainingSeats();
            }
        }

        return new StaffModels.EntityFinancialSummary(
                norm,
                isNt ? "MB 363155969" : "ACB / MB 359061018",
                todayIn,
                todayIn + (isNt ? 84000000L : 51304000L),
                baseMonthIn + todayIn,
                unmCnt,
                unmVnd,
                pendEinv,
                savedEinv,
                dueSoonVnd,
                ovdVnd,
                ovdCnt,
                noBbntCnt,
                openQ,
                escCnt,
                repCnt,
                remSeats
        );
    }

    private static synchronized StaffModels.DualEntityExecutiveSnapshot buildDemoDualEntitySnapshot(boolean isEn) {
        ensureDemoDataSeeded();
        StaffModels.EntityFinancialSummary an = computeDemoEntitySummary(LegalInfo.ENTITY_CODE_AN_NGUYEN);
        StaffModels.EntityFinancialSummary nt = computeDemoEntitySummary(LegalInfo.ENTITY_CODE_NAM_THANH);
        return new StaffModels.DualEntityExecutiveSnapshot(
                true,
                false,
                true,
                nowLocalHm(),
                System.currentTimeMillis(),
                isEn ? "Internal Test Executive Snapshot (An Nguyen + Nam Thanh)."
                        : "Tổng quan Kiểm thử Nội bộ 2 Pháp nhân (An Nguyên + Nam Thanh).",
                an,
                nt
        );
    }

    private static synchronized StaffModels.AccountingWorkspaceSnapshot buildDemoAccountingSnapshot(
            String entityCode,
            boolean isEn) {
        ensureDemoDataSeeded();
        String norm = LegalInfo.normalizeEntityCode(entityCode);

        List<StaffModels.BankTransactionItem> bx = new ArrayList<StaffModels.BankTransactionItem>();
        for (StaffModels.BankTransactionItem item : sDemoBankTx) {
            if (norm.equals(item.entityCode)) {
                bx.add(item);
            }
        }

        List<StaffModels.TaxLedgerKctItem> tl = new ArrayList<StaffModels.TaxLedgerKctItem>();
        for (StaffModels.TaxLedgerKctItem item : sDemoTaxLedger) {
            if (norm.equals(item.entityCode)) {
                tl.add(item);
            }
        }

        List<StaffModels.EinvoiceDraftItem> ed = new ArrayList<StaffModels.EinvoiceDraftItem>();
        for (StaffModels.EinvoiceDraftItem item : sDemoEinvoiceDrafts) {
            if (norm.equals(item.entityCode)) {
                ed.add(item);
            }
        }

        List<StaffModels.ContractReceivableItem> cr = new ArrayList<StaffModels.ContractReceivableItem>();
        for (StaffModels.ContractReceivableItem item : sDemoReceivables) {
            if (norm.equals(item.entityCode)) {
                cr.add(item);
            }
        }

        List<StaffModels.RevokedKeyItem> rk = new ArrayList<StaffModels.RevokedKeyItem>();
        for (StaffModels.RevokedKeyItem item : sDemoRevokedKeys) {
            if (norm.equals(item.entityCode)) {
                rk.add(item);
            }
        }

        return new StaffModels.AccountingWorkspaceSnapshot(
                true,
                false,
                true,
                norm,
                nowLocalHm(),
                System.currentTimeMillis(),
                isEn ? "Controlled Test Accounting Dataset (" + LegalInfo.getEntityShortName(norm) + ")."
                        : "Đang hiển thị sổ Kế toán & Hóa đơn KCT Kiểm thử (" + LegalInfo.getEntityShortName(norm) + ").",
                bx,
                tl,
                ed,
                cr,
                rk
        );
    }

    private static synchronized StaffModels.AccountingActionResult applyDemoBankReconciliation(
            String entityCode,
            String staffActor,
            String txId,
            String targetRequestId,
            String targetDeviceCode,
            long customContractPriceVnd,
            boolean markNonLicenseIgnored,
            String accountantNote,
            boolean isEn) {

        ensureDemoDataSeeded();
        int foundIdx = -1;
        StaffModels.BankTransactionItem targetTx = null;
        for (int i = 0; i < sDemoBankTx.size(); i++) {
            if (txId.equalsIgnoreCase(sDemoBankTx.get(i).txId)) {
                foundIdx = i;
                targetTx = sDemoBankTx.get(i);
                break;
            }
        }
        if (targetTx == null) {
            return new StaffModels.AccountingActionResult(
                    false, false, true, 0, txId, "",
                    isEn ? "Transaction not found: " + txId : "Không tìm thấy giao dịch: " + txId
            );
        }

        invalidateAllWorkspaceCaches();

        if (markNonLicenseIgnored) {
            String note = accountantNote.isEmpty()
                    ? "Kế toán xác nhận khoản thu thiết bị y tế / nội bộ (không cấp Key phần mềm)."
                    : accountantNote;
            sDemoBankTx.set(foundIdx, targetTx.withReconciledState(
                    StaffModels.BANK_MATCH_IGNORED, "", "", note
            ));
            return new StaffModels.AccountingActionResult(
                    true, false, true, 1, txId, StaffModels.BANK_MATCH_IGNORED,
                    isEn ? "[Test Mode] Marked " + txId + " as Hardware / Non-License transfer."
                            : "[Kiểm thử] Đã phân loại " + txId + " là khoản thu Thiết bị / Nội bộ."
            );
        }

        // Locate matching LicenseRequestItem by requestId or deviceCode
        StaffModels.LicenseRequestItem matchedReq = null;
        int reqIdx = -1;
        for (int i = 0; i < sDemoRequests.size(); i++) {
            StaffModels.LicenseRequestItem r = sDemoRequests.get(i);
            if ((!targetRequestId.isEmpty() && targetRequestId.equalsIgnoreCase(r.requestId))
                    || (!targetDeviceCode.isEmpty() && targetDeviceCode.equalsIgnoreCase(r.deviceCode))) {
                matchedReq = r;
                reqIdx = i;
                break;
            }
        }

        String resolvedReqId = matchedReq != null ? matchedReq.requestId
                : (targetRequestId.isEmpty() ? ("REQ-MATCH-" + (sDemoRequests.size() + 1)) : targetRequestId);
        String resolvedDev = matchedReq != null ? matchedReq.deviceCode : targetDeviceCode;
        String resolvedCust = matchedReq != null ? matchedReq.customerName : targetTx.senderName;
        String resolvedTax = matchedReq != null ? matchedReq.taxId : "";
        String resolvedMail = matchedReq != null ? matchedReq.customerEmail : "";
        String resolvedTier = matchedReq != null ? matchedReq.requestedTier : StaffModels.TIER_PRO1;

        if (matchedReq != null) {
            long overridePrice = customContractPriceVnd >= 0L ? customContractPriceVnd : targetTx.amountVnd;
            String updatedInternal = StaffModels.upsertContractPriceTag(
                    matchedReq.internalNote + " [Đã nhận đủ " + StaffModels.formatVnd(targetTx.amountVnd, false)
                            + " qua " + targetTx.bankName + " " + targetTx.txId + "]",
                    overridePrice
            );
            sDemoRequests.set(reqIdx, new StaffModels.LicenseRequestItem(
                    matchedReq.requestId,
                    matchedReq.entityCode,
                    matchedReq.deviceCode,
                    matchedReq.winId,
                    matchedReq.mbId,
                    matchedReq.pcName,
                    matchedReq.customerName,
                    matchedReq.taxId,
                    matchedReq.customerEmail,
                    matchedReq.customerPhone,
                    matchedReq.requestedTier,
                    matchedReq.currentTier,
                    matchedReq.requestType,
                    StaffModels.STATUS_PENDING,
                    matchedReq.quotedAmountVnd,
                    overridePrice,
                    matchedReq.batchCode,
                    matchedReq.oldDeviceCode,
                    matchedReq.expiryPolicy,
                    matchedReq.createdAt,
                    nowLocalIsoTimestamp(),
                    updatedInternal,
                    matchedReq.escalationNote,
                    matchedReq.escalatedBy,
                    matchedReq.issuedTokenPreview
            ));
        }

        String audit = (accountantNote.isEmpty() ? "Khớp lệnh thủ công bởi " + staffActor : accountantNote)
                + " -> Hồ sơ " + resolvedReqId + " (" + resolvedDev + ")";
        sDemoBankTx.set(foundIdx, targetTx.withReconciledState(
                StaffModels.BANK_MATCH_MANUAL, resolvedReqId, resolvedDev, audit
        ));

        // Automatically generate 50-col KCT E-Invoice Draft & Tax_Ledger_KCT record!
        String normEnt = targetTx.entityCode;
        boolean isNt = LegalInfo.ENTITY_CODE_NAM_THANH.equals(normEnt);
        String newDraftId = (isNt ? "EINV-NT-2612-0" : "EINV-AN-2612-0") + (sDemoEinvoiceDrafts.size() + 2);
        String itemDesc = "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — "
                + StaffModels.getTierDisplayName(resolvedTier, false)
                + (resolvedDev.isEmpty() ? "" : (" — Mã thiết bị: " + resolvedDev));

        sDemoEinvoiceDrafts.add(0, new StaffModels.EinvoiceDraftItem(
                newDraftId,
                normEnt,
                nowLocalIsoTimestamp(),
                StaffModels.EINV_READY_EXCEL,
                resolvedReqId,
                "1",
                isNt ? "C26TNT" : "C26TAN",
                "",
                resolvedCust.toUpperCase(Locale.getDefault()),
                resolvedTax,
                "",
                resolvedMail,
                itemDesc,
                1,
                targetTx.amountVnd,
                targetTx.amountVnd,
                "Tự động tạo từ khớp lệnh báo Có " + targetTx.txId + " (Thuế suất KCT — Chờ đẩy lên einvoice.com.vn)."
        ));

        sDemoTaxLedger.add(0, new StaffModels.TaxLedgerKctItem(
                (isNt ? "KCT-NT-2026-0" : "KCT-2026-0") + (90 + sDemoTaxLedger.size()),
                normEnt,
                nowLocalIsoTimestamp(),
                "CAP_MOI_KCT",
                resolvedReqId,
                resolvedDev,
                resolvedCust,
                resolvedTax,
                resolvedTier,
                targetTx.amountVnd,
                false,
                newDraftId,
                StaffModels.EINV_READY_EXCEL,
                "Khớp lệnh thủ công " + targetTx.bankName + " " + targetTx.accountNumber + " (" + targetTx.txId + ")."
        ));

        return new StaffModels.AccountingActionResult(
                true, false, true, 1, txId, StaffModels.BANK_MATCH_MANUAL,
                isEn ? ("[Test Mode] Matched " + txId + " -> " + resolvedReqId + " & created KCT draft " + newDraftId + ".")
                        : ("[Kiểm thử] Đã khớp lệnh " + txId + " vào hồ sơ " + resolvedReqId
                        + " và khởi tạo Hóa đơn nháp KCT " + newDraftId + "!")
        );
    }

    private static synchronized StaffModels.AccountingActionResult applyDemoPushEinvoiceDraft(
            String entityCode,
            String draftId,
            boolean pushAllPending,
            String updatedBuyerUpper,
            String updatedBuyerTax,
            String updatedAddr,
            String updatedEmail,
            boolean isEn) {

        ensureDemoDataSeeded();
        String normEnt = LegalInfo.normalizeEntityCode(entityCode);
        int pushed = 0;

        for (int i = 0; i < sDemoEinvoiceDrafts.size(); i++) {
            StaffModels.EinvoiceDraftItem cur = sDemoEinvoiceDrafts.get(i);
            boolean shouldPush = pushAllPending
                    ? (normEnt.equals(cur.entityCode) && cur.isPendingCloudPush())
                    : draftId.equalsIgnoreCase(cur.draftId);
            if (!shouldPush) {
                continue;
            }
            String allocNo = String.format(Locale.US, "%08d", 592 + i + pushed);
            String syncMsg = "☁️ Đã đẩy nháp 50 cột KCT lên web einvoice.com.vn lúc " + nowLocalHm()
                    + " (Số tham chiếu nháp #" + allocNo + " — chờ cắm USB Token ký cấp mã CQT).";
            StaffModels.EinvoiceDraftItem updated = cur.withUpdatedBuyerAndCloudPushed(
                    pushAllPending ? "" : updatedBuyerUpper,
                    pushAllPending ? "" : updatedBuyerTax,
                    pushAllPending ? "" : updatedAddr,
                    pushAllPending ? "" : updatedEmail,
                    allocNo,
                    syncMsg
            );
            sDemoEinvoiceDrafts.set(i, updated);
            pushed++;

            // Sync status onto Tax_Ledger_KCT entry
            for (int j = 0; j < sDemoTaxLedger.size(); j++) {
                StaffModels.TaxLedgerKctItem tl = sDemoTaxLedger.get(j);
                if (updated.draftId.equalsIgnoreCase(tl.einvoiceDraftId)) {
                    sDemoTaxLedger.set(j, new StaffModels.TaxLedgerKctItem(
                            tl.ledgerId,
                            tl.entityCode,
                            tl.recordedAt,
                            tl.txCategoryCode,
                            tl.requestId,
                            tl.deviceCode,
                            updated.buyerUnitName,
                            updated.buyerTaxId,
                            tl.tier,
                            tl.amountVnd,
                            tl.zeroRevenuePcSwap,
                            tl.einvoiceDraftId,
                            StaffModels.EINV_WEB_SAVED,
                            tl.taxAuditNote + " [Đã ghi nháp einvoice.com.vn #" + allocNo + "]"
                    ));
                }
            }
        }

        if (pushed == 0) {
            return new StaffModels.AccountingActionResult(
                    false, false, true, 0, draftId, "",
                    isEn ? "No pending KCT draft found to push." : "Không còn hóa đơn nháp KCT nào đang chờ đẩy."
            );
        }

        invalidateAllWorkspaceCaches();
        return new StaffModels.AccountingActionResult(
                true, false, true, pushed, draftId, StaffModels.EINV_WEB_SAVED,
                isEn ? ("[Test Mode] Pushed " + pushed + " KCT 50-col draft(s) straight to einvoice.com.vn!")
                        : ("[Kiểm thử] Đã đẩy ngầm " + pushed + " hóa đơn nháp 50 cột KCT lên web einvoice.com.vn thành công!")
        );
    }

    // =========================================================================
    // Stage 3.3 API: Remote 1-Tap Manager ANM4 Signing (Issue / Replace PC / Revoke / Reject)
    // Security rule: signingPin is NEVER saved on device storage; transmitted once via HTTPS TLS.
    // =========================================================================
    public static StaffModels.ManagerSignActionResult executeManagerSignAction(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String managerAction,
            String requestId,
            String deviceCode,
            String oldDeviceCode,
            String customerName,
            String customerTaxId,
            String approvedTier,
            String expiryPolicy,
            long contractOverrideVnd,
            String reasonOrNote,
            String signingPin,
            boolean isEn) {

        if (session == null || !StaffConfig.ROLE_MANAGER_ADMIN.equals(session.role)) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, false, false, managerAction, requestId, "", "",
                    isEn ? "Only Manager / Director accounts can authorize ANM4 signing."
                            : "Chỉ tài khoản Quản lý / Ban Giám đốc mới có quyền ký duyệt ANM4."
            );
        }

        String cleanAction = StaffModels.normalizeNfc(managerAction).toUpperCase(Locale.US);
        String cleanReqId = StaffModels.normalizeNfc(requestId);
        String cleanDev = StaffModels.normalizeDeviceCode(deviceCode);
        String cleanOldDev = oldDeviceCode == null || oldDeviceCode.trim().isEmpty()
                ? "" : StaffModels.normalizeDeviceCode(oldDeviceCode);
        String cleanCust = StaffModels.normalizeNfc(customerName);
        String cleanTax = StaffModels.normalizeTaxOrDvqhns(customerTaxId);
        String cleanTier = StaffModels.normalizeTier(approvedTier);
        String cleanExp = StaffModels.normalizeNfc(expiryPolicy).toUpperCase(Locale.US);
        if (cleanExp.isEmpty()) {
            cleanExp = "PERPETUAL";
        }
        String cleanNote = StaffModels.normalizeMultilineNfc(reasonOrNote);
        String transientPin = signingPin == null ? "" : signingPin.trim();

        boolean requiresPin = !StaffModels.MGR_ACTION_REJECT.equals(cleanAction);
        if (requiresPin && transientPin.length() < 6) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, true, false, cleanAction, cleanReqId, "", "",
                    isEn ? "ANM4 Signing PIN must be at least 6 characters."
                            : "Vui lòng nhập Mã PIN Ký số ANM4 hợp lệ (tối thiểu 6 ký tự)."
            );
        }

        if ((StaffModels.MGR_ACTION_REVOKE_KEY.equals(cleanAction)
                || StaffModels.MGR_ACTION_REJECT.equals(cleanAction)) && cleanNote.isEmpty()) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, false, false, cleanAction, cleanReqId, "", "",
                    isEn ? "Please enter a clear reason for Revoke / Rejection audit trail."
                            : "Vui lòng nhập rõ lý do Thu hồi Key / Từ chối để lưu vết kiểm toán."
            );
        }

        if (StaffModels.MGR_ACTION_REVOKE_KEY.equals(cleanAction)
                && cleanDev.isEmpty() && cleanReqId.isEmpty()) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, false, false, cleanAction, "", "", "",
                    isEn ? "Missing Device Code ANM-... to revoke."
                            : "Vui lòng nhập Mã thiết bị ANM-... cần thu hồi bản quyền."
            );
        }

        String ent = session.activeEntity;

        if (session.offlineDemoMode) {
            return applyDemoManagerSignAction(
                    ent,
                    session.account,
                    cleanAction,
                    cleanReqId,
                    cleanDev,
                    cleanOldDev,
                    cleanCust,
                    cleanTax,
                    cleanTier,
                    cleanExp,
                    contractOverrideVnd,
                    cleanNote,
                    transientPin,
                    isEn
            );
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_manager_sign_action");
            attachSessionContext(ctx, req, session, ent);
            req.put("managerAction", cleanAction);
            req.put("requestId", cleanReqId);
            req.put("deviceCode", cleanDev);
            req.put("oldDeviceCode", cleanOldDev);
            req.put("customerName", cleanCust);
            req.put("customerTaxId", cleanTax);
            req.put("approvedTier", cleanTier);
            req.put("expiryPolicy", cleanExp);
            if (contractOverrideVnd >= 0L) {
                req.put("contractOverrideVnd", contractOverrideVnd);
            }
            req.put("reasonOrNote", cleanNote);
            if (requiresPin) {
                req.put("signingPin", transientPin);
            }

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.ManagerSignActionResult(
                        false, true, false, false, cleanAction, cleanReqId, "", "",
                        resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi.")
                );
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                boolean isPinErr = "PIN_REJECTED".equalsIgnoreCase(code)
                        || "INVALID_PIN".equalsIgnoreCase(code)
                        || err.toUpperCase(Locale.US).contains("PIN");
                if (!isPinErr && SecureSessionStore.isInternalTestModeAllowed(ctx)
                        && isStage4ActionPendingOnServer(code, err)) {
                    return applyDemoManagerSignAction(
                            ent,
                            session.account,
                            cleanAction,
                            cleanReqId,
                            cleanDev,
                            cleanOldDev,
                            cleanCust,
                            cleanTax,
                            cleanTier,
                            cleanExp,
                            contractOverrideVnd,
                            cleanNote,
                            transientPin,
                            isEn
                    );
                }
                return new StaffModels.ManagerSignActionResult(
                        false,
                        false,
                        isPinErr,
                        false,
                        cleanAction,
                        cleanReqId,
                        "",
                        "",
                        err.isEmpty() ? (isEn ? "Remote signing action failed." : "Không thực hiện được lệnh ký duyệt từ xa.") : err
                );
            }

            invalidateAllWorkspaceCaches();
            String issuedToken = resp.optString("issuedAnm4Token", resp.optString("issuedTokenPreview", ""));
            String revokedDev = resp.optString("revokedDeviceCode", cleanOldDev);
            String msg = resp.optString("message",
                    isEn ? "Authorized remote ANM4 action successfully."
                            : "Đã thực thi lệnh ký số ANM4 từ xa thành công.");
            return new StaffModels.ManagerSignActionResult(
                    true, false, false, false, cleanAction,
                    cleanReqId.isEmpty() ? cleanDev : cleanReqId,
                    issuedToken, revokedDev, msg
            );

        } catch (IOException | JSONException netEx) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, false, false, cleanAction, cleanReqId, "", "",
                    (isEn ? "Network error executing remote sign: " : "Lỗi mạng khi gửi lệnh ký duyệt ANM4: ")
                            + netEx.getMessage()
            );
        }
    }

    private static synchronized StaffModels.ManagerSignActionResult applyDemoManagerSignAction(
            String entityCode,
            String managerActor,
            String cleanAction,
            String cleanReqId,
            String cleanDev,
            String cleanOldDev,
            String cleanCust,
            String cleanTax,
            String cleanTier,
            String cleanExp,
            long contractOverrideVnd,
            String cleanNote,
            String transientPin,
            boolean isEn) {

        ensureDemoDataSeeded();
        boolean requiresPin = !StaffModels.MGR_ACTION_REJECT.equals(cleanAction);
        if (requiresPin && ("000000".equals(transientPin) || "111111".equals(transientPin))) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, true, true, cleanAction, cleanReqId, "", "",
                    isEn ? "[Test Mode] Invalid ANM4 Signing PIN (SEALED_ANM4_KEYBUNDLE decryption rejected)."
                            : "[Kiểm thử] Sai Mã PIN Ký số ANM4 (không mở được phong bì khóa ANMSEAL1)."
            );
        }

        // Locate request item if requestId or deviceCode matches
        int reqIdx = -1;
        StaffModels.LicenseRequestItem targetReq = null;
        for (int i = 0; i < sDemoRequests.size(); i++) {
            StaffModels.LicenseRequestItem r = sDemoRequests.get(i);
            if ((!cleanReqId.isEmpty() && cleanReqId.equalsIgnoreCase(r.requestId))
                    || (!cleanDev.isEmpty() && cleanDev.equalsIgnoreCase(r.deviceCode))) {
                reqIdx = i;
                targetReq = r;
                break;
            }
        }

        String normEnt = targetReq != null ? targetReq.entityCode : LegalInfo.normalizeEntityCode(entityCode);
        String resolvedReqId = targetReq != null ? targetReq.requestId : cleanReqId;
        String resolvedDev = !cleanDev.isEmpty() ? cleanDev : (targetReq != null ? targetReq.deviceCode : "");
        String resolvedOldDev = !cleanOldDev.isEmpty() ? cleanOldDev : (targetReq != null ? targetReq.oldDeviceCode : "");
        String resolvedCust = !cleanCust.isEmpty() ? cleanCust
                : (targetReq != null ? targetReq.customerName : "Đơn vị Phòng khám / Bệnh viện");
        String resolvedTax = !cleanTax.isEmpty() ? cleanTax : (targetReq != null ? targetReq.taxId : "");

        invalidateAllWorkspaceCaches();

        // 1. REJECT_TICKET
        if (StaffModels.MGR_ACTION_REJECT.equals(cleanAction)) {
            if (targetReq == null) {
                return new StaffModels.ManagerSignActionResult(
                        false, false, false, true, cleanAction, cleanReqId, "", "",
                        isEn ? "Request not found to reject." : "Không tìm thấy hồ sơ cần từ chối."
                );
            }
            sDemoRequests.set(reqIdx, new StaffModels.LicenseRequestItem(
                    targetReq.requestId,
                    targetReq.entityCode,
                    targetReq.deviceCode,
                    targetReq.winId,
                    targetReq.mbId,
                    targetReq.pcName,
                    targetReq.customerName,
                    targetReq.taxId,
                    targetReq.customerEmail,
                    targetReq.customerPhone,
                    targetReq.requestedTier,
                    targetReq.currentTier,
                    targetReq.requestType,
                    StaffModels.STATUS_REJECTED,
                    targetReq.quotedAmountVnd,
                    targetReq.contractOverrideVnd,
                    targetReq.batchCode,
                    targetReq.oldDeviceCode,
                    targetReq.expiryPolicy,
                    targetReq.createdAt,
                    nowLocalIsoTimestamp(),
                    targetReq.internalNote + " [Quản lý từ chối: " + cleanNote + "]",
                    targetReq.escalationNote,
                    targetReq.escalatedBy,
                    ""
            ));
            return new StaffModels.ManagerSignActionResult(
                    true, false, false, true, cleanAction, resolvedReqId, "", "",
                    isEn ? ("[Test Mode] Rejected ticket " + resolvedReqId + ".")
                            : ("[Kiểm thử] Đã từ chối / trả hồ sơ " + resolvedReqId + " kèm ghi chú của Quản lý.")
            );
        }

        // 2. REVOKE_KEY
        if (StaffModels.MGR_ACTION_REVOKE_KEY.equals(cleanAction)) {
            if (targetReq != null) {
                sDemoRequests.set(reqIdx, new StaffModels.LicenseRequestItem(
                        targetReq.requestId,
                        targetReq.entityCode,
                        targetReq.deviceCode,
                        targetReq.winId,
                        targetReq.mbId,
                        targetReq.pcName,
                        targetReq.customerName,
                        targetReq.taxId,
                        targetReq.customerEmail,
                        targetReq.customerPhone,
                        targetReq.requestedTier,
                        targetReq.currentTier,
                        targetReq.requestType,
                        StaffModels.STATUS_REVOKED_REPLACED,
                        targetReq.quotedAmountVnd,
                        targetReq.contractOverrideVnd,
                        targetReq.batchCode,
                        targetReq.oldDeviceCode,
                        targetReq.expiryPolicy,
                        targetReq.createdAt,
                        nowLocalIsoTimestamp(),
                        targetReq.internalNote + " [THU HỒI KEY bởi " + managerActor + ": " + cleanNote + "]",
                        targetReq.escalationNote,
                        targetReq.escalatedBy,
                        ""
                ));
            }
            String revId = "REV-2026-" + String.format(Locale.US, "%03d", 20 + sDemoRevokedKeys.size());
            sDemoRevokedKeys.add(0, new StaffModels.RevokedKeyItem(
                    revId,
                    normEnt,
                    resolvedDev,
                    resolvedCust,
                    cleanTier,
                    nowLocalIsoTimestamp(),
                    managerActor,
                    cleanNote,
                    ""
            ));
            return new StaffModels.ManagerSignActionResult(
                    true, false, false, true, cleanAction,
                    resolvedDev.isEmpty() ? resolvedReqId : resolvedDev,
                    "", resolvedDev,
                    isEn ? ("[Test Mode] Revoked key for " + resolvedDev + " (logged in Revoked_Keys).")
                            : ("[Kiểm thử] Đã ký thu hồi bản quyền thiết bị " + resolvedDev
                            + " và ghi vào sổ Revoked_Keys (" + revId + ").")
            );
        }

        // 3. ISSUE_ANM4 or REPLACE_PC
        if (targetReq == null) {
            return new StaffModels.ManagerSignActionResult(
                    false, false, false, true, cleanAction, cleanReqId, "", "",
                    isEn ? "Open ticket not found for signing." : "Không tìm thấy hồ sơ chờ ký cấp phép."
            );
        }

        boolean isSwap = StaffModels.MGR_ACTION_REPLACE_PC.equals(cleanAction)
                || targetReq.isReplacePcFlow()
                || !resolvedOldDev.isEmpty();

        String rawPayload = "VER=4\nOWNER=" + LegalInfo.AN_COMPANY_NAME_VI
                + "\nENTITY=" + normEnt
                + "\nDEV=" + resolvedDev
                + "\nTIER=" + cleanTier
                + "\nEXP=" + cleanExp
                + "\nCUST=" + resolvedCust
                + "\nISSUED=" + nowUtcIso();
        String b64Body = Base64.encodeToString(rawPayload.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String sigHex = StaffConfig.sha256HexUpper((rawPayload + "|" + transientPin).getBytes(StandardCharsets.UTF_8));
        String simulatedAnm4 = "ANM4." + b64Body + ".DEMO_RSA2048_" + sigHex.substring(0, 24);

        long finalAmount = isSwap ? 0L
                : (contractOverrideVnd >= 0L ? contractOverrideVnd : targetReq.getEffectiveAmountVnd());
        String mergedInternal = StaffModels.upsertContractPriceTag(
                targetReq.internalNote
                        + (cleanNote.isEmpty() ? "" : (" [GĐ duyệt: " + cleanNote + "]")),
                finalAmount
        );

        StaffModels.LicenseRequestItem approvedItem = new StaffModels.LicenseRequestItem(
                targetReq.requestId,
                normEnt,
                resolvedDev,
                targetReq.winId,
                targetReq.mbId,
                targetReq.pcName,
                resolvedCust,
                resolvedTax,
                targetReq.customerEmail,
                targetReq.customerPhone,
                cleanTier,
                targetReq.currentTier,
                isSwap ? StaffModels.REQ_TYPE_REPLACE_PC : targetReq.requestType,
                StaffModels.STATUS_APPROVED,
                targetReq.quotedAmountVnd,
                finalAmount,
                targetReq.batchCode,
                resolvedOldDev,
                cleanExp,
                targetReq.createdAt,
                nowLocalIsoTimestamp(),
                mergedInternal,
                targetReq.escalationNote,
                targetReq.escalatedBy,
                simulatedAnm4
        );
        sDemoRequests.set(reqIdx, approvedItem);

        if (isSwap) {
            if (!resolvedOldDev.isEmpty()) {
                for (int k = 0; k < sDemoRequests.size(); k++) {
                    StaffModels.LicenseRequestItem oldR = sDemoRequests.get(k);
                    if (k != reqIdx && resolvedOldDev.equalsIgnoreCase(oldR.deviceCode)) {
                        sDemoRequests.set(k, new StaffModels.LicenseRequestItem(
                                oldR.requestId, oldR.entityCode, oldR.deviceCode, oldR.winId, oldR.mbId,
                                oldR.pcName, oldR.customerName, oldR.taxId, oldR.customerEmail, oldR.customerPhone,
                                oldR.requestedTier, oldR.currentTier, oldR.requestType,
                                StaffModels.STATUS_REVOKED_REPLACED,
                                oldR.quotedAmountVnd, oldR.contractOverrideVnd, oldR.batchCode, oldR.oldDeviceCode,
                                oldR.expiryPolicy, oldR.createdAt, nowLocalIsoTimestamp(),
                                oldR.internalNote + " [Thu hồi tự động do đổi sang máy mới " + resolvedDev + "]",
                                oldR.escalationNote, oldR.escalatedBy, ""
                        ));
                    }
                }
                sDemoRevokedKeys.add(0, new StaffModels.RevokedKeyItem(
                        "REV-2026-" + String.format(Locale.US, "%03d", 20 + sDemoRevokedKeys.size()),
                        normEnt,
                        resolvedOldDev,
                        resolvedCust,
                        cleanTier,
                        nowLocalIsoTimestamp(),
                        managerActor,
                        cleanNote.isEmpty() ? "Đổi PC hỏng phần cứng bảo hành" : cleanNote,
                        resolvedDev
                ));
            }

            sDemoTaxLedger.add(0, new StaffModels.TaxLedgerKctItem(
                    "KCT-SWAP-" + (90 + sDemoTaxLedger.size()),
                    normEnt,
                    nowLocalIsoTimestamp(),
                    "CAP_DOI_PC_BAO_HANH_0D",
                    resolvedReqId,
                    resolvedDev,
                    resolvedCust,
                    resolvedTax,
                    cleanTier,
                    0L,
                    true,
                    "",
                    "KHONG_XUAT_HD_0D",
                    "[CẤP ĐỔI PC HỎNG PHẦN CỨNG - THAY THẾ MÃ CŨ "
                            + (resolvedOldDev.isEmpty() ? "N/A" : resolvedOldDev) + "] "
                            + (cleanNote.isEmpty() ? "Duyệt ký PIN từ xa bởi " + managerActor : cleanNote)
            ));

            return new StaffModels.ManagerSignActionResult(
                    true, false, false, true, StaffModels.MGR_ACTION_REPLACE_PC,
                    resolvedReqId, simulatedAnm4, resolvedOldDev,
                    isEn ? ("[Test Mode] Revoked old PC " + resolvedOldDev + ", issued new ANM4 for "
                            + resolvedDev + " & logged 0 VND swap in Tax_Ledger_KCT!")
                            : ("[Kiểm thử] Đã thu hồi máy cũ " + resolvedOldDev
                            + ", ký cấp mã ANM4 mới cho " + resolvedDev
                            + " và ghi bút toán bảo hành 0 đ vào sổ Tax_Ledger_KCT!")
            );
        }

        // Update Batch_Contracts seat counter if part of a hospital/chain batch
        if (!targetReq.batchCode.isEmpty()) {
            for (int b = 0; b < sDemoBatches.size(); b++) {
                StaffModels.BatchContractItem bc = sDemoBatches.get(b);
                if (targetReq.batchCode.equalsIgnoreCase(bc.batchCode)) {
                    String mergedCsv = bc.activatedDevicesCsv.isEmpty()
                            ? resolvedDev
                            : (bc.activatedDevicesCsv.contains(resolvedDev)
                            ? bc.activatedDevicesCsv : (bc.activatedDevicesCsv + ", " + resolvedDev));
                    sDemoBatches.set(b, new StaffModels.BatchContractItem(
                            bc.batchCode,
                            bc.contractNo,
                            bc.entityCode,
                            bc.customerName,
                            bc.taxId,
                            bc.tier,
                            bc.expiryPolicy,
                            bc.totalSeats,
                            Math.min(bc.totalSeats, bc.activatedSeats + 1),
                            Math.max(0, bc.pendingPinSeats - 1),
                            bc.validUntil,
                            bc.status,
                            mergedCsv,
                            bc.note
                    ));
                    break;
                }
            }
        }

        // Record KCT Tax Ledger & 50-Col E-Invoice Draft if not already created for this requestId
        boolean ledgerExists = false;
        for (StaffModels.TaxLedgerKctItem tl : sDemoTaxLedger) {
            if (resolvedReqId.equalsIgnoreCase(tl.requestId)) {
                ledgerExists = true;
                break;
            }
        }
        if (!ledgerExists) {
            boolean isNt = LegalInfo.ENTITY_CODE_NAM_THANH.equals(normEnt);
            String draftId = finalAmount > 0L
                    ? ((isNt ? "EINV-NT-2612-0" : "EINV-AN-2612-0") + (sDemoEinvoiceDrafts.size() + 2))
                    : "";
            if (finalAmount > 0L) {
                sDemoEinvoiceDrafts.add(0, new StaffModels.EinvoiceDraftItem(
                        draftId,
                        normEnt,
                        nowLocalIsoTimestamp(),
                        StaffModels.EINV_READY_EXCEL,
                        resolvedReqId,
                        "1",
                        isNt ? "C26TNT" : "C26TAN",
                        "",
                        resolvedCust.toUpperCase(Locale.getDefault()),
                        resolvedTax,
                        "",
                        targetReq.customerEmail,
                        "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — "
                                + StaffModels.getTierDisplayName(cleanTier, false)
                                + " — Mã thiết bị: " + resolvedDev,
                        1,
                        finalAmount,
                        finalAmount,
                        "Sinh tự động khi Quản lý ký PIN cấp phép từ xa (" + resolvedReqId + ") — Thuế suất KCT."
                ));
            }
            String cat = StaffModels.REQ_TYPE_UPGRADE.equals(targetReq.requestType) ? "NANG_CAP_GOI_KCT"
                    : (StaffModels.REQ_TYPE_RENEW.equals(targetReq.requestType) ? "GIA_HAN_KCT" : "CAP_MOI_KCT");
            sDemoTaxLedger.add(0, new StaffModels.TaxLedgerKctItem(
                    (isNt ? "KCT-NT-2026-0" : "KCT-2026-0") + (90 + sDemoTaxLedger.size()),
                    normEnt,
                    nowLocalIsoTimestamp(),
                    cat,
                    resolvedReqId,
                    resolvedDev,
                    resolvedCust,
                    resolvedTax,
                    cleanTier,
                    finalAmount,
                    false,
                    draftId,
                    draftId.isEmpty() ? "NO_INVOICE_0D" : StaffModels.EINV_READY_EXCEL,
                    "Ký số PIN ANM4 từ xa bởi " + managerActor
                            + (cleanNote.isEmpty() ? "" : (" (" + cleanNote + ")"))
            ));
        }

        return new StaffModels.ManagerSignActionResult(
                true, false, false, true, StaffModels.MGR_ACTION_ISSUE_ANM4,
                resolvedReqId, simulatedAnm4, "",
                isEn ? ("[Test Mode] Signed & issued ANM4 license (" + cleanTier + ") for " + resolvedDev + "!")
                        : ("[Kiểm thử] Đã ký số PIN cấp mã ANM4 gói " + cleanTier + " cho thiết bị " + resolvedDev + " thành công!")
        );
    }
}
