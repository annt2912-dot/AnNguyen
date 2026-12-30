package com.annguyen.staff;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/**
 * Tang Van chuyen HTTPS An Nguon, Phien Truot SESS_13A & Hydrate Tuc Thi Kho Tam 30 Ngay
 * (Phan 4.2 - v2.0.0 Dong bo WebScript v9.6):
 * - Hydrate tuc thi tu StaffLocalVaultDbV96 (vong doi 1 thang / 30 ngay) ngay khi Login / Mo khoa PIN
 *   de nguoi dung mo thang vao ban lam viec ma khong phai cho tai du lieu.
 * - Duy tri phien lien tuc khi dang co tuong tac tren giao dien (touchSlidingSessionIfNeededAsync)
 *   va tu dong cap nhat ve truot ANMSESS1.* tu moi phan hoi may chu.
 * - Tich hop tra cuu tuc thi Danh ba MST / DVQHNS luu tam 30 ngay va Hang doi Ngoai tuyen (Offline Outbox).
 * - An kin thong tin May chu, URL, DriveId va loc sach moi thong bao loi qua StaffConfig.
 */
public final class RelayApiClient {

    static final int CONNECT_TIMEOUT_MS = 15000;
    static final int DEFAULT_READ_TIMEOUT_MS = 28000;
    static final int UPLOAD_READ_TIMEOUT_MS = 75000;
    private static final int MAX_REDIRECT_HOPS = 5;
    private static final long SNAPSHOT_SOFT_CACHE_TTL_MS = 90L * 1000L;

    public static final String INTERNAL_DEMO_ACCESS_KEY = "AnNguyen@2026";

    private static volatile Context sAppCtx = null;
    private static final ExecutorService sSlidingTouchExecutor = Executors.newSingleThreadExecutor();

    // Bo nho dem RAM ket hop tu dong nap tu StaffLocalVaultDbV96 (vong doi 30 ngay / 1 thang)
    private static final Map<String, StaffModels.CsTechWorkspaceSnapshot> sWorkspaceCache =
            new HashMap<String, StaffModels.CsTechWorkspaceSnapshot>();
    private static final Map<String, StaffModels.AccountingWorkspaceSnapshot> sAccountingCache =
            new HashMap<String, StaffModels.AccountingWorkspaceSnapshot>();
    private static StaffModels.DualEntityExecutiveSnapshot sDualExecCache = null;
    private static final Map<String, JSONObject> sExtraV96ScopeCache = new HashMap<String, JSONObject>();

    private RelayApiClient() {}

    public static final class LoginResult {
        public final boolean ok;
        public final boolean revoked;
        public final boolean offlineDemo;
        public final String errorCode;
        public final String message;
        public final SecureSessionStore.StaffSession session;

        public LoginResult(boolean ok, boolean revoked, boolean offlineDemo,
                           String errorCode, String message, SecureSessionStore.StaffSession session) {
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

        public HeartbeatResult(boolean ok, boolean revoked, boolean networkError,
                               int latestOtaVersionCode, String latestOtaSemVer, String message) {
            this.ok = ok;
            this.revoked = revoked;
            this.networkError = networkError;
            this.latestOtaVersionCode = latestOtaVersionCode;
            this.latestOtaSemVer = latestOtaSemVer == null ? "" : latestOtaSemVer;
            this.message = message == null ? "" : message;
        }
    }

    // =========================================================================
    // 1. Core Transport, Redirect Handler & Stealth Scrubber
    // =========================================================================

    static void rememberAppCtx(Context ctx) {
        if (ctx != null && sAppCtx == null) {
            sAppCtx = ctx.getApplicationContext();
        }
    }

    static String nowUtcIso() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    static String nowLocalHm() {
        return new SimpleDateFormat("HH:mm dd/MM", Locale.US).format(new Date());
    }

    private static String readStreamUtf8(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() > 36 * 1024 * 1024) {
                throw new IOException("Response payload exceeded 36 MB safety limit.");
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
        rememberAppCtx(ctx);
        String targetUrl = StaffConfig.getActiveRelayUrl(ctx);
        if (!targetUrl.startsWith("https://")) {
            throw new IOException("Blocked non-HTTPS transport.");
        }

        byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        String currentUrl = targetUrl;
        String method = "POST";

        for (int hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
            URL url = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Blocked non-HTTPS redirect.");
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
                    || status == 307 || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("Interrupted secure redirect.");
                }
                currentUrl = new URL(url, location.trim()).toString();
                method = "GET";
                continue;
            }

            InputStream stream = (status >= 200 && status < 400) ? conn.getInputStream() : conn.getErrorStream();
            String rawResp;
            try {
                rawResp = readStreamUtf8(stream);
            } finally {
                if (stream != null) {
                    try { stream.close(); } catch (IOException ignored) {}
                }
                conn.disconnect();
            }

            String trimmed = rawResp.trim();
            if (trimmed.isEmpty()) {
                throw new IOException("Empty system response (HTTP " + status + ").");
            }
            JSONObject parsed = new JSONObject(trimmed);
            captureRenewedSlidingTokenIfPresent(ctx, parsed);
            return parsed;
        }
        throw new IOException("Exceeded maximum secure redirect hops.");
    }

    private static void captureRenewedSlidingTokenIfPresent(Context ctx, JSONObject resp) {
        if (ctx == null || resp == null) return;
        String renewed = resp.optString("renewedPortalToken", "").trim();
        JSONObject actor = resp.optJSONObject("actor");
        String v96Role = actor != null ? actor.optString("v96Role", "") : "";
        String fullName = actor != null ? actor.optString("fullName", "") : "";
        String allowed = actor != null ? actor.optString("allowedEntities", "") : "";

        if (!renewed.isEmpty() || !v96Role.isEmpty()) {
            SecureSessionStore.updateRenewedPortalContext(ctx, renewed, v96Role, fullName, allowed);
            SecureSessionStore.markServerSlidingSessionTouchedNow();
        }
        if (resp.optBoolean("wipeLocalVault", false) || isRevokedResponse(resp)) {
            SecureSessionStore.StaffSession s = SecureSessionStore.loadSession(ctx);
            if (s != null) {
                try {
                    StaffLocalVaultDbV96.getInstance(ctx).wipeAccountVault(ctx, s.account);
                } catch (RuntimeException ignored) {}
            }
        }
    }

    static boolean isUnknownActionOnServer(String code, String errText) {
        String c = code == null ? "" : code.trim().toUpperCase(Locale.US);
        String e = errText == null ? "" : errText.trim().toLowerCase(Locale.US);
        return "UNSUPPORTED_ACTION".equals(c)
                || "UNKNOWN_ACTION".equals(c)
                || "UNKNOWN_APK96_ACTION".equals(c)
                || e.contains("unknown action")
                || e.contains("unsupported")
                || e.contains("missing windows id");
    }

    static boolean isRevokedResponse(JSONObject resp) {
        if (resp == null) return false;
        String code = resp.optString("code", resp.optString("errorCode", "")).trim();
        return resp.optBoolean("revoked", false)
                || "SESSION_REVOKED".equalsIgnoreCase(code)
                || "ACCOUNT_LOCKED".equalsIgnoreCase(code)
                || "ACCOUNT_DISABLED".equalsIgnoreCase(code)
                || "STAFF_OFFBOARDED".equalsIgnoreCase(code);
    }

    static void attachSessionContext(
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
            req.put("v96Role", session.v96Role);
            if (!session.offlineDemoMode) {
                req.put("sessionToken", session.sessionToken);
                if (!session.portalSessionToken.isEmpty()) {
                    req.put("portalSessionToken", session.portalSessionToken);
                }
            }
        }
    }

    // =========================================================================
    // 2. Duy Tri Phien Lien Tuc Khi Dang Tuong Tac (SESS_13A Sliding Touch)
    // =========================================================================

    public static void touchSlidingSessionIfNeededAsync(final Context ctx) {
        if (ctx == null) return;
        rememberAppCtx(ctx);
        if (!SecureSessionStore.recordUserTouchAndCheckServerSlideDue()) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        sSlidingTouchExecutor.execute(new Runnable() {
            @Override
            public void run() {
                SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(appCtx);
                if (sess == null || sess.offlineDemoMode) return;
                try {
                    JSONObject req = new JSONObject();
                    req.put("action", "apk96_touch_sliding_session");
                    attachSessionContext(appCtx, req, sess, sess.activeEntity);
                    postJsonToRelay(appCtx, req);
                } catch (IOException | JSONException ignored) {}
            }
        });
    }

    // =========================================================================
    // 3. Dang Nhap & Kiem Tra Nhip Tim (Tu Dong Hydrate Kho Tam 30 Ngay)
    // =========================================================================

    public static LoginResult loginStaff(
            Context ctx,
            String accountInput,
            String secretInput,
            String selectedRole,
            String selectedEntity,
            boolean allowInternalTestFallback,
            boolean isEn) {
        rememberAppCtx(ctx);
        String account = accountInput == null ? "" : accountInput.trim();
        String secret = secretInput == null ? "" : secretInput.trim();
        String normRole = StaffConfig.normalizeRole(selectedRole);
        String normEntity = LegalInfo.normalizeEntityCode(selectedEntity);

        if (account.isEmpty() || secret.isEmpty()) {
            return new LoginResult(false, false, false, "EMPTY_CREDENTIALS",
                    isEn ? "Please enter your staff email/ID and password."
                            : "Vui lòng nhập đầy đủ Email / Mã nhân sự và Mật khẩu.", null);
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
                String portalToken = resp.optString("portalSessionToken", resp.optString("renewedPortalToken", "")).trim();
                if (!sessionToken.isEmpty() || !portalToken.isEmpty()) {
                    String rawRole = resp.optString("v96Role", resp.optString("role", normRole));
                    String v96Role = StaffConfig.normalizeV96Role(rawRole);
                    String serverRole = StaffConfig.normalizeRole(v96Role);
                    String serverEntity = LegalInfo.normalizeEntityCode(resp.optString("activeEntity", normEntity));
                    String allowedCsv = resp.optString("allowedEntities",
                            LegalInfo.ENTITY_CODE_AN_NGUYEN + "," + LegalInfo.ENTITY_CODE_NAM_THANH);
                    String staffId = resp.optString("staffId", account);
                    String fullName = resp.optString("fullName", deriveDisplayNameFromAccount(account, serverRole, isEn));

                    invalidateAllWorkspaceCaches();
                    SecureSessionStore.StaffSession liveSession = new SecureSessionStore.StaffSession(
                            staffId, account, fullName, serverRole, v96Role,
                            serverEntity, allowedCsv,
                            sessionToken.isEmpty() ? portalToken : sessionToken,
                            portalToken,
                            resp.optString("issuedAt", nowUtcIso()),
                            false
                    );
                    hydrateRamFromLocalVault30d(ctx, liveSession);
                    return new LoginResult(true, false, false, "OK",
                            isEn ? "Signed in successfully." : "Đăng nhập hệ thống An Nguyên thành công.",
                            liveSession);
                }
            }

            if (isRevokedResponse(resp)) {
                return new LoginResult(false, true, false, "SESSION_REVOKED",
                        errText.isEmpty()
                                ? (isEn ? "This account or device has been locked by Administrator."
                                : "Tài khoản hoặc thiết bị này đã bị Quản trị viên khóa truy cập.")
                                : StaffConfig.scrubEndpointAndOtaSecrets(errText, isEn),
                        null);
            }

            if (allowInternalTestFallback && INTERNAL_DEMO_ACCESS_KEY.equals(secret)
                    && isUnknownActionOnServer(code, errText)) {
                return buildControlledInternalTestLogin(ctx, account, normRole, normEntity, deviceId, isEn);
            }

            return new LoginResult(false, false, false, code.isEmpty() ? "AUTH_REJECTED" : code,
                    errText.isEmpty()
                            ? (isEn ? "Invalid credentials." : "Tài khoản hoặc mật khẩu chưa chính xác.")
                            : StaffConfig.scrubEndpointAndOtaSecrets(errText, isEn),
                    null);
        } catch (IOException | JSONException netEx) {
            if (allowInternalTestFallback && INTERNAL_DEMO_ACCESS_KEY.equals(secret)) {
                return buildControlledInternalTestLogin(ctx, account, normRole, normEntity, deviceId, isEn);
            }
            return new LoginResult(false, false, false, "NETWORK_ERROR",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), null);
        }
    }

    private static LoginResult buildControlledInternalTestLogin(
            Context ctx, String account, String selectedRole, String selectedEntity, String deviceId, boolean isEn) {
        String lowerAcc = account.toLowerCase(Locale.US);
        String v96Role = StaffConfig.normalizeV96Role(selectedRole);
        if (lowerAcc.startsWith("quanly") || lowerAcc.startsWith("admin") || lowerAcc.startsWith("giamdoc")) {
            v96Role = StaffConfig.V96_ROLE_ROOT_ADMIN;
        } else if (lowerAcc.startsWith("ketoan") || lowerAcc.startsWith("acc")) {
            v96Role = StaffConfig.V96_ROLE_ACCOUNTANT;
        } else if (lowerAcc.startsWith("kho") || lowerAcc.startsWith("wms")) {
            v96Role = StaffConfig.V96_ROLE_WAREHOUSE;
        }
        String compatRole = StaffConfig.normalizeRole(v96Role);
        String demoToken = "DEMO-" + StaffConfig.sha256HexUpper(
                (account + "|" + deviceId + "|" + nowUtcIso()).getBytes(StandardCharsets.UTF_8)).substring(0, 24);
        SecureSessionStore.StaffSession demoSess = new SecureSessionStore.StaffSession(
                "NV-" + v96Role.substring(0, Math.min(4, v96Role.length())),
                account, deriveDisplayNameFromAccount(account, compatRole, isEn),
                compatRole, v96Role, selectedEntity,
                LegalInfo.ENTITY_CODE_AN_NGUYEN + "," + LegalInfo.ENTITY_CODE_NAM_THANH,
                demoToken, "", nowUtcIso(), true
        );
        hydrateRamFromLocalVault30d(ctx, demoSess);
        return new LoginResult(true, false, true, "OK_INTERNAL_DEMO",
                isEn ? "Signed in (Internal Test Mode)." : "Đã mở chế độ kiểm thử nội bộ.", demoSess);
    }

    private static String deriveDisplayNameFromAccount(String account, String role, boolean isEn) {
        String lower = account.toLowerCase(Locale.US);
        if (lower.startsWith("quanly") || StaffConfig.ROLE_MANAGER_ADMIN.equals(role)) {
            return isEn ? "An Nguyen Management" : "Ban Quản lý — An Nguyên";
        }
        if (lower.startsWith("ketoan") || StaffConfig.ROLE_ACCOUNTANT.equals(role)) {
            return isEn ? "Accounting Department" : "Phòng Kế toán — An Nguyên";
        }
        int at = account.indexOf('@');
        return at > 0 ? account.substring(0, at) : account;
    }

    public static HeartbeatResult checkSessionHeartbeat(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean isEn) {
        rememberAppCtx(ctx);
        if (session == null) {
            return new HeartbeatResult(false, true, false, 0, "",
                    isEn ? "No active session." : "Không có phiên đăng nhập.");
        }
        hydrateRamFromLocalVault30d(ctx, session);
        if (session.offlineDemoMode) {
            return new HeartbeatResult(true, false, false, StaffConfig.APP_VERSION_CODE, StaffConfig.APP_SEMVER,
                    isEn ? "Local test session active." : "Phiên kiểm thử cục bộ đang hoạt động.");
        }
        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_mobile_heartbeat");
            attachSessionContext(ctx, req, session, session.activeEntity);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                String msg = resp.optString("message", resp.optString("error", ""));
                return new HeartbeatResult(false, true, false, 0, "",
                        msg.isEmpty()
                                ? (isEn ? "Your mobile session was revoked by Administrator."
                                : "Phiên làm việc trên thiết bị này đã bị Quản trị viên thu hồi.")
                                : StaffConfig.scrubEndpointAndOtaSecrets(msg, isEn));
            }
            invokeOutboxFlushReflectiveQuietly(ctx, session, isEn);
            int latestCode = resp.optInt("latestApkVersionCode", StaffConfig.APP_VERSION_CODE);
            String latestVer = resp.optString("latestApkSemVer", StaffConfig.APP_SEMVER);
            return new HeartbeatResult(true, false, false, latestCode, latestVer,
                    isEn ? "Session verified." : "Phiên làm việc hợp lệ.");
        } catch (IOException | JSONException e) {
            return new HeartbeatResult(false, false, true, 0, "",
                    StaffConfig.scrubEndpointAndOtaSecrets(e.getMessage(), isEn));
        }
    }

    private static void invokeOutboxFlushReflectiveQuietly(Context ctx, SecureSessionStore.StaffSession session, boolean isEn) {
        try {
            Class<?> engCls = Class.forName("com.annguyen.staff.V96SyncAndUploadEngine");
            Method m = engCls.getMethod("flushOfflineOutboxQuietly",
                    Context.class, SecureSessionStore.StaffSession.class, boolean.class);
            m.invoke(null, ctx, session, isEn);
        } catch (Throwable ignored) {}
    }

    // =========================================================================
    // 4. Kho Dem RAM + Hydrate Tuc Thi Tu DB Tam SQLite 30 Ngay (1 Thang)
    // =========================================================================

    public static synchronized void invalidateCsTechCache() {
        sWorkspaceCache.clear();
        sDualExecCache = null;
    }

    public static synchronized void invalidateAllWorkspaceCaches() {
        sWorkspaceCache.clear();
        sAccountingCache.clear();
        sDualExecCache = null;
        sExtraV96ScopeCache.clear();
    }

    public static synchronized void hydrateRamFromLocalVault30d(Context ctx, SecureSessionStore.StaffSession session) {
        rememberAppCtx(ctx);
        if (sAppCtx == null || session == null || session.account.isEmpty()) return;
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(sAppCtx);

        if (sDualExecCache == null) {
            StaffLocalVaultDbV96.SnapshotRecord rec = vault.loadSnapshot30d(
                    session.account, StaffLocalVaultDbV96.SCOPE_EXEC_DUAL);
            if (rec != null && rec.payloadJson != null) {
                sDualExecCache = parseDualExecSnapshotJson(rec.payloadJson, rec.updatedHm, rec.updatedEpochMs);
            }
        }

        for (String ent : new String[]{LegalInfo.ENTITY_CODE_AN_NGUYEN, LegalInfo.ENTITY_CODE_NAM_THANH}) {
            if (!sWorkspaceCache.containsKey(ent)) {
                StaffLocalVaultDbV96.SnapshotRecord csRec = vault.loadSnapshot30d(
                        session.account, StaffLocalVaultDbV96.scopeCsTech(ent));
                if (csRec != null && csRec.payloadJson != null) {
                    sWorkspaceCache.put(ent, parseCsTechSnapshotJson(
                            csRec.payloadJson, ent, csRec.updatedHm, csRec.updatedEpochMs));
                }
            }
            if (!sAccountingCache.containsKey(ent)) {
                StaffLocalVaultDbV96.SnapshotRecord accRec = vault.loadSnapshot30d(
                        session.account, StaffLocalVaultDbV96.scopeAccounting(ent));
                if (accRec != null && accRec.payloadJson != null) {
                    sAccountingCache.put(ent, parseAccountingSnapshotJson(
                            accRec.payloadJson, ent, accRec.updatedHm, accRec.updatedEpochMs));
                }
            }
            for (String extra : new String[]{
                    StaffLocalVaultDbV96.scopeXmlBctcEgp(ent),
                    StaffLocalVaultDbV96.scopeAmisBrief(ent)}) {
                if (!sExtraV96ScopeCache.containsKey(extra)) {
                    StaffLocalVaultDbV96.SnapshotRecord eRec = vault.loadSnapshot30d(session.account, extra);
                    if (eRec != null && eRec.payloadJson != null) sExtraV96ScopeCache.put(extra, eRec.payloadJson);
                }
            }
        }

        for (String globalScope : new String[]{
                StaffLocalVaultDbV96.SCOPE_WMS_CATALOG_STOCK,
                StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS}) {
            if (!sExtraV96ScopeCache.containsKey(globalScope)) {
                StaffLocalVaultDbV96.SnapshotRecord gRec = vault.loadSnapshot30d(session.account, globalScope);
                if (gRec != null && gRec.payloadJson != null) sExtraV96ScopeCache.put(globalScope, gRec.payloadJson);
            }
        }
    }

    private static synchronized void autoHydrateIfCold() {
        if (sAppCtx != null && sDualExecCache == null && sWorkspaceCache.isEmpty() && sAccountingCache.isEmpty()) {
            SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(sAppCtx);
            if (sess != null) hydrateRamFromLocalVault30d(sAppCtx, sess);
        }
    }

    public static synchronized StaffModels.DualEntityExecutiveSnapshot getCachedDualEntitySnapshot() {
        autoHydrateIfCold();
        return sDualExecCache;
    }

    static synchronized void putCachedDualEntitySnapshot(StaffModels.DualEntityExecutiveSnapshot snap) {
        if (snap != null && snap.ok) sDualExecCache = snap;
    }

    public static synchronized StaffModels.AccountingWorkspaceSnapshot getCachedAccountingSnapshot(String entityCode) {
        autoHydrateIfCold();
        return sAccountingCache.get(LegalInfo.normalizeEntityCode(entityCode));
    }

    static synchronized void putCachedAccountingSnapshot(StaffModels.AccountingWorkspaceSnapshot snap) {
        if (snap != null && snap.ok) sAccountingCache.put(snap.entityCode, snap);
    }

    public static synchronized StaffModels.CsTechWorkspaceSnapshot getCachedCsTechSnapshot(String entityCode) {
        autoHydrateIfCold();
        return sWorkspaceCache.get(LegalInfo.normalizeEntityCode(entityCode));
    }

    static synchronized void putCachedCsTechSnapshot(StaffModels.CsTechWorkspaceSnapshot snap) {
        if (snap != null && snap.ok) sWorkspaceCache.put(snap.entityCode, snap);
    }

    public static synchronized JSONObject getCachedExtraV96ScopeJson(Context ctx, String rawAccount, String scopeKey) {
        rememberAppCtx(ctx);
        String clean = scopeKey == null ? "" : scopeKey.trim().toUpperCase(Locale.US);
        if (sExtraV96ScopeCache.containsKey(clean)) return sExtraV96ScopeCache.get(clean);
        if (sAppCtx != null && rawAccount != null && !rawAccount.isEmpty()) {
            StaffLocalVaultDbV96.SnapshotRecord rec =
                    StaffLocalVaultDbV96.getInstance(sAppCtx).loadSnapshot30d(rawAccount, clean);
            if (rec != null && rec.payloadJson != null) {
                sExtraV96ScopeCache.put(clean, rec.payloadJson);
                return rec.payloadJson;
            }
        }
        return null;
    }

    static synchronized void putCachedExtraV96ScopeJson(String scopeKey, JSONObject payload) {
        if (scopeKey != null && payload != null) {
            sExtraV96ScopeCache.put(scopeKey.trim().toUpperCase(Locale.US), payload);
        }
    }

    static StaffModels.DualEntityExecutiveSnapshot parseDualExecSnapshotJson(JSONObject resp, String hm, long epochMs) {
        StaffModels.EntityFinancialSummary an = StaffModels.EntityFinancialSummary.fromJson(
                resp.optJSONObject("anNguyen"), LegalInfo.ENTITY_CODE_AN_NGUYEN);
        StaffModels.EntityFinancialSummary nt = StaffModels.EntityFinancialSummary.fromJson(
                resp.optJSONObject("namThanh"), LegalInfo.ENTITY_CODE_NAM_THANH);
        return new StaffModels.DualEntityExecutiveSnapshot(
                true, false, false,
                (hm == null || hm.isEmpty()) ? nowLocalHm() : hm,
                epochMs > 0L ? epochMs : System.currentTimeMillis(),
                "OK", an, nt
        );
    }

    static StaffModels.CsTechWorkspaceSnapshot parseCsTechSnapshotJson(
            JSONObject resp, String entityCode, String hm, long epochMs) {
        return new StaffModels.CsTechWorkspaceSnapshot(
                true, false, false, entityCode,
                (hm == null || hm.isEmpty()) ? nowLocalHm() : hm,
                epochMs > 0L ? epochMs : System.currentTimeMillis(),
                "OK",
                StaffModels.parseLicenseRequestsArray(resp.optJSONArray("requestsQueue")),
                StaffModels.parseTrialRegistryArray(resp.optJSONArray("trialRegistry")),
                StaffModels.parseBatchContractsArray(resp.optJSONArray("batchContracts")),
                StaffModels.parseEquipmentWarrantiesArray(resp.optJSONArray("equipmentWarranties"))
        );
    }

    static StaffModels.AccountingWorkspaceSnapshot parseAccountingSnapshotJson(
            JSONObject resp, String entityCode, String hm, long epochMs) {
        return new StaffModels.AccountingWorkspaceSnapshot(
                true, false, false, entityCode,
                (hm == null || hm.isEmpty()) ? nowLocalHm() : hm,
                epochMs > 0L ? epochMs : System.currentTimeMillis(),
                "OK",
                StaffModels.parseBankTransactionsArray(resp.optJSONArray("bankTransactions")),
                StaffModels.parseTaxLedgerKctArray(resp.optJSONArray("taxLedgerKct")),
                StaffModels.parseEinvoiceDraftsArray(resp.optJSONArray("einvoiceDrafts")),
                StaffModels.parseContractReceivablesArray(resp.optJSONArray("contractReceivables")),
                StaffModels.parseRevokedKeysArray(resp.optJSONArray("revokedKeys"))
        );
    }

    static void harvestTaxProfilesInto30dVaultQuietly(Context ctx, JSONObject payload) {
        if (ctx == null || payload == null) return;
        try {
            StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(ctx);
            JSONArray reqs = payload.optJSONArray("requestsQueue");
            if (reqs != null) {
                for (int i = 0; i < reqs.length(); i++) {
                    JSONObject r = reqs.optJSONObject(i);
                    if (r == null) continue;
                    String tax = r.optString("taxId", "").trim();
                    String comp = r.optString("companyName", r.optString("customerName", "")).trim();
                    String addr = r.optString("companyAddress", r.optString("address", "")).trim();
                    if (tax.length() >= 7 && !comp.isEmpty()) vault.cacheRawTaxEntry30d("", tax, comp, addr, "", "ACTIVE");
                }
            }
            JSONArray drafts = payload.optJSONArray("einvoiceDrafts");
            if (drafts != null) {
                for (int i = 0; i < drafts.length(); i++) {
                    JSONObject d = drafts.optJSONObject(i);
                    if (d == null) continue;
                    String tax = d.optString("buyerTaxId", "").trim();
                    String comp = d.optString("buyerUnitName", "").trim();
                    String addr = d.optString("buyerAddress", "").trim();
                    if (tax.length() >= 7 && !comp.isEmpty()) vault.cacheRawTaxEntry30d("", tax, comp, addr, "", "ACTIVE");
                }
            }
        } catch (RuntimeException ignored) {}
    }

    // =========================================================================
    // 5. Ba Phan Khu Co Ban & Cac Nghiep Vu Chuan (Tuong Thich Nguoc)
    // =========================================================================

    public static StaffModels.CsTechWorkspaceSnapshot fetchCsTechWorkspace(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String entityOverride,
            boolean forceRefresh,
            boolean isEn) {
        rememberAppCtx(ctx);
        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride)
                : (session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);

        hydrateRamFromLocalVault30d(ctx, session);
        StaffModels.CsTechWorkspaceSnapshot cached = getCachedCsTechSnapshot(targetEntity);
        if (!forceRefresh && cached != null) {
            if (session != null && session.offlineDemoMode) return cached;
            if ((System.currentTimeMillis() - cached.fetchedEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) return cached;
        }
        if (session != null && session.offlineDemoMode) {
            return cached != null ? cached : new StaffModels.CsTechWorkspaceSnapshot(
                    true, false, true, targetEntity, nowLocalHm(), System.currentTimeMillis(), "OK",
                    Collections.<StaffModels.LicenseRequestItem>emptyList(),
                    Collections.<StaffModels.TrialRegistryItem>emptyList(),
                    Collections.<StaffModels.BatchContractItem>emptyList(),
                    Collections.<StaffModels.EquipmentWarrantyItem>emptyList());
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_cstech_snapshot");
            attachSessionContext(ctx, req, session, targetEntity);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.CsTechWorkspaceSnapshot(
                        false, true, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn),
                        Collections.<StaffModels.LicenseRequestItem>emptyList(),
                        Collections.<StaffModels.TrialRegistryItem>emptyList(),
                        Collections.<StaffModels.BatchContractItem>emptyList(),
                        Collections.<StaffModels.EquipmentWarrantyItem>emptyList());
            }
            if (!resp.optBoolean("ok", false)) {
                if (cached != null) return cached;
                return new StaffModels.CsTechWorkspaceSnapshot(
                        false, false, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("error", resp.optString("message", "")), isEn),
                        Collections.<StaffModels.LicenseRequestItem>emptyList(),
                        Collections.<StaffModels.TrialRegistryItem>emptyList(),
                        Collections.<StaffModels.BatchContractItem>emptyList(),
                        Collections.<StaffModels.EquipmentWarrantyItem>emptyList());
            }

            String hm = nowLocalHm();
            StaffModels.CsTechWorkspaceSnapshot liveSnap = parseCsTechSnapshotJson(
                    resp, targetEntity, hm, System.currentTimeMillis());
            putCachedCsTechSnapshot(liveSnap);
            if (ctx != null && session != null) {
                StaffLocalVaultDbV96.getInstance(ctx).saveSnapshot30d(
                        session.account, StaffLocalVaultDbV96.scopeCsTech(targetEntity), "", resp, hm);
                harvestTaxProfilesInto30dVaultQuietly(ctx, resp);
            }
            return liveSnap;
        } catch (IOException | JSONException netEx) {
            if (cached != null) return cached;
            return new StaffModels.CsTechWorkspaceSnapshot(
                    false, false, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn),
                    Collections.<StaffModels.LicenseRequestItem>emptyList(),
                    Collections.<StaffModels.TrialRegistryItem>emptyList(),
                    Collections.<StaffModels.BatchContractItem>emptyList(),
                    Collections.<StaffModels.EquipmentWarrantyItem>emptyList());
        }
    }

    public static StaffModels.DualEntityExecutiveSnapshot fetchDualEntityExecutiveSnapshot(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean forceRefresh,
            boolean isEn) {
        rememberAppCtx(ctx);
        hydrateRamFromLocalVault30d(ctx, session);
        StaffModels.DualEntityExecutiveSnapshot cached = getCachedDualEntitySnapshot();
        if (!forceRefresh && cached != null) {
            if (session != null && session.offlineDemoMode) return cached;
            if ((System.currentTimeMillis() - cached.fetchedAtEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) return cached;
        }
        if (session != null && session.offlineDemoMode) {
            return cached != null ? cached : new StaffModels.DualEntityExecutiveSnapshot(
                    true, false, true, nowLocalHm(), System.currentTimeMillis(), "OK", null, null);
        }

        try {
            String ent = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
            JSONObject req = new JSONObject();
            req.put("action", "staff_executive_dual_snapshot");
            attachSessionContext(ctx, req, session, ent);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.DualEntityExecutiveSnapshot(
                        false, true, false, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), null, null);
            }
            if (!resp.optBoolean("ok", false)) {
                if (cached != null) return cached;
                return new StaffModels.DualEntityExecutiveSnapshot(
                        false, false, false, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("error", resp.optString("message", "")), isEn),
                        null, null);
            }

            String hm = nowLocalHm();
            StaffModels.DualEntityExecutiveSnapshot live = parseDualExecSnapshotJson(resp, hm, System.currentTimeMillis());
            putCachedDualEntitySnapshot(live);
            if (ctx != null && session != null) {
                StaffLocalVaultDbV96.getInstance(ctx).saveSnapshot30d(
                        session.account, StaffLocalVaultDbV96.SCOPE_EXEC_DUAL, "", resp, hm);
            }
            return live;
        } catch (IOException | JSONException netEx) {
            if (cached != null) return cached;
            return new StaffModels.DualEntityExecutiveSnapshot(
                    false, false, false, nowLocalHm(), System.currentTimeMillis(),
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), null, null);
        }
    }

    public static StaffModels.AccountingWorkspaceSnapshot fetchAccountingWorkspace(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String entityOverride,
            boolean forceRefresh,
            boolean isEn) {
        rememberAppCtx(ctx);
        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride)
                : (session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);

        hydrateRamFromLocalVault30d(ctx, session);
        StaffModels.AccountingWorkspaceSnapshot cached = getCachedAccountingSnapshot(targetEntity);
        if (!forceRefresh && cached != null) {
            if (session != null && session.offlineDemoMode) return cached;
            if ((System.currentTimeMillis() - cached.fetchedAtEpochMs) < SNAPSHOT_SOFT_CACHE_TTL_MS) return cached;
        }
        if (session != null && session.offlineDemoMode) {
            return cached != null ? cached : new StaffModels.AccountingWorkspaceSnapshot(
                    true, false, true, targetEntity, nowLocalHm(), System.currentTimeMillis(), "OK",
                    Collections.<StaffModels.BankTransactionItem>emptyList(),
                    Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                    Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                    Collections.<StaffModels.ContractReceivableItem>emptyList(),
                    Collections.<StaffModels.RevokedKeyItem>emptyList());
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_accounting_workspace");
            attachSessionContext(ctx, req, session, targetEntity);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingWorkspaceSnapshot(
                        false, true, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn),
                        Collections.<StaffModels.BankTransactionItem>emptyList(),
                        Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                        Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                        Collections.<StaffModels.ContractReceivableItem>emptyList(),
                        Collections.<StaffModels.RevokedKeyItem>emptyList());
            }
            if (!resp.optBoolean("ok", false)) {
                if (cached != null) return cached;
                return new StaffModels.AccountingWorkspaceSnapshot(
                        false, false, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("error", resp.optString("message", "")), isEn),
                        Collections.<StaffModels.BankTransactionItem>emptyList(),
                        Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                        Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                        Collections.<StaffModels.ContractReceivableItem>emptyList(),
                        Collections.<StaffModels.RevokedKeyItem>emptyList());
            }

            String hm = nowLocalHm();
            StaffModels.AccountingWorkspaceSnapshot live = parseAccountingSnapshotJson(
                    resp, targetEntity, hm, System.currentTimeMillis());
            putCachedAccountingSnapshot(live);
            if (ctx != null && session != null) {
                StaffLocalVaultDbV96.getInstance(ctx).saveSnapshot30d(
                        session.account, StaffLocalVaultDbV96.scopeAccounting(targetEntity), "", resp, hm);
                harvestTaxProfilesInto30dVaultQuietly(ctx, resp);
            }
            return live;
        } catch (IOException | JSONException netEx) {
            if (cached != null) return cached;
            return new StaffModels.AccountingWorkspaceSnapshot(
                    false, false, false, targetEntity, nowLocalHm(), System.currentTimeMillis(),
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn),
                    Collections.<StaffModels.BankTransactionItem>emptyList(),
                    Collections.<StaffModels.TaxLedgerKctItem>emptyList(),
                    Collections.<StaffModels.EinvoiceDraftItem>emptyList(),
                    Collections.<StaffModels.ContractReceivableItem>emptyList(),
                    Collections.<StaffModels.RevokedKeyItem>emptyList());
        }
    }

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
        rememberAppCtx(ctx);
        String cleanReqId = StaffModels.normalizeNfc(existingRequestId);
        String cleanDev = StaffModels.normalizeDeviceCode(deviceCode);
        String cleanCust = StaffModels.normalizeNfc(customerName);
        String cleanNote = StaffModels.normalizeMultilineNfc(staffNote);
        String entityCode = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;

        if (cleanReqId.isEmpty() && (cleanDev.isEmpty() || cleanCust.isEmpty())) {
            return new StaffModels.TicketActionResult(false, false, false, "", "",
                    isEn ? "Please enter Customer/Clinic Name and Device Code (ANM-...)."
                            : "Vui lòng nhập Tên Phòng khám / Khách hàng và Mã thiết bị (ANM-...).", null);
        }
        if (escalateToManager && cleanNote.isEmpty()) {
            return new StaffModels.TicketActionResult(false, false, false, cleanReqId, "",
                    isEn ? "Please enter an escalation note for Manager."
                            : "Vui lòng nhập ghi chú đề xuất trước khi bấm Trình Quản lý.", null);
        }

        JSONObject req = new JSONObject();
        try {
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
                return new StaffModels.TicketActionResult(false, true, false, cleanReqId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), null);
            }
            if (!resp.optBoolean("ok", false)) {
                return new StaffModels.TicketActionResult(false, false, false, cleanReqId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("error", resp.optString("message", "")), isEn), null);
            }

            invalidateCsTechCache();
            StaffModels.LicenseRequestItem updated = StaffModels.LicenseRequestItem.fromJson(resp.optJSONObject("item"));
            String outId = resp.optString("requestId", updated != null ? updated.requestId : cleanReqId);
            String outStatus = resp.optString("status",
                    updated != null ? updated.status
                            : (escalateToManager ? StaffModels.STATUS_ESCALATED_MANAGER : StaffModels.STATUS_PENDING));
            String msg = resp.optString("message",
                    escalateToManager
                            ? (isEn ? "Escalated to Manager." : "Đã trình hồ sơ vào Hộp việc Quản lý.")
                            : (isEn ? "Saved license request." : "Đã lưu phiếu đề nghị cấp phép."));
            return new StaffModels.TicketActionResult(true, false, false, outId, outStatus,
                    StaffConfig.scrubEndpointAndOtaSecrets(msg, isEn), updated);
        } catch (IOException | JSONException netEx) {
            if (ctx != null && session != null && !session.offlineDemoMode) {
                try {
                    String idem = StaffLocalVaultDbV96.getInstance(ctx).enqueueOfflineOutboxAction(
                            session.account, entityCode, "staff_submit_or_escalate_request", req, "");
                    return new StaffModels.TicketActionResult(true, false, false,
                            cleanReqId.isEmpty() ? idem : cleanReqId,
                            StaffModels.STATUS_PENDING,
                            isEn ? "Offline: Request encrypted in Outbox & will auto-send when online."
                                    : "Mất sóng tạm thời: Đã lưu phiếu vào Hàng đợi ngoại tuyến, máy sẽ tự đẩy lên ngay khi có mạng.",
                            null);
                } catch (Exception ignored) {}
            }
            return new StaffModels.TicketActionResult(false, false, false, cleanReqId, "",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), null);
        }
    }

    public static StaffModels.TaxLookupResult lookupCustomerTaxId(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String rawTaxOrDvqhns,
            boolean isEn) {
        rememberAppCtx(ctx);
        StaffModels.TaxFormatCheck check = StaffModels.validateVietnamTaxOrDvqhns(rawTaxOrDvqhns, isEn);
        if (!check.valid) {
            return new StaffModels.TaxLookupResult(false, false, false, check.kind, check.normalizedCode,
                    "", "", "", "INVALID_FORMAT", "LOCAL_MODULO11", check.message);
        }

        if (ctx != null) {
            StaffModels.TaxLookupResult localHit =
                    StaffLocalVaultDbV96.getInstance(ctx).lookupCachedTaxProfile30d(check.normalizedCode, isEn);
            if (localHit != null) return localHit;
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_lookup_tax_id");
            attachSessionContext(ctx, req, session, session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);
            req.put("taxId", check.normalizedCode);
            req.put("codeKind", check.kind);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.TaxLookupResult(false, true, true, check.kind, check.normalizedCode,
                        "", "", "", "SESSION_REVOKED", "SYSTEM",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }
            if (!resp.optBoolean("ok", false)) {
                return new StaffModels.TaxLookupResult(false, false, true, check.kind, check.normalizedCode,
                        "", "", "", "NOT_FOUND", "DIRECTORY",
                        check.message + (isEn ? " (Enter legal name manually if new partner)."
                                : " (Chưa có sẵn trong danh bạ — có thể nhập tay tên đơn vị)."));
            }

            StaffModels.TaxLookupResult liveHit = new StaffModels.TaxLookupResult(
                    true, false, true, check.kind, check.normalizedCode,
                    resp.optString("companyNameUpper", resp.optString("companyName", "")),
                    resp.optString("registeredAddress", resp.optString("address", "")),
                    resp.optString("representative", ""),
                    resp.optString("taxStatus", "ACTIVE"),
                    resp.optString("source", "Customer_Directory"),
                    isEn ? "Tax ID verified & cached for 30 days."
                            : "Đã điền thông tin pháp nhân & lưu đệm 30 ngày."
            );
            if (ctx != null) StaffLocalVaultDbV96.getInstance(ctx).cacheTaxProfile30d(liveHit);
            return liveHit;
        } catch (IOException | JSONException netEx) {
            return new StaffModels.TaxLookupResult(true, false, true, check.kind, check.normalizedCode,
                    "", "", "", "OFFLINE_CHECKSUM_OK", "LOCAL_MODULO11",
                    check.message + (isEn ? " (Offline checksum passed)." : " (Đang ngoại tuyến: cấu trúc mã số hợp lệ)."));
        }
    }

    public static StaffModels.DriveVoucherUploadResult uploadCustomerVoucherToDrive(
            Context ctx,
            SecureSessionStore.StaffSession session,
            StaffModels.DriveVoucherUploadRequest uploadReq,
            boolean isEn) {
        rememberAppCtx(ctx);
        if (uploadReq == null || uploadReq.fileBase64.isEmpty()) {
            return new StaffModels.DriveVoucherUploadResult(false, false, false, "", "", "", 0L,
                    isEn ? "Missing voucher file content." : "Chưa chụp hoặc chọn tệp chứng từ.");
        }

        byte[] rawBytes;
        try {
            rawBytes = StaffConfig.decodeFlexibleBase64(uploadReq.fileBase64.replaceAll("\\s+", ""));
        } catch (IllegalArgumentException b64Err) {
            return new StaffModels.DriveVoucherUploadResult(false, false, false, "", "", "", 0L,
                    isEn ? "Invalid file encoding." : "Dữ liệu tệp không hợp lệ.");
        }

        String previewPath = uploadReq.buildTargetDriveTreePreview();

        // Neu tep > 4.2 MB va lop V96SyncAndUploadEngine (Phan 4.3) da co mat -> chuyen thang sang luong 10MB/4MB
        if (rawBytes.length > 4200 * 1024) {
            try {
                Class<?> engCls = Class.forName("com.annguyen.staff.V96SyncAndUploadEngine");
                Method upM = engCls.getMethod("uploadVoucherViaOneChannelCompat",
                        Context.class, SecureSessionStore.StaffSession.class,
                        StaffModels.DriveVoucherUploadRequest.class, byte[].class, String.class, boolean.class);
                Object out = upM.invoke(null, ctx, session, uploadReq, rawBytes, previewPath, isEn);
                if (out instanceof StaffModels.DriveVoucherUploadResult) {
                    return (StaffModels.DriveVoucherUploadResult) out;
                }
            } catch (Throwable ignored) {}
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
            req.put("rawSizeBytes", rawBytes.length);
            req.put("note", uploadReq.note);
            req.put("fileBase64", uploadReq.fileBase64);

            JSONObject resp = postJsonToRelayWithTimeout(ctx, req, UPLOAD_READ_TIMEOUT_MS);
            if (isRevokedResponse(resp)) {
                return new StaffModels.DriveVoucherUploadResult(false, true, false, "", previewPath, "", 0L,
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }
            if (!resp.optBoolean("ok", false)) {
                return new StaffModels.DriveVoucherUploadResult(false, false, false, "", previewPath, "", 0L,
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("error", resp.optString("message", "")), isEn));
            }

            String fileId = resp.optString("driveFileId", "");
            String folderPath = resp.optString("driveFolderPath", previewPath);
            long savedBytes = resp.optLong("uploadedBytes", rawBytes.length);
            if (ctx != null && session != null && !fileId.isEmpty()) {
                try {
                    ResourceBlobCacheV96.putResource30d(ctx, session.account,
                            ResourceBlobCacheV96.buildDriveResourceKey(fileId),
                            uploadReq.fileName, uploadReq.mimeType, rawBytes, "");
                } catch (Exception ignored) {}
            }
            return new StaffModels.DriveVoucherUploadResult(
                    true, false, false, fileId, folderPath, "", savedBytes,
                    (isEn ? "Saved voucher into folder: " : "Đã lưu chứng từ vào nhánh hồ sơ:\n") + folderPath
            );
        } catch (IOException | JSONException netEx) {
            if (ctx != null && session != null && !session.offlineDemoMode) {
                try {
                    String blobKey = ResourceBlobCacheV96.saveOutboxBinaryBlob(ctx, session.account, rawBytes);
                    JSONObject qReq = new JSONObject();
                    qReq.put("fiscalYear", uploadReq.fiscalYear);
                    qReq.put("customerName", uploadReq.customerName);
                    qReq.put("customerTaxId", uploadReq.customerTaxId);
                    qReq.put("voucherType", uploadReq.voucherType);
                    qReq.put("relatedCode", uploadReq.relatedCode);
                    qReq.put("fileName", uploadReq.fileName);
                    qReq.put("mimeType", uploadReq.mimeType);
                    qReq.put("rawSizeBytes", rawBytes.length);
                    qReq.put("note", uploadReq.note);
                    StaffLocalVaultDbV96.getInstance(ctx).enqueueOfflineOutboxAction(
                            session.account, uploadReq.entityCode, "staff_upload_customer_voucher", qReq, blobKey);
                    return new StaffModels.DriveVoucherUploadResult(
                            true, false, false, "OUTBOX-QUEUED", previewPath, "", rawBytes.length,
                            isEn ? "Offline: Voucher encrypted in Outbox & will auto-upload on reconnect."
                                    : "Mất sóng tạm thời: Đã mã hóa lưu chứng từ vào Hàng đợi ngoại tuyến để tự đẩy lên khi có mạng."
                    );
                } catch (Exception ignored) {}
            }
            return new StaffModels.DriveVoucherUploadResult(false, false, false, "", previewPath, "", 0L,
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }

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
        rememberAppCtx(ctx);
        String cleanTxId = StaffModels.normalizeNfc(txId);
        String cleanReqId = StaffModels.normalizeNfc(targetRequestId);
        String cleanDevCode = (targetDeviceCode == null || targetDeviceCode.trim().isEmpty())
                ? "" : StaffModels.normalizeDeviceCode(targetDeviceCode);
        String cleanNote = StaffModels.normalizeMultilineNfc(accountantNote);

        if (cleanTxId.isEmpty()) {
            return new StaffModels.AccountingActionResult(false, false, false, 0, "", "",
                    isEn ? "Missing Bank Transaction ID." : "Thiếu mã giao dịch ngân hàng.");
        }
        if (!markNonLicenseIgnored && cleanReqId.isEmpty() && cleanDevCode.isEmpty()) {
            return new StaffModels.AccountingActionResult(false, false, false, 0, cleanTxId, "",
                    isEn ? "Select a request or enter Device Code ANM-..."
                            : "Vui lòng chọn hồ sơ chờ kích hoạt hoặc nhập Mã thiết bị ANM-...");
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
            if (customContractPriceVnd >= 0L) req.put("contractOverrideVnd", customContractPriceVnd);
            req.put("accountantNote", cleanNote);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingActionResult(false, true, false, 0, cleanTxId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }
            if (!resp.optBoolean("ok", false)) {
                return new StaffModels.AccountingActionResult(false, false, false, 0, cleanTxId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("error", resp.optString("message", "")), isEn));
            }

            invalidateAllWorkspaceCaches();
            String newSt = resp.optString("matchStatus",
                    markNonLicenseIgnored ? StaffModels.BANK_MATCH_IGNORED : StaffModels.BANK_MATCH_MANUAL);
            String msg = resp.optString("message",
                    isEn ? ("Reconciled transaction " + cleanTxId + ".")
                            : ("Đã khớp lệnh thành công giao dịch " + cleanTxId + "."));
            return new StaffModels.AccountingActionResult(true, false, false, 1, cleanTxId, newSt,
                    StaffConfig.scrubEndpointAndOtaSecrets(msg, isEn));
        } catch (IOException | JSONException netEx) {
            return new StaffModels.AccountingActionResult(false, false, false, 0, cleanTxId, "",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }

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
        rememberAppCtx(ctx);
        String cleanDraftId = StaffModels.normalizeNfc(draftId);
        String cleanBuyerUpper = StaffModels.normalizeNfc(updatedBuyerNameUpper).toUpperCase(Locale.getDefault());
        String cleanBuyerTax = StaffModels.normalizeTaxOrDvqhns(updatedBuyerTaxId);
        String cleanAddr = StaffModels.normalizeNfc(updatedBuyerAddress);
        String cleanEmail = StaffModels.normalizeNfc(updatedBuyerEmail);

        if (!pushAllPendingInEntity && cleanDraftId.isEmpty()) {
            return new StaffModels.AccountingActionResult(false, false, false, 0, "", "",
                    isEn ? "Missing E-Invoice Draft ID." : "Thiếu mã bản nháp hóa đơn KCT.");
        }
        if (!cleanBuyerTax.isEmpty()) {
            StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(cleanBuyerTax, isEn);
            if (!chk.valid) {
                return new StaffModels.AccountingActionResult(false, false, false, 0, cleanDraftId, "", chk.message);
            }
        }

        try {
            String ent = session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
            JSONObject req = new JSONObject();
            req.put("action", "staff_push_einvoice_kct_draft");
            attachSessionContext(ctx, req, session, ent);
            req.put("draftId", cleanDraftId);
            req.put("pushAllPending", pushAllPendingInEntity);
            if (!cleanBuyerUpper.isEmpty()) req.put("buyerUnitName", cleanBuyerUpper);
            if (!cleanBuyerTax.isEmpty()) req.put("buyerTaxId", cleanBuyerTax);
            if (!cleanAddr.isEmpty()) req.put("buyerAddress", cleanAddr);
            if (!cleanEmail.isEmpty()) req.put("buyerEmail", cleanEmail);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.AccountingActionResult(false, true, false, 0, cleanDraftId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }
            if (!resp.optBoolean("ok", false)) {
                return new StaffModels.AccountingActionResult(false, false, false, 0, cleanDraftId, "",
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("error", resp.optString("message", "")), isEn));
            }

            invalidateAllWorkspaceCaches();
            int pushedCnt = Math.max(1, resp.optInt("pushedCount", 1));
            String msg = resp.optString("message",
                    isEn ? ("Pushed " + pushedCnt + " KCT draft(s) successfully.")
                            : ("Đã đẩy " + pushedCnt + " hóa đơn nháp 50 cột KCT lên hệ thống phát hành."));
            return new StaffModels.AccountingActionResult(true, false, false, pushedCnt, cleanDraftId,
                    StaffModels.EINV_WEB_SAVED, StaffConfig.scrubEndpointAndOtaSecrets(msg, isEn));
        } catch (IOException | JSONException netEx) {
            return new StaffModels.AccountingActionResult(false, false, false, 0, cleanDraftId, "",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }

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
        rememberAppCtx(ctx);
        if (session == null || !session.canApproveBgd()) {
            return new StaffModels.ManagerSignActionResult(false, false, false, false, managerAction, requestId, "", "",
                    isEn ? "Only Manager / Director accounts can authorize ANM4 signing."
                            : "Chỉ tài khoản Quản lý / Ban Giám đốc mới có quyền ký duyệt ANM4.");
        }

        String cleanAction = StaffModels.normalizeNfc(managerAction).toUpperCase(Locale.US);
        String cleanReqId = StaffModels.normalizeNfc(requestId);
        String cleanDev = StaffModels.normalizeDeviceCode(deviceCode);
        String cleanOldDev = (oldDeviceCode == null || oldDeviceCode.trim().isEmpty())
                ? "" : StaffModels.normalizeDeviceCode(oldDeviceCode);
        String cleanCust = StaffModels.normalizeNfc(customerName);
        String cleanTax = StaffModels.normalizeTaxOrDvqhns(customerTaxId);
        String cleanTier = StaffModels.normalizeTier(approvedTier);
        String cleanExp = StaffModels.normalizeNfc(expiryPolicy).toUpperCase(Locale.US);
        if (cleanExp.isEmpty()) cleanExp = "PERPETUAL";
        String cleanNote = StaffModels.normalizeMultilineNfc(reasonOrNote);
        String transientPin = signingPin == null ? "" : signingPin.trim();

        boolean requiresPin = !StaffModels.MGR_ACTION_REJECT.equals(cleanAction);
        if (requiresPin && transientPin.length() < 6) {
            return new StaffModels.ManagerSignActionResult(false, false, true, false, cleanAction, cleanReqId, "", "",
                    isEn ? "ANM4 Signing PIN must be at least 6 characters."
                            : "Vui lòng nhập Mã PIN Ký số ANM4 hợp lệ (tối thiểu 6 ký tự).");
        }
        if ((StaffModels.MGR_ACTION_REVOKE_KEY.equals(cleanAction)
                || StaffModels.MGR_ACTION_REJECT.equals(cleanAction)) && cleanNote.isEmpty()) {
            return new StaffModels.ManagerSignActionResult(false, false, false, false, cleanAction, cleanReqId, "", "",
                    isEn ? "Please enter a clear reason for audit trail."
                            : "Vui lòng nhập rõ lý do Thu hồi Key / Từ chối để lưu vết kiểm toán.");
        }
        if (StaffModels.MGR_ACTION_REVOKE_KEY.equals(cleanAction) && cleanDev.isEmpty() && cleanReqId.isEmpty()) {
            return new StaffModels.ManagerSignActionResult(false, false, false, false, cleanAction, "", "", "",
                    isEn ? "Missing Device Code ANM-... to revoke."
                            : "Vui lòng nhập Mã thiết bị ANM-... cần thu hồi bản quyền.");
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "staff_manager_sign_action");
            attachSessionContext(ctx, req, session, session.activeEntity);
            req.put("managerAction", cleanAction);
            req.put("requestId", cleanReqId);
            req.put("deviceCode", cleanDev);
            req.put("oldDeviceCode", cleanOldDev);
            req.put("customerName", cleanCust);
            req.put("customerTaxId", cleanTax);
            req.put("approvedTier", cleanTier);
            req.put("expiryPolicy", cleanExp);
            if (contractOverrideVnd >= 0L) req.put("contractOverrideVnd", contractOverrideVnd);
            req.put("reasonOrNote", cleanNote);
            if (requiresPin) req.put("signingPin", transientPin);

            JSONObject resp = postJsonToRelay(ctx, req);
            if (isRevokedResponse(resp)) {
                return new StaffModels.ManagerSignActionResult(false, true, false, false, cleanAction, cleanReqId, "", "",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();
            if (!resp.optBoolean("ok", false)) {
                boolean isPinErr = "PIN_REJECTED".equalsIgnoreCase(code)
                        || "INVALID_PIN".equalsIgnoreCase(code)
                        || err.toUpperCase(Locale.US).contains("PIN");
                return new StaffModels.ManagerSignActionResult(false, false, isPinErr, false, cleanAction, cleanReqId, "", "",
                        StaffConfig.scrubEndpointAndOtaSecrets(err, isEn));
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
                    issuedToken, revokedDev, StaffConfig.scrubEndpointAndOtaSecrets(msg, isEn));
        } catch (IOException | JSONException netEx) {
            return new StaffModels.ManagerSignActionResult(false, false, false, false, cleanAction, cleanReqId, "", "",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }
}
