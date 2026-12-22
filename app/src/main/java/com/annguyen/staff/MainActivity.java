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
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ban lam viec Di dong Nhan vien An Nguyen (Giai doan 2 - v1.5.0 Official Build 7):
 * - Da xoa bo hoan toan o Trung tam Cap nhat OTA thu cong tren giao dien Ban lam viec.
 * - Tu dong kiem tra OTA chay ngam moi 2 gio 1 lan tinh dung theo moc GIO CHAN dia phuong
 *   (00:00, 02:00, 04:00 ... 22:00) tren luong otaExecutor doc lap, xac thuc 4 chot chan ANMAPK1.
 * - Ngay khi mo ung dung, tu dong goi hop thoai He dieu hanh Android hoi cap quyen co ban
 *   (Thong bao, May anh, Anh chung tu) — giu sach 100% RASP Ngan hang (0 Tro nang, 0 Ve de).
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

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService otaExecutor = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private volatile boolean otaCheckInFlight = false;
    private volatile boolean otaDownloadInFlight = false;
    private boolean pendingAutoInstallOnResume = false;

    private AlertDialog activeOtaDialog = null;

    private final Runnable evenHourForegroundRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) {
                return;
            }
            executeSilentEvenHourOtaCheck();
            scheduleNextForegroundEvenHourTick();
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
        OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(this);
        rebuildWorkspaceUi();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null) {
            setIntent(intent);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(true, null);
            return;
        }
        SecureSessionStore.markUnlockedNow(this);
        rebuildWorkspaceUi();

        // Yeu cau He dieu hanh hoi cap quyen co ban neu phien mo thang vao MainActivity
        AppPermissionsHelper.promptBasicPermissionsOnStartupIfNeeded(this);

        // Dat lich JobScheduler chay ngam + bo hen gio phien mo app dung moc GIO CHAN (00:00, 02:00...)
        OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(this);
        scheduleNextForegroundEvenHourTick();

        NetworkSyncMonitor.ensureRegistered(this);
        NetworkSyncMonitor.setActiveListener(new NetworkSyncMonitor.SyncEventListener() {
            @Override
            public void onBackgroundDeltaSynced(boolean dataChanged, int flushedOutboxCount, String summaryMessage) {
                if (!isFinishing()) {
                    rebuildWorkspaceUi();
                    if (flushedOutboxCount > 0 && summaryMessage != null && !summaryMessage.isEmpty()) {
                        Toast.makeText(MainActivity.this, summaryMessage, Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });
        verifyRemoteSessionHeartbeat();
        warmUpAllRoleSnapshots(false);

        // Tu dong tiep tuc cai APK ngay sau khi nguoi dung vua gat bat "Cho phep tu nguon nay"
        if (pendingAutoInstallOnResume && OtaUpdateManager.canInstallPackagesNow(this)) {
            pendingAutoInstallOnResume = false;
            File readyApk = OtaUpdateManager.getReadyToInstallStagedApk(this);
            if (readyApk != null) {
                launchStagedApkInstaller(readyApk, StaffConfig.isEnglish(this));
                return;
            }
        }

        boolean openedFromNotif = false;
        Intent curIntent = getIntent();
        if (curIntent != null && curIntent.getBooleanExtra(OtaUpdateManager.EXTRA_FROM_OTA_NOTIFICATION, false)) {
            openedFromNotif = true;
            curIntent.removeExtra(OtaUpdateManager.EXTRA_FROM_OTA_NOTIFICATION);
        }

        OtaUpdateManager.OtaReleaseInfo cachedRel = OtaUpdateManager.getCachedAvailableRelease(this);
        if (cachedRel != null) {
            if (cachedRel.isMandatory
                    || openedFromNotif
                    || !OtaUpdateManager.isOptionalUpdateDismissedForSession(this, cachedRel.versionCode)) {
                showOtaUpdateModal(cachedRel);
            }
        }

        if (OtaUpdateManager.shouldRunSilentStartupCheck(this) && !otaCheckInFlight && !otaDownloadInFlight) {
            executeSilentEvenHourOtaCheck();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!isFinishing()) {
            rebuildWorkspaceUi();
        }
    }

    private void scheduleNextForegroundEvenHourTick() {
        NetworkSyncMonitor.setActiveListener(null);
        uiHandler.removeCallbacks(evenHourForegroundRunnable);
        long delayMs = OtaUpdateManager.computeDelayToNextEvenHourMs() + 1500L;
        uiHandler.postDelayed(evenHourForegroundRunnable, delayMs);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(evenHourForegroundRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        SecureSessionStore.markAppBackgroundedNow(this);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        dismissOtaModalQuietly();
        ioExecutor.shutdownNow();
        otaExecutor.shutdownNow();
        super.onDestroy();
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }

    private GradientDrawable roundedBox(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(strokeDp), stroke);
        }
        return gd;
    }

    private void redirectToAuth(boolean forceUnlock, String revokedReason) {
        dismissOtaModalQuietly();
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, forceUnlock);
        if (revokedReason != null && !revokedReason.isEmpty()) {
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON, revokedReason);
        }
        startActivity(i);
        finish();
    }

    private void dismissOtaModalQuietly() {
        if (activeOtaDialog != null) {
            try {
                if (activeOtaDialog.isShowing()) {
                    activeOtaDialog.dismiss();
                }
            } catch (RuntimeException ignored) {
            }
            activeOtaDialog = null;
        }
    }

    private void verifyRemoteSessionHeartbeat() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            return;
        }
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
                            if (isFinishing()) {
                                return;
                            }
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, hb.message);
                        }
                    });
                } else if (hb.ok
                        && hb.latestOtaVersionCode > StaffConfig.APP_VERSION_CODE
                        && !OtaUpdateManager.isCurrentEvenHourSlotChecked(MainActivity.this)
                        && !otaCheckInFlight) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !otaCheckInFlight && !otaDownloadInFlight) {
                                executeSilentEvenHourOtaCheck();
                            }
                        }
                    });
                }
            }
        });
    }

    private void warmUpAllRoleSnapshots(final boolean forceRefresh) {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        RelayApiClient.hydrateMemoryCachesFromLocalDisk(this, sess, isEn);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final RelayApiClient.DeltaSyncReport rep =
                        RelayApiClient.runSmartOutboxAndDeltaSync(MainActivity.this, sess, forceRefresh, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (rep.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, rep.summaryMessage);
                            return;
                        }
                        if (rep.dataChanged || rep.flushedOutboxCount > 0 || forceRefresh) {
                            rebuildWorkspaceUi();
                        }
                        if (forceRefresh && !rep.summaryMessage.isEmpty()) {
                            Toast.makeText(MainActivity.this, rep.summaryMessage, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private View buildLocalSyncStatusCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pendingCnt = LocalSyncStore.getInstance(this).getPendingOutboxCount(sess.account);
        int snapCnt = LocalSyncStore.getInstance(this).getSavedSnapshotCountForAccount(sess.account);
        boolean online = NetworkSyncMonitor.isOnlineNow(this);

        int bgCol = pendingCnt > 0 ? Color.parseColor("#FFFBEB") : Color.parseColor("#EFF8FF");
        int bdCol = pendingCnt > 0 ? Color.parseColor("#F59E0B") : Color.parseColor("#B2DDFF");
        box.setBackground(roundedBox(bgCol, 12, bdCol, 1));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView tvLine = new TextView(this);
        tvLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvLine.setTypeface(Typeface.DEFAULT_BOLD);
        tvLine.setTextColor(COLOR_TEXT_DARK);
        String statusDot = online ? "🟢 " : "🟠 ";
        if (pendingCnt > 0) {
            tvLine.setText(statusDot + (isEn
                    ? ("Local Outbox: " + pendingCnt + " encrypted item(s) waiting to sync")
                    : ("Hàng đợi trên máy: " + pendingCnt + " thao tác mã hóa đang chờ đồng bộ")));
        } else {
            tvLine.setText(statusDot + (isEn
                    ? ("Local AES-256 Vault (" + snapCnt + " snapshots) · Delta-Sync on server change")
                    : ("Kho cục bộ AES-256 (" + snapCnt + " phân khu) · Chỉ tải khi máy chủ thay đổi")));
        }
        box.addView(tvLine);

        if (pendingCnt > 0 && online) {
            Button btnFlush = createSecondaryActionBtn(isEn
                    ? "☁️ Sync Queued Items Now"
                    : "☁️ Đồng bộ ngay các mục chờ lên máy chủ");
            LinearLayout.LayoutParams lpBtn = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
            lpBtn.topMargin = dp(8);
            btnFlush.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    warmUpAllRoleSnapshots(true);
                }
            });
            box.addView(btnFlush, lpBtn);
        }
        return box;
    }

    private void openManagerApprovalAtTab(int initialTab) {
        openManagerApprovalWithFocus(initialTab, "");
    }

    private void openManagerApprovalWithFocus(int initialTab, String focusRequestId) {
        Intent i = new Intent(this, ManagerApprovalActivity.class);
        i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusRequestId != null && !focusRequestId.isEmpty()) {
            i.putExtra(ManagerApprovalActivity.EXTRA_FOCUS_REQUEST_ID, focusRequestId);
        }
        startActivity(i);
    }

    private void openPortalWebView(int initialMode) {
        Intent i = new Intent(this, PortalWebViewActivity.class);
        i.putExtra(PortalWebViewActivity.EXTRA_INITIAL_MODE, initialMode);
        startActivity(i);
    }

    private void openAccountingDeskAtTab(int initialTab) {
        openAccountingDeskWithFocus(initialTab, "");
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

    private void routeTodoInboxAction(
            SecureSessionStore.StaffSession sess,
            StaffModels.TodoInboxItem item,
            boolean isEn) {
        if (item == null || sess == null) {
            return;
        }
        if (!"BOTH".equalsIgnoreCase(item.entityCode)
                && !item.entityCode.equalsIgnoreCase(sess.activeEntity)
                && sess.canAccessEntity(item.entityCode)) {
            SecureSessionStore.updateActiveEntity(this, item.entityCode);
            Toast.makeText(this,
                    isEn ? ("Switched workspace to " + LegalInfo.getEntityShortName(item.entityCode))
                            : ("Đã chuyển sang pháp nhân " + LegalInfo.getEntityShortName(item.entityCode)),
                    Toast.LENGTH_SHORT).show();
        }
        String t = item.actionTarget;
        String ref = item.referenceId;

        if (StaffModels.TODO_TARGET_ACC_UNMATCHED_BANK.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_BANK_UNMATCHED, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_ACC_EINVOICE_PUSH.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_EINVOICE_DRAFTS, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_ACC_TAX_LEDGER.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_TAX_LEDGER_KCT, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_ACC_RECEIVABLES.equals(t)) {
            openAccountingDeskWithFocus(AccountingDeskActivity.TAB_RECEIVABLES_BBNT, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_DRIVE_MISSING_BBNT.equals(t)) {
            Intent drv = new Intent(this, DriveVoucherActivity.class);
            drv.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, DriveVoucherActivity.MODE_DRIVE_UPLOAD);
            drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_VOUCHER_TYPE, StaffModels.VOUCHER_BBNT);
            if (!item.customerHint.isEmpty()) {
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_CUSTOMER, item.customerHint);
            }
            if (!ref.isEmpty()) {
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_RELATED_CODE, ref);
            }
            startActivity(drv);
            return;
        }
        if (StaffModels.TODO_TARGET_MGR_ESCALATED_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_ESCALATED, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_MGR_REPLACE_PC_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_REPLACE_PC, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_MGR_OPEN_SIGN.equals(t)) {
            openManagerApprovalWithFocus(ManagerApprovalActivity.TAB_OPEN_QUEUE, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_PORTAL_WORD_A4.equals(t)) {
            openPortalWebView(PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
            return;
        }
        if (StaffModels.TODO_TARGET_CSTECH_ESCALATED.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_ESCALATED, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_CSTECH_REPLACE_PC.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_REPLACE_PC, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_CSTECH_TRIALS.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_TRIALS, ref);
            return;
        }
        if (StaffModels.TODO_TARGET_CSTECH_WARRANTIES.equals(t)) {
            openCsTechLookupWithFocus(CsTechLookupActivity.TAB_WARRANTIES, ref);
            return;
        }
        openCsTechLookupWithFocus(CsTechLookupActivity.TAB_OPEN_PENDING, ref);
    }

    // =========================================================================
    // Main Workspace Layout Builder
    // =========================================================================
    private void rebuildWorkspaceUi() {
        StaffConfig.purgeLegacyCustomOverrides(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        RelayApiClient.hydrateMemoryCachesFromLocalDisk(this, sess, isEn);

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

        StaffModels.DualEntityExecutiveSnapshot execSnap = RelayApiClient.getCachedDualEntitySnapshot();
        StaffModels.CsTechWorkspaceSnapshot csSnap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot accSnap = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        List<StaffModels.TodoInboxItem> todoItems = ExecutiveTodoHelper.buildRoleBasedTodoInbox(
                sess, execSnap, csSnap, accSnap, isEn
        );
        String lastSyncHm = (execSnap != null && execSnap.ok) ? execSnap.fetchedAtHm
                : ((accSnap != null && accSnap.ok) ? accSnap.fetchedAtHm
                : ((csSnap != null && csSnap.ok) ? csSnap.fetchedAtHm : ""));

        body.addView(ExecutiveTodoHelper.buildTodoInboxCardView(
                this,
                sess,
                todoItems,
                lastSyncHm,
                sess.offlineDemoMode,
                isEn,
                new ExecutiveTodoHelper.TodoActionListener() {
                    @Override
                    public void onTodoItemClicked(StaffModels.TodoInboxItem item) {
                        routeTodoInboxAction(sess, item, isEn);
                    }

                    @Override
                    public void onRefreshInboxRequested() {
                        warmUpAllRoleSnapshots(true);
                    }
                }
        ), cardLayoutParams());

        if (StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)
                || StaffConfig.ROLE_ACCOUNTANT.equals(sess.role)) {
            body.addView(ExecutiveTodoHelper.buildDualEntityExecutiveCardView(
                    this,
                    sess,
                    execSnap,
                    isEn,
                    new Runnable() {
                        @Override
                        public void run() {
                            openAccountingDeskAtTab(AccountingDeskActivity.TAB_BANK_ALL);
                        }
                    }
            ), cardLayoutParams());
        }

        body.addView(buildLocalSyncStatusCard(sess, isEn), cardLayoutParams());
        body.addView(buildEntityWorkspaceCard(sess, isEn), cardLayoutParams());
        body.addView(buildAdminPortalSyncedKpiCard(sess, isEn), cardLayoutParams());

        if (StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)) {
            body.addView(buildManagerExecutiveCard(sess, isEn), cardLayoutParams());
        }
        if (StaffConfig.ROLE_STAFF_TECH_CS.equals(sess.role) || StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)) {
            body.addView(buildCsTechWorkspaceCard(sess, isEn), cardLayoutParams());
        }
        if (StaffConfig.ROLE_ACCOUNTANT.equals(sess.role) || StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)) {
            body.addView(buildAccountingWorkspaceCard(sess, isEn), cardLayoutParams());
        }

        body.addView(buildPortalAndWordA4Card(sess, isEn), cardLayoutParams());
        body.addView(buildSessionSecurityFooterCard(sess, isEn), cardLayoutParams());

        root.addView(body);
        scroll.addView(root);
        setContentView(scroll);
    }

    private LinearLayout.LayoutParams cardLayoutParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(13);
        return lp;
    }

    private View buildTopHeader(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvRolePill = new TextView(this);
        String modeLabel = sess.offlineDemoMode
                ? (isEn ? " · TEST" : " · KIỂM THỬ")
                : (isEn ? " · LIVE" : " · TRỰC TUYẾN");
        tvRolePill.setText("👤 " + StaffConfig.getRoleShortBadge(sess.role, isEn) + modeLabel);
        tvRolePill.setTextColor(Color.WHITE);
        tvRolePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvRolePill.setTypeface(Typeface.DEFAULT_BOLD);
        tvRolePill.setPadding(dp(10), dp(4), dp(10), dp(4));
        tvRolePill.setBackground(roundedBox(Color.parseColor("#185F7F"), 8, COLOR_GOLD, 1));
        topRow.addView(tvRolePill);

        View spacer = new View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));

        Button btnLang = createHeaderActionBtn(isEn ? "🌐 VI" : "🌐 EN");
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffConfig.setAppLang(MainActivity.this, isEn ? "vi" : "en");
                rebuildWorkspaceUi();
            }
        });
        topRow.addView(btnLang);

        Button btnChangePin = createHeaderActionBtn(isEn ? "🔢 PIN" : "🔢 Đổi PIN");
        LinearLayout.LayoutParams lpPin = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpPin.leftMargin = dp(6);
        btnChangePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openChangePinScreen();
            }
        });
        topRow.addView(btnChangePin, lpPin);

        Button btnLock = createHeaderActionBtn(isEn ? "🔒 Lock" : "🔒 Khóa");
        LinearLayout.LayoutParams lpLock = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpLock.leftMargin = dp(6);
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
        tvEntityName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvEntityName.setTypeface(Typeface.DEFAULT_BOLD);
        tvEntityName.setPadding(0, dp(10), 0, dp(2));
        header.addView(tvEntityName);

        TextView tvStaffName = new TextView(this);
        tvStaffName.setText(sess.fullName + "  (" + sess.account + ")");
        tvStaffName.setTextColor(Color.WHITE);
        tvStaffName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvStaffName.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(tvStaffName);

        final OtaUpdateManager.OtaReleaseInfo avail = OtaUpdateManager.getCachedAvailableRelease(this);
        String verLine = "v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ") · "
                + SecureSessionStore.getOrCreateDeviceInstallId(this);
        if (avail != null) {
            verLine += isEn
                    ? ("  |  📲 Tap to update v" + avail.semVer)
                    : ("  |  📲 Chạm để nâng cấp v" + avail.semVer);
        }
        TextView tvSub = new TextView(this);
        tvSub.setText(verLine);
        tvSub.setTextColor(avail != null ? Color.parseColor("#6EE7B7") : Color.parseColor("#CBE4EE"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvSub.setPadding(0, dp(3), 0, 0);
        if (avail != null) {
            tvSub.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showOtaUpdateModal(avail);
                }
            });
        }
        header.addView(tvSub);

        return header;
    }

    private Button createHeaderActionBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(9), dp(2), dp(9), dp(2));
        b.setMinimumHeight(dp(32));
        b.setMinHeight(dp(32));
        b.setBackground(roundedBox(Color.parseColor("#1D6484"), 8, Color.parseColor("#549BB8"), 1));
        return b;
    }

    // =========================================================================
    // Card 1: Dual Legal Entity Switcher (An Nguyen <-> Nam Thanh)
    // =========================================================================
    private View buildEntityWorkspaceCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();

        TextView tvTitle = createSectionTitle(isEn
                ? "🏢 Active Legal Entity Workspace"
                : "🏢 Không gian Pháp nhân Đang làm việc");
        card.addView(tvTitle);

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setPadding(0, dp(8), 0, dp(10));

        boolean isAnActive = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(sess.activeEntity);
        boolean canAn = sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN);
        boolean canNt = sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH);

        Button btnAn = createEntityToggleBtn("An Nguyên · 0317818605", isAnActive, canAn);
        Button btnNt = createEntityToggleBtn("Nam Thanh · 0318438162", !isAnActive, canNt);

        btnAn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN)) {
                    Toast.makeText(MainActivity.this,
                            isEn ? "Account not assigned to An Nguyen workspace."
                                    : "Tài khoản chưa được cấp quyền không gian An Nguyên.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                SecureSessionStore.updateActiveEntity(MainActivity.this, LegalInfo.ENTITY_CODE_AN_NGUYEN);
                rebuildWorkspaceUi();
                warmUpAllRoleSnapshots(false);
            }
        });

        btnNt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH)) {
                    Toast.makeText(MainActivity.this,
                            isEn ? "Account not assigned to Nam Thanh workspace."
                                    : "Tài khoản chưa được cấp quyền không gian Nam Thanh.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                SecureSessionStore.updateActiveEntity(MainActivity.this, LegalInfo.ENTITY_CODE_NAM_THANH);
                rebuildWorkspaceUi();
                warmUpAllRoleSnapshots(false);
            }
        });

        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpLeft.rightMargin = dp(6);
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, dp(40), 1f);
        toggleRow.addView(btnAn, lpLeft);
        toggleRow.addView(btnNt, lpRight);
        card.addView(toggleRow);

        final boolean anSelected = isAnActive;
        final String fullCorpName = LegalInfo.getEntityDisplayName(sess.activeEntity);
        final String taxId = LegalInfo.getEntityTaxId(sess.activeEntity);
        final String regAddr = anSelected ? LegalInfo.AN_REGISTERED_ADDRESS : LegalInfo.NT_REGISTERED_ADDRESS;
        final String bankLine = LegalInfo.getEntityBankSummary(sess.activeEntity);
        final String invEmail = anSelected ? LegalInfo.AN_EMAIL_INVOICE : LegalInfo.NT_EMAIL_INVOICE;

        TextView tvSummary = new TextView(this);
        tvSummary.setTextColor(COLOR_TEXT_DARK);
        tvSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvSummary.setBackground(roundedBox(Color.parseColor("#F3F8FA"), 10, Color.parseColor("#D0E1E9"), 1));
        tvSummary.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvSummary.setText("• " + fullCorpName
                + "\n• MST: " + taxId + "  |  Email HĐ: " + invEmail
                + "\n• " + (isEn ? "Address: " : "Địa chỉ thuế: ") + regAddr
                + "\n• " + (isEn ? "Bank: " : "Ngân hàng: ") + bankLine);
        card.addView(tvSummary);

        Button btnCopyCorp = createSecondaryActionBtn(isEn
                ? "📋 Copy Billing & Bank Info for Customer (Zalo/Email)"
                : "📋 Chép TT Xuất Hóa đơn & Số TK gửi khách (Zalo/Email)");
        LinearLayout.LayoutParams lpCopy = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpCopy.topMargin = dp(9);
        btnCopyCorp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clipText = fullCorpName
                        + "\nMã số thuế: " + taxId
                        + "\nĐịa chỉ: " + regAddr
                        + "\nTài khoản: " + bankLine
                        + "\nEmail hóa đơn: " + invEmail;
                copyToClipboard("AnNguyen_Legal_Info", clipText,
                        isEn ? "Copied corporate & bank details!" : "Đã sao chép thông tin pháp nhân & số tài khoản!");
            }
        });
        card.addView(btnCopyCorp, lpCopy);

        return card;
    }

    private Button createEntityToggleBtn(String text, boolean active, boolean allowed) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        if (active) {
            b.setTextColor(Color.WHITE);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
        } else if (allowed) {
            b.setTextColor(COLOR_TEXT_DARK);
            b.setTypeface(Typeface.DEFAULT);
            b.setBackground(roundedBox(Color.parseColor("#F5F8FA"), 9, Color.parseColor("#C4D4DC"), 1));
        } else {
            b.setTextColor(Color.parseColor("#9AAAB2"));
            b.setBackground(roundedBox(Color.parseColor("#F1F3F5"), 9, Color.parseColor("#DCE2E6"), 1));
        }
        return b;
    }

    // =========================================================================
    // Silent Even-Hour Background OTA Engine (00:00, 02:00, 04:00 ... 22:00)
    // (Zero Workspace OTA Card — Dedicated otaExecutor Thread)
    // =========================================================================
    private void executeSilentEvenHourOtaCheck() {
        if (otaCheckInFlight || otaDownloadInFlight) {
            return;
        }
        otaCheckInFlight = true;

        otaExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.CheckResult res =
                        OtaUpdateManager.runSilentEvenHourCheck(MainActivity.this, false);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        otaCheckInFlight = false;
                        if (isFinishing()) {
                            return;
                        }
                        if (res.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }

                        // Neu server khong con ban cap nhat (hoac ban loi da bi thu hoi), dong hop thoai cu neu co
                        if (!res.updateAvailable || res.releaseInfo == null) {
                            if (activeOtaDialog != null && activeOtaDialog.isShowing() && !otaDownloadInFlight) {
                                dismissOtaModalQuietly();
                                rebuildWorkspaceUi();
                            }
                            return;
                        }

                        rebuildWorkspaceUi();
                        OtaUpdateManager.OtaReleaseInfo rel = res.releaseInfo;
                        if (rel.isMandatory
                                || !OtaUpdateManager.isOptionalUpdateDismissedForSession(MainActivity.this, rel.versionCode)) {
                            showOtaUpdateModal(rel);
                        }
                    }
                });
            }
        });
    }

    private void startOtaDownloadAndInstall(
            final OtaUpdateManager.OtaReleaseInfo release,
            final SecureSessionStore.StaffSession sess,
            final ProgressBar modalProgress,
            final TextView modalProgressText,
            final Button modalActionBtn) {

        if (otaDownloadInFlight || release == null) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        otaDownloadInFlight = true;

        if (modalProgress != null) {
            modalProgress.setProgress(5);
            modalProgress.setVisibility(View.VISIBLE);
        }
        if (modalProgressText != null) {
            modalProgressText.setTextColor(COLOR_TEAL);
            modalProgressText.setText(isEn
                    ? "5% — Connecting to An Nguyen OTA channel..."
                    : "5% — Đang kết nối tải gói cập nhật bảo mật...");
        }
        if (modalActionBtn != null) {
            modalActionBtn.setEnabled(false);
        }

        otaExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.DownloadResult dl = OtaUpdateManager.downloadAndVerifyRelease(
                        MainActivity.this,
                        release,
                        sess,
                        isEn,
                        new OtaUpdateManager.DownloadProgressListener() {
                            @Override
                            public void onProgress(final long downloadedBytes, final long totalBytes, final int percent, final String stageLabel) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing()) {
                                            return;
                                        }
                                        String label = percent + "% — " + stageLabel;
                                        if (modalProgress != null) {
                                            modalProgress.setProgress(percent);
                                        }
                                        if (modalProgressText != null) {
                                            modalProgressText.setTextColor(COLOR_TEAL);
                                            modalProgressText.setText(label);
                                        }
                                    }
                                });
                            }
                        }
                );

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        otaDownloadInFlight = false;
                        if (isFinishing()) {
                            return;
                        }
                        if (modalActionBtn != null) {
                            modalActionBtn.setEnabled(true);
                        }

                        if (dl.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, dl.message);
                            return;
                        }

                        if (!dl.ok || dl.verifiedApkFile == null) {
                            if (modalProgressText != null) {
                                modalProgressText.setTextColor(COLOR_DANGER);
                                modalProgressText.setText("❌ " + dl.message);
                            } else {
                                Toast.makeText(MainActivity.this, dl.message, Toast.LENGTH_LONG).show();
                            }
                            return;
                        }

                        if (!release.isMandatory) {
                            dismissOtaModalQuietly();
                        }
                        launchStagedApkInstaller(dl.verifiedApkFile, isEn);
                    }
                });
            }
        });
    }

    private void launchStagedApkInstaller(File verifiedApkFile, boolean isEn) {
        try {
            boolean launched = OtaUpdateManager.triggerInstallOrRequestPermission(this, verifiedApkFile);
            if (!launched) {
                pendingAutoInstallOnResume = true;
                Toast.makeText(
                        this,
                        isEn ? "Toggle 'Allow from this source' once, then tap Back to auto-install."
                                : "Hãy gạt bật 'Cho phép từ nguồn này' 1 lần rồi bấm Quay lại để máy tự cài đặt ngay.",
                        Toast.LENGTH_LONG
                ).show();
            } else {
                pendingAutoInstallOnResume = false;
            }
        } catch (IOException ioEx) {
            Toast.makeText(
                    this,
                    (isEn ? "Installer launch error: " : "Lỗi mở trình cài đặt APK: ") + ioEx.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void showOtaUpdateModal(final OtaUpdateManager.OtaReleaseInfo release) {
        if (release == null || isFinishing()) {
            return;
        }
        if (activeOtaDialog != null && activeOtaDialog.isShowing()) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean mandatory = release.isMandatory;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(12));

        TextView tvBody = new TextView(this);
        tvBody.setTextColor(COLOR_TEXT_DARK);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        String intro;
        if (mandatory) {
            intro = isEn
                    ? "An Nguyen Management published a MANDATORY update v" + release.semVer
                      + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nRelease Notes:\n"
                    : "Ban Giám đốc An Nguyên đã phát hành BẢN CẬP NHẬT BẮT BUỘC v" + release.semVer
                      + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nNội dung nâng cấp:\n";
        } else {
            intro = isEn
                    ? "A new verified version v" + release.semVer
                      + " (Build " + release.versionCode + " · " + release.formatFileSize() + ") is ready to install.\n\nWhat's new:\n"
                    : "Đã có bản cập nhật mới v" + release.semVer
                      + " (Build " + release.versionCode + " · " + release.formatFileSize() + ") sẵn sàng nâng cấp.\n\nNội dung nâng cấp:\n";
        }
        tvBody.setText(intro + release.getLocalizedNotes(isEn));
        box.addView(tvBody);

        final ProgressBar modalBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        modalBar.setMax(100);
        modalBar.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBar.topMargin = dp(12);
        box.addView(modalBar, lpBar);

        final TextView tvModalProg = new TextView(this);
        tvModalProg.setTextColor(COLOR_TEXT_MUTED);
        tvModalProg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvModalProg.setPadding(0, dp(4), 0, dp(10));
        tvModalProg.setText(isEn
                ? "SHA-256 + RSA-2048 (ANMAPK1) verified before install."
                : "Tự động kiểm định SHA-256 + chữ ký RSA-2048 (ANMAPK1) trước khi cài đè.");
        box.addView(tvModalProg);

        final Button btnNow = createPrimaryBtn(
                isEn ? ("⬇️ DOWNLOAD & UPDATE TO v" + release.semVer) : ("⬇️ TẢI & CẬP NHẬT NGAY LÊN v" + release.semVer),
                mandatory ? COLOR_WARN : COLOR_TEAL
        );
        btnNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File ready = OtaUpdateManager.getReadyToInstallStagedApk(MainActivity.this);
                if (ready != null && release.semVer.equals(OtaUpdateManager.getReadyStagedSemVer(MainActivity.this))) {
                    launchStagedApkInstaller(ready, isEn);
                } else {
                    startOtaDownloadAndInstall(release, sess, modalBar, tvModalProg, btnNow);
                }
            }
        });
        box.addView(btnNow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        Button btnSecondary = createSecondaryActionBtn(
                mandatory
                        ? (isEn ? "🚪 Sign Out (Keep PIN)" : "🚪 Đăng xuất (Giữ Mã PIN)")
                        : (isEn ? "Later" : "Để sau")
        );
        LinearLayout.LayoutParams lpSec = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lpSec.topMargin = dp(8);
        btnSecondary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mandatory) {
                    dismissOtaModalQuietly();
                    SecureSessionStore.signOutKeepUserPin(MainActivity.this);
                    redirectToAuth(false, null);
                } else {
                    OtaUpdateManager.markOptionalUpdateDismissed(MainActivity.this, release.versionCode);
                    dismissOtaModalQuietly();
                    rebuildWorkspaceUi();
                }
            }
        });
        box.addView(btnSecondary, lpSec);

        String dialogTitle = mandatory
                ? (isEn ? "⚠️ Mandatory Software Update" : "⚠️ Yêu cầu Cập nhật Phần mềm Bắt buộc")
                : (isEn ? "📲 Software Update Available" : "📲 Có Bản Cập nhật Phần mềm Mới");

        activeOtaDialog = new AlertDialog.Builder(this)
                .setTitle(dialogTitle)
                .setView(box)
                .setCancelable(!mandatory)
                .create();
        activeOtaDialog.show();
    }

    // =========================================================================
    // Role-Based Workspace Cards (Ready for Stage 2 v1.1.0 & Stage 3 v1.2.0)
    // =========================================================================
    private View buildManagerExecutiveCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "👔 Executive & Remote Signing Desk (Manager / Director)"
                : "👔 Bàn Điều hành & Ký duyệt từ xa (Quản lý / Giám đốc)"));

        StaffModels.CsTechWorkspaceSnapshot mgrSnap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot accSnap = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        final int escalatedCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.escalatedManagerCount : 0;
        final int openSignCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.getTotalOpenQueueCount() : 0;
        final int swapCnt = (mgrSnap != null && mgrSnap.ok) ? mgrSnap.replacePcCount : 0;
        final int revCnt = (accSnap != null && accSnap.ok) ? accSnap.revokedKeys.size() : 0;

        String inboxBadge = escalatedCnt > 0
                ? (isEn ? ("ESCALATED · " + escalatedCnt) : ("TRÌNH DUYỆT · " + escalatedCnt))
                : (isEn ? "OFFICIAL · v1.4.0" : "MỞ NGAY");

        View tileMgrInbox = createModuleTile(
                isEn ? "📥 Escalated Staff Tickets & Price Approvals"
                        : "📥 Hồ sơ Nhân viên Trình duyệt & Xin giá [GIA_HD:...]",
                isEn ? "Review staff escalation notes and sign ANM4 immediately with Manager PIN."
                        : "Xem ghi chú vướng mắc nhân viên trình lên và nhập Mã PIN Ký số ANM4 phê duyệt ngay.",
                inboxBadge,
                isEn
        );
        tileMgrInbox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalAtTab(ManagerApprovalActivity.TAB_ESCALATED);
            }
        });
        card.addView(tileMgrInbox);

        View tileSignAnm4 = createModuleTile(
                isEn ? "✍️ 1-Tap ANM4 Remote Signing (Issue / Replace PC / Revoke)"
                        : "✍️ Ký duyệt 1 chạm Cấp License ANM4 / Đổi PC / Thu hồi Key",
                isEn ? "Zero-storage PIN unlocks SEALED_ANM4_KEYBUNDLE remotely to issue or revoke keys."
                        : "Nhập PIN ký số 0 lưu trữ mở phong bì ANMSEAL1 để cấp phép, đổi PC 0 đ hoặc khóa Key.",
                openSignCnt > 0
                        ? (isEn ? ("OPEN · " + openSignCnt) : ("CHỜ KÝ · " + openSignCnt))
                        : (isEn ? "OFFICIAL · v1.4.0" : "KÝ DUYỆT"),
                isEn
        );
        tileSignAnm4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalAtTab(ManagerApprovalActivity.TAB_OPEN_QUEUE);
            }
        });
        card.addView(tileSignAnm4);

        LinearLayout mgrSubRow = new LinearLayout(this);
        mgrSubRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpMs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMs.topMargin = dp(8);
        mgrSubRow.setLayoutParams(lpMs);

        Button btnSwapDesk = createSecondaryActionBtn(
                isEn ? ("🔄 PC Swaps (" + swapCnt + ")") : ("🔄 Đổi PC BH (" + swapCnt + ")")
        );
        btnSwapDesk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalAtTab(ManagerApprovalActivity.TAB_REPLACE_PC);
            }
        });

        Button btnRevokeDesk = createSecondaryActionBtn(
                isEn ? ("🚫 Revoked Keys (" + revCnt + ")") : ("🚫 Sổ Thu hồi (" + revCnt + ")")
        );
        btnRevokeDesk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManagerApprovalAtTab(ManagerApprovalActivity.TAB_REVOKED_KEYS);
            }
        });

        LinearLayout.LayoutParams lpML = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpML.rightMargin = dp(6);
        LinearLayout.LayoutParams lpMR = new LinearLayout.LayoutParams(0, dp(38), 1f);
        mgrSubRow.addView(btnSwapDesk, lpML);
        mgrSubRow.addView(btnRevokeDesk, lpMR);
        card.addView(mgrSubRow);

        return card;
    }

    private View buildPortalAndWordA4Card(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🌐 Extended Web Portal & Word A4 Contract Preview"
                : "🌐 Cổng Web Bảo mật & Xem Bản trộn Hợp đồng Word A4"));

        View tileA4 = createModuleTile(
                isEn ? "📄 Word A4 Contract Merge Preview & Save A4 PDF"
                        : "📄 Xem trước Bản trộn Hợp đồng Word A4 & Xuất PDF",
                isEn ? "Inspect KCT software contract A4 layout for An Nguyen / Nam Thanh and export PDF."
                        : "Xem trang giấy Hợp đồng A4 chuẩn pháp nhân An Nguyên / Nam Thanh (thuế KCT) và lưu PDF.",
                isEn ? "OFFICIAL · v1.4.0" : "XEM A4",
                isEn
        );
        tileA4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPortalWebView(PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
            }
        });
        card.addView(tileA4);

        Button btnOpenFullPortal = createSecondaryActionBtn(isEn
                ? "🌐 Open Pre-Authenticated HTTPS Web Portal (AdminPortal)"
                : "🌐 Mở Giao diện Cổng Web Đầy đủ (HTTPS Đăng nhập sẵn)");
        LinearLayout.LayoutParams lpP = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpP.topMargin = dp(8);
        btnOpenFullPortal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPortalWebView(PortalWebViewActivity.MODE_LIVE_WEB_PORTAL);
            }
        });
        card.addView(btnOpenFullPortal, lpP);

        return card;
    }

    private void openDriveVoucherScreen(int initialMode) {
        Intent i = new Intent(this, DriveVoucherActivity.class);
        i.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, initialMode);
        startActivity(i);
    }

    private void openCsTechLookupAtTab(int initialTab) {
        Intent i = new Intent(this, CsTechLookupActivity.class);
        i.putExtra(CsTechLookupActivity.EXTRA_INITIAL_TAB, initialTab);
        startActivity(i);
    }

    private void openCsTechNewProposalDirectly() {
        Intent i = new Intent(this, CsTechLookupActivity.class);
        i.putExtra(CsTechLookupActivity.EXTRA_INITIAL_TAB, CsTechLookupActivity.TAB_ALL_QUEUE);
        i.putExtra(CsTechLookupActivity.EXTRA_AUTO_OPEN_NEW_PROPOSAL, true);
        startActivity(i);
    }

    private View buildCsTechWorkspaceCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = createSectionTitle(isEn
                ? "🛠️ Sales, Support & Technical Desk"
                : "🛠️ Phân khu Kinh doanh · CSKH · Kỹ thuật");
        titleRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSyncDesk = createSecondaryActionBtn(isEn ? "🔄 Sync" : "🔄 Làm mới");
        btnSyncDesk.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnSyncDesk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                warmUpAllRoleSnapshots(true);
            }
        });
        titleRow.addView(btnSyncDesk, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        card.addView(titleRow);

        StaffModels.CsTechWorkspaceSnapshot snap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        int openQ = (snap != null && snap.ok) ? snap.getTotalOpenQueueCount() : 0;
        int waitAct = (snap != null && snap.ok) ? (snap.pendingQueueCount + snap.waitingPaymentCount) : 0;
        int escCnt = (snap != null && snap.ok) ? snap.escalatedManagerCount : 0;
        int swapCnt = (snap != null && snap.ok) ? snap.replacePcCount : 0;
        int expTrials = (snap != null && snap.ok) ? snap.expiringTrialsCount : 0;
        int remSeats = (snap != null && snap.ok) ? snap.totalRemainingBatchSeats : 0;
        int warCnt = (snap != null && snap.ok) ? snap.warrantiesCount : 0;

        if (snap != null && snap.ok) {
            TextView tvSnap = new TextView(this);
            tvSnap.setTextColor(COLOR_TEXT_DARK);
            tvSnap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
            tvSnap.setBackground(roundedBox(Color.parseColor("#EDF7F9"), 9, Color.parseColor("#B4DCE6"), 1));
            tvSnap.setPadding(dp(11), dp(8), dp(11), dp(8));
            LinearLayout.LayoutParams lpSnap = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpSnap.topMargin = dp(8);
            tvSnap.setLayoutParams(lpSnap);
            String srcTag = snap.offlineDemoData
                    ? (isEn ? "[Test Data]" : "[Dữ liệu Kiểm thử]")
                    : (isEn ? "[Live Sheets]" : "[Trực tuyến]");
            tvSnap.setText((isEn
                    ? "📡 " + srcTag + " (" + snap.fetchedAtHm + ") · Open Queue: " + openQ
                      + " | Batch Seats: " + snap.batchSeatsSummary + " (" + remSeats + " left)"
                      + " | 03h Trials: " + snap.trials.size()
                    : "📡 " + srcTag + " (" + snap.fetchedAtHm + ") · Hồ sơ mở: " + openQ
                      + " | Suất Lô: " + snap.batchSeatsSummary + " (còn " + remSeats + ")"
                      + " | Dùng thử 03h: " + snap.trials.size()));
            card.addView(tvSnap);

            // 4 Quick-Action KPI Buttons (1-Tap Jump)
            LinearLayout kpiRow = new LinearLayout(this);
            kpiRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpKpiRow = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpKpiRow.topMargin = dp(7);
            kpiRow.setLayoutParams(lpKpiRow);

            Button bPending = createKpiMiniBtn(
                    isEn ? ("⏳ Open (" + waitAct + ")") : ("⏳ Chờ (" + waitAct + ")"),
                    waitAct > 0 ? Color.parseColor("#FEF0C7") : Color.parseColor("#F3F7F9"),
                    waitAct > 0 ? COLOR_WARN : COLOR_TEXT_DARK
            );
            bPending.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCsTechLookupAtTab(CsTechLookupActivity.TAB_OPEN_PENDING);
                }
            });

            Button bEsc = createKpiMiniBtn(
                    isEn ? ("📨 Mgr (" + escCnt + ")") : ("📨 Trình (" + escCnt + ")"),
                    escCnt > 0 ? Color.parseColor("#F4F3FF") : Color.parseColor("#F3F7F9"),
                    escCnt > 0 ? Color.parseColor("#5925DC") : COLOR_TEXT_DARK
            );
            bEsc.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCsTechLookupAtTab(CsTechLookupActivity.TAB_ESCALATED);
                }
            });

            Button bSwap = createKpiMiniBtn(
                    isEn ? ("🔄 PC (" + swapCnt + ")") : ("🔄 Đổi PC (" + swapCnt + ")"),
                    Color.parseColor("#F3F7F9"),
                    COLOR_TEXT_DARK
            );
            bSwap.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCsTechLookupAtTab(CsTechLookupActivity.TAB_REPLACE_PC);
                }
            });

            Button bNewTicket = createKpiMiniBtn(
                    isEn ? "➕ New" : "➕ Phiếu mới",
                    Color.parseColor("#E6F4F7"),
                    COLOR_TEAL
            );
            bNewTicket.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCsTechNewProposalDirectly();
                }
            });

            LinearLayout.LayoutParams lpK = new LinearLayout.LayoutParams(0, dp(34), 1f);
            lpK.rightMargin = dp(5);
            LinearLayout.LayoutParams lpKLast = new LinearLayout.LayoutParams(0, dp(34), 1f);
            kpiRow.addView(bPending, lpK);
            kpiRow.addView(bEsc, lpK);
            kpiRow.addView(bSwap, lpK);
            kpiRow.addView(bNewTicket, lpKLast);
            card.addView(kpiRow);
        }

        View tileQueue = createModuleTile(
                isEn ? "📋 License Queue (Requests_Queue) & ANM-... Lookup"
                        : "📋 Hàng đợi Yêu cầu Bản quyền (Requests_Queue) & Mã máy ANM-...",
                isEn ? "Search ANM-..., check activation/PC swap, copy Zalo reply & Escalate to Manager."
                        : "Tìm mã thiết bị ANM-..., kiểm tra trạng thái/đổi PC, chép Zalo và Trình Quản lý duyệt.",
                snap != null && snap.ok
                        ? (isEn ? ("OPEN · " + openQ) : ("MỞ · " + openQ + " HỒ SƠ"))
                        : (isEn ? "READY · v1.1.0" : "MỞ NGAY"),
                isEn
        );
        tileQueue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupAtTab(CsTechLookupActivity.TAB_ALL_QUEUE);
            }
        });
        card.addView(tileQueue);

        View tileBatch = createModuleTile(
                isEn ? "🏥 Multi-Seat Batch Contracts & Hardware Serial Warranty"
                        : "🏥 Kiểm tra Số suất Hợp đồng Lô & Sổ Bảo hành Serial Thiết bị",
                isEn ? "Inspect remaining hospital batch seats & clinical device serial warranty dates."
                        : "Xem số máy còn lại của Mã Hợp đồng Lô chuỗi/bệnh viện và tra hạn bảo hành tem Serial.",
                snap != null && snap.ok
                        ? (isEn ? (remSeats + " SEATS LEFT") : ("CÒN " + remSeats + " SUẤT"))
                        : (isEn ? "READY · v1.1.0" : "TRA CỨU"),
                isEn
        );
        tileBatch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupAtTab(CsTechLookupActivity.TAB_BATCHES);
            }
        });
        card.addView(tileBatch);

        LinearLayout quickSubRow = new LinearLayout(this);
        quickSubRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpSubRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSubRow.topMargin = dp(8);
        quickSubRow.setLayoutParams(lpSubRow);

        Button btnOpenTrials = createSecondaryActionBtn(
                isEn ? ("⏱️ 03h Trials (" + (snap != null && snap.ok ? snap.trials.size() : 0) + ")") : ("⏱️ Dùng thử 03h (" + (snap != null && snap.ok ? snap.trials.size() : 0) + ")")
        );
        btnOpenTrials.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupAtTab(CsTechLookupActivity.TAB_TRIALS);
            }
        });

        Button btnOpenWarranty = createSecondaryActionBtn(
                isEn ? ("🔖 Serial Warranty (" + warCnt + ")") : ("🔖 Bảo hành Serial (" + warCnt + ")")
        );
        btnOpenWarranty.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCsTechLookupAtTab(CsTechLookupActivity.TAB_WARRANTIES);
            }
        });

        LinearLayout.LayoutParams lpHalfL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpHalfL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpHalfR = new LinearLayout.LayoutParams(0, dp(38), 1f);
        quickSubRow.addView(btnOpenTrials, lpHalfL);
        quickSubRow.addView(btnOpenWarranty, lpHalfR);
        card.addView(quickSubRow);

        View tileDrive = createModuleTile(
                isEn ? "📸 Tax ID Lookup & Snap Handover / Serial Voucher to Drive"
                        : "📸 Tra cứu MST & Chụp Biên bản Bàn giao / Tem Serial đẩy Drive",
                isEn ? "Verify Modulo-11 Tax ID / DVQHNS, compress photos in RAM & push into Entity -> Year -> Customer."
                        : "Tra cứu MST/ĐVQHNS chuẩn NFC, tự nén ảnh JPEG trên RAM và đẩy vào Công ty ➔ Năm ➔ Khách hàng.",
                isEn ? "ACTIVE · v1.1.0" : "MỞ NGAY",
                isEn
        );
        tileDrive.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDriveVoucherScreen(DriveVoucherActivity.MODE_DRIVE_UPLOAD);
            }
        });
        card.addView(tileDrive);

        LinearLayout driveSubRow = new LinearLayout(this);
        driveSubRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpDriveSub = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpDriveSub.topMargin = dp(8);
        driveSubRow.setLayoutParams(lpDriveSub);

        Button btnOpenTaxMode = createSecondaryActionBtn(
                isEn ? "🏛️ Tax / DVQHNS Lookup" : "🏛️ Tra cứu & Chuẩn MST"
        );
        btnOpenTaxMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDriveVoucherScreen(DriveVoucherActivity.MODE_TAX_LOOKUP);
            }
        });

        Button btnOpenSnapMode = createSecondaryActionBtn(
                isEn ? "📸 Snap BBNT / Serial" : "📸 Chụp BBNT / Serial"
        );
        btnOpenSnapMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDriveVoucherScreen(DriveVoucherActivity.MODE_DRIVE_UPLOAD);
            }
        });

        LinearLayout.LayoutParams lpDhL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpDhL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpDhR = new LinearLayout.LayoutParams(0, dp(38), 1f);
        driveSubRow.addView(btnOpenTaxMode, lpDhL);
        driveSubRow.addView(btnOpenSnapMode, lpDhR);
        card.addView(driveSubRow);

        Button btnQuickTechGuide = createSecondaryActionBtn(isEn
                ? "💬 Copy Customer Hardware-ID Guide for Zalo"
                : "💬 Chép mẫu hướng dẫn Khách gửi Mã thiết bị ANM-... (Zalo)");
        LinearLayout.LayoutParams lpBtn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpBtn.topMargin = dp(8);
        btnQuickTechGuide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String msg = "Kính gửi Quý Bác sĩ / Phòng khám,\n"
                        + "Để bộ phận Kỹ thuật " + LegalInfo.AN_COMPANY_NAME_VI + " kích hoạt / nâng cấp bản quyền nhanh từ xa, "
                        + "Quý đơn vị vui lòng mở cửa sổ Kích hoạt Bản quyền Phần mềm Bảng Thị Lực Số, chọn gói (BASIC / PRO1 / PRO2) "
                        + "và bấm 'Gửi Email yêu cầu cấp phép' hoặc chụp gửi Mã thiết bị (ANM-XXXX-XXXX-XXXX) qua Zalo này.\n"
                        + "Hotline kỹ thuật: " + LegalInfo.AN_HOTLINE + " — Trân trọng cảm ơn!";
                copyToClipboard("AnNguyen_CS_Guide", msg,
                        isEn ? "Copied customer support message!" : "Đã chép mẫu tin nhắn hỗ trợ kỹ thuật gửi Zalo!");
            }
        });
        card.addView(btnQuickTechGuide, lpBtn);
        return card;
    }

    private View buildAccountingWorkspaceCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvHead = createSectionTitle(isEn
                ? "🧾 Accounting, Bank & KCT E-Invoice Desk"
                : "🧾 Phân khu Kế toán · Ngân hàng & Hóa đơn KCT");
        headRow.addView(tvHead, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSyncAcc = createSecondaryActionBtn(isEn ? "🔄 Sync" : "🔄 Làm mới");
        btnSyncAcc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnSyncAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                warmUpAllRoleSnapshots(true);
            }
        });
        headRow.addView(btnSyncAcc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        card.addView(headRow);

        StaffModels.AccountingWorkspaceSnapshot acc = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        int unmCnt = (acc != null && acc.ok) ? acc.unmatchedBankCount : 0;
        int pendEinv = (acc != null && acc.ok) ? acc.pendingEinvoiceCount : 0;
        int noBbnt = (acc != null && acc.ok) ? acc.missingBbntCount : 0;

        if (acc != null && acc.ok) {
            TextView tvAccSnap = new TextView(this);
            tvAccSnap.setTextColor(COLOR_TEXT_DARK);
            tvAccSnap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
            tvAccSnap.setBackground(roundedBox(Color.parseColor("#EDF7F9"), 9, Color.parseColor("#B4DCE6"), 1));
            tvAccSnap.setPadding(dp(11), dp(8), dp(11), dp(8));
            LinearLayout.LayoutParams lpAs = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpAs.topMargin = dp(8);
            tvAccSnap.setLayoutParams(lpAs);
            tvAccSnap.setText((isEn
                    ? "🏦 ACB Auto 24/7: " + acc.autoActivatedBankCount
                    + " | Wait PIN: " + acc.waitPinBankCount
                    + " | Unmatched: " + unmCnt
                    + "\n☁️ KCT Drafts: " + pendEinv
                    + " | KCT Revenue: " + StaffModels.formatCompactVnd(acc.totalKctRevenueVnd, true)
                    : "🏦 ACB Tự kích 24/7: " + acc.autoActivatedBankCount
                    + " | Chờ PIN: " + acc.waitPinBankCount
                    + " | Chưa khớp/Thiếu: " + unmCnt
                    + "\n☁️ HĐ nháp KCT chờ đẩy: " + pendEinv
                    + " | Doanh thu KCT: " + StaffModels.formatCompactVnd(acc.totalKctRevenueVnd, false)));
            card.addView(tvAccSnap);
        }

        View tileBank = createModuleTile(
                isEn ? "🏦 Real-Time ACB / MB Bank Credit Feed & Manual Match"
                        : "🏦 Sổ Báo Có ACB / MB Bank Thời gian thực & Khớp lệnh Thủ công",
                isEn ? "Monitor incoming transfers (359061018 / 363155969) and reconcile missing-syntax VietQR."
                        : "Giám sát báo Có (359061018 / 363155969) và khớp lệnh thủ công các ca thiếu mã ANM-...",
                unmCnt > 0
                        ? (isEn ? ("UNMATCHED · " + unmCnt) : ("CHỜ KHỚP · " + unmCnt))
                        : (isEn ? "OFFICIAL · v1.4.0" : "MỞ NGAY"),
                isEn
        );
        tileBank.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskAtTab(unmCnt > 0
                        ? AccountingDeskActivity.TAB_BANK_UNMATCHED
                        : AccountingDeskActivity.TAB_BANK_ALL);
            }
        });
        card.addView(tileBank);

        View tileEinv = createModuleTile(
                isEn ? "☁️ Push 50-Col KCT Drafts to einvoice.com.vn & Tax_Ledger_KCT"
                        : "☁️ Đẩy Hóa đơn Nháp 50 cột KCT lên einvoice.com.vn & Sổ Thuế",
                isEn ? "Verify Modulo-11 Buyer Tax ID / DVQHNS and push non-VAT software drafts remotely."
                        : "Kiểm tra MST / ĐVQHNS người mua và bấm đẩy ngầm hóa đơn phần mềm KCT lên web Thái Sơn.",
                pendEinv > 0
                        ? (isEn ? ("PENDING · " + pendEinv) : ("CHỜ ĐẨY · " + pendEinv))
                        : (isEn ? "OFFICIAL · v1.4.0" : "MỞ NGAY"),
                isEn
        );
        tileEinv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskAtTab(AccountingDeskActivity.TAB_EINVOICE_DRAFTS);
            }
        });
        card.addView(tileEinv);

        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpSub = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSub.topMargin = dp(8);
        subRow.setLayoutParams(lpSub);

        Button btnOpenKctLedger = createSecondaryActionBtn(
                isEn ? "📒 Tax_Ledger_KCT" : "📒 Sổ Thuế KCT"
        );
        btnOpenKctLedger.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskAtTab(AccountingDeskActivity.TAB_TAX_LEDGER_KCT);
            }
        });

        Button btnOpenRec = createSecondaryActionBtn(
                isEn ? ("📑 Receivables (" + noBbnt + " BBNT)") : ("📑 Công nợ & BBNT (" + noBbnt + ")")
        );
        btnOpenRec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccountingDeskAtTab(AccountingDeskActivity.TAB_RECEIVABLES_BBNT);
            }
        });

        LinearLayout.LayoutParams lpSL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpSL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpSR = new LinearLayout.LayoutParams(0, dp(38), 1f);
        subRow.addView(btnOpenKctLedger, lpSL);
        subRow.addView(btnOpenRec, lpSR);
        card.addView(subRow);

        Button btnCopyPayGuide = createSecondaryActionBtn(isEn
                ? "💳 Copy Payment Transfer Instruction (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")"
                : "💳 Chép hướng dẫn Chuyển khoản chuẩn (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")");
        LinearLayout.LayoutParams lpPay = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpPay.topMargin = dp(8);
        btnCopyPayGuide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String corp = LegalInfo.getEntityDisplayName(sess.activeEntity);
                String bank = LegalInfo.getEntityBankSummary(sess.activeEntity);
                String msg = "THÔNG TIN THANH TOÁN CHUYỂN KHOẢN:\n"
                        + "• Đơn vị thụ hưởng: " + corp + "\n"
                        + "• Tài khoản ngân hàng: " + bank + "\n"
                        + "• Nội dung chuyển khoản: [Mã thiết bị ANM-... hoặc Tên Phòng khám] thanh toan phan mem";
                copyToClipboard("AnNguyen_Payment_Info", msg,
                        isEn ? "Copied payment instruction!" : "Đã chép hướng dẫn chuyển khoản theo pháp nhân đang chọn!");
            }
        });
        card.addView(btnCopyPayGuide, lpPay);
        return card;
    }

    private View createModuleTile(
            final String title,
            final String subtitle,
            final String stageBadge,
            final boolean isEn) {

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
        tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvBadge = new TextView(this);
        tvBadge.setText(stageBadge);
        tvBadge.setTextColor(COLOR_TEAL);
        tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvBadge.setBackground(roundedBox(Color.parseColor("#E6F4F7"), 6, Color.parseColor("#A3D6E0"), 1));
        top.addView(tvBadge);

        tile.addView(top);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(COLOR_TEXT_MUTED);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvSub.setPadding(0, dp(4), 0, 0);
        tile.addView(tvSub);

        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(title)
                        .setMessage(subtitle + "\n\n"
                                + (isEn ? "This module attaches seamlessly via OTA update (" + stageBadge + ") without reinstalling or losing your encrypted session."
                                : "Mô-đun nghiệp vụ này sẽ tự động cập nhật đè qua kênh OTA (" + stageBadge + ") mà không cần gỡ ứng dụng hay đăng nhập lại."))
                        .setPositiveButton("OK", null)
                        .show();
            }
        });

        return tile;
    }

    // =========================================================================
    // Card 5: Banking-Safe Security Info, Quick Lock & Sign Out
    // =========================================================================
    private void openChangePinScreen() {
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_CHANGE_PIN, true);
        startActivity(i);
    }

    private View buildAdminPortalSyncedKpiCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = createSectionTitle(isEn
                ? "📊 AdminPortal & WinApp Live KPIs"
                : "📊 Chỉ số Đồng bộ AdminPortal & WinApp");
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSyncKpi = createSecondaryActionBtn(isEn ? "🔄 Sync" : "🔄 Đồng bộ");
        btnSyncKpi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnSyncKpi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                warmUpAllRoleSnapshots(true);
            }
        });
        topRow.addView(btnSyncKpi, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(31)));
        card.addView(topRow);

        StaffModels.CsTechWorkspaceSnapshot cs = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot acc = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        StaffModels.DualEntityExecutiveSnapshot exec = RelayApiClient.getCachedDualEntitySnapshot();
        StaffModels.EntityFinancialSummary ef = (exec != null && exec.ok) ? exec.getForEntity(sess.activeEntity) : null;

        final boolean isMgr = StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role);
        final boolean canAcc = isMgr || StaffConfig.ROLE_ACCOUNTANT.equals(sess.role);

        int openCnt = (cs != null && cs.ok) ? cs.getTotalOpenQueueCount() : (ef != null ? ef.openLicenseQueueCount : 0);
        int waitPayCnt = (cs != null && cs.ok) ? cs.waitingPaymentCount : 0;
        int swapCnt = (cs != null && cs.ok) ? cs.replacePcCount : (ef != null ? ef.replacePcPendingCount : 0);
        int approvedCnt = (cs != null && cs.ok) ? cs.approvedCount : 0;
        int revokedCnt = (acc != null && acc.ok) ? acc.revokedKeys.size() : ((cs != null && cs.ok) ? cs.revokedCount : 0);
        int trialsCnt = (cs != null && cs.ok) ? cs.trials.size() : 0;
        String batchStr = (cs != null && cs.ok) ? cs.batchSeatsSummary : "0/0";
        int acbAutoCnt = (acc != null && acc.ok) ? acc.autoActivatedBankCount : 0;

        TextView tvSub = new TextView(this);
        String hm = (cs != null && !cs.fetchedAtHm.isEmpty()) ? cs.fetchedAtHm : (acc != null ? acc.fetchedAtHm : "");
        tvSub.setText((isEn ? "Entity: " : "Pháp nhân: ")
                + LegalInfo.getEntityShortName(sess.activeEntity)
                + (hm.isEmpty() ? "" : (" · " + hm)));
        tvSub.setTextColor(COLOR_TEXT_MUTED);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        tvSub.setPadding(0, dp(3), 0, dp(8));
        card.addView(tvSub);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button k1 = createKpiMiniBtn(
                isEn ? ("⏳ Open\n" + openCnt) : ("⏳ Chờ xử lý\n" + openCnt),
                openCnt > 0 ? Color.parseColor("#FEF0C7") : Color.parseColor("#F4F8FA"),
                openCnt > 0 ? COLOR_WARN : COLOR_TEXT_DARK
        );
        k1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isMgr) openManagerApprovalAtTab(ManagerApprovalActivity.TAB_OPEN_QUEUE);
                else openCsTechLookupAtTab(CsTechLookupActivity.TAB_OPEN_PENDING);
            }
        });

        Button k2 = createKpiMiniBtn(
                isEn ? ("💳 VietQR\n" + waitPayCnt) : ("💳 Chờ TT\n" + waitPayCnt),
                waitPayCnt > 0 ? Color.parseColor("#FFFAEB") : Color.parseColor("#F4F8FA"),
                waitPayCnt > 0 ? COLOR_WARN : COLOR_TEXT_DARK
        );
        k2.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCsTechLookupAtTab(CsTechLookupActivity.TAB_OPEN_PENDING); }
        });

        Button k3 = createKpiMiniBtn(
                isEn ? ("🔄 PC Swap\n" + swapCnt) : ("🔄 Đổi PC\n" + swapCnt),
                swapCnt > 0 ? Color.parseColor("#F4F3FF") : Color.parseColor("#F4F8FA"),
                swapCnt > 0 ? Color.parseColor("#5925DC") : COLOR_TEXT_DARK
        );
        k3.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isMgr) openManagerApprovalAtTab(ManagerApprovalActivity.TAB_REPLACE_PC);
                else openCsTechLookupAtTab(CsTechLookupActivity.TAB_REPLACE_PC);
            }
        });

        Button k4 = createKpiMiniBtn(
                isEn ? ("✅ Issued\n" + approvedCnt) : ("✅ Đã cấp\n" + approvedCnt),
                Color.parseColor("#ECFDF3"),
                COLOR_SUCCESS
        );
        k4.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isMgr) openManagerApprovalAtTab(ManagerApprovalActivity.TAB_ISSUED_ACTIVE);
                else openCsTechLookupAtTab(CsTechLookupActivity.TAB_ALL_QUEUE);
            }
        });

        row1.addView(k1, kpiGridCellParams(true));
        row1.addView(k2, kpiGridCellParams(true));
        row1.addView(k3, kpiGridCellParams(true));
        row1.addView(k4, kpiGridCellParams(false));
        card.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRow2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRow2.topMargin = dp(6);
        row2.setLayoutParams(lpRow2);

        Button k5 = createKpiMiniBtn(
                isEn ? ("🚫 Revoked\n" + revokedCnt) : ("🚫 Thu hồi\n" + revokedCnt),
                revokedCnt > 0 ? Color.parseColor("#FEE4E2") : Color.parseColor("#F4F8FA"),
                revokedCnt > 0 ? COLOR_DANGER : COLOR_TEXT_DARK
        );
        k5.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isMgr) openManagerApprovalAtTab(ManagerApprovalActivity.TAB_REVOKED_KEYS);
                else openCsTechLookupAtTab(CsTechLookupActivity.TAB_ALL_QUEUE);
            }
        });

        Button k6 = createKpiMiniBtn(
                isEn ? ("⏱️ 03h Trial\n" + trialsCnt) : ("⏱️ Dùng thử\n" + trialsCnt),
                Color.parseColor("#F4F8FA"),
                COLOR_NAVY
        );
        k6.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCsTechLookupAtTab(CsTechLookupActivity.TAB_TRIALS); }
        });

        Button k7 = createKpiMiniBtn(
                isEn ? ("🏥 Batch\n" + batchStr) : ("🏥 HĐ Lô\n" + batchStr),
                Color.parseColor("#EEF6F8"),
                COLOR_TEAL
        );
        k7.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCsTechLookupAtTab(CsTechLookupActivity.TAB_BATCHES); }
        });

        Button k8 = createKpiMiniBtn(
                isEn ? ("🏦 ACB 24/7\n" + acbAutoCnt) : ("🏦 Tự kích\n" + acbAutoCnt),
                Color.parseColor("#ECFDF3"),
                COLOR_SUCCESS
        );
        k8.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (canAcc) openAccountingDeskAtTab(AccountingDeskActivity.TAB_BANK_ALL);
                else openCsTechLookupAtTab(CsTechLookupActivity.TAB_ALL_QUEUE);
            }
        });

        row2.addView(k5, kpiGridCellParams(true));
        row2.addView(k6, kpiGridCellParams(true));
        row2.addView(k7, kpiGridCellParams(true));
        row2.addView(k8, kpiGridCellParams(false));
        card.addView(row2);

        return card;
    }

    private View buildSessionSecurityFooterCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createSectionTitle(isEn
                ? "🛡️ Personal Phone Security & Per-User PIN Control"
                : "🛡️ Bảo mật Điện thoại Cá nhân & Mã PIN Theo Tài khoản"));

        TextView tvInfo = new TextView(this);
        tvInfo.setTextColor(COLOR_TEXT_MUTED);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
        tvInfo.setPadding(0, dp(6), 0, dp(10));
        String permLine = AppPermissionsHelper.buildPermissionsStatusSummary(this, isEn);
        String nextSlotHm = OtaUpdateManager.formatNextEvenHourDisplay();
        tvInfo.setText(isEn
                ? ("• " + permLine + "\n"
                  + "• Silent Auto-Update: Checks every 2h on even hours (next: " + nextSlotHm + ").\n"
                  + "• Anti-Spy 6-Digit PIN saved per user · Banking-Safe (0 Accessibility, 0 Overlay).")
                : ("• " + permLine + "\n"
                  + "• Tự động kiểm tra bản mới ngầm mỗi 2 giờ chẵn (mốc kế: " + nextSlotHm + ").\n"
                  + "• Mã PIN 6 số lưu riêng theo tài khoản · Tương thích Ngân hàng (0 Trợ năng, 0 Vẽ đè)."));
        card.addView(tvInfo);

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
                        .setTitle(isEn ? "Sign Out (Keep Personal PIN)?" : "Đăng xuất (Giữ Mã PIN 6 số)?")
                        .setMessage(isEn
                                ? ("Closes active session for " + sess.account + ". Your personal 6-digit Quick PIN remains saved on this phone so you won't need to recreate it next time.")
                                : ("Đóng phiên làm việc hiện tại của " + sess.account + ". Mã PIN 6 số cá nhân vẫn được giữ nguyên trên máy để lần đăng nhập sau vào thẳng Bàn làm việc."))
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
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, dp(40), 0.95f);
        row.addView(btnChangePin, lp1);
        row.addView(btnLegal, lp2);
        row.addView(btnSignOut, lp3);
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button createPrimaryBtn(String label, int bgColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), dp(4), dp(12), dp(4));
        b.setBackground(roundedBox(bgColor, 10, bgColor, 0));
        return b;
    }

    private LinearLayout.LayoutParams kpiGridCellParams(boolean withRightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (withRightMargin) {
            lp.rightMargin = dp(5);
        }
        return lp;
    }

    private Button createKpiMiniBtn(String label, int bgColor, int fgColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(42));
        b.setMinHeight(dp(42));
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        b.setBackground(roundedBox(bgColor, 8, Color.parseColor("#CBD9E0"), 1));
        return b;
    }

    private Button createSecondaryActionBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(COLOR_TEAL);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setBackground(roundedBox(Color.parseColor("#EBF6F8"), 9, Color.parseColor("#A7D8E2"), 1));
        return b;
    }

    private void copyToClipboard(String label, String content, String toastMsg) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, content));
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        }
    }
}
