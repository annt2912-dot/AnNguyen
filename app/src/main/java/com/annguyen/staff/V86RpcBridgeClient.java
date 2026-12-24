package com.annguyen.staff;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Cau noi JSON-RPC v8.6 Unified Master danh cho ung dung An Nguyen Staff Mobile v1.5.0 (Build 9).
 * - Tai su dung tang truyen tai HTTPS Redirect an toan cua RelayApiClient (khong pha vo API v1.4 cu).
 * - Dong bo phien kep (stf_* + ANMSESS1.* han 01 gio) va du 6 vai tro RBAC tren ERP_3B.
 */
public final class V86RpcBridgeClient {

    private static final int DEFAULT_RPC_TIMEOUT_MS = 30_000;
    private static final int HEAVY_AI_OR_XLSX_TIMEOUT_MS = 75_000;

    private V86RpcBridgeClient() {
    }

    public static final class DualLoginResult {
        public final boolean ok;
        public final boolean revoked;
        public final boolean pendingApproval;
        public final String errorCode;
        public final String message;
        public final SecureSessionStore.StaffSession session;

        public DualLoginResult(
                boolean ok,
                boolean revoked,
                boolean pendingApproval,
                String errorCode,
                String message,
                SecureSessionStore.StaffSession session) {
            this.ok = ok;
            this.revoked = revoked;
            this.pendingApproval = pendingApproval;
            this.errorCode = errorCode == null ? "" : errorCode;
            this.message = message == null ? "" : message;
            this.session = session;
        }
    }

    public static final class RpcOutcome {
        public final boolean ok;
        public final boolean sessionExpired1H;
        public final boolean sessionRevoked;
        public final String errorCode;
        public final String errorMessage;
        public final long serverTimeMs;
        public final long sessionExpiresAtMs;
        public final Object rawResult;
        public final JSONObject dataObj;
        public final JSONArray dataArr;

        public RpcOutcome(
                boolean ok,
                boolean sessionExpired1H,
                boolean sessionRevoked,
                String errorCode,
                String errorMessage,
                long serverTimeMs,
                long sessionExpiresAtMs,
                Object rawResult,
                JSONObject dataObj,
                JSONArray dataArr) {
            this.ok = ok;
            this.sessionExpired1H = sessionExpired1H;
            this.sessionRevoked = sessionRevoked;
            this.errorCode = errorCode == null ? "" : errorCode;
            this.errorMessage = errorMessage == null ? "" : errorMessage;
            this.serverTimeMs = serverTimeMs;
            this.sessionExpiresAtMs = sessionExpiresAtMs;
            this.rawResult = rawResult;
            this.dataObj = dataObj;
            this.dataArr = dataArr;
        }
    }

    public static DualLoginResult loginStaffDualV86(
            Context ctx,
            String emailOrAccount,
            String password,
            String preferredEntityOpt,
            boolean isEn) {
        String cleanAcc = emailOrAccount == null ? "" : emailOrAccount.trim().toLowerCase(Locale.US);
        String cleanPwd = password == null ? "" : password.trim();
        if (cleanAcc.isEmpty() || cleanPwd.isEmpty()) {
            return new DualLoginResult(
                    false, false, false, "EMPTY_INPUT",
                    isEn ? "Please enter your Email and Password."
                            : "Vui lòng nhập đầy đủ Email tài khoản và Mật khẩu.",
                    null
            );
        }

        String entity = StaffConfig.normalizeEntityCode(preferredEntityOpt);
        try {
            JSONObject req = new JSONObject();
            req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
            req.put("action", "staff_login");
            req.put("account", cleanAcc);
            req.put("email", cleanAcc);
            req.put("password", cleanPwd);
            req.put("secret", cleanPwd);
            req.put("activeEntity", entity);
            req.put("companyId", entity);
            req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(ctx));
            req.put("deviceModel", SecureSessionStore.getDeviceModelLabel());
            req.put("osVersion", String.valueOf(Build.VERSION.RELEASE));
            req.put("appSemVer", StaffConfig.APP_SEMVER);
            req.put("appVersion", StaffConfig.APP_SEMVER);
            req.put("versionCode", StaffConfig.APP_VERSION_CODE);

            JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(ctx, req, DEFAULT_RPC_TIMEOUT_MS);
            if (resp == null) {
                return new DualLoginResult(
                        false, false, false, "EMPTY_RESPONSE",
                        isEn ? "Empty response from server." : "Máy chủ không trả về dữ liệu.",
                        null
                );
            }

            if (!resp.optBoolean("ok", false)) {
                String code = resp.optString("errorCode", resp.optString("code", "LOGIN_FAILED"));
                String err = resp.optString("error", resp.optString("message",
                        isEn ? "Sign-in failed." : "Đăng nhập không thành công."));
                boolean isRevoked = resp.optBoolean("revoked", false)
                        || "SESSION_REVOKED".equalsIgnoreCase(code)
                        || "ACCOUNT_LOCKED".equalsIgnoreCase(code);
                boolean isPendingHr = err.contains("PENDING_APPROVAL")
                        || err.contains("chờ Quản trị viên phê duyệt");
                return new DualLoginResult(false, isRevoked, isPendingHr, code, err, null);
            }

            JSONObject usrObj = resp.optJSONObject("user");
            String staffId = resp.optString("staffId",
                    usrObj != null ? usrObj.optString("staffId", usrObj.optString("userId", "STF-PORTAL")) : "STF-PORTAL");
            String resolvedEmail = resp.optString("account",
                    usrObj != null ? usrObj.optString("email", cleanAcc) : cleanAcc);
            String fullName = resp.optString("fullName",
                    usrObj != null ? usrObj.optString("displayName", resolvedEmail) : resolvedEmail);
            String mobileGroup = resp.optString("mobileRoleGroup", resp.optString("role", SecureSessionStore.ROLE_STAFF_TECH_CS));
            String portalRole = resp.optString("portalRole",
                    usrObj != null ? usrObj.optString("role", "") : "");
            String allowedEnt = resp.optString("allowedEntities", StaffConfig.ENTITY_BOTH);
            String stfToken = resp.optString("sessionToken", "");
            String portalTok = resp.optString("portalSessionToken", "");
            if (portalTok.isEmpty() && stfToken.startsWith("ANMSESS1.")) {
                portalTok = stfToken;
            }
            long expMs = resp.optLong("sessionExpiresAtMs", 0L);
            if (expMs <= 0L && !portalTok.isEmpty()) {
                expMs = System.currentTimeMillis() + StaffConfig.PORTAL_SESSION_TTL_MS;
            }

            SecureSessionStore.StaffSession session = new SecureSessionStore.StaffSession(
                    staffId,
                    resolvedEmail,
                    fullName,
                    mobileGroup,
                    resp.optString("activeEntity", entity),
                    allowedEnt,
                    stfToken,
                    resp.optString("issuedAt", ""),
                    false,
                    portalRole,
                    portalTok,
                    expMs,
                    usrObj != null ? usrObj.optString("department", "") : "",
                    resp.optString("deviceRecordId", "")
            );
            SecureSessionStore.saveSession(ctx, session);

            return new DualLoginResult(
                    true, false, false, "",
                    isEn ? "Signed in to WebScript v8.6." : "Đăng nhập hệ thống v8.6 thành công.",
                    session
            );
        } catch (IOException | JSONException ex) {
            return new DualLoginResult(
                    false, false, false, "NETWORK_ERROR",
                    (isEn ? "Connection error: " : "Lỗi kết nối máy chủ: ") + ex.getMessage(),
                    null
            );
        }
    }

    public static RpcOutcome invokeAuthenticatedRpc(
            Context ctx,
            String methodName,
            Object[] extraArgsOpt,
            int timeoutMsOpt) {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(ctx);
        if (sess == null || sess.offlineDemoMode) {
            return new RpcOutcome(
                    false, true, false, "NO_SESSION",
                    "Chưa có phiên đăng nhập trực tuyến hợp lệ.",
                    0L, 0L, null, null, null
            );
        }

        JSONArray fullArgs = new JSONArray();
        fullArgs.put(sess.getEffectiveRpcToken());
        if (extraArgsOpt != null) {
            for (Object item : extraArgsOpt) {
                fullArgs.put(item == null ? JSONObject.NULL : item);
            }
        }
        return executeWinAppChannelRpcInternal(ctx, methodName, fullArgs, timeoutMsOpt, true);
    }

    public static RpcOutcome invokePublicRpc(
            Context ctx,
            String methodName,
            Object[] argsOpt,
            int timeoutMsOpt) {
        JSONArray fullArgs = new JSONArray();
        if (argsOpt != null) {
            for (Object item : argsOpt) {
                fullArgs.put(item == null ? JSONObject.NULL : item);
            }
        }
        return executeWinAppChannelRpcInternal(ctx, methodName, fullArgs, timeoutMsOpt, false);
    }

    private static RpcOutcome executeWinAppChannelRpcInternal(
            Context ctx,
            String methodName,
            JSONArray argsArray,
            int timeoutMsOpt,
            boolean trackSessionExpiry) {
        int timeout = Math.max(DEFAULT_RPC_TIMEOUT_MS, timeoutMsOpt);
        try {
            JSONObject envelope = new JSONObject();
            envelope.put("channel", StaffConfig.CHANNEL_WINAPP_RPC_V70);
            envelope.put("action", "staff_winapp_rpc");
            envelope.put("method", methodName);
            envelope.put("deviceId", SecureSessionStore.getOrCreateDeviceId(ctx));
            envelope.put("args", argsArray != null ? argsArray : new JSONArray());

            JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(ctx, envelope, timeout);
            if (resp == null) {
                return new RpcOutcome(
                        false, false, false, "EMPTY_RESPONSE",
                        "Máy chủ không trả về phản hồi cho " + methodName,
                        0L, 0L, null, null, null
                );
            }

            long srvTime = resp.optLong("serverTimeMs", System.currentTimeMillis());
            if (!resp.optBoolean("ok", false)) {
                String code = resp.optString("errorCode", "RPC_ERROR");
                String err = resp.optString("error", resp.optString("message", "Lỗi thực thi " + methodName));
                boolean isExp1H = "SESSION_EXPIRED_1H".equalsIgnoreCase(code)
                        || err.contains("SESSION_EXPIRED_1H");
                boolean isRev = "SESSION_REVOKED".equalsIgnoreCase(code)
                        || err.contains("tạm khóa bởi Quản trị viên");
                return new RpcOutcome(false, isExp1H, isRev, code, err, srvTime, 0L, null, null, null);
            }

            long newExpMs = 0L;
            JSONObject meta = resp.optJSONObject("sessionMeta");
            if (meta != null) {
                newExpMs = meta.optLong("expiresAtMs", meta.optLong("sessionExpiresAtMs", 0L));
            }
            Object rawRes = resp.opt("result");
            JSONObject resObj = (rawRes instanceof JSONObject) ? (JSONObject) rawRes : null;
            JSONArray resArr = (rawRes instanceof JSONArray) ? (JSONArray) rawRes : null;

            if (resObj != null && newExpMs <= 0L) {
                newExpMs = resObj.optLong("sessionExpiresAtMs", 0L);
            }
            String renewedPortalTok = resp.optString("portalSessionToken",
                    resObj != null ? resObj.optString("portalSessionToken", "") : "");
            if (trackSessionExpiry && newExpMs > System.currentTimeMillis()) {
                SecureSessionStore.StaffSession cur = SecureSessionStore.loadSession(ctx);
                if (cur != null) {
                    String nextPortalTok = !renewedPortalTok.isEmpty() ? renewedPortalTok : cur.portalSessionToken;
                    if (!nextPortalTok.isEmpty()) {
                        SecureSessionStore.updatePortalSessionToken(ctx, nextPortalTok, newExpMs);
                    }
                }
            }

            return new RpcOutcome(true, false, false, "", "", srvTime, newExpMs, rawRes, resObj, resArr);
        } catch (IOException | JSONException ex) {
            return new RpcOutcome(
                    false, false, false, "NETWORK_OR_JSON_ERROR",
                    ex.getMessage(), 0L, 0L, null, null, null
            );
        }
    }

    public static JSONObject sendMobileQrLoginAction(
            Context ctx,
            String mobileQrAction,
            String qrDataOrPairCode,
            String challengeIdOpt,
            String verifyNonceOpt) throws IOException, JSONException {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(ctx);
        if (sess == null) {
            throw new IOException("Chưa có phiên đăng nhập trên ứng dụng.");
        }
        JSONObject req = new JSONObject();
        req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
        req.put("action", mobileQrAction);
        req.put("sessionToken", sess.sessionToken.isEmpty() ? sess.portalSessionToken : sess.sessionToken);
        req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(ctx));
        req.put("deviceModel", SecureSessionStore.getDeviceModelLabel());
        req.put("osVersion", String.valueOf(Build.VERSION.RELEASE));
        req.put("appVersion", StaffConfig.APP_SEMVER);
        req.put("versionCode", StaffConfig.APP_VERSION_CODE);
        if (qrDataOrPairCode != null && !qrDataOrPairCode.isEmpty()) {
            req.put("qrData", qrDataOrPairCode.trim());
        }
        if (challengeIdOpt != null && !challengeIdOpt.isEmpty()) {
            req.put("challengeId", challengeIdOpt.trim());
        }
        if (verifyNonceOpt != null && !verifyNonceOpt.isEmpty()) {
            req.put("qrVerifyNonce", verifyNonceOpt.trim());
        }
        return RelayApiClient.postJsonToRelayWithTimeout(ctx, req, DEFAULT_RPC_TIMEOUT_MS);
    }

    public static RpcOutcome getStaffHrBootstrap(Context ctx, String inviteCodeOpt) {
        return invokePublicRpc(
                ctx,
                "publicGetStaffHrBootstrapV86",
                new Object[]{inviteCodeOpt == null ? "" : inviteCodeOpt.trim()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome requestStaffRegistrationOtp(Context ctx, JSONObject registrationForm) {
        return invokePublicRpc(
                ctx,
                "publicRequestStaffRegistrationOtpV86",
                new Object[]{registrationForm},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome verifyGmailOtpAndCreateStaffAccount(
            Context ctx,
            String email,
            String otp6Digits) {
        return invokePublicRpc(
                ctx,
                "publicVerifyGmailOtpAndCreateStaffAccountV86",
                new Object[]{
                        email == null ? "" : email.trim().toLowerCase(Locale.US),
                        otp6Digits == null ? "" : otp6Digits.trim()
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome listStaffHrProfiles(Context ctx, JSONObject filterOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminListStaffHrProfilesV86",
                new Object[]{filterOpt != null ? filterOpt : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome approveOrUpdateStaffHrAccount(Context ctx, JSONObject decisionPayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminApproveOrUpdateStaffHrAccountV86",
                new Object[]{decisionPayload},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome createStaffOnboardingInvite(Context ctx, JSONObject inviteForm) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminCreateStaffInvitePrefillV86",
                new Object[]{inviteForm},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome getGeminiEngineStatus(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetGeminiEngineStatusV76",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome checkSmartIntakeDuplicates(Context ctx, JSONArray sha256List) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSmartIntakeCheckBatchDuplicatesV75",
                new Object[]{sha256List != null ? sha256List : new JSONArray()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome analyzePdfWithGroundedGemini(Context ctx, JSONObject docPayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminAnalyzePdfWithGroundedContextV76",
                new Object[]{docPayload != null ? docPayload : new JSONObject()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome executeSmartIntakeFullSync(Context ctx, JSONObject syncItemPayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSmartIntakeExecuteFullSyncV75",
                new Object[]{syncItemPayload != null ? syncItemPayload : new JSONObject()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getSmartIntakeRegistryDashboard(Context ctx, JSONObject filterOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSmartIntakeGetRegistryDashboardV75",
                new Object[]{filterOpt != null ? filterOpt : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome rerouteSmartIntakeRecord(Context ctx, JSONObject updatePayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSmartIntakeRerouteAndMoveV75",
                new Object[]{updatePayload != null ? updatePayload : new JSONObject()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome mirrorInternalContractToCounterpart(Context ctx, String intakeId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminMirrorInternalContractToCounterpartV76",
                new Object[]{intakeId == null ? "" : intakeId.trim()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    // =========================================================================
    // 6. GATEWAY SO DOANH THU E-INVOICE 2023-2026, DIRECT SYNC & BAN KE TOAN (GD 4)
    // =========================================================================

    public static RpcOutcome getEinvoiceSalesAnalytics(Context ctx, JSONObject filterOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetEinvoiceSalesAnalyticsV85",
                new Object[]{filterOpt != null ? filterOpt : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome previewEinvoiceSalesXlsx(
            Context ctx,
            String companyIdOpt,
            String fileName,
            String xlsxBase64) {
        JSONObject p = new JSONObject();
        try {
            if (companyIdOpt != null && !companyIdOpt.trim().isEmpty()) {
                p.put("companyId", companyIdOpt.trim());
            }
            p.put("fileName", fileName == null ? "Bao_Cao_Ban_Hang.xlsx" : fileName);
            p.put("xlsxBase64", xlsxBase64 == null ? "" : xlsxBase64);
        } catch (JSONException ignored) {
        }
        return invokeAuthenticatedRpc(
                ctx,
                "adminPreviewEinvoiceSalesXlsxV85",
                new Object[]{p},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome previewEinvoiceSalesXlsx(Context ctx, String fileName, String xlsxBase64) {
        return previewEinvoiceSalesXlsx(ctx, "", fileName, xlsxBase64);
    }

    public static RpcOutcome importEinvoiceSalesXlsx(
            Context ctx,
            String companyId,
            String fileName,
            String xlsxBase64) {
        JSONObject p = new JSONObject();
        try {
            p.put("companyId", companyId == null ? "AN_NGUYEN" : companyId);
            p.put("fileName", fileName == null ? "Bao_Cao_Ban_Hang.xlsx" : fileName);
            p.put("xlsxBase64", xlsxBase64 == null ? "" : xlsxBase64);
            p.put("sourceMode", "MOBILE_APK_UPLOAD_V15");
        } catch (JSONException ignored) {
        }
        return invokeAuthenticatedRpc(
                ctx,
                "adminImportEinvoiceSalesXlsxBase64V85",
                new Object[]{p},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getDualEinvoiceDirectConfig(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetDualEinvoiceDirectConfigV85",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome saveDualEinvoiceDirectConfig(Context ctx, JSONObject savePayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSaveDualEinvoiceDirectConfigV85",
                new Object[]{savePayload != null ? savePayload : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome runDirectEinvoiceSync(
            Context ctx,
            String companyId,
            String fromDateIso,
            String toDateIso) {
        JSONObject p = new JSONObject();
        try {
            p.put("companyId", companyId == null || companyId.trim().isEmpty() ? "ALL" : companyId.trim());
            p.put("fromDate", fromDateIso == null ? "" : fromDateIso.trim());
            p.put("toDate", toDateIso == null ? "" : toDateIso.trim());
        } catch (JSONException ignored) {
        }
        return invokeAuthenticatedRpc(
                ctx,
                "adminRunDirectEinvoiceSyncV85",
                new Object[]{p},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome reconcileEinvoiceWithErp(Context ctx, String companyFilter) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminReconcileEinvoiceWithErpV85",
                new Object[]{companyFilter == null || companyFilter.trim().isEmpty() ? "ALL" : companyFilter.trim()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome exportEinvoiceSalesCsv(Context ctx, JSONObject filterOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminExportEinvoiceSalesCsvV85",
                new Object[]{filterOpt != null ? filterOpt : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome fetchAdminPortalSnapshot(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminLoginAndList",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome pollAcbGmailNow(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminPollAcbGmailNow",
                new Object[]{},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getNamThanhMbPortalStatus(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetNamThanhMbPortalStatus",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome pollNamThanhMbNow(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminPollNamThanhMbNow",
                new Object[]{},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome createNamThanhReceivableOrder(Context ctx, JSONObject orderObj) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminCreateNamThanhReceivableOrder",
                new Object[]{orderObj != null ? orderObj : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome setNamThanhReceivableStatus(
            Context ctx,
            String receivableId,
            String nextStatus) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSetNamThanhReceivableStatus",
                new Object[]{
                        receivableId == null ? "" : receivableId.trim(),
                        nextStatus == null ? "" : nextStatus.trim()
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome pushPendingDraftsToEinvoiceWeb(Context ctx, String singleDraftIdOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminPushPendingDraftsToEinvoiceWeb",
                new Object[]{singleDraftIdOpt == null ? "" : singleDraftIdOpt.trim()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome createEinvoiceDraftFromRecord(Context ctx, JSONObject reqObj) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminCreateEinvoiceDraftFromRecord",
                new Object[]{reqObj != null ? reqObj : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    // =========================================================================
    // 7. GATEWAY KHO HOP DONG WORD A4, DAU THAU e-GP, DEAL P&L & DIEU HANH (GD 5)
    // =========================================================================

    public static RpcOutcome getDataSyncFingerprints(Context ctx, String activeCompanyId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetDataSyncFingerprints",
                new Object[]{StaffConfig.normalizeEntityCode(activeCompanyId)},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome lookupTaxIdAuto(
            Context ctx,
            String rawCodeInput,
            boolean autoSaveToDirectory) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminLookupTaxIdAuto",
                new Object[]{
                        rawCodeInput == null ? "" : rawCodeInput.trim(),
                        autoSaveToDirectory
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome getContractDossierDashboard(Context ctx, String companyId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetContractDossierDashboard",
                new Object[]{StaffConfig.normalizeEntityCode(companyId)},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome getContractDossierDetailAndWordText(Context ctx, String dossierId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetContractDossierDetailAndWordText",
                new Object[]{dossierId == null ? "" : dossierId.trim()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome downloadContractDossierBase64(Context ctx, String dossierId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminDownloadContractDossierBase64",
                new Object[]{dossierId == null ? "" : dossierId.trim()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome generateAndArchiveWordContractA4(Context ctx, JSONObject wordFormPayload) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGenerateAndArchiveWordContractA4",
                new Object[]{wordFormPayload != null ? wordFormPayload : new JSONObject()},
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getEgpSimilarContractsStatus(Context ctx, String companyId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetEgpSimilarContractsStatus",
                new Object[]{StaffConfig.normalizeEntityCode(companyId)},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome exportEgpSimilarContractsDocxA4(
            Context ctx,
            String companyId,
            JSONArray selectedMainDossierIdsOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminExportEgpSimilarContractsDocxA4",
                new Object[]{
                        StaffConfig.normalizeEntityCode(companyId),
                        selectedMainDossierIdsOpt != null ? selectedMainDossierIdsOpt : new JSONArray()
                },
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome exportEgpBiddingDossierZip(
            Context ctx,
            String companyId,
            JSONArray selectedMainDossierIdsOpt,
            boolean includeLegalDocs) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminExportEgpBiddingDossierZip",
                new Object[]{
                        StaffConfig.normalizeEntityCode(companyId),
                        selectedMainDossierIdsOpt != null ? selectedMainDossierIdsOpt : new JSONArray(),
                        includeLegalDocs
                },
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getDealProjectsPnlDashboard(
            Context ctx,
            String companyFilter,
            String yearFilter) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetDealProjectsPnlDashboard",
                new Object[]{
                        companyFilter == null || companyFilter.trim().isEmpty() ? "ALL" : companyFilter.trim(),
                        yearFilter == null || yearFilter.trim().isEmpty() ? "ALL" : yearFilter.trim()
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome autoSyncDealsFromContractsAndBanks(
            Context ctx,
            String companyFilter,
            String yearFilter) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminAutoSyncDealsFromContractsAndBanks",
                new Object[]{
                        companyFilter == null || companyFilter.trim().isEmpty() ? "ALL" : companyFilter.trim(),
                        yearFilter == null || yearFilter.trim().isEmpty() ? "ALL" : yearFilter.trim()
                },
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static RpcOutcome getExecutiveDualSnapshot(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetExecutiveDualSnapshot",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome getWave2CoordinationDashboard(Context ctx, String activeCompanyId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminGetWave2CoordinationDashboard",
                new Object[]{StaffConfig.normalizeEntityCode(activeCompanyId)},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome resolveManagerEscalation(
            Context ctx,
            JSONObject resolveObj,
            String activeCompanyId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminResolveManagerEscalation",
                new Object[]{
                        resolveObj != null ? resolveObj : new JSONObject(),
                        StaffConfig.normalizeEntityCode(activeCompanyId)
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome approveAndIssueLicenseWithPin(
            Context ctx,
            String signingPin,
            JSONObject formObj) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminApproveAndIssue",
                new Object[]{
                        signingPin == null ? "" : signingPin.trim(),
                        formObj != null ? formObj : new JSONObject()
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome revokeLicenseKey(Context ctx, JSONObject revokeForm) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminRevokeLicense",
                new Object[]{revokeForm != null ? revokeForm : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome restoreRevokedLicenseKey(Context ctx, String revokeIdOrReqId) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminRestoreRevokedLicense",
                new Object[]{revokeIdOrReqId == null ? "" : revokeIdOrReqId.trim()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome revokeStaffOnboardingInvite(Context ctx, String inviteCode) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminRevokeStaffInviteV86",
                new Object[]{inviteCode == null ? "" : inviteCode.trim()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome syncStaffHrToMobileAccounts(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminSyncStaffHrToMobileAccountsV86",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome getMobileDevicesDashboard(Context ctx) {
        return invokeAuthenticatedRpc(
                ctx,
                "staffAdminGetDashboardData",
                new Object[]{},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome revokeMobileDeviceSession(
            Context ctx,
            String sessionIdOrAccount,
            boolean revokeAllOfAccount) {
        return invokeAuthenticatedRpc(
                ctx,
                "staffAdminRevokeDeviceSession",
                new Object[]{
                        sessionIdOrAccount == null ? "" : sessionIdOrAccount.trim(),
                        revokeAllOfAccount
                },
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    // =========================================================================
    // 8. GATEWAY TRA CUU & DUYET NHANH KHO HANG WMS v8.6.5 (APK_865B)
    // =========================================================================

    public static RpcOutcome lookupWmsStockAndSerial(Context ctx, JSONObject filterOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminApk865bLookupWmsStockAndSerial",
                new Object[]{filterOpt != null ? filterOpt : new JSONObject()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome listWmsPendingQueue(Context ctx, String companyIdOpt) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminApk865bListWmsPendingQueue",
                new Object[]{companyIdOpt == null || companyIdOpt.trim().isEmpty() ? "ALL" : companyIdOpt.trim()},
                DEFAULT_RPC_TIMEOUT_MS
        );
    }

    public static RpcOutcome approveWmsVoucherQuick(
            Context ctx,
            String voucherNoOrId,
            boolean syncErpHooks) {
        return invokeAuthenticatedRpc(
                ctx,
                "adminApk865bApproveWmsVoucherQuick",
                new Object[]{
                        voucherNoOrId == null ? "" : voucherNoOrId.trim(),
                        syncErpHooks
                },
                HEAVY_AI_OR_XLSX_TIMEOUT_MS
        );
    }

    public static String computeSha256HexUpper(byte[] data) {
        if (data == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                int v = b & 0xFF;
                if (v < 16) {
                    sb.append('0');
                }
                sb.append(Integer.toHexString(v));
            }
            return sb.toString().toUpperCase(Locale.US);
        } catch (NoSuchAlgorithmException ex) {
            return "";
        }
    }
}
