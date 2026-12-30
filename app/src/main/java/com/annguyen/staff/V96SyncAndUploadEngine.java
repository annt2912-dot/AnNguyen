package com.annguyen.staff;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Dong co Dong bo Vi sai 7 Phan khu v9.6, Tai san Mail 15 Ngay, 1 Kenh Upload (>10MB/4MB)
 * & Tai Tai nguyen Luu tam 30 Ngay (Phan 4.3 - v2.0.0 Dong bo WebScript v9.6):
 * - Phoi hop truc tiep voi RelayApiClient (Phan 4.2), StaffLocalVaultDbV96 (Phan 3.1) va
 *   ResourceBlobCacheV96 (Phan 3.2).
 * - Quy tac phan manh v9.6:
 *   + Tep <= 10 MB: Day nguyen tep 1 luot (khong cat manh).
 *   + Tep > 10 MB : Tu dong cat tung manh <= 4 MB (StaffConfig.UPLOAD_MAX_CHUNK_BYTES).
 * - Tu dong tai san toan bo Mail cong ty (@annguyenmed.vn) trong 15 ngay gan nhat.
 * - Tu dong luu tam & mo xem tuc thi tai nguyen nghiep vu trong vong doi 1 thang (30 ngay).
 * - An kin thong tin May chu, Link ket noi va loc sach thong bao loi qua StaffConfig.
 */
public final class V96SyncAndUploadEngine {

    private static final long MAX_TOTAL_UPLOAD_RAW_BYTES = 64L * 1024L * 1024L;
    private static volatile boolean sOutboxFlushBusy = false;

    private V96SyncAndUploadEngine() {}

    public interface UploadProgressListener {
        void onProgress(int chunkIndex, int totalChunks, int percent, String stageText);
    }

    // =========================================================================
    // Result Data Transfer Objects
    // =========================================================================

    public static final class DeltaSyncResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean fromLocalCacheOnly;
        public final int updatedScopesCount;
        public final int unchangedScopesCount;
        public final int flushedOutboxCount;
        public final String message;

        public DeltaSyncResult(boolean ok, boolean sessionRevoked, boolean fromLocalCacheOnly,
                               int updatedScopesCount, int unchangedScopesCount,
                               int flushedOutboxCount, String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.fromLocalCacheOnly = fromLocalCacheOnly;
            this.updatedScopesCount = updatedScopesCount;
            this.unchangedScopesCount = unchangedScopesCount;
            this.flushedOutboxCount = flushedOutboxCount;
            this.message = message == null ? "" : message;
        }
    }

    public static final class MailPrefetchResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean fromLocalCacheOnly;
        public final int totalHeaders15d;
        public final int newlyFetchedBodies;
        public final int remainingUncachedBodies;
        public final String message;

        public MailPrefetchResult(boolean ok, boolean sessionRevoked, boolean fromLocalCacheOnly,
                                  int totalHeaders15d, int newlyFetchedBodies,
                                  int remainingUncachedBodies, String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.fromLocalCacheOnly = fromLocalCacheOnly;
            this.totalHeaders15d = totalHeaders15d;
            this.newlyFetchedBodies = newlyFetchedBodies;
            this.remainingUncachedBodies = remainingUncachedBodies;
            this.message = message == null ? "" : message;
        }
    }

    public static final class MailActionResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean queuedOffline;
        public final String errorCode;
        public final String message;
        public final JSONObject dataJson;

        public MailActionResult(boolean ok, boolean sessionRevoked, boolean queuedOffline,
                                String errorCode, String message, JSONObject dataJson) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.queuedOffline = queuedOffline;
            this.errorCode = errorCode == null ? "" : errorCode;
            this.message = message == null ? "" : message;
            this.dataJson = dataJson != null ? dataJson : new JSONObject();
        }
    }

    public static final class OneChannelUploadResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean queuedOffline;
        public final boolean wasChunked;
        public final int totalChunks;
        public final String driveFileId;
        public final String routedModule;
        public final String message;
        public final JSONObject rawResult;

        public OneChannelUploadResult(boolean ok, boolean sessionRevoked, boolean queuedOffline,
                                      boolean wasChunked, int totalChunks, String driveFileId,
                                      String routedModule, String message, JSONObject rawResult) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.queuedOffline = queuedOffline;
            this.wasChunked = wasChunked;
            this.totalChunks = Math.max(1, totalChunks);
            this.driveFileId = driveFileId == null ? "" : driveFileId;
            this.routedModule = routedModule == null ? "" : routedModule;
            this.message = message == null ? "" : message;
            this.rawResult = rawResult != null ? rawResult : new JSONObject();
        }
    }

    public static final class ResourceFetchResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean loadedFrom30dCache;
        public final File viewerFile;
        public final String fileName;
        public final String mimeType;
        public final String message;

        public ResourceFetchResult(boolean ok, boolean sessionRevoked, boolean loadedFrom30dCache,
                                   File viewerFile, String fileName, String mimeType, String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.loadedFrom30dCache = loadedFrom30dCache;
            this.viewerFile = viewerFile;
            this.fileName = fileName == null ? "" : fileName;
            this.mimeType = mimeType == null ? "application/octet-stream" : mimeType;
            this.message = message == null ? "" : message;
        }
    }

    // =========================================================================
    // 1. Dong Bo Vi Sai 1 Luot 7 Phan Khu WebScript v9.6 (`apk96_smart_delta_sync`)
    // =========================================================================

    public static DeltaSyncResult syncSmartDeltaBundleV96(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String entityOverride,
            boolean isEn) {
        RelayApiClient.rememberAppCtx(ctx);
        if (ctx == null || session == null) {
            return new DeltaSyncResult(false, true, false, 0, 0, 0,
                    isEn ? "No active session." : "Không có phiên làm việc.");
        }

        RelayApiClient.hydrateRamFromLocalVault30d(ctx, session);
        if (session.offlineDemoMode) {
            return new DeltaSyncResult(true, false, true, 0, 0, 0,
                    isEn ? "Loaded instantly from local cache." : "Đã nạp tức thì từ bộ nhớ đệm trên máy.");
        }

        int flushed = flushOfflineOutboxQuietly(ctx, session, isEn);
        String targetEntity = (entityOverride != null && !entityOverride.trim().isEmpty())
                ? LegalInfo.normalizeEntityCode(entityOverride) : session.activeEntity;
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(ctx);

        try {
            JSONObject req = new JSONObject();
            req.put("action", "apk96_smart_delta_sync");
            RelayApiClient.attachSessionContext(ctx, req, session, targetEntity);
            req.put("knownHashes", vault.buildKnownHashesJson(session.account));

            JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
            if (RelayApiClient.isRevokedResponse(resp)) {
                return new DeltaSyncResult(false, true, false, 0, 0, flushed,
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("message", isEn ? "Session revoked." : "Phiên làm việc đã bị thu hồi."), isEn));
            }

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String err = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false)) {
                if (RelayApiClient.isUnknownActionOnServer(code, err)) {
                    RelayApiClient.fetchCsTechWorkspace(ctx, session, targetEntity, true, isEn);
                    if (session.canAccountingAndAmis()) {
                        RelayApiClient.fetchAccountingWorkspace(ctx, session, targetEntity, true, isEn);
                        RelayApiClient.fetchDualEntityExecutiveSnapshot(ctx, session, true, isEn);
                    }
                    return new DeltaSyncResult(true, false, false, 1, 0, flushed,
                            isEn ? "Synced workspace data." : "Đã đồng bộ dữ liệu bàn làm việc.");
                }
                return new DeltaSyncResult(false, false, true, 0, 0, flushed,
                        StaffConfig.scrubEndpointAndOtaSecrets(err, isEn));
            }

            String hm = RelayApiClient.nowLocalHm();
            long nowMs = System.currentTimeMillis();
            JSONObject serverHashes = resp.optJSONObject("serverHashes");
            JSONArray unchanged = resp.optJSONArray("unchangedScopes");
            int unchangedCnt = 0;
            if (unchanged != null) {
                for (int i = 0; i < unchanged.length(); i++) {
                    String sk = unchanged.optString(i, "").trim().toUpperCase(Locale.US);
                    if (!sk.isEmpty()) {
                        vault.touchSnapshotVerifiedAndRenew30d(session.account, sk);
                        unchangedCnt++;
                    }
                }
            }

            JSONObject updatedPayloads = resp.optJSONObject("updatedPayloads");
            int updatedCnt = 0;
            if (updatedPayloads != null) {
                Iterator<String> keys = updatedPayloads.keys();
                while (keys.hasNext()) {
                    String sk = keys.next();
                    JSONObject pObj = updatedPayloads.optJSONObject(sk);
                    if (pObj == null) continue;
                    String cleanSk = sk.trim().toUpperCase(Locale.US);
                    String hash = serverHashes != null ? serverHashes.optString(cleanSk, "") : "";
                    vault.saveSnapshot30d(session.account, cleanSk, hash, pObj, hm);
                    RelayApiClient.harvestTaxProfilesInto30dVaultQuietly(ctx, pObj);

                    if (StaffLocalVaultDbV96.SCOPE_EXEC_DUAL.equals(cleanSk)) {
                        RelayApiClient.putCachedDualEntitySnapshot(
                                RelayApiClient.parseDualExecSnapshotJson(pObj, hm, nowMs));
                    } else if (cleanSk.startsWith("CSTECH_")) {
                        String ent = cleanSk.substring("CSTECH_".length());
                        RelayApiClient.putCachedCsTechSnapshot(
                                RelayApiClient.parseCsTechSnapshotJson(pObj, ent, hm, nowMs));
                    } else if (cleanSk.startsWith("ACCOUNTING_")) {
                        String ent = cleanSk.substring("ACCOUNTING_".length());
                        RelayApiClient.putCachedAccountingSnapshot(
                                RelayApiClient.parseAccountingSnapshotJson(pObj, ent, hm, nowMs));
                    } else {
                        RelayApiClient.putCachedExtraV96ScopeJson(cleanSk, pObj);
                    }
                    updatedCnt++;
                }
            }

            return new DeltaSyncResult(true, false, false, updatedCnt, unchangedCnt, flushed,
                    isEn ? "Delta sync complete." : "Đã đồng bộ vi sai thành công.");
        } catch (IOException | JSONException netEx) {
            return new DeltaSyncResult(true, false, true, 0, 0, flushed,
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }

    // =========================================================================
    // 2. Duyet Mail Cong Ty (@annguyenmed.vn) — Tai San 15 Ngay & Trinh/Duyet BGD
    // =========================================================================

    public static MailPrefetchResult prefetchCompanyMail15Days(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String mailboxEmailOpt,
            boolean triggerPop3Sync,
            boolean isEn) {
        RelayApiClient.rememberAppCtx(ctx);
        if (ctx == null || session == null) {
            return new MailPrefetchResult(false, true, false, 0, 0, 0,
                    isEn ? "No active session." : "Không có phiên đăng nhập.");
        }
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(ctx);
        int daysWindow = StaffConfig.getConfiguredMailPrefetchDays(ctx);

        if (session.offlineDemoMode) {
            int localCnt = vault.getTotalCachedMailBodiesCount15d(ctx, session.account);
            return new MailPrefetchResult(true, false, true, localCnt, 0, 0,
                    isEn ? "Reading cached 15-day emails." : "Đang đọc hộp thư lưu sẵn 15 ngày trên máy.");
        }

        int totalHeaders = 0;
        int totalBodiesFetched = 0;
        int remainingUncached = 0;

        try {
            for (int pass = 0; pass < 3; pass++) {
                JSONObject req = new JSONObject();
                req.put("action", "apk96_mail_prefetch_15d");
                RelayApiClient.attachSessionContext(ctx, req, session, session.activeEntity);
                req.put("daysWindow", daysWindow);
                req.put("maxBodiesPerBatch", 30);
                req.put("mailboxEmail", mailboxEmailOpt == null ? "" : mailboxEmailOpt.trim().toLowerCase(Locale.US));
                req.put("triggerPop3Sync", triggerPop3Sync && pass == 0);
                req.put("cachedMessageIds", vault.getCachedMailBodyCompositeKeysJson(ctx, session.account, mailboxEmailOpt));

                JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                        ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
                if (RelayApiClient.isRevokedResponse(resp)) {
                    return new MailPrefetchResult(false, true, false, 0, 0, 0,
                            StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
                }
                if (!resp.optBoolean("ok", false)) {
                    String err = StaffConfig.scrubEndpointAndOtaSecrets(
                            resp.optString("error", resp.optString("message", "")), isEn);
                    return new MailPrefetchResult(false, false, true, totalHeaders, totalBodiesFetched, 0, err);
                }

                if (pass == 0) {
                    vault.saveAssignedMailboxesAndSignatures(
                            ctx,
                            session.account,
                            resp.optJSONArray("assignedMailboxes"),
                            resp.optJSONObject("signaturesHtml")
                    );
                    JSONArray bgdArr = resp.optJSONArray("bgdApprovals");
                    if (bgdArr != null) {
                        JSONObject bgdWrap = new JSONObject();
                        bgdWrap.put("ok", true);
                        bgdWrap.put("items", bgdArr);
                        vault.saveSnapshot30d(session.account, StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS,
                                "", bgdWrap, RelayApiClient.nowLocalHm());
                        RelayApiClient.putCachedExtraV96ScopeJson(StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS, bgdWrap);
                    }
                }

                JSONArray msgs15d = resp.optJSONArray("messages15d");
                JSONObject bodiesMap = resp.optJSONObject("prefetchedBodies");
                totalHeaders = msgs15d != null ? msgs15d.length() : totalHeaders;
                vault.upsertPrefetchedMailBatch15d(ctx, session.account, msgs15d, bodiesMap);

                int batchBodies = resp.optInt("bodiesFetchedCount", 0);
                totalBodiesFetched += batchBodies;
                remainingUncached = resp.optInt("remainingUncachedCount", 0);

                if (!resp.optBoolean("hasMoreUncachedBodies", false) || batchBodies <= 0) {
                    break;
                }
            }

            String doneMsg = isEn
                    ? ("Prefetched " + daysWindow + "-day company mail (" + totalHeaders + " emails ready offline).")
                    : ("Đã tải sẵn " + totalHeaders + " email trong " + daysWindow + " ngày gần nhất.");
            return new MailPrefetchResult(true, false, false, totalHeaders, totalBodiesFetched, remainingUncached, doneMsg);
        } catch (IOException | JSONException netEx) {
            int localCnt = vault.getTotalCachedMailBodiesCount15d(ctx, session.account);
            return new MailPrefetchResult(localCnt > 0, false, true, localCnt, totalBodiesFetched, remainingUncached,
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn));
        }
    }

    public static MailActionResult executeCompanyMailAction(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String mailAction,
            JSONObject actionParams,
            boolean isEn) {
        RelayApiClient.rememberAppCtx(ctx);
        if (ctx == null || session == null) {
            return new MailActionResult(false, true, false, "NO_SESSION",
                    isEn ? "No active session." : "Không có phiên đăng nhập.", null);
        }

        String act = mailAction == null ? "" : mailAction.trim().toUpperCase(Locale.US);
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(ctx);

        try {
            JSONObject req = actionParams != null ? new JSONObject(actionParams.toString()) : new JSONObject();
            req.put("action", "apk96_mail_action");
            req.put("mailAction", act);
            RelayApiClient.attachSessionContext(ctx, req, session, session.activeEntity);

            JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                    ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
            if (RelayApiClient.isRevokedResponse(resp)) {
                return new MailActionResult(false, true, false, "SESSION_REVOKED",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), resp);
            }
            if (!resp.optBoolean("ok", false)) {
                String code = resp.optString("code", "MAIL_ACTION_ERROR");
                String msg = StaffConfig.scrubEndpointAndOtaSecrets(
                        resp.optString("message", resp.optString("error", "")), isEn);
                return new MailActionResult(false, false, false, code, msg, resp);
            }

            String box = req.optString("mailboxEmail", "");
            String mid = req.optString("messageId", "");
            if ("GET_DETAIL".equals(act)) {
                JSONObject det = resp.optJSONObject("detail");
                JSONObject src = (det != null && det.optJSONObject("message") != null)
                        ? det.optJSONObject("message") : det;
                if (src != null) {
                    vault.saveSingleMailBodyDetail(
                            session.account, box, mid,
                            src.optString("bodyHtml", src.optString("htmlBody", "")),
                            src.optString("bodyText", src.optString("textBody", "")),
                            src.optJSONArray("attachments")
                    );
                }
            } else if ("UPDATE_FLAGS".equals(act)) {
                Boolean rd = req.has("isRead") ? req.optBoolean("isRead") : null;
                Boolean st = req.has("isStarred") ? req.optBoolean("isStarred") : null;
                boolean del = req.optBoolean("moveToTrash", false);
                vault.updateLocalMailFlags(session.account, box, mid, rd, st, del);
            }

            String okMsg = resp.optString("message", isEn ? "Completed." : "Đã thực hiện thành công.");
            return new MailActionResult(true, false, false, "OK",
                    StaffConfig.scrubEndpointAndOtaSecrets(okMsg, isEn), resp);
        } catch (IOException | JSONException netEx) {
            if ("SEND_OR_REPLY".equals(act) || "REPLY_ALL".equals(act) || "SUBMIT_BGD".equals(act)) {
                try {
                    JSONObject qObj = actionParams != null ? new JSONObject(actionParams.toString()) : new JSONObject();
                    qObj.put("mailAction", act);
                    vault.enqueueOfflineOutboxAction(session.account, session.activeEntity, "apk96_mail_action", qObj, "");
                    return new MailActionResult(true, false, true, "QUEUED_OFFLINE",
                            isEn ? "Offline: Email action queued and will send automatically on reconnect."
                                    : "Đang mất sóng: Đã lưu vào Hàng đợi ngoại tuyến để tự gửi ngay khi có mạng.",
                            null);
                } catch (Exception ignored) {}
            }
            return new MailActionResult(false, false, false, "NETWORK_ERROR",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), null);
        }
    }

    // =========================================================================
    // 3. 1 Kenh Upload Tap Trung (Chi Phan Manh Khi > 10 MB, Toi Da 4 MB / Manh)
    // =========================================================================

    public static byte[] readBytesFromContentUri(Context ctx, Uri uri, long maxAllowedBytes) throws IOException {
        if (ctx == null || uri == null) {
            throw new IOException("Missing file URI.");
        }
        long cap = maxAllowedBytes > 0L ? maxAllowedBytes : MAX_TOTAL_UPLOAD_RAW_BYTES;
        ContentResolver cr = ctx.getContentResolver();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) {
                throw new IOException("Cannot open selected file stream.");
            }
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
                if (bos.size() > cap) {
                    throw new IOException("Selected file exceeds 64 MB mobile upload cap.");
                }
            }
        }
        return bos.toByteArray();
    }

    public static String queryDisplayNameFromUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return "AnNguyen_Intake.bin";
        try (Cursor c = ctx.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    return ResourceBlobCacheV96.sanitizeDisplayFileName(name);
                }
            }
        } catch (RuntimeException ignored) {}
        String last = uri.getLastPathSegment();
        return ResourceBlobCacheV96.sanitizeDisplayFileName(last == null ? "AnNguyen_Intake.bin" : last);
    }

    public static OneChannelUploadResult uploadOneChannelFromUri(
            Context ctx,
            SecureSessionStore.StaffSession session,
            Uri fileUri,
            boolean preferBankStatementParser,
            String note,
            String sourceTag,
            boolean isEn,
            UploadProgressListener progressListener) {
        if (ctx == null || fileUri == null) {
            return new OneChannelUploadResult(false, false, false, false, 1, "", "",
                    isEn ? "No file selected." : "Chưa chọn tệp tải lên.", null);
        }
        String displayName = queryDisplayNameFromUri(ctx, fileUri);
        String mime = ctx.getContentResolver().getType(fileUri);
        if (mime == null || mime.trim().isEmpty()) {
            mime = ApkFileProvider.guessMimeTypeFromFileName(displayName);
        }
        try {
            byte[] rawBytes = readBytesFromContentUri(ctx, fileUri, MAX_TOTAL_UPLOAD_RAW_BYTES);
            return uploadOneChannelSmartBytes(
                    ctx, session, displayName, mime, rawBytes,
                    preferBankStatementParser, note, sourceTag, isEn, progressListener
            );
        } catch (IOException ioEx) {
            return new OneChannelUploadResult(false, false, false, false, 1, "", "",
                    StaffConfig.scrubEndpointAndOtaSecrets(ioEx.getMessage(), isEn), null);
        }
    }

    public static OneChannelUploadResult uploadOneChannelSmartBytes(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String fileName,
            String mimeType,
            byte[] rawBytes,
            boolean preferBankStatementParser,
            String note,
            String sourceTag,
            boolean isEn,
            UploadProgressListener progressListener) {
        RelayApiClient.rememberAppCtx(ctx);
        if (ctx == null || session == null) {
            return new OneChannelUploadResult(false, true, false, false, 1, "", "",
                    isEn ? "No active session." : "Không có phiên đăng nhập.", null);
        }
        if (rawBytes == null || rawBytes.length == 0) {
            return new OneChannelUploadResult(false, false, false, false, 1, "", "",
                    isEn ? "Selected file is empty." : "Tệp được chọn đang rỗng.", null);
        }
        if (rawBytes.length > MAX_TOTAL_UPLOAD_RAW_BYTES) {
            return new OneChannelUploadResult(false, false, false, false, 1, "", "",
                    isEn ? "File exceeds 64 MB mobile upload cap." : "Tệp vượt giới hạn an toàn 64 MB trên di động.", null);
        }

        String cleanName = ResourceBlobCacheV96.sanitizeDisplayFileName(fileName);
        String cleanMime = (mimeType == null || mimeType.trim().isEmpty())
                ? ApkFileProvider.guessMimeTypeFromFileName(cleanName) : mimeType.trim();

        boolean needsChunking = rawBytes.length > StaffConfig.UPLOAD_CHUNK_THRESHOLD_BYTES; // > 10 MB
        int chunkSize = StaffConfig.UPLOAD_MAX_CHUNK_BYTES; // Toi da 4 MB / manh
        int totalChunks = needsChunking
                ? (int) ((rawBytes.length + chunkSize - 1L) / chunkSize)
                : 1;

        try {
            if (!needsChunking) {
                if (progressListener != null) {
                    progressListener.onProgress(1, 1, 20,
                            isEn ? "Uploading file in single pass (<= 10 MB)..."
                                    : "Đang tải nguyên tệp lên 1 Kênh (<= 10 MB)...");
                }
                JSONObject req = new JSONObject();
                req.put("action", "apk96_upload_1channel");
                RelayApiClient.attachSessionContext(ctx, req, session, session.activeEntity);
                req.put("isChunked", false);
                req.put("chunkIndex", 0);
                req.put("totalChunks", 1);
                req.put("totalSizeBytes", rawBytes.length);
                req.put("fileName", cleanName);
                req.put("mimeType", cleanMime);
                req.put("preferBankStatementParser", preferBankStatementParser);
                req.put("note", StaffModels.normalizeMultilineNfc(note));
                req.put("sourceTag", sourceTag == null ? "MOBILE_1CHANNEL" : sourceTag);
                req.put("fileBase64", Base64.encodeToString(rawBytes, Base64.NO_WRAP));

                JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                        ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
                if (RelayApiClient.isRevokedResponse(resp)) {
                    return new OneChannelUploadResult(false, true, false, false, 1, "", "",
                            StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), resp);
                }
                if (!resp.optBoolean("ok", false)) {
                    return new OneChannelUploadResult(false, false, false, false, 1, "", "",
                            StaffConfig.scrubEndpointAndOtaSecrets(
                                    resp.optString("message", resp.optString("error", "")), isEn), resp);
                }

                String drvId = extractUploadedDriveId(resp);
                if (!drvId.isEmpty() && rawBytes.length <= 24 * 1024 * 1024) {
                    try {
                        ResourceBlobCacheV96.putResource30d(ctx, session.account,
                                ResourceBlobCacheV96.buildDriveResourceKey(drvId),
                                cleanName, cleanMime, rawBytes, "");
                    } catch (Exception ignored) {}
                }
                if (progressListener != null) {
                    progressListener.onProgress(1, 1, 100,
                            isEn ? "Uploaded & queued for AI classification!" : "Đã tải lên & đưa vào hàng đợi AI phân loại!");
                }
                String routed = resp.optString("routedModule", "UHUB_1CHANNEL");
                String okMsg = isEn
                        ? ("Uploaded '" + cleanName + "' to 1-Channel Hub (AI auto-classifying & deduplicating).")
                        : ("Đã nạp '" + cleanName + "' vào 1 Kênh Upload (AI tự phân loại, đổi tên không dấu & khử trùng).");
                return new OneChannelUploadResult(true, false, false, false, 1, drvId, routed, okMsg, resp);
            }

            // Tep > 10 MB -> Cat tung manh <= 4 MB
            String uploadSessionId = "MUP96-" + UUID.randomUUID().toString()
                    .replace("-", "").substring(0, 18).toUpperCase(Locale.US);
            JSONObject lastResp = null;

            for (int idx = 0; idx < totalChunks; idx++) {
                int start = idx * chunkSize;
                int end = Math.min(rawBytes.length, start + chunkSize);
                byte[] slice = Arrays.copyOfRange(rawBytes, start, end);

                int pct = Math.min(96, 5 + ((idx * 90) / totalChunks));
                if (progressListener != null) {
                    progressListener.onProgress(idx + 1, totalChunks, pct,
                            isEn ? ("Uploading 4 MB chunk " + (idx + 1) + "/" + totalChunks + "...")
                                    : ("Đang tải mảnh 4 MB thứ " + (idx + 1) + "/" + totalChunks + "..."));
                }

                JSONObject req = new JSONObject();
                req.put("action", "apk96_upload_1channel");
                RelayApiClient.attachSessionContext(ctx, req, session, session.activeEntity);
                req.put("isChunked", true);
                req.put("uploadSessionId", uploadSessionId);
                req.put("chunkIndex", idx);
                req.put("totalChunks", totalChunks);
                req.put("totalSizeBytes", rawBytes.length);
                req.put("fileName", cleanName);
                req.put("mimeType", cleanMime);
                req.put("note", StaffModels.normalizeMultilineNfc(note));
                req.put("sourceTag", sourceTag == null ? "MOBILE_1CHANNEL_CHUNKED" : sourceTag);
                req.put("chunkBase64", Base64.encodeToString(slice, Base64.NO_WRAP));

                lastResp = RelayApiClient.postJsonToRelayWithTimeout(
                        ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
                if (RelayApiClient.isRevokedResponse(lastResp)) {
                    return new OneChannelUploadResult(false, true, false, true, totalChunks, "", "",
                            StaffConfig.scrubEndpointAndOtaSecrets(lastResp.optString("message", ""), isEn), lastResp);
                }
                if (!lastResp.optBoolean("ok", false)) {
                    return new OneChannelUploadResult(false, false, false, true, totalChunks, "", "",
                            StaffConfig.scrubEndpointAndOtaSecrets(
                                    lastResp.optString("message", lastResp.optString("error", "")), isEn), lastResp);
                }
            }

            String drvId = extractUploadedDriveId(lastResp);
            if (!drvId.isEmpty() && rawBytes.length <= 24 * 1024 * 1024) {
                try {
                    ResourceBlobCacheV96.putResource30d(ctx, session.account,
                            ResourceBlobCacheV96.buildDriveResourceKey(drvId),
                            cleanName, cleanMime, rawBytes, "");
                } catch (Exception ignored) {}
            }
            if (progressListener != null) {
                progressListener.onProgress(totalChunks, totalChunks, 100,
                        isEn ? "All chunks merged cleanly!" : "Đã ghép đủ toàn bộ các mảnh 4 MB thành công!");
            }
            String okMsg = isEn
                    ? ("Uploaded large file '" + cleanName + "' (" + totalChunks + " chunks).")
                    : ("Đã tải tệp lớn '" + cleanName + "' (" + totalChunks + " mảnh <= 4 MB) vào 1 Kênh thành công.");
            return new OneChannelUploadResult(true, false, false, true, totalChunks, drvId, "UHUB_11F_SLICED_4MB", okMsg, lastResp);

        } catch (IOException | JSONException netEx) {
            if (!needsChunking) {
                try {
                    String blobKey = ResourceBlobCacheV96.saveOutboxBinaryBlob(ctx, session.account, rawBytes);
                    JSONObject meta = new JSONObject();
                    meta.put("fileName", cleanName);
                    meta.put("mimeType", cleanMime);
                    meta.put("preferBankStatementParser", preferBankStatementParser);
                    meta.put("note", StaffModels.normalizeMultilineNfc(note));
                    meta.put("sourceTag", sourceTag == null ? "MOBILE_1CHANNEL_OFFLINE" : sourceTag);
                    StaffLocalVaultDbV96.getInstance(ctx).enqueueOfflineOutboxAction(
                            session.account, session.activeEntity, "apk96_upload_1channel", meta, blobKey);
                    return new OneChannelUploadResult(true, false, true, false, 1, "", "OFFLINE_OUTBOX",
                            isEn ? "Offline: Encrypted file saved in local Outbox and will auto-upload on reconnect."
                                    : "Mất sóng tạm thời: Đã mã hóa lưu tệp vào Hàng đợi ngoại tuyến để tự đẩy lên khi có mạng.",
                            null);
                } catch (Exception ignored) {}
            }
            return new OneChannelUploadResult(false, false, false, needsChunking, totalChunks, "", "",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), null);
        }
    }

    /**
     * Cau noi tuong thich duoc goi tu RelayApiClient.uploadCustomerVoucherToDrive (Phan 4.2)
     * khi nhan vien chup/chon tep chung tu BBNT / PDF lon hon 4.2 MB.
     */
    public static StaffModels.DriveVoucherUploadResult uploadVoucherViaOneChannelCompat(
            Context ctx,
            SecureSessionStore.StaffSession session,
            StaffModels.DriveVoucherUploadRequest uploadReq,
            byte[] rawBytes,
            String previewPath,
            boolean isEn) {
        OneChannelUploadResult oneRes = uploadOneChannelSmartBytes(
                ctx,
                session,
                uploadReq.fileName,
                uploadReq.mimeType,
                rawBytes,
                false,
                uploadReq.customerName + " | " + uploadReq.relatedCode + " | " + uploadReq.note,
                "VOUCHER_LARGE:" + uploadReq.voucherType,
                isEn,
                null
        );
        return new StaffModels.DriveVoucherUploadResult(
                oneRes.ok,
                oneRes.sessionRevoked,
                false,
                oneRes.driveFileId,
                previewPath,
                "",
                rawBytes.length,
                oneRes.message
        );
    }

    private static String extractUploadedDriveId(JSONObject resp) {
        if (resp == null) return "";
        String direct = resp.optString("driveFileId", "").trim();
        if (!direct.isEmpty()) return direct;
        JSONObject resObj = resp.optJSONObject("result");
        if (resObj != null) {
            String d2 = resObj.optString("driveFileId", "").trim();
            if (!d2.isEmpty()) return d2;
            JSONArray items = resObj.optJSONArray("items");
            if (items != null && items.length() > 0) {
                JSONObject first = items.optJSONObject(0);
                if (first != null) return first.optString("driveFileId", "").trim();
            }
        }
        return "";
    }

    // =========================================================================
    // 4. Tai & Mo Xem Tuc Thi Tai Nguyen Luu Tam Vong Doi 1 Thang (30 Ngay)
    // =========================================================================

    public static ResourceFetchResult fetchOrOpenResource30d(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String resourceKey,
            String driveFileId,
            boolean isMailAttachment,
            String mailboxEmail,
            String messageId,
            String attachmentId,
            String fallbackFileName,
            boolean forceReverify,
            boolean isEn) {
        RelayApiClient.rememberAppCtx(ctx);
        if (ctx == null || session == null) {
            return new ResourceFetchResult(false, true, false, null, "", "",
                    isEn ? "No active session." : "Không có phiên làm việc.");
        }

        String rKey = (resourceKey != null && !resourceKey.trim().isEmpty())
                ? resourceKey.trim()
                : (isMailAttachment
                ? ResourceBlobCacheV96.buildMailAttachmentKey(mailboxEmail, messageId, attachmentId)
                : ResourceBlobCacheV96.buildDriveResourceKey(driveFileId));

        ResourceBlobCacheV96.CachedResourceMeta existing =
                ResourceBlobCacheV96.getCachedMetadata30d(ctx, session.account, rKey);
        if (existing != null && !forceReverify) {
            try {
                File viewerFile = ResourceBlobCacheV96.exportToScopedViewerFile(ctx, session.account, rKey);
                if (viewerFile != null && viewerFile.isFile()) {
                    return new ResourceFetchResult(true, false, true, viewerFile, existing.fileName, existing.mimeType,
                            isEn ? "Opened instantly from 30-day local cache."
                                    : "Đã mở tức thì từ bộ nhớ tạm 30 ngày trên điện thoại.");
                }
            } catch (IOException | GeneralSecurityException ignored) {}
        }

        String knownSha = existing != null ? existing.sha256HexUpper : "";

        try {
            JSONObject req = new JSONObject();
            req.put("action", "apk96_download_resource_30d");
            RelayApiClient.attachSessionContext(ctx, req, session, session.activeEntity);
            req.put("knownSha256", knownSha);
            if (isMailAttachment) {
                req.put("resourceKind", "MAIL_ATTACHMENT");
                req.put("mailboxEmail", mailboxEmail == null ? "" : mailboxEmail);
                req.put("messageId", messageId == null ? "" : messageId);
                req.put("attachmentId", attachmentId == null ? "0" : attachmentId);
            } else {
                req.put("resourceKind", "DRIVE_FILE");
                req.put("driveFileId", driveFileId == null ? "" : driveFileId);
            }

            JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                    ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
            if (RelayApiClient.isRevokedResponse(resp)) {
                return new ResourceFetchResult(false, true, false, null, "", "",
                        StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn));
            }
            if (!resp.optBoolean("ok", false)) {
                return new ResourceFetchResult(false, false, false, null, "", "",
                        StaffConfig.scrubEndpointAndOtaSecrets(
                                resp.optString("message", resp.optString("error", "")), isEn));
            }

            if (resp.optBoolean("notModified", false) && existing != null) {
                ResourceBlobCacheV96.touchVerifiedNotModified30d(ctx, session.account, rKey);
                File viewerFile = ResourceBlobCacheV96.exportToScopedViewerFile(ctx, session.account, rKey);
                return new ResourceFetchResult(true, false, true, viewerFile, existing.fileName, existing.mimeType,
                        isEn ? "Verified unchanged (renewed 30-day cache)."
                                : "Tài liệu không thay đổi (đã gia hạn lưu tạm 30 ngày).");
            }

            String fName = resp.optString("fileName",
                    (fallbackFileName == null || fallbackFileName.isEmpty())
                            ? "AnNguyen_Document.pdf" : fallbackFileName);
            String fMime = resp.optString("mimeType", ApkFileProvider.guessMimeTypeFromFileName(fName));
            String b64 = resp.optString("fileBase64", "");
            String sha = resp.optString("sha256HexUpper", "");

            ResourceBlobCacheV96.CachedResourceMeta savedMeta = ResourceBlobCacheV96.putResourceBase64_30d(
                    ctx, session.account, rKey, fName, fMime, b64, sha);
            File viewerFile = ResourceBlobCacheV96.exportToScopedViewerFile(ctx, session.account, rKey);
            return new ResourceFetchResult(true, false, false, viewerFile, savedMeta.fileName, savedMeta.mimeType,
                    isEn ? "Downloaded & cached for 30 days." : "Đã tải và lưu tạm mã hóa 30 ngày trên máy.");
        } catch (IOException | JSONException | GeneralSecurityException ex) {
            if (existing != null) {
                try {
                    File fallbackViewer = ResourceBlobCacheV96.exportToScopedViewerFile(ctx, session.account, rKey);
                    if (fallbackViewer != null) {
                        return new ResourceFetchResult(true, false, true, fallbackViewer, existing.fileName, existing.mimeType,
                                isEn ? "Offline: opened from local 30-day cache."
                                        : "Đang ngoại tuyến: đã mở bản lưu tạm 30 ngày trên máy.");
                    }
                } catch (Exception ignored) {}
            }
            return new ResourceFetchResult(false, false, false, null, "", "",
                    StaffConfig.scrubEndpointAndOtaSecrets(ex.getMessage(), isEn));
        }
    }

    // =========================================================================
    // 5. Phe Duyet QR Login Web/WinApp & Xa Hang Doi Ngoai Tuyen (Offline Outbox)
    // =========================================================================

    public static JSONObject approveWebOrWinAppQrLogin(
            Context ctx,
            SecureSessionStore.StaffSession session,
            String challengeIdOrPairingCode,
            boolean isEn) {
        RelayApiClient.rememberAppCtx(ctx);
        JSONObject out = new JSONObject();
        try {
            JSONObject req = new JSONObject();
            req.put("action", "apk96_qr_approve_web_login");
            RelayApiClient.attachSessionContext(ctx, req, session,
                    session != null ? session.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN);
            String cleanCode = challengeIdOrPairingCode == null ? "" : challengeIdOrPairingCode.trim();
            req.put("challengeId", cleanCode);
            req.put("pairingCode", cleanCode);
            return RelayApiClient.postJsonToRelay(ctx, req);
        } catch (IOException | JSONException ex) {
            try {
                out.put("ok", false);
                out.put("message", StaffConfig.scrubEndpointAndOtaSecrets(ex.getMessage(), isEn));
            } catch (JSONException ignored) {}
            return out;
        }
    }

    public static int flushOfflineOutboxQuietly(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean isEn) {
        if (ctx == null || session == null || session.offlineDemoMode || sOutboxFlushBusy) {
            return 0;
        }
        sOutboxFlushBusy = true;
        int flushedCount = 0;
        try {
            StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(ctx);
            List<StaffLocalVaultDbV96.OutboxActionRecord> list = vault.listPendingOutboxActions(session.account);
            for (StaffLocalVaultDbV96.OutboxActionRecord item : list) {
                try {
                    if ("apk96_upload_1channel".equals(item.actionName) && !item.blobCacheKey.isEmpty()) {
                        byte[] raw = ResourceBlobCacheV96.readOutboxBinaryBlob(ctx, item.blobCacheKey);
                        OneChannelUploadResult up = uploadOneChannelSmartBytes(
                                ctx, session,
                                item.payloadJson.optString("fileName", "offline_intake.bin"),
                                item.payloadJson.optString("mimeType", ""),
                                raw,
                                item.payloadJson.optBoolean("preferBankStatementParser", false),
                                item.payloadJson.optString("note", ""),
                                item.payloadJson.optString("sourceTag", "OFFLINE_OUTBOX_FLUSH"),
                                isEn, null
                        );
                        if (up.ok && !up.queuedOffline) {
                            ResourceBlobCacheV96.deleteOutboxBlob(ctx, item.blobCacheKey);
                            vault.removeOutboxAction(item.rowId);
                            flushedCount++;
                        } else if (up.sessionRevoked) {
                            break;
                        }
                        continue;
                    }

                    JSONObject req = new JSONObject(item.payloadJson.toString());
                    req.put("action", item.actionName);
                    RelayApiClient.attachSessionContext(ctx, req, session, item.entityCode);
                    if (!item.blobCacheKey.isEmpty()) {
                        String b64 = ResourceBlobCacheV96.readOutboxBase64Blob(ctx, item.blobCacheKey);
                        req.put("fileBase64", b64);
                    }
                    JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            ctx, req, RelayApiClient.UPLOAD_READ_TIMEOUT_MS);
                    if (RelayApiClient.isRevokedResponse(resp)) {
                        break;
                    }
                    if (resp.optBoolean("ok", false)) {
                        if (!item.blobCacheKey.isEmpty()) {
                            ResourceBlobCacheV96.deleteOutboxBlob(ctx, item.blobCacheKey);
                        }
                        vault.removeOutboxAction(item.rowId);
                        flushedCount++;
                    } else {
                        vault.markOutboxRetryError(item.rowId, resp.optString("message", "Rejected"));
                    }
                } catch (IOException netAgain) {
                    break;
                } catch (Exception itemErr) {
                    vault.markOutboxRetryError(item.rowId, itemErr.getMessage());
                }
            }
        } finally {
            sOutboxFlushBusy = false;
        }
        return flushedCount;
    }
}
