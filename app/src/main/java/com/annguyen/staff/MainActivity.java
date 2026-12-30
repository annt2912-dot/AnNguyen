package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ban lam viec Trung tam Nhan vien An Nguyen v2.0.0 (Build 10 - Dong bo WebScript v9.6):
 * - Mo nhanh tu Co so du lieu tam ma hoa SQLite (Mail 15 ngay & Tai nguyen 1 thang / 30 ngay),
 *   sau do dong bo vi sai 1 luot ngam phia sau (V96SyncAndUploadEngine.syncSmartDeltaBundleV96).
 * - Duy tri phien tuong tac lien tuc khi nguoi dung cham thao tac tren giao dien (SESS_13A).
 * - Chia giao dien dong theo dung 7 vai tro RBAC_13B (ROOT_ADMIN, ADMIN, ACCOUNTANT, SALE,
 *   WAREHOUSE, TECHNICIAN, CSKH) — an so lieu tai chinh nhay cam doi voi Thu kho / Ky thuat vien.
 * - Tich hop Trung tam Duyet Mail Cong ty (@annguyenmed.vn) tai san 15 ngay + Trinh/Duyet BGD,
 *   Cong 1 Kenh Upload Tap trung (>10MB/4MB), Lien ket XML -> BCTC & e-GP, Kho WMS, AMIS va QR Login.
 * - An kin thong tin may chu va Link ket noi; hien thi DUY NHAT 01 nut bam "Kiem tra cap nhat"
 *   ket hop tu dong chay ngam kiem tra phien ban moi moi 4 tieng.
 */
public final class MainActivity extends Activity {

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_BG = Color.parseColor("#F2F6F8");
    private static final int COLOR_CARD = Color.WHITE;
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");
    private static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    private static final int COLOR_WARN = Color.parseColor("#B54708");
    private static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService otaExecutor = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private volatile boolean silentOtaInFlight = false;
    private volatile boolean deltaSyncInFlight = false;
    private volatile boolean mailPreloadTriggeredThisSession = false;

    private final StealthUpdateButtonHelper.OnSessionRevokedListener revokedCallback =
            new StealthUpdateButtonHelper.OnSessionRevokedListener() {
                @Override
                public void onSessionRevoked(String cleanReason) {
                    SecureSessionStore.clearSessionAndPin(MainActivity.this);
                    redirectToAuth(false, cleanReason);
                }
            };

    private final Runnable fourHourForegroundRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) return;
            executeSilentFourHourCheck();
            scheduleNextForegroundFourHourTick();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(COLOR_NAVY);
        }
        StaffConfig.purgeLegacyCustomOverrides(this);
        OtaUpdateManager.scheduleNextFourHourBackgroundCheck(this);

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null) {
            RelayApiClient.hydrateRamFromLocalVault30d(this, sess);
        }
        rebuildWorkspaceUi();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null) setIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(true, null);
            return;
        }
        SecureSessionStore.markUnlockedNow(this);
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }

        // 1. Hien thi ngay tu DB tam 30 ngay & Mail 15 ngay
        RelayApiClient.hydrateRamFromLocalVault30d(this, sess);
        rebuildWorkspaceUi();

        AppPermissionsHelper.promptBasicPermissionsOnStartupIfNeeded(this);
        OtaUpdateManager.scheduleNextFourHourBackgroundCheck(this);
        scheduleNextForegroundFourHourTick();

        // 2. Neu vua cap quyen cai dat APK trong Cai dat Android va quay lai -> cai dat tiep ngay
        if (StealthUpdateButtonHelper.resumePendingInstallIfPermitted(this)) {
            return;
        }

        // 3. Kiem tra nhip tim phien, dong bo vi sai 1 luot va tai san Mail 15 ngay ngam phia sau
        verifyRemoteSessionHeartbeat();
        runSmartDeltaAndMailPreloadAsync(false);

        boolean openedFromNotif = false;
        Intent curIntent = getIntent();
        if (curIntent != null && curIntent.getBooleanExtra(OtaUpdateManager.EXTRA_FROM_OTA_NOTIFICATION, false)) {
            openedFromNotif = true;
            curIntent.removeExtra(OtaUpdateManager.EXTRA_FROM_OTA_NOTIFICATION);
        }

        OtaUpdateManager.OtaReleaseInfo cachedRel = OtaUpdateManager.getCachedAvailableRelease(this);
        if (cachedRel != null) {
            if (cachedRel.isMandatory || openedFromNotif
                    || !OtaUpdateManager.isOptionalUpdateDismissedForSession(this, cachedRel.versionCode)) {
                StealthUpdateButtonHelper.showStealthUpdateModal(this, cachedRel, otaExecutor, revokedCallback);
            }
        } else if (OtaUpdateManager.shouldRunSilentStartupCheck(this) && !silentOtaInFlight) {
            executeSilentFourHourCheck();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && ev.getAction() == MotionEvent.ACTION_DOWN) {
            RelayApiClient.touchSlidingSessionIfNeededAsync(this);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!isFinishing()) rebuildWorkspaceUi();
    }

    private void scheduleNextForegroundFourHourTick() {
        uiHandler.removeCallbacks(fourHourForegroundRunnable);
        long delayMs = OtaUpdateManager.computeDelayToNextFourHourMs() + 1500L;
        uiHandler.postDelayed(fourHourForegroundRunnable, delayMs);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(fourHourForegroundRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        SecureSessionStore.markAppBackgroundedNow(this);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        StealthUpdateButtonHelper.dismissActiveModalQuietly();
        ioExecutor.shutdownNow();
        otaExecutor.shutdownNow();
        super.onDestroy();
    }

    private void redirectToAuth(boolean forceUnlock, String revokedReason) {
        StealthUpdateButtonHelper.dismissActiveModalQuietly();
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, forceUnlock);
        if (revokedReason != null && !revokedReason.isEmpty()) {
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON, revokedReason);
        }
        startActivity(i);
        finish();
    }

    // =========================================================================
    // 1. Dong Bo Ngam Vi Sai 30 Ngay, Tai San Mail 15 Ngay & Check 4 Tieng
    // =========================================================================

    private void verifyRemoteSessionHeartbeat() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) return;
        final boolean isEn = StaffConfig.isEnglish(this);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final RelayApiClient.HeartbeatResult hb =
                        RelayApiClient.checkSessionHeartbeat(MainActivity.this, sess, isEn);
                if (hb.revoked) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, hb.message);
                        }
                    });
                } else if (hb.ok && hb.latestOtaVersionCode > StaffConfig.APP_VERSION_CODE && !silentOtaInFlight) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !silentOtaInFlight) executeSilentFourHourCheck();
                        }
                    });
                }
            }
        });
    }

    private void runSmartDeltaAndMailPreloadAsync(final boolean userRequestedRefresh) {
        if (deltaSyncInFlight) return;
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) return;
        final boolean isEn = StaffConfig.isEnglish(this);
        final boolean shouldPreloadMail = userRequestedRefresh || !mailPreloadTriggeredThisSession;

        deltaSyncInFlight = true;
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                StaffLocalVaultDbV96.getInstance(MainActivity.this)
                        .purgeExpiredMail15dAndResources30d(MainActivity.this);

                final V96SyncAndUploadEngine.DeltaSyncResult delta =
                        V96SyncAndUploadEngine.syncSmartDeltaBundleV96(
                                MainActivity.this, sess, sess.activeEntity, isEn);

                if (!delta.sessionRevoked && shouldPreloadMail && !sess.offlineDemoMode) {
                    mailPreloadTriggeredThisSession = true;
                    V96SyncAndUploadEngine.prefetchCompanyMail15Days(
                            MainActivity.this, sess, "", false, isEn);
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        deltaSyncInFlight = false;
                        if (isFinishing()) return;
                        if (delta.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, delta.message);
                            return;
                        }
                        rebuildWorkspaceUi();
                        if (userRequestedRefresh) {
                            Toast.makeText(MainActivity.this,
                                    isEn ? "✓ Synced workspace & 15-day company mail."
                                            : "✓ Đã đồng bộ vi sai bàn làm việc & tải sẵn Mail 15 ngày.",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private void executeSilentFourHourCheck() {
        if (silentOtaInFlight) return;
        silentOtaInFlight = true;
        otaExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.CheckResult res =
                        OtaUpdateManager.runSilentFourHourCheck(MainActivity.this, false);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        silentOtaInFlight = false;
                        if (isFinishing()) return;
                        if (res.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        rebuildWorkspaceUi();
                        if (res.updateAvailable && res.releaseInfo != null) {
                            OtaUpdateManager.OtaReleaseInfo rel = res.releaseInfo;
                            if (rel.isMandatory
                                    || !OtaUpdateManager.isOptionalUpdateDismissedForSession(MainActivity.this, rel.versionCode)) {
                                StealthUpdateButtonHelper.showStealthUpdateModal(
                                        MainActivity.this, rel, otaExecutor, revokedCallback);
                            }
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // 2. Navigation Openers
    // =========================================================================

    private void openCompanyMailAtTab(int tabIndex) {
        Intent i = new Intent(this, CompanyMailMobileActivity.class);
        i.putExtra(CompanyMailMobileActivity.EXTRA_INITIAL_TAB, tabIndex);
        startActivity(i);
    }

    private void openUnifiedV96HubAtTab(int tabIndex) {
        Intent i = new Intent(this, UnifiedOneChannelAndWmsActivity.class);
        i.putExtra(UnifiedOneChannelAndWmsActivity.EXTRA_INITIAL_TAB, tabIndex);
        startActivity(i);
    }

    private void openManagerApprovalWithFocus(int initialTab, String focusRequestId) {
        Intent i = new Intent(this, ManagerApprovalActivity.class);
        i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusRequestId != null && !focusRequestId.isEmpty()) {
            i.putExtra(ManagerApprovalActivity.EXTRA_FOCUS_REQUEST_ID, focusRequestId);
        }
        startActivity(i);
    }

    private void openAccountingDeskWithFocus(int initialTab, String focusRecordId) {
        Intent i = new Intent(this, AccountingDeskActivity.class);
        i.putExtra(AccountingDeskActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusRecordId != null && !focusRecordId.isEmpty()) {
            i.putExtra(AccountingDeskActivity.EXTRA_FOCUS_RECORD_ID, focusRecordId);
        }
        startActivity(i);
    }

    private void openCsTechLookupWithFocus(int initialTab, String focusRecordId) {
        Intent i = new Intent(this, CsTechLookupActivity.class);
        i.putExtra(CsTechLookupActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusRecordId != null && !focusRecordId.isEmpty()) {
            i.putExtra(CsTechLookupActivity.EXTRA_FOCUS_RECORD_ID, focusRecordId);
        }
        startActivity(i);
    }

    private void openDriveVoucherScreen(int initialMode) {
        Intent i = new Intent(this, DriveVoucherActivity.class);
        i.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, initialMode);
        startActivity(i);
    }

    private void openPortalWebView(int initialMode) {
        Intent i = new Intent(this, PortalWebViewActivity.class);
        i.putExtra(PortalWebViewActivity.EXTRA_INITIAL_MODE, initialMode);
        startActivity(i);
    }

    private void openChangePinScreen() {
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_CHANGE_PIN, true);
        startActivity(i);
    }

    private void showQrQuickApproveWebWinAppDialog(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        final EditText etCode = new EditText(this);
        etCode.setSingleLine(true);
        etCode.setHint(isEn ? "Enter 6-char Pairing Code or QR Challenge ID..." : "Nhập Mã ghép nối 6 ký tự trên màn hình Web / WinApp...");
        etCode.setPadding(dp(14), dp(10), dp(14), dp(10));

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "📲 Approve Web / WinApp Login" : "📲 Mở khóa Nhanh Web / WinApp 1 Chạm")
                .setMessage(isEn
                        ? "Enter the 6-character pairing code displayed on your PC screen to unlock your Web Portal or WinApp session instantly."
                        : "Nhập mã ghép nối 6 ký tự đang hiển thị trên màn hình máy tính để đăng nhập nhanh AdminPortal hoặc WinApp mà không cần gõ mật khẩu.")
                .setView(etCode)
                .setPositiveButton(isEn ? "✅ Authorize Login" : "✅ Cấp quyền Đăng nhập", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String code = etCode.getText().toString().trim().toUpperCase(Locale.US);
                        if (code.isEmpty()) return;
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final JSONObject res = V96SyncAndUploadEngine.approveWebOrWinAppQrLogin(
                                        MainActivity.this, sess, code, isEn);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing()) return;
                                        boolean ok = res != null && res.optBoolean("ok", false);
                                        String msg = res != null ? res.optString("message", "") : "";
                                        if (msg.isEmpty()) {
                                            msg = ok
                                                    ? (isEn ? "✓ Authorized PC session!" : "✓ Đã mở khóa phiên làm việc trên máy tính!")
                                                    : (isEn ? "Pairing code expired or invalid." : "Mã ghép nối không hợp lệ hoặc đã hết hạn.");
                                        }
                                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    private void routeTodoInboxAction(
            SecureSessionStore.StaffSession sess,
            StaffModels.TodoInboxItem item,
            boolean isEn) {
        if (item == null || sess == null) return;
        if (!"BOTH".equalsIgnoreCase(item.entityCode)
                && !item.entityCode.equalsIgnoreCase(sess.activeEntity)
                && sess.canAccessEntity(item.entityCode)) {
            SecureSessionStore.updateActiveEntity(this, item.entityCode);
        }
        String t = item.actionTarget;
        String ref = item.referenceId;
        if (StaffModels.TODO_TARGET_ACC_UNMATCHED_BANK.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_BANK_UNMATCHED, ref);
        } else if (StaffModels.TODO_TARGET_ACC_EINVOICE_PUSH.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_EINVOICE_DRAFTS, ref);
        } else if (StaffModels.TODO_TARGET_ACC_TAX_LEDGER.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_TAX_LEDGER_KCT, ref);
        } else if (StaffModels.TODO_TARGET_ACC_RECEIVABLES.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_RECEIVABLES_BBNT, ref);
        } else if (StaffModels.TODO_TARGET_DRIVE_MISSING_BBNT.equals(t)) {
            Intent drv = new Intent(this, DriveVoucherActivity.class);
            drv.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, DriveVoucherActivity.MODE_DRIVE_UPLOAD);
            drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_VOUCHER_TYPE, StaffModels.VOUCHER_BBNT);
            if (!item.customerHint.isEmpty()) drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_CUSTOMER, item.customerHint);
            if (!ref.isEmpty()) drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_RELATED_CODE, ref);
            startActivity(drv);
        } else if (StaffModels.TODO_TARGET_MGR_ESCALATED_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_ESCALATED, ref);
        } else if (StaffModels.TODO_TARGET_MGR_REPLACE_PC_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_REPLACE_PC, ref);
        } else if (StaffModels.TODO_TARGET_MGR_OPEN_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_OPEN_QUEUE, ref);
        } else if (StaffModels.TODO_TARGET_PORTAL_WORD_A4.equals(t)) {
            openPortalWebView(PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
        } else if (StaffModels.TODO_TARGET_CSTECH_ESCALATED.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_ESCALATED, ref);
        } else if (StaffModels.TODO_TARGET_CSTECH_REPLACE_PC.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_REPLACE_PC, ref);
        } else if (StaffModels.TODO_TARGET_CSTECH_TRIALS.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_TRIALS, ref);
        } else if (StaffModels.TODO_TARGET_CSTECH_WARRANTIES.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_WARRANTIES, ref);
        } else {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_OPEN_PENDING, ref);
        }
    }

    // =========================================================================
    // 3. Role-Adaptive Workspace Layout (4 Nhom Vai Tro RBAC_13B v9.6)
    // =========================================================================

    private void rebuildWorkspaceUi() {
        StaffConfig.purgeLegacyCustomOverrides(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        root.addView(buildTopHeader(sess, isEn));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(26));

        // Card A (Moi nhan su): Trung tam Mail Cong ty (@annguyenmed.vn) 15 ngay & 1 Kenh Upload / WMS
        body.addView(buildCompanyMailAndOneChannelHubCard(sess, isEn), cardLayoutParams());

        StaffModels.DualEntityExecutiveSnapshot execSnap = RelayApiClient.getCachedDualEntitySnapshot();
        StaffModels.CsTechWorkspaceSnapshot csSnap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot accSnap = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);

        // Card B: Hop viec hom nay theo vai tro (To-Do Inbox)
        if (!StaffConfig.V96_ROLE_WAREHOUSE.equals(sess.v96Role)) {
            List<StaffModels.TodoInboxItem> todoItems = ExecutiveTodoHelper.buildRoleBasedTodoInbox(
                    sess, execSnap, csSnap, accSnap, isEn);
            String lastSyncHm = (execSnap != null && execSnap.ok) ? execSnap.fetchedAtHm
                    : ((accSnap != null && accSnap.ok) ? accSnap.fetchedAtHm
                    : ((csSnap != null && csSnap.ok) ? csSnap.fetchedAtHm : ""));
            body.addView(ExecutiveTodoHelper.buildTodoInboxCardView(
                    this, sess, todoItems, lastSyncHm, sess.offlineDemoMode, isEn,
                    new ExecutiveTodoHelper.TodoActionListener() {
                        @Override
                        public void onTodoItemClicked(StaffModels.TodoInboxItem item) {
                            routeTodoInboxAction(sess, item, isEn);
                        }

                        @Override
                        public void onRefreshInboxRequested() {
                            runSmartDeltaAndMailPreloadAsync(true);
                        }
                    }
            ), cardLayoutParams());
        }

        // Card C (Chi BGD / Admin & Ke toan): Dong tien Song song 2 Phap nhan
        if (sess.canViewExecutiveDual()) {
            body.addView(ExecutiveTodoHelper.buildDualEntityExecutiveCardView(
                    this, sess, execSnap, isEn,
                    new Runnable() {
                        @Override
                        public void run() {
                            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_BANK_ALL, "");
                        }
                    }
            ), cardLayoutParams());
        }

        // Card D: Chuyen doi Phap nhan An Nguyen <-> Nam Thanh
        body.addView(buildEntityWorkspaceCard(sess, isEn), cardLayoutParams());

        // Card E: Cac phan khu chuyen biet theo 4 nhom vai tro RBAC_13B
        if (sess.canApproveBgd()) {
            body.addView(buildManagerExecutiveCard(sess, isEn), cardLayoutParams());
        }
        if (sess.canAccountingAndAmis()) {
            body.addView(buildAccountingAndAmisCard(sess, isEn), cardLayoutParams());
        }
        if (!StaffConfig.V96_ROLE_WAREHOUSE.equals(sess.v96Role)) {
            body.addView(buildCsTechWorkspaceCard(sess, isEn), cardLayoutParams());
        }
        if (!sess.isFieldEngineerOrWarehouseOnly()) {
            body.addView(buildPortalAndWordA4Card(sess, isEn), cardLayoutParams());
        }

        // Card F: Bao mat Dien thoai + DUY NHAT 01 Nut "Kiem tra cap nhat" (0 thong tin OTA/Relay)
        body.addView(buildStealthSecurityAndSingleUpdateFooterCard(sess, isEn), cardLayoutParams());

        root.addView(body);
        scroll.addView(root);
        setContentView(scroll);
    }

    private LinearLayout.LayoutParams cardLayoutParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        return lp;
    }

    private View buildTopHeader(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(16), dp(15), dp(16), dp(15));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvRolePill = new TextView(this);
        tvRolePill.setText("👤 " + StaffConfig.getRoleShortBadge(sess.v96Role, isEn));
        tvRolePill.setTextColor(Color.WHITE);
        tvRolePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvRolePill.setTypeface(Typeface.DEFAULT_BOLD);
        tvRolePill.setPadding(dp(10), dp(4), dp(10), dp(4));
        tvRolePill.setBackground(roundedBox(Color.parseColor("#185F7F"), 8, COLOR_GOLD, 1));
        topRow.addView(tvRolePill);

        topRow.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));

        Button btnQr = createHeaderActionBtn("📲 QR PC");
        btnQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQrQuickApproveWebWinAppDialog(sess, isEn);
            }
        });
        topRow.addView(btnQr);

        Button btnLang = createHeaderActionBtn(isEn ? "🌐 VI" : "🌐 EN");
        LinearLayout.LayoutParams lpLang = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpLang.leftMargin = dp(5);
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffConfig.setAppLang(MainActivity.this, isEn ? "vi" : "en");
                rebuildWorkspaceUi();
            }
        });
        topRow.addView(btnLang, lpLang);

        Button btnLock = createHeaderActionBtn(isEn ? "🔒 Lock" : "🔒 Khóa");
        LinearLayout.LayoutParams lpLock = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpLock.leftMargin = dp(5);
        btnLock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SecureSessionStore.lockImmediately(MainActivity.this);
                redirectToAuth(true, null);
            }
        });
        topRow.addView(btnLock, lpLock);
        header.addView(topRow);

        TextView tvEntityName = new TextView(this);
        tvEntityName.setText(LegalInfo.getEntityDisplayName(sess.activeEntity));
        tvEntityName.setTextColor(COLOR_GOLD);
        tvEntityName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tvEntityName.setTypeface(Typeface.DEFAULT_BOLD);
        tvEntityName.setPadding(0, dp(9), 0, dp(2));
        header.addView(tvEntityName);

        TextView tvStaffName = new TextView(this);
        tvStaffName.setText(sess.fullName + "  (" + sess.account + ")");
        tvStaffName.setTextColor(Color.WHITE);
        tvStaffName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f);
        tvStaffName.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(tvStaffName);

        TextView tvSub = new TextView(this);
        tvSub.setText(StaffConfig.getV96RoleDisplayName(sess.v96Role, isEn)
                + " · v" + StaffConfig.APP_SEMVER
                + " · " + SecureSessionStore.getOrCreateDeviceInstallId(this));
        tvSub.setTextColor(Color.parseColor("#CBE4EE"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvSub.setPadding(0, dp(3), 0, 0);
        header.addView(tvSub);

        return header;
    }

    // =========================================================================
    // Card A: Mail Cong Ty 15 Ngay (@annguyenmed.vn) + 1 Kenh Upload / XML / WMS
    // =========================================================================

    private View buildCompanyMailAndOneChannelHubCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.addView(createSectionTitle(isEn
                        ? "⚡ Company Mail (15d) & 1-Channel ERP Hub"
                        : "⚡ Mail Công ty (Lưu sẵn 15 ngày) & 1 Kênh ERP v9.6"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSyncAll = createSecondaryActionBtn(isEn ? "🔄 Sync" : "🔄 Đồng bộ");
        btnSyncAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSmartDeltaAndMailPreloadAsync(true);
            }
        });
        headRow.addView(btnSyncAll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(31)));
        card.addView(headRow);

        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(this);
        int unreadMail = vault.getUnreadCachedMailCount15d(this, sess.account);
        int readyMail = vault.getTotalCachedMailBodiesCount15d(this, sess.account);
        int outboxCnt = vault.getPendingOutboxCount(sess.account);
        int mailDays = StaffConfig.getConfiguredMailPrefetchDays(this);

        JSONObject bgdWrap = RelayApiClient.getCachedExtraV96ScopeJson(
                this, sess.account, StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS);
        int pendingBgd = 0;
        if (bgdWrap != null) {
            JSONArray arr = bgdWrap.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null && "PENDING_BGD".equalsIgnoreCase(r.optString("status", ""))) {
                        pendingBgd++;
                    }
                }
            }
        }

        String mailBadge = unreadMail > 0
                ? (isEn ? ("UNREAD · " + unreadMail) : ("CHƯA ĐỌC · " + unreadMail))
                : (isEn ? ("OFFLINE " + mailDays + "D · " + readyMail) : ("LƯU SẴN · " + readyMail + " THƯ"));

        View tileMail = createModuleTile(
                isEn ? "✉️ Browse Company Mail (@annguyenmed.vn)"
                        : "✉️ Duyệt Mail Công ty (@annguyenmed.vn — Đọc nhanh)",
                isEn ? ("Preloaded " + mailDays + "-day personal & shared mailboxes (info@, order@...), dynamic signature & BGD approval.")
                        : ("Tải sẵn toàn bộ thư " + mailDays + " ngày (hộp thư cá nhân & dùng chung info@, order@...), chữ ký động & trình BGĐ."),
                mailBadge
        );
        tileMail.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCompanyMailAtTab(CompanyMailMobileActivity.TAB_INBOX);
            }
        });
        card.addView(tileMail);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpR1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpR1.topMargin = dp(8);
        row1.setLayoutParams(lpR1);

        Button btnBgdMail = createKpiMiniBtn(
                isEn ? ("🏛️ Mail BGD (" + pendingBgd + ")") : ("🏛️ Duyệt Mail BGĐ (" + pendingBgd + ")"),
                pendingBgd > 0 ? Color.parseColor("#FFFAEB") : Color.parseColor("#F4F8FA"),
                pendingBgd > 0 ? COLOR_WARN : COLOR_NAVY
        );
        btnBgdMail.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCompanyMailAtTab(CompanyMailMobileActivity.TAB_BGD_APPROVALS);
            }
        });

        Button btnOneCh = createKpiMiniBtn(
                isEn ? ("📥 1-Channel Upload" + (outboxCnt > 0 ? " (" + outboxCnt + ")" : ""))
                        : ("📥 1 Kênh Upload" + (outboxCnt > 0 ? " (" + outboxCnt + ")" : "")),
                Color.parseColor("#ECFDF3"),
                COLOR_SUCCESS
        );
        btnOneCh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedV96HubAtTab(UnifiedOneChannelAndWmsActivity.TAB_ONE_CHANNEL_UPLOAD);
            }
        });

        row1.addView(btnBgdMail, kpiGridCellParams(true));
        row1.addView(btnOneCh, kpiGridCellParams(false));
        card.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpR2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpR2.topMargin = dp(6);
        row2.setLayoutParams(lpR2);

        Button btnXmlEgp = createKpiMiniBtn(
                isEn ? "📊 XML · BCTC/e-GP" : "📊 XML · BCTC/Thầu",
                Color.parseColor("#F4F3FF"), COLOR_PURPLE);
        btnXmlEgp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedV96HubAtTab(UnifiedOneChannelAndWmsActivity.TAB_XML_BCTC_EGP);
            }
        });

        Button btnWms = createKpiMiniBtn(
                isEn ? "🏭 Warehouse WMS" : "🏭 Kho Hàng WMS",
                Color.parseColor("#EEF6F8"), COLOR_TEAL);
        btnWms.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedV96HubAtTab(UnifiedOneChannelAndWmsActivity.TAB_WMS_WAREHOUSE);
            }
        });

        Button btnVault30d = createKpiMiniBtn(
                isEn ? "🗂️ 30-Day Cache" : "🗂️ Kho Tạm 30 Ngày",
                Color.parseColor("#F4F8FA"), COLOR_TEXT_DARK);
        btnVault30d.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedV96HubAtTab(UnifiedOneChannelAndWmsActivity.TAB_CACHED_30D_VAULT);
            }
        });

        row2.addView(btnXmlEgp, kpiGridCellParams(true));
        row2.addView(btnWms, kpiGridCellParams(true));
        row2.addView(btnVault30d, kpiGridCellParams(false));
        card.addView(row2);

        return card;
    }

    // =========================================================================
    // Card D: Dual Legal Entity Switcher (An Nguyen <-> Nam Thanh)
    // =========================================================================

    private View buildEntityWorkspaceCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🏢 Active Legal Entity Workspace"
                : "🏢 Không gian Pháp nhân Đang làm việc"));

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setPadding(0, dp(8), 0, dp(10));

        boolean isAnActive = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(sess.activeEntity);
        Button btnAn = createEntityToggleBtn("An Nguyên · 0317818605", isAnActive,
                sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN));
        Button btnNt = createEntityToggleBtn("Nam Thanh · 0318438162", !isAnActive,
                sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH));

        btnAn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN)) return;
                SecureSessionStore.updateActiveEntity(MainActivity.this, LegalInfo.ENTITY_CODE_AN_NGUYEN);
                rebuildWorkspaceUi();
                runSmartDeltaAndMailPreloadAsync(false);
            }
        });
        btnNt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH)) return;
                SecureSessionStore.updateActiveEntity(MainActivity.this, LegalInfo.ENTITY_CODE_NAM_THANH);
                rebuildWorkspaceUi();
                runSmartDeltaAndMailPreloadAsync(false);
            }
        });

        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpL.rightMargin = dp(6);
        toggleRow.addView(btnAn, lpL);
        toggleRow.addView(btnNt, new LinearLayout.LayoutParams(0, dp(40), 1f));
        card.addView(toggleRow);

        final String fullCorpName = LegalInfo.getEntityDisplayName(sess.activeEntity);
        final String taxId = LegalInfo.getEntityTaxId(sess.activeEntity);
        final String regAddr = isAnActive ? LegalInfo.AN_REGISTERED_ADDRESS : LegalInfo.NT_REGISTERED_ADDRESS;
        final String bankLine = LegalInfo.getEntityBankSummary(sess.activeEntity);
        final String invEmail = isAnActive ? LegalInfo.AN_EMAIL_INVOICE : LegalInfo.NT_EMAIL_INVOICE;

        TextView tvSummary = new TextView(this);
        tvSummary.setTextColor(COLOR_TEXT_DARK);
        tvSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f);
        tvSummary.setBackground(roundedBox(Color.parseColor("#F3F8FA"), 10, Color.parseColor("#D0E1E9"), 1));
        tvSummary.setPadding(dp(12), dp(9), dp(12), dp(9));
        tvSummary.setText("• " + fullCorpName
                + "\n• MST: " + taxId + "  |  Email HĐ: " + invEmail
                + "\n• " + (isEn ? "Address: " : "Địa chỉ thuế: ") + regAddr
                + "\n• " + (isEn ? "Bank: " : "Ngân hàng: ") + bankLine);
        card.addView(tvSummary);

        Button btnCopyCorp = createSecondaryActionBtn(isEn
                ? "📋 Copy Billing & Bank Info (Zalo/Email)"
                : "📋 Chép TT Xuất Hóa đơn & Số TK gửi khách");
        LinearLayout.LayoutParams lpCopy = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lpCopy.topMargin = dp(8);
        btnCopyCorp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard("AnNguyen_Legal_Info",
                        fullCorpName + "\nMã số thuế: " + taxId + "\nĐịa chỉ: " + regAddr
                                + "\nTài khoản: " + bankLine + "\nEmail hóa đơn: " + invEmail,
                        isEn ? "Copied corporate & bank details!" : "Đã chép thông tin pháp nhân & tài khoản!");
            }
        });
        card.addView(btnCopyCorp, lpCopy);
        return card;
    }

    // =========================================================================
    // Card E1..E4: Role-Based Modules (Manager, Accounting/AMIS, Sales/CS/Tech, A4)
    // =========================================================================

    private View buildManagerExecutiveCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "👔 Director & Remote ANM4 Signing Desk"
                : "👔 Bàn Điều hành & Ký duyệt từ xa (Ban Giám đốc)"));

        StaffModels.CsTechWorkspaceSnapshot mgrSnap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot accSnap = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        int escalatedCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.escalatedManagerCount : 0;
        int openSignCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.getTotalOpenQueueCount() : 0;
        int swapCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.replacePcCount : 0;
        int revCnt = (accSnap != null && accSnap.ok) ? accSnap.revokedKeys.size() : 0;

        View tileMgrInbox = createModuleTile(
                isEn ? "📥 Escalated Staff Tickets & Price Approvals"
                        : "📥 Hồ sơ Nhân viên Trình duyệt & Xin giá [GIA_HD:...]",
                isEn ? "Review escalated requests and sign ANM4 remotely with Director PIN."
                        : "Xem ghi chú đề xuất nhân viên trình lên và nhập Mã PIN Ký số ANM4 phê duyệt ngay.",
                escalatedCnt > 0 ? (isEn ? ("PENDING · " + escalatedCnt) : ("CHỜ DUYỆT · " + escalatedCnt)) : "MỞ NGAY"
        );
        tileMgrInbox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_ESCALATED, "");
            }
        });
        card.addView(tileMgrInbox);

        View tileSignAnm4 = createModuleTile(
                isEn ? "✍️ 1-Tap ANM4 Remote Signing (Issue / Replace PC / Revoke)"
                        : "✍️ Ký duyệt 1 chạm Cấp License ANM4 / Đổi PC / Thu hồi Key",
                isEn ? "Zero-storage PIN unlocks sealed bundle to issue licenses or revoke keys."
                        : "Nhập PIN ký số không lưu trữ để cấp phép bản quyền, đổi PC bảo hành 0 đ hoặc thu hồi Key.",
                openSignCnt > 0 ? (isEn ? ("OPEN · " + openSignCnt) : ("CHỜ KÝ · " + openSignCnt)) : "KÝ DUYỆT"
        );
        tileSignAnm4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_OPEN_QUEUE, "");
            }
        });
        card.addView(tileSignAnm4);

        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpS.topMargin = dp(8);
        subRow.setLayoutParams(lpS);

        Button btnSwap = createSecondaryActionBtn(isEn ? ("🔄 PC Swaps (" + swapCnt + ")") : ("🔄 Đổi PC (" + swapCnt + ")"));
        btnSwap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_REPLACE_PC, "");
            }
        });
        Button btnRev = createSecondaryActionBtn(isEn ? ("🚫 Revoked (" + revCnt + ")") : ("🚫 Thu hồi (" + revCnt + ")"));
        btnRev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_REVOKED_KEYS, "");
            }
        });
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpL.rightMargin = dp(6);
        subRow.addView(btnSwap, lpL);
        subRow.addView(btnRev, new LinearLayout.LayoutParams(0, dp(38), 1f));
        card.addView(subRow);
        return card;
    }

    private View buildAccountingAndAmisCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🧾 Accounting · Multi-Bank · AMIS & E-Invoice"
                : "🧾 Kế toán · Đa Ngân hàng · AMIS TT99 & Hóa đơn KCT"));

        StaffModels.AccountingWorkspaceSnapshot acc = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        final int unmCnt = (acc != null && acc.ok) ? acc.unmatchedBankCount : 0;
        int pendEinv = (acc != null && acc.ok) ? acc.pendingEinvoiceCount : 0;
        int noBbnt = (acc != null && acc.ok) ? acc.missingBbntCount : 0;

        JSONObject amisObj = RelayApiClient.getCachedExtraV96ScopeJson(
                this, sess.account, StaffLocalVaultDbV96.scopeAmisBrief(sess.activeEntity));
        JSONArray payReqs = amisObj != null ? amisObj.optJSONArray("paymentRequests") : null;
        int payReqCnt = payReqs != null ? payReqs.length() : 0;

        View tileBank = createModuleTile(
                isEn ? "🏦 Multi-Bank Credit Ledger & Manual Reconciliation"
                        : "🏦 Sổ Giao dịch Ngân hàng (ACB/MB/TCB...) & Khớp lệnh",
                isEn ? "Reconcile bank transfers and import Excel bank statements via 1-Channel Hub."
                        : "Đối soát báo Có tự động/thủ công và nạp sao kê Excel đa ngân hàng qua 1 Kênh Upload.",
                unmCnt > 0 ? (isEn ? ("UNMATCHED · " + unmCnt) : ("CHỜ KHỚP · " + unmCnt)) : "MỞ SỔ"
        );
        tileBank.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskWithFocus(unmCnt > 0
                        ? AccountingDeskActivity.TAB_BANK_UNMATCHED
                        : AccountingDeskActivity.TAB_BANK_ALL, "");
            }
        });
        card.addView(tileBank);

        View tileEinv = createModuleTile(
                isEn ? "☁️ 50-Col KCT E-Invoice Drafts & Tax_Ledger_KCT"
                        : "☁️ Hóa đơn Nháp 50 cột KCT & Sổ Thuế Phần mềm",
                isEn ? ("AMIS Payment Requests cached: " + payReqCnt + " · Verify Buyer Tax ID & push drafts.")
                        : ("Đề nghị chi AMIS lưu tạm: " + payReqCnt + " phiếu · Kiểm tra MST/ĐVQHNS & đẩy hóa đơn nháp."),
                pendEinv > 0 ? (isEn ? ("PENDING · " + pendEinv) : ("CHỜ ĐẨY · " + pendEinv)) : "MỞ NGAY"
        );
        tileEinv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskWithFocus(AccountingDeskActivity.TAB_EINVOICE_DRAFTS, "");
            }
        });
        card.addView(tileEinv);

        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpS.topMargin = dp(8);
        subRow.setLayoutParams(lpS);

        Button btnKct = createSecondaryActionBtn(isEn ? "📒 Tax_Ledger_KCT" : "📒 Sổ Thuế KCT");
        btnKct.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskWithFocus(AccountingDeskActivity.TAB_TAX_LEDGER_KCT, "");
            }
        });
        Button btnRec = createSecondaryActionBtn(
                isEn ? ("📑 Receivables (" + noBbnt + " BBNT)") : ("📑 Công nợ & BBNT (" + noBbnt + ")"));
        btnRec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskWithFocus(AccountingDeskActivity.TAB_RECEIVABLES_BBNT, "");
            }
        });
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpL.rightMargin = dp(6);
        subRow.addView(btnKct, lpL);
        subRow.addView(btnRec, new LinearLayout.LayoutParams(0, dp(38), 1f));
        card.addView(subRow);
        return card;
    }

    private View buildCsTechWorkspaceCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🛠️ Sales, Customer Support & Field Engineering"
                : "🛠️ Kinh doanh · CSKH · Kỹ thuật Thiết bị"));

        StaffModels.CsTechWorkspaceSnapshot snap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        int openQ = (snap != null && snap.ok) ? snap.getTotalOpenQueueCount() : 0;
        int remSeats = (snap != null && snap.ok) ? snap.totalRemainingBatchSeats : 0;
        int warCnt = (snap != null && snap.ok) ? snap.warrantiesCount : 0;

        View tileQueue = createModuleTile(
                isEn ? "📋 License Queue (Requests_Queue) & ANM-... Lookup"
                        : "📋 Hàng đợi Bản quyền (Requests_Queue) & Mã máy ANM-...",
                isEn ? "Search ANM-..., create proposal, PC swap & escalate to Director."
                        : "Tra mã thiết bị ANM-..., tạo phiếu đề nghị mới, đổi PC bảo hành & trình Giám đốc.",
                isEn ? ("OPEN · " + openQ) : ("MỞ · " + openQ)
        );
        tileQueue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupWithFocus(CsTechLookupActivity.TAB_ALL_QUEUE, "");
            }
        });
        card.addView(tileQueue);

        View tileWarranty = createModuleTile(
                isEn ? "🏥 Hospital Batch Seats & Serial Warranty Registry"
                        : "🏥 Hợp đồng Lô Bệnh viện & Sổ Bảo hành Serial (" + warCnt + ")",
                isEn ? "Check remaining batch seats, clinical serial warranty & snap BBNT voucher."
                        : "Kiểm tra số suất Hợp đồng Lô, tra cứu hạn bảo hành Serial máy và chụp BBNT.",
                isEn ? (remSeats + " SEATS") : ("CÒN " + remSeats + " SUẤT")
        );
        tileWarranty.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupWithFocus(CsTechLookupActivity.TAB_WARRANTIES, "");
            }
        });
        card.addView(tileWarranty);

        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpS.topMargin = dp(8);
        subRow.setLayoutParams(lpS);

        Button btnTax = createSecondaryActionBtn(isEn ? "🏛️ Tax Lookup (30d)" : "🏛️ Tra MST (Đệm 30 ngày)");
        btnTax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDriveVoucherScreen(DriveVoucherActivity.MODE_TAX_LOOKUP);
            }
        });
        Button btnSnap = createSecondaryActionBtn(isEn ? "📸 Snap BBNT / Serial" : "📸 Chụp BBNT / Serial");
        btnSnap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDriveVoucherScreen(DriveVoucherActivity.MODE_DRIVE_UPLOAD);
            }
        });
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpL.rightMargin = dp(6);
        subRow.addView(btnTax, lpL);
        subRow.addView(btnSnap, new LinearLayout.LayoutParams(0, dp(38), 1f));
        card.addView(subRow);
        return card;
    }

    private View buildPortalAndWordA4Card(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "📄 Word A4 Contract Merge & Split-View Web Workspace"
                : "📄 Trộn Hợp đồng Word A4 & Cổng Điều hành Web v9.6"));

        View tileA4 = createModuleTile(
                isEn ? "📄 Word A4 Contract Preview & Export PDF"
                        : "📄 Xem Bản trộn Hợp đồng Word Khổ A4 & Xuất PDF",
                isEn ? "Inspect contract layout for An Nguyen / Nam Thanh and export A4 PDF."
                        : "Xem trang giấy Hợp đồng A4 chuẩn pháp nhân An Nguyên / Nam Thanh và xuất tệp PDF.",
                isEn ? "A4 PDF" : "XEM A4"
        );
        tileA4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPortalWebView(PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
            }
        });
        card.addView(tileA4);

        Button btnFullWeb = createSecondaryActionBtn(isEn
                ? "🌐 Open Authenticated Web Workspace (v9.6)"
                : "🌐 Mở Giao diện Cổng Điều hành Web v9.6 (Đăng nhập sẵn)");
        LinearLayout.LayoutParams lpW = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(39));
        lpW.topMargin = dp(8);
        btnFullWeb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPortalWebView(PortalWebViewActivity.MODE_LIVE_WEB_PORTAL);
            }
        });
        card.addView(btnFullWeb, lpW);
        return card;
    }

    // =========================================================================
    // Card F: Bao Mat Dien Thoai + DUY NHAT 01 Nut "Kiem tra cap nhat" (An Nguon)
    // =========================================================================

    private View buildStealthSecurityAndSingleUpdateFooterCard(
            final SecureSessionStore.StaffSession sess,
            final boolean isEn) {

        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🛡️ Device Security & Software Version"
                : "🛡️ Bảo mật Thiết bị & Phiên bản Ứng dụng"));

        TextView tvInfo = new TextView(this);
        tvInfo.setTextColor(COLOR_TEXT_MUTED);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
        tvInfo.setPadding(0, dp(6), 0, dp(10));
        String permLine = AppPermissionsHelper.buildPermissionsStatusSummary(this, isEn);
        String nextCheckHm = OtaUpdateManager.formatNextFourHourDisplay();
        tvInfo.setText(isEn
                ? ("• " + permLine + "\n"
                  + "• Current Version: v" + StaffConfig.APP_SEMVER + " · Silent background check every 4 hours (next: " + nextCheckHm + ").\n"
                  + "• Local Workstation DB: 15-day preloaded Mail & 30-day encrypted resource cache.")
                : ("• " + permLine + "\n"
                  + "• Phiên bản hiện tại: v" + StaffConfig.APP_SEMVER + " · Tự chạy ngầm kiểm tra bản mới mỗi 4 tiếng (mốc kế: " + nextCheckHm + ").\n"
                  + "• Kho dữ liệu tạm mã hóa: Tải sẵn Mail 15 ngày & lưu tạm tài nguyên vòng đời 1 tháng."));
        card.addView(tvInfo);

        // DUY NHAT 01 nut bam "Kiem tra cap nhat" (an kin thong tin may chu va link ket noi)
        Button btnSingleCheckUpdate = StealthUpdateButtonHelper.createSingleCheckUpdateButton(
                this, otaExecutor, revokedCallback);
        LinearLayout.LayoutParams lpUpd = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpUpd.bottomMargin = dp(8);
        card.addView(btnSingleCheckUpdate, lpUpd);

        if (!AppPermissionsHelper.hasAllBasicPermissions(this)) {
            Button btnGrantPerms = createSecondaryActionBtn(isEn
                    ? "🔑 Grant Missing Basic OS Permissions"
                    : "🔑 Cấp bổ sung Quyền cơ bản Hệ điều hành");
            LinearLayout.LayoutParams lpPerm = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
            lpPerm.bottomMargin = dp(8);
            btnGrantPerms.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AppPermissionsHelper.requestMissingOrOpenSettings(MainActivity.this);
                }
            });
            card.addView(btnGrantPerms, lpPerm);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnChangePin = createSecondaryActionBtn(isEn ? "🔢 Change PIN" : "🔢 Đổi PIN 6 số");
        btnChangePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openChangePinScreen();
            }
        });

        Button btnLegal = createSecondaryActionBtn(isEn ? "📜 Legal" : "📜 Pháp nhân");
        btnLegal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(LegalInfo.AN_COMPANY_NAME_VI)
                        .setMessage(LegalInfo.buildInternalNoticeText(isEn))
                        .setPositiveButton("OK", null)
                        .show();
            }
        });

        Button btnSignOut = new Button(this);
        btnSignOut.setAllCaps(false);
        btnSignOut.setText(isEn ? "🚪 Sign Out" : "🚪 Đăng xuất");
        btnSignOut.setTextColor(COLOR_DANGER);
        btnSignOut.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnSignOut.setTypeface(Typeface.DEFAULT_BOLD);
        btnSignOut.setBackground(roundedBox(Color.parseColor("#FEE4E2"), 9, Color.parseColor("#FDA29B"), 1));
        btnSignOut.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(isEn ? "Sign Out (Keep PIN & Local Cache)?" : "Đăng xuất (Giữ PIN & Kho dữ liệu tạm)?")
                        .setMessage(isEn
                                ? ("Closes session for " + sess.account + ". Your 6-digit PIN and encrypted local cache (15d Mail & 30d resources) stay ready for instant next login.")
                                : ("Đóng phiên hiện tại của " + sess.account + ". Mã PIN 6 số và cơ sở dữ liệu tạm mã hóa (Mail 15 ngày & tài nguyên 1 tháng) vẫn được giữ trên máy để lần đăng nhập sau mở nhanh."))
                        .setPositiveButton(isEn ? "Sign Out" : "Đăng xuất", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                SecureSessionStore.signOutKeepUserPin(MainActivity.this);
                                redirectToAuth(false, null);
                            }
                        })
                        .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                        .show();
            }
        });

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(40), 1.05f);
        lp1.rightMargin = dp(6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(40), 0.9f);
        lp2.rightMargin = dp(6);
        row.addView(btnChangePin, lp1);
        row.addView(btnLegal, lp2);
        row.addView(btnSignOut, new LinearLayout.LayoutParams(0, dp(40), 0.95f));
        card.addView(row);
        return card;
    }

    // =========================================================================
    // Shared UI Helpers
    // =========================================================================

    private LinearLayout createCardContainer() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(15), dp(14), dp(15), dp(15));
        return card;
    }

    private TextView createSectionTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private View createModuleTile(String title, String subtitle, String badgeText) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#DCE6EC"), 1));
        tile.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        tile.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextColor(COLOR_NAVY);
        tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.9f);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvBadge = new TextView(this);
        tvBadge.setText(badgeText);
        tvBadge.setTextColor(COLOR_TEAL);
        tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.4f);
        tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvBadge.setBackground(roundedBox(Color.parseColor("#E6F4F7"), 6, Color.parseColor("#A3D6E0"), 1));
        top.addView(tvBadge);
        tile.addView(top);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(COLOR_TEXT_MUTED);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
        tvSub.setPadding(0, dp(4), 0, 0);
        tile.addView(tvSub);
        return tile;
    }

    private Button createHeaderActionBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        b.setPadding(dp(9), dp(2),
