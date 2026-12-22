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
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ban Phe duyet & Ky so Tu xa License ANM4 danh rieng cho Quan ly / Ban Giam doc
 * (Giai doan 3.3 - v1.2.0 Build 3):
 * - Ho tro 05 Tab dieu hanh: Ho so nhan vien Trinh duyet, Doi PC Bao hanh (REPLACE_PC 0 d),
 *   Tat ca Ho so cho ky ANM4, Danh sach May da cap Key va So Thu hoi (Revoked_Keys).
 * - Xac thuc Ma PIN Ky so ANM4 tuc thoi tren RAM (TUYET DOI khong luu PIN xuong bo nho may)
 *   de mo phong bi SEALED_ANM4_KEYBUNDLE tren may chu Code.gs, ky RSA-2048 cap ma ANM4,
 *   tu dong thu hoi Key may cu khi doi PC va ghi vet minh bach vao Tax_Ledger_KCT.
 */
public final class ManagerApprovalActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "initial_tab";
    public static final String EXTRA_INITIAL_QUERY = "initial_query";
    public static final String EXTRA_FOCUS_REQUEST_ID = "focus_request_id";

    public static final int TAB_ESCALATED = 0;
    public static final int TAB_REPLACE_PC = 1;
    public static final int TAB_OPEN_QUEUE = 2;
    public static final int TAB_ISSUED_ACTIVE = 3;
    public static final int TAB_REVOKED_KEYS = 4;

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_BG = Color.parseColor("#F2F6F8");
    private static final int COLOR_CARD = Color.WHITE;
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");
    private static final int COLOR_WARN = Color.parseColor("#B54708");
    private static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    private static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private int activeTab = TAB_ESCALATED;
    private String currentSearchQuery = "";
    private String pendingFocusRequestId = "";
    private volatile boolean busyNetwork = false;

    private StaffModels.CsTechWorkspaceSnapshot currentCsSnap = null;
    private StaffModels.AccountingWorkspaceSnapshot currentAccSnap = null;

    // Persistent Top UI (Preserves IME focus for Vietnamese Telex/VNI typing)
    private TextView tvHeaderEntityLine;
    private Button btnSwitchEntityChip;
    private ProgressBar progressTop;
    private TextView tvFeedbackBanner;
    private EditText etSearchBox;
    private final Button[] tabButtons = new Button[5];
    private LinearLayout topToolbarContainer;
    private TextView tvSummaryLine;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(COLOR_NAVY);
        }

        Intent intent = getIntent();
        if (intent != null) {
            int initTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_ESCALATED);
            if (initTab >= TAB_ESCALATED && initTab <= TAB_REVOKED_KEYS) {
                activeTab = initTab;
            }
            String initQ = intent.getStringExtra(EXTRA_INITIAL_QUERY);
            if (initQ != null) {
                currentSearchQuery = initQ.trim();
            }
            if (savedInstanceState == null) {
                String focusId = intent.getStringExtra(EXTRA_FOCUS_REQUEST_ID);
                if (focusId != null) {
                    pendingFocusRequestId = focusId.trim();
                }
            }
        }

        buildScreenSkeleton();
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
        if (!StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)) {
            Toast.makeText(this,
                    StaffConfig.isEnglish(this)
                            ? "Restricted to Manager / Director accounts."
                            : "Chức năng ký số ANM4 chỉ dành cho Quản lý / Ban Giám đốc.",
                    Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        refreshHeaderForSession(sess);

        RelayApiClient.hydrateMemoryCachesFromLocalDisk(this, sess, StaffConfig.isEnglish(this));
        StaffModels.CsTechWorkspaceSnapshot cachedCs =
                RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        StaffModels.AccountingWorkspaceSnapshot cachedAcc =
                RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        if (cachedCs != null && cachedCs.ok) {
            currentCsSnap = cachedCs;
            currentAccSnap = cachedAcc;
            refreshTabsAndRenderList();
            checkPendingFocusDialog();
            loadApprovalDataAsync(false);
        } else {
            loadApprovalDataAsync(true);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        SecureSessionStore.markAppBackgroundedNow(this);
    }

    @Override
    protected void onDestroy() {
        ioExecutor.shutdownNow();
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
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, forceUnlock);
        if (revokedReason != null && !revokedReason.isEmpty()) {
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON, revokedReason);
        }
        startActivity(i);
        finish();
    }

    // =========================================================================
    // 1. Skeleton UI Builder
    // =========================================================================
    private void buildScreenSkeleton() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        // Corporate Navy Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(14), dp(14), dp(14), dp(12));

        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnBack = createHeaderChip(isEn ? "← Desk" : "← Bàn LV");
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        navRow.addView(btnBack);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn ? "✍️ ANM4 Remote Signing" : "✍️ Ký duyệt License ANM4");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setPadding(dp(10), 0, dp(6), 0);
        navRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSwitchEntityChip = createHeaderChip("⇄ Nam Thanh");
        btnSwitchEntityChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleActiveEntity();
            }
        });
        navRow.addView(btnSwitchEntityChip);

        Button btnReload = createHeaderChip("🔄");
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpRel.leftMargin = dp(6);
        btnReload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadApprovalDataAsync(true);
            }
        });
        navRow.addView(btnReload, lpRel);
        header.addView(navRow);

        tvHeaderEntityLine = new TextView(this);
        tvHeaderEntityLine.setTextColor(COLOR_GOLD);
        tvHeaderEntityLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvHeaderEntityLine.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeaderEntityLine.setPadding(0, dp(7), 0, 0);
        header.addView(tvHeaderEntityLine);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressTop = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressTop.setIndeterminate(true);
        progressTop.setVisibility(View.GONE);
        root.addView(progressTop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        // Persistent Search & 5 Filter Tabs
        LinearLayout filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.VERTICAL);
        filterBar.setBackgroundColor(Color.WHITE);
        filterBar.setPadding(dp(12), dp(10), dp(12), dp(9));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        etSearchBox = new EditText(this);
        etSearchBox.setSingleLine(true);
        etSearchBox.setHint(isEn
                ? "Filter ANM-..., Clinic/Hospital, MST, Batch HDL-..."
                : "Lọc nhanh mã máy ANM-..., Phòng khám/BV, MST, Lô HDL-...");
        etSearchBox.setTextColor(COLOR_TEXT_DARK);
        etSearchBox.setHintTextColor(Color.parseColor("#8CA0AA"));
        etSearchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etSearchBox.setPadding(dp(11), dp(8), dp(11), dp(8));
        etSearchBox.setBackground(roundedBox(Color.parseColor("#F5F8FA"), 9, Color.parseColor("#C7D6DD"), 1));
        if (!currentSearchQuery.isEmpty()) {
            etSearchBox.setText(currentSearchQuery);
            etSearchBox.setSelection(currentSearchQuery.length());
        }
        etSearchBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                currentSearchQuery = s == null ? "" : StaffModels.normalizeNfc(s.toString());
                refreshTabsAndRenderList();
            }
        });
        searchRow.addView(etSearchBox, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button btnClear = new Button(this);
        btnClear.setAllCaps(false);
        btnClear.setText("✕");
        btnClear.setTextColor(COLOR_TEXT_MUTED);
        btnClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnClear.setBackground(roundedBox(Color.parseColor("#EEF3F6"), 8, Color.parseColor("#CFDCE2"), 1));
        LinearLayout.LayoutParams lpClr = new LinearLayout.LayoutParams(dp(38), dp(40));
        lpClr.leftMargin = dp(6);
        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etSearchBox.setText("");
            }
        });
        searchRow.addView(btnClear, lpClr);
        filterBar.addView(searchRow);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, dp(8), 0, 0);

        for (int i = 0; i < tabButtons.length; i++) {
            final int idx = i;
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            chip.setPadding(dp(11), dp(2), dp(11), dp(2));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = idx;
                    refreshTabsAndRenderList();
                }
            });
            LinearLayout.LayoutParams lpC = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (i < tabButtons.length - 1) {
                lpC.rightMargin = dp(6);
            }
            tabButtons[i] = chip;
            tabRow.addView(chip, lpC);
        }
        tabScroll.addView(tabRow);
        filterBar.addView(tabScroll);

        root.addView(filterBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View div = new View(this);
        div.setBackgroundColor(Color.parseColor("#D5E2E8"));
        root.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(10), dp(12), dp(26));

        tvFeedbackBanner = new TextView(this);
        tvFeedbackBanner.setVisibility(View.GONE);
        tvFeedbackBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvFeedbackBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lpFb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpFb.bottomMargin = dp(8);
        body.addView(tvFeedbackBanner, lpFb);

        topToolbarContainer = new LinearLayout(this);
        topToolbarContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(topToolbarContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvSummaryLine = new TextView(this);
        tvSummaryLine.setTextColor(COLOR_TEXT_MUTED);
        tvSummaryLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvSummaryLine.setTypeface(Typeface.DEFAULT_BOLD);
        tvSummaryLine.setPadding(dp(2), dp(4), dp(2), dp(8));
        body.addView(tvSummaryLine);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshTabsAndRenderList();
    }

    private Button createHeaderChip(String label) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setMinimumHeight(dp(32));
        b.setMinHeight(dp(32));
        b.setBackground(roundedBox(Color.parseColor("#1D6484"), 8, Color.parseColor("#549BB8"), 1));
        return b;
    }

    private void refreshHeaderForSession(SecureSessionStore.StaffSession sess) {
        boolean isEn = StaffConfig.isEnglish(this);
        String modeTag = sess.offlineDemoMode
                ? (isEn ? " · [TEST PIN: >=6 chars]" : " · [KIỂM THỬ PIN >=6 ký tự]")
                : (isEn ? " · [LIVE RSA-2048]" : " · [KÝ SỐ TRỰC TUYẾN]");
        tvHeaderEntityLine.setText("🏢 " + LegalInfo.getEntityDisplayName(sess.activeEntity)
                + " (MST: " + LegalInfo.getEntityTaxId(sess.activeEntity) + ")" + modeTag);

        boolean canBoth = sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN)
                && sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH);
        if (canBoth) {
            String nextEnt = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(sess.activeEntity)
                    ? LegalInfo.ENTITY_CODE_NAM_THANH
                    : LegalInfo.ENTITY_CODE_AN_NGUYEN;
            btnSwitchEntityChip.setVisibility(View.VISIBLE);
            btnSwitchEntityChip.setText("⇄ " + LegalInfo.getEntityShortName(nextEnt));
        } else {
            btnSwitchEntityChip.setVisibility(View.GONE);
        }
    }

    private void toggleActiveEntity() {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        String nextEntity = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(sess.activeEntity)
                ? LegalInfo.ENTITY_CODE_NAM_THANH
                : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        if (!sess.canAccessEntity(nextEntity)) {
            return;
        }
        SecureSessionStore.StaffSession updated = SecureSessionStore.updateActiveEntity(this, nextEntity);
        if (updated != null) {
            refreshHeaderForSession(updated);
            currentCsSnap = RelayApiClient.getCachedCsTechSnapshot(updated.activeEntity);
            currentAccSnap = RelayApiClient.getCachedAccountingSnapshot(updated.activeEntity);
            refreshTabsAndRenderList();
            loadApprovalDataAsync(false);
        }
    }

    private void showFeedback(String msg, boolean isError) {
        if (tvFeedbackBanner == null) {
            return;
        }
        tvFeedbackBanner.setText(msg);
        tvFeedbackBanner.setTextColor(isError ? COLOR_DANGER : COLOR_SUCCESS);
        tvFeedbackBanner.setBackground(roundedBox(
                isError ? Color.parseColor("#FEE4E2") : Color.parseColor("#DCFAE6"),
                10,
                isError ? Color.parseColor("#FDA29B") : Color.parseColor("#75E0A7"),
                1
        ));
        tvFeedbackBanner.setVisibility(View.VISIBLE);
    }

    // =========================================================================
    // 2. Data Sync (Requests_Queue + Revoked_Keys + Executive Cache)
    // =========================================================================
    private void loadApprovalDataAsync(final boolean forceRefresh) {
        if (busyNetwork) {
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        busyNetwork = true;
        progressTop.setVisibility(View.VISIBLE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.CsTechWorkspaceSnapshot cs =
                        RelayApiClient.fetchCsTechWorkspace(
                                ManagerApprovalActivity.this, sess, sess.activeEntity, forceRefresh, isEn);
                final StaffModels.AccountingWorkspaceSnapshot acc =
                        RelayApiClient.fetchAccountingWorkspace(
                                ManagerApprovalActivity.this, sess, sess.activeEntity, forceRefresh, isEn);
                RelayApiClient.fetchDualEntityExecutiveSnapshot(
                        ManagerApprovalActivity.this, sess, forceRefresh, isEn);

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetwork = false;
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);
                        if (cs.sessionRevoked || acc.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(ManagerApprovalActivity.this);
                            redirectToAuth(false, cs.sessionRevoked ? cs.message : acc.message);
                            return;
                        }
                        if (cs.ok) {
                            currentCsSnap = cs;
                            if (acc.ok) {
                                currentAccSnap = acc;
                            }
                            refreshTabsAndRenderList();
                            checkPendingFocusDialog();
                        } else {
                            showFeedback(cs.message, true);
                        }
                    }
                });
            }
        });
    }

    private void checkPendingFocusDialog() {
        if (pendingFocusRequestId == null || pendingFocusRequestId.isEmpty()
                || currentCsSnap == null || !currentCsSnap.ok) {
            return;
        }
        String targetId = pendingFocusRequestId;
        pendingFocusRequestId = "";
        for (StaffModels.LicenseRequestItem r : currentCsSnap.requests) {
            if (targetId.equalsIgnoreCase(r.requestId) || targetId.equalsIgnoreCase(r.deviceCode)) {
                showManagerSigningDialog(r);
                return;
            }
        }
    }

    // =========================================================================
    // 3. Tab Filtering & Card Rendering
    // =========================================================================
    private void refreshTabsAndRenderList() {
        final boolean isEn = StaffConfig.isEnglish(this);

        int escCnt = 0;
        int swapCnt = 0;
        int openCnt = 0;
        int issuedCnt = 0;
        if (currentCsSnap != null && currentCsSnap.ok) {
            for (StaffModels.LicenseRequestItem r : currentCsSnap.requests) {
                if (StaffModels.STATUS_ESCALATED_MANAGER.equals(r.status)) {
                    escCnt++;
                }
                if (r.isReplacePcFlow() && r.isActionablePending()) {
                    swapCnt++;
                }
                if (r.isActionablePending()) {
                    openCnt++;
                }
                if (StaffModels.STATUS_APPROVED.equals(r.status)) {
                    issuedCnt++;
                }
            }
        }
        int revCnt = (currentAccSnap != null && currentAccSnap.ok)
                ? currentAccSnap.revokedKeys.size() : 0;

        String[] labels = isEn
                ? new String[]{
                "📨 Escalated (" + escCnt + ")",
                "🔄 PC Swap (" + swapCnt + ")",
                "⏳ Open Sign (" + openCnt + ")",
                "✅ Issued (" + issuedCnt + ")",
                "🚫 Revoked (" + revCnt + ")"
        }
                : new String[]{
                "📨 Trình duyệt (" + escCnt + ")",
                "🔄 Đổi PC BH (" + swapCnt + ")",
                "⏳ Chờ ký ANM4 (" + openCnt + ")",
                "✅ Đã cấp Key (" + issuedCnt + ")",
                "🚫 Sổ Thu hồi (" + revCnt + ")"
        };

        for (int i = 0; i < tabButtons.length; i++) {
            Button b = tabButtons[i];
            if (b == null) {
                continue;
            }
            b.setText(labels[i]);
            if (i == activeTab) {
                b.setTextColor(Color.WHITE);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
            } else {
                b.setTextColor(COLOR_TEXT_DARK);
                b.setTypeface(Typeface.DEFAULT);
                b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 9, Color.parseColor("#C7D5DC"), 1));
            }
        }

        topToolbarContainer.removeAllViews();
        listContainer.removeAllViews();

        if (currentCsSnap == null || !currentCsSnap.ok) {
            tvSummaryLine.setText(isEn
                    ? "Loading pending approvals & ANM4 signing queue..."
                    : "Đang tải danh sách hồ sơ chờ phê duyệt & sổ thu hồi Key...");
            return;
        }

        String qLower = currentSearchQuery == null ? "" : currentSearchQuery.toLowerCase(Locale.getDefault()).trim();

        // Tab 4: Revoked_Keys Registry + Emergency Direct Revoke Button
        if (activeTab == TAB_REVOKED_KEYS) {
            Button btnDirectRevoke = createActionBtn(
                    isEn ? "🚫 Emergency Revoke by Device Code (ANM-...)"
                            : "🚫 Thu hồi Khẩn Bản quyền theo Mã máy (ANM-...)",
                    Color.parseColor("#FEE4E2"),
                    COLOR_DANGER
            );
            LinearLayout.LayoutParams lpDir = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            lpDir.bottomMargin = dp(8);
            btnDirectRevoke.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDirectRevokeByDeviceCodeDialog(isEn);
                }
            });
            topToolbarContainer.addView(btnDirectRevoke, lpDir);

            List<StaffModels.RevokedKeyItem> revList = new ArrayList<StaffModels.RevokedKeyItem>();
            if (currentAccSnap != null && currentAccSnap.ok) {
                for (StaffModels.RevokedKeyItem rk : currentAccSnap.revokedKeys) {
                    if (rk.matchesQuery(qLower)) {
                        revList.add(rk);
                    }
                }
            }
            tvSummaryLine.setText(isEn
                    ? ("Showing " + revList.size() + " revoked device key(s) in Revoked_Keys")
                    : ("Hiển thị " + revList.size() + " mã máy đã bị thu hồi trong bảng Revoked_Keys"));

            if (revList.isEmpty()) {
                listContainer.addView(buildEmptyStateCard(isEn
                        ? "No revoked keys recorded in this entity."
                        : "Chưa có mã thiết bị nào bị thu hồi trong pháp nhân này."));
                return;
            }
            for (int i = 0; i < revList.size(); i++) {
                listContainer.addView(buildRevokedKeyCard(revList.get(i), isEn), rowMarginParams(i));
            }
            return;
        }

        // Tabs 0..3: Requests_Queue items filtered by Manager view
        List<StaffModels.LicenseRequestItem> filtered = new ArrayList<StaffModels.LicenseRequestItem>();
        for (StaffModels.LicenseRequestItem r : currentCsSnap.requests) {
            if (!r.matchesQuery(currentSearchQuery)) {
                continue;
            }
            if (activeTab == TAB_ESCALATED && !StaffModels.STATUS_ESCALATED_MANAGER.equals(r.status)) {
                continue;
            }
            if (activeTab == TAB_REPLACE_PC && !(r.isReplacePcFlow() && r.isActionablePending())) {
                continue;
            }
            if (activeTab == TAB_OPEN_QUEUE && !r.isActionablePending()) {
                continue;
            }
            if (activeTab == TAB_ISSUED_ACTIVE && !StaffModels.STATUS_APPROVED.equals(r.status)) {
                continue;
            }
            filtered.add(r);
        }

        tvSummaryLine.setText(isEn
                ? ("Showing " + filtered.size() + " ticket(s) — Tap any card to Sign with ANM4 PIN")
                : ("Hiển thị " + filtered.size() + " hồ sơ — Chạm vào thẻ để Ký số PIN ANM4 / Thu hồi Key"));

        if (filtered.isEmpty()) {
            String emptyText;
            if (activeTab == TAB_ESCALATED) {
                emptyText = isEn ? "✅ No escalated staff tickets waiting Manager review."
                        : "✅ Không còn hồ sơ vướng mắc nào do nhân viên trình lên chờ duyệt.";
            } else if (activeTab == TAB_REPLACE_PC) {
                emptyText = isEn ? "✅ Zero pending warranty PC swap requests."
                        : "✅ Không có yêu cầu xin đổi PC hỏng phần cứng nào đang chờ ký.";
            } else {
                emptyText = isEn ? "No license records match your filter."
                        : "Không có hồ sơ bản quyền nào khớp bộ lọc hiện tại.";
            }
            listContainer.addView(buildEmptyStateCard(emptyText));
            return;
        }

        for (int i = 0; i < filtered.size(); i++) {
            listContainer.addView(buildManagerRequestCard(filtered.get(i), isEn), rowMarginParams(i));
        }
    }

    private LinearLayout.LayoutParams rowMarginParams(int index) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (index > 0) {
            lp.topMargin = dp(9);
        }
        return lp;
    }

    private View buildEmptyStateCard(String msg) {
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(16), dp(20), dp(16), dp(20));
        tv.setBackground(roundedBox(Color.WHITE, 12, Color.parseColor("#D5E2E8"), 1));
        return tv;
    }

    private View buildManagerRequestCard(final StaffModels.LicenseRequestItem item, final boolean isEn) {
        boolean isEsc = StaffModels.STATUS_ESCALATED_MANAGER.equals(item.status);
        boolean isOpen = item.isActionablePending();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(
                COLOR_CARD,
                12,
                isEsc ? Color.parseColor("#9B8AFB")
                        : (isOpen ? Color.parseColor("#FEC84B") : Color.parseColor("#D5E2E8")),
                (isEsc || isOpen) ? 2 : 1
        ));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvId = new TextView(this);
        tvId.setText(item.requestId + " · " + item.getLocalizedTypeLabel(isEn));
        tvId.setTextColor(COLOR_NAVY);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvId.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int bBg = isEsc ? Color.parseColor("#F4F3FF")
                : (isOpen ? Color.parseColor("#FEF0C7") : Color.parseColor("#DCFAE6"));
        int bFg = isEsc ? COLOR_PURPLE : (isOpen ? COLOR_WARN : COLOR_SUCCESS);
        topRow.addView(createBadgeView(item.getLocalizedStatusBadge(isEn), bBg, bFg));
        card.addView(topRow);

        TextView tvCust = new TextView(this);
        tvCust.setText(item.customerName);
        tvCust.setTextColor(COLOR_TEXT_DARK);
        tvCust.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        tvCust.setTypeface(Typeface.DEFAULT_BOLD);
        tvCust.setPadding(0, dp(4), 0, dp(2));
        card.addView(tvCust);

        StringBuilder meta = new StringBuilder();
        meta.append("🖥️ ").append(item.deviceCode);
        if (!item.oldDeviceCode.isEmpty()) {
            meta.append(isEn ? "  (Revokes old: " : "  (Thu hồi máy cũ: ").append(item.oldDeviceCode).append(")");
        }
        meta.append("\n📦 ").append(StaffModels.getTierDisplayName(item.requestedTier, isEn))
                .append(" · ").append(item.expiryPolicy)
                .append("  |  💰 ").append(StaffModels.formatVnd(item.getEffectiveAmountVnd(), isEn));
        if (!item.batchCode.isEmpty()) {
            meta.append("\n🏥 ").append(isEn ? "Batch Contract: " : "Hợp đồng Lô: ").append(item.batchCode);
        }

        TextView tvMeta = new TextView(this);
        tvMeta.setText(meta.toString());
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f);
        card.addView(tvMeta);

        if (!item.escalationNote.isEmpty()) {
            TextView tvEsc = new TextView(this);
            tvEsc.setText("📨 " + (item.escalatedBy.isEmpty() ? "" : ("[" + item.escalatedBy + "] "))
                    + item.escalationNote);
            tvEsc.setTextColor(COLOR_PURPLE);
            tvEsc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
            tvEsc.setBackground(roundedBox(Color.parseColor("#F4F3FF"), 8, Color.parseColor("#D9D6FE"), 1));
            tvEsc.setPadding(dp(9), dp(6), dp(9), dp(6));
            LinearLayout.LayoutParams lpE = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpE.topMargin = dp(6);
            card.addView(tvEsc, lpE);
        } else if (!item.internalNote.isEmpty()) {
            TextView tvNote = new TextView(this);
            tvNote.setText("📝 " + item.internalNote);
            tvNote.setTextColor(COLOR_TEXT_MUTED);
            tvNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            tvNote.setPadding(0, dp(4), 0, 0);
            card.addView(tvNote);
        }

        TextView tvActionHint = new TextView(this);
        if (isOpen) {
            tvActionHint.setText(item.isReplacePcFlow()
                    ? (isEn ? "✍️ Tap to Sign ANM4 PC Swap & Auto-Revoke Old Key →"
                    : "✍️ Chạm để Nhập PIN Ký Đổi PC & Tự động Thu hồi Máy cũ →")
                    : (isEn ? "✍️ Tap to Enter Signing PIN & Issue ANM4 License →"
                    : "✍️ Chạm để Nhập Mã PIN Ký số & Cấp License ANM4 →"));
            tvActionHint.setTextColor(isEsc ? COLOR_PURPLE : COLOR_NAVY);
        } else {
            tvActionHint.setText(isEn
                    ? "Tap to Copy ANM4 Key for Zalo or Revoke License →"
                    : "Chạm để Chép Mã ANM4 gửi Zalo hoặc Ký Thu hồi Key (Revoke) →");
            tvActionHint.setTextColor(COLOR_TEAL);
        }
        tvActionHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvActionHint.setTypeface(Typeface.DEFAULT_BOLD);
        tvActionHint.setPadding(0, dp(7), 0, 0);
        card.addView(tvActionHint);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showManagerSigningDialog(item);
            }
        });
        return card;
    }

    private View buildRevokedKeyCard(final StaffModels.RevokedKeyItem rk, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#FDA29B"), 1));
        card.setPadding(dp(13), dp(11), dp(13), dp(11));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvId = new TextView(this);
        tvId.setText("🚫 " + rk.revokeId + " · " + rk.revokedAt);
        tvId.setTextColor(COLOR_DANGER);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvId.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(createBadgeView(
                isEn ? "REVOKED" : "ĐÃ KHÓA KEY",
                Color.parseColor("#FEE4E2"),
                COLOR_DANGER
        ));
        card.addView(topRow);

        TextView tvDev = new TextView(this);
        tvDev.setText(rk.deviceCode + "  (" + rk.tier + ")");
        tvDev.setTextColor(COLOR_TEXT_DARK);
        tvDev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
        tvDev.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvDev.setPadding(0, dp(4), 0, dp(2));
        card.addView(tvDev);

        String info = "• " + rk.customerName
                + (rk.replacedByDeviceCode.isEmpty()
                ? "" : ("\n• " + (isEn ? "Replaced by new PC: " : "Đã cấp đổi sang máy mới: ") + rk.replacedByDeviceCode))
                + "\n• " + (isEn ? "Reason: " : "Lý do thu hồi: ") + rk.reason
                + (rk.revokedBy.isEmpty() ? "" : ("\n• " + (isEn ? "Authorized by: " : "Người ký khóa: ") + rk.revokedBy));

        TextView tvInfo = new TextView(this);
        tvInfo.setText(info);
        tvInfo.setTextColor(COLOR_TEXT_DARK);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        card.addView(tvInfo);

        return card;
    }

    private TextView createBadgeView(String text, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(8), dp(3), dp(8), dp(3));
        tv.setBackground(roundedBox(bg, 7, fg, 0));
        return tv;
    }

    // =========================================================================
    // 4. 1-Tap ANM4 Remote Signing Dialog (Issue / Replace PC / Revoke / Reject)
    // =========================================================================
    private void showManagerSigningDialog(final StaffModels.LicenseRequestItem item) {
        final boolean isEn = StaffConfig.isEnglish(this);
        final boolean isOpen = item.isActionablePending();

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(10));

        StringBuilder hw = new StringBuilder();
        hw.append("• Hồ sơ: ").append(item.requestId).append(" [").append(item.getLocalizedStatusBadge(isEn)).append("]\n");
        hw.append("• Khách hàng: ").append(item.customerName)
                .append(item.taxId.isEmpty() ? "" : (" (MST: " + item.taxId + ")")).append("\n");
        hw.append("• Mã máy đích: ").append(item.deviceCode);
        if (!item.pcName.isEmpty()) {
            hw.append(" (").append(item.pcName).append(")");
        }
        hw.append("\n");
        if (!item.winId.isEmpty()) {
            hw.append("• Windows ID: ").append(item.winId).append("\n");
        }
        if (!item.mbId.isEmpty()) {
            hw.append("• Mainboard ID: ").append(item.mbId).append("\n");
        }
        if (!item.batchCode.isEmpty()) {
            hw.append("• Hợp đồng Lô: ").append(item.batchCode).append("\n");
        }
        if (!item.escalationNote.isEmpty()) {
            hw.append("• Trình duyệt từ ").append(item.escalatedBy).append(": ").append(item.escalationNote);
        } else if (!item.internalNote.isEmpty()) {
            hw.append("• Ghi chú: ").append(item.internalNote);
        }

        TextView tvHw = new TextView(this);
        tvHw.setText(hw.toString().trim());
        tvHw.setTextColor(COLOR_TEXT_DARK);
        tvHw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvHw.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 10, Color.parseColor("#D0E0E8"), 1));
        tvHw.setPadding(dp(11), dp(9), dp(11), dp(9));
        box.addView(tvHw);

        if (!isOpen && !item.issuedTokenPreview.isEmpty()) {
            Button btnCopyKey = createActionBtn(
                    isEn ? "📋 Copy Issued ANM4 Key & Zalo Notice"
                            : "📋 Chép Mã ANM4 Đã cấp & Thông báo gửi Zalo",
                    Color.parseColor("#E8F5F8"),
                    COLOR_TEAL
            );
            LinearLayout.LayoutParams lpCk = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
            lpCk.topMargin = dp(9);
            btnCopyKey.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyToClipboard("AnNguyen_ANM4_License",
                            item.buildZaloIssuedLicenseDeliveryText(item.issuedTokenPreview, isEn),
                            isEn ? "Copied ANM4 activation message!"
                                    : "Đã sao chép Mã kích hoạt ANM4 gửi Zalo!");
                }
            });
            box.addView(btnCopyKey, lpCk);
        }

        // Editable Package & Term selectors when ticket is open
        final String[] selectedTier = new String[]{item.requestedTier};
        final String[] selectedExp = new String[]{item.expiryPolicy.isEmpty() ? "PERPETUAL" : item.expiryPolicy};
        final Button[] tierBtns = new Button[3];
        final String[] tierCodes = new String[]{StaffModels.TIER_BASIC, StaffModels.TIER_PRO1, StaffModels.TIER_PRO2};
        final Button[] expBtns = new Button[3];
        final String[] expCodes = new String[]{"PERPETUAL", "1Y", "2Y"};

        final EditText etOldDevice = createDialogInput(
                "ANM-XXXX-XXXX-XXXX (nếu đổi PC bảo hành)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, false);
        etOldDevice.setTypeface(Typeface.MONOSPACE);
        etOldDevice.setText(item.oldDeviceCode);

        final EditText etPriceVnd = createDialogInput(
                isEn ? "Approved KCT Price VND" : "Giá chốt đối soát KCT (VNĐ)",
                InputType.TYPE_CLASS_NUMBER, false);
        etPriceVnd.setText(Long.toString(item.isReplacePcFlow() ? 0L : item.getEffectiveAmountVnd()));

        if (isOpen) {
            box.addView(createDialogLabel(isEn ? "1. Approve License Package:" : "1. Chốt Gói Bản quyền Cấp phép:"));
            LinearLayout tierRow = new LinearLayout(this);
            tierRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < tierCodes.length; i++) {
                final String tc = tierCodes[i];
                Button b = new Button(this);
                b.setAllCaps(false);
                b.setText(tc);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        selectedTier[0] = tc;
                        styleChipGroup(tierBtns, tierCodes, selectedTier[0]);
                        if (!item.isReplacePcFlow() && item.contractOverrideVnd < 0L) {
                            etPriceVnd.setText(Long.toString(
                                    StaffModels.getSuggestedKctPriceVnd(selectedTier[0], selectedExp[0])));
                        }
                    }
                });
                LinearLayout.LayoutParams lpT = new LinearLayout.LayoutParams(0, dp(36), 1f);
                if (i < 2) {
                    lpT.rightMargin = dp(6);
                }
                tierBtns[i] = b;
                tierRow.addView(b, lpT);
            }
            styleChipGroup(tierBtns, tierCodes, selectedTier[0]);
            box.addView(tierRow);

            box.addView(createDialogLabel(isEn ? "2. License Term:" : "2. Thời hạn Bản quyền:"));
            LinearLayout expRow = new LinearLayout(this);
            expRow.setOrientation(LinearLayout.HORIZONTAL);
            String[] expLabels = isEn
                    ? new String[]{"Perpetual", "1 Year", "2 Years"}
                    : new String[]{"Vĩnh viễn", "1 Năm (1Y)", "2 Năm (2Y)"};
            for (int i = 0; i < expCodes.length; i++) {
                final String ec = expCodes[i];
                Button b = new Button(this);
                b.setAllCaps(false);
                b.setText(expLabels[i]);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        selectedExp[0] = ec;
                        styleChipGroup(expBtns, expCodes, selectedExp[0]);
                        if (!item.isReplacePcFlow() && item.contractOverrideVnd < 0L) {
                            etPriceVnd.setText(Long.toString(
                                    StaffModels.getSuggestedKctPriceVnd(selectedTier[0], selectedExp[0])));
                        }
                    }
                });
                LinearLayout.LayoutParams lpE = new LinearLayout.LayoutParams(0, dp(36), 1f);
                if (i < 2) {
                    lpE.rightMargin = dp(6);
                }
                expBtns[i] = b;
                expRow.addView(b, lpE);
            }
            styleChipGroup(expBtns, expCodes, selectedExp[0]);
            box.addView(expRow);

            box.addView(createDialogLabel(isEn
                    ? "3. Old PC Code to Auto-Revoke (for Warranty PC Swap):"
                    : "3. Mã máy cũ cần Tự động Thu hồi (nếu là ca Đổi PC Bảo hành):"));
            box.addView(etOldDevice);

            box.addView(createDialogLabel(isEn
                    ? "4. Approved KCT Amount VND (0 for Warranty Swap):"
                    : "4. Giá trị Ghi sổ KCT VNĐ (0 đ nếu Đổi PC Bảo hành):"));
            box.addView(etPriceVnd);
        }

        box.addView(createDialogLabel(isOpen
                ? (isEn ? "5. Manager Approval / Rejection Note:" : "5. Ghi chú Phê duyệt / Lý do Từ chối:")
                : (isEn ? "Revocation Reason (required to Revoke Key):" : "Lý do Thu hồi Bản quyền (bắt buộc khi Khóa Key):")));
        final EditText etMgrNote = createDialogInput(
                isOpen
                        ? (isEn ? "Optional note for audit trail..." : "Ghi chú duyệt giá ưu đãi / đổi Mainboard...")
                        : (isEn ? "e.g. Hardware replaced or contract cancelled..." : "VD: Máy cũ hỏng Mainboard chuyển sang máy mới / Thanh lý HĐ..."),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                true
        );
        box.addView(etMgrNote);

        // Transient Masked ANM4 Signing PIN Input (NEVER persisted!)
        box.addView(createDialogLabel(isEn
                ? "🔐 ANM4 Master Signing PIN (Unlocks SEALED_ANM4_KEYBUNDLE):"
                : "🔐 Mã PIN Ký số ANM4 (Mở khóa SEALED_ANM4_KEYBUNDLE trên Server):"));

        LinearLayout pinRow = new LinearLayout(this);
        pinRow.setOrientation(LinearLayout.HORIZONTAL);
        pinRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText etSigningPin = createDialogInput(
                isEn ? "Enter Manager Signing PIN (>= 6 chars)" : "Nhập Mã PIN Ký số của Giám đốc (>= 6 ký tự)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                false
        );
        etSigningPin.setTransformationMethod(PasswordTransformationMethod.getInstance());
        pinRow.addView(etSigningPin, new LinearLayout.LayoutParams(0, dp(42), 1f));

        final boolean[] pinVisible = new boolean[]{false};
        final Button btnEye = createActionBtn("👁", Color.parseColor("#EEF3F6"), COLOR_TEXT_DARK);
        LinearLayout.LayoutParams lpEye = new LinearLayout.LayoutParams(dp(44), dp(42));
        lpEye.leftMargin = dp(6);
        btnEye.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pinVisible[0] = !pinVisible[0];
                etSigningPin.setTransformationMethod(pinVisible[0]
                        ? HideReturnsTransformationMethod.getInstance()
                        : PasswordTransformationMethod.getInstance());
                etSigningPin.setSelection(etSigningPin.getText().length());
            }
        });
        pinRow.addView(btnEye, lpEye);
        box.addView(pinRow);

        TextView tvPinSec = new TextView(this);
        tvPinSec.setText(isEn
                ? "🛡️ Zero-Storage Guarantee: Your ANM4 Signing PIN is never saved on this phone and is wiped from memory immediately after signing."
                : "🛡️ Bảo mật 0 lưu trữ: Mã PIN Ký số ANM4 không bao giờ lưu trên điện thoại và tự xóa trắng khỏi bộ nhớ ngay khi gửi lệnh ký.");
        tvPinSec.setTextColor(COLOR_TEXT_MUTED);
        tvPinSec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
        tvPinSec.setPadding(0, dp(4), 0, 0);
        box.addView(tvPinSec);

        scroll.addView(box);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(isOpen
                        ? (isEn ? "✍️ Remote ANM4 PIN Signing" : "✍️ Ký số Từ xa Cấp License ANM4")
                        : (isEn ? "🚫 Revoke Issued ANM4 Key" : "🚫 Quản lý & Thu hồi Bản quyền ANM4"))
                .setView(scroll)
                .setNegativeButton(isEn ? "Close" : "Đóng", null);

        if (isOpen) {
            builder.setPositiveButton(isEn ? "✍️ Sign & Issue ANM4" : "✍️ Ký PIN & Cấp ANM4", null);
            builder.setNeutralButton(isEn ? "✕ Reject Ticket" : "✕ Từ chối Hồ sơ", null);
        } else if (StaffModels.STATUS_APPROVED.equals(item.status)) {
            builder.setPositiveButton(isEn ? "🚫 Sign PIN & Revoke Key" : "🚫 Ký PIN Thu hồi Key", null);
        }

        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button btnPos = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (btnPos != null) {
                    if (!isOpen) {
                        btnPos.setTextColor(COLOR_DANGER);
                    }
                    btnPos.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            String transientPin = etSigningPin.getText().toString();
                            etSigningPin.setText(""); // Wipe PIN widget buffer immediately!

                            if (!isOpen) {
                                dispatchManagerAction(
                                        dialog,
                                        item,
                                        StaffModels.MGR_ACTION_REVOKE_KEY,
                                        item.deviceCode,
                                        "",
                                        item.customerName,
                                        item.taxId,
                                        item.requestedTier,
                                        item.expiryPolicy,
                                        -1L,
                                        etMgrNote.getText().toString(),
                                        transientPin,
                                        isEn
                                );
                                return;
                            }

                            String oldDev = StaffModels.normalizeDeviceCode(etOldDevice.getText().toString());
                            boolean isSwapAction = item.isReplacePcFlow() || !oldDev.isEmpty();
                            long approvedVnd = 0L;
                            if (!isSwapAction) {
                                String cleanDigits = etPriceVnd.getText().toString().replaceAll("[^0-9]", "");
                                if (!cleanDigits.isEmpty()) {
                                    try {
                                        approvedVnd = Long.parseLong(cleanDigits);
                                    } catch (NumberFormatException ignored) {
                                    }
                                }
                            }

                            dispatchManagerAction(
                                    dialog,
                                    item,
                                    isSwapAction ? StaffModels.MGR_ACTION_REPLACE_PC : StaffModels.MGR_ACTION_ISSUE_ANM4,
                                    item.deviceCode,
                                    oldDev,
                                    item.customerName,
                                    item.taxId,
                                    selectedTier[0],
                                    selectedExp[0],
                                    approvedVnd,
                                    etMgrNote.getText().toString(),
                                    transientPin,
                                    isEn
                            );
                        }
                    });
                }

                Button btnNeu = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                if (btnNeu != null && isOpen) {
                    btnNeu.setTextColor(COLOR_DANGER);
                    btnNeu.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            etSigningPin.setText("");
                            dispatchManagerAction(
                                    dialog,
                                    item,
                                    StaffModels.MGR_ACTION_REJECT,
                                    item.deviceCode,
                                    item.oldDeviceCode,
                                    item.customerName,
                                    item.taxId,
                                    selectedTier[0],
                                    selectedExp[0],
                                    -1L,
                                    etMgrNote.getText().toString(),
                                    "",
                                    isEn
                            );
                        }
                    });
                }
            }
        });
        dialog.show();
    }

    private void showDirectRevokeByDeviceCodeDialog(final boolean isEn) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        box.addView(createDialogLabel(isEn ? "1. Device Code to Revoke (*):" : "1. Mã thiết bị cần Khóa / Thu hồi (*):"));
        final EditText etDev = createDialogInput(
                "ANM-XXXX-XXXX-XXXX",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, false);
        etDev.setTypeface(Typeface.MONOSPACE);
        box.addView(etDev);

        box.addView(createDialogLabel(isEn ? "2. Customer / Clinic Name:" : "2. Tên Đơn vị / Phòng khám:"));
        final EditText etCust = createDialogInput(
                isEn ? "Clinic or Hospital Name" : "Tên phòng khám / bệnh viện đang giữ máy",
                InputType.TYPE_CLASS_TEXT, false);
        box.addView(etCust);

        box.addView(createDialogLabel(isEn ? "3. Revocation Reason (*):" : "3. Lý do Thu hồi Bản quyền (*):"));
        final EditText etReason = createDialogInput(
                isEn ? "e.g. Refunded order / Unauthorized transfer..."
                        : "VD: Thu hồi máy demo hết hạn / Khách chuyển nhượng máy trái thỏa thuận...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        box.addView(etReason);

        box.addView(createDialogLabel(isEn ? "🔐 4. ANM4 Master Signing PIN (*):" : "🔐 4. Mã PIN Ký số ANM4 (*):"));
        final EditText etPin = createDialogInput(
                isEn ? "Enter Manager Signing PIN" : "Nhập Mã PIN Ký số Giám đốc",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        etPin.setTransformationMethod(PasswordTransformationMethod.getInstance());
        box.addView(etPin);

        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "🚫 Emergency Key Revocation" : "🚫 Thu hồi Khẩn Bản quyền Thiết bị")
                .setView(scroll)
                .setPositiveButton(isEn ? "🚫 Sign & Revoke Now" : "🚫 Ký PIN Khóa Key Ngay", null)
                .setNegativeButton(isEn ? "Cancel" : "Hủy", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button b = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                b.setTextColor(COLOR_DANGER);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String pin = etPin.getText().toString();
                        etPin.setText("");
                        dispatchManagerAction(
                                dialog,
                                null,
                                StaffModels.MGR_ACTION_REVOKE_KEY,
                                etDev.getText().toString(),
                                "",
                                etCust.getText().toString(),
                                "",
                                StaffModels.TIER_PRO1,
                                "PERPETUAL",
                                -1L,
                                etReason.getText().toString(),
                                pin,
                                isEn
                        );
                    }
                });
            }
        });
        dialog.show();
    }

    private void dispatchManagerAction(
            final AlertDialog parentDialog,
            final StaffModels.LicenseRequestItem sourceItem,
            final String actionType,
            final String deviceCode,
            final String oldDeviceCode,
            final String customerName,
            final String customerTaxId,
            final String approvedTier,
            final String expiryPolicy,
            final long contractOverrideVnd,
            final String reasonOrNote,
            final String transientPin,
            final boolean isEn) {

        if (busyNetwork) {
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        busyNetwork = true;
        progressTop.setVisibility(View.VISIBLE);

        final String reqId = sourceItem != null ? sourceItem.requestId : "";

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.ManagerSignActionResult res =
                        RelayApiClient.executeManagerSignAction(
                                ManagerApprovalActivity.this,
                                sess,
                                actionType,
                                reqId,
                                deviceCode,
                                oldDeviceCode,
                                customerName,
                                customerTaxId,
                                approvedTier,
                                expiryPolicy,
                                contractOverrideVnd,
                                reasonOrNote,
                                transientPin,
                                isEn
                        );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetwork = false;
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);

                        if (res.sessionRevoked) {
                            parentDialog.dismiss();
                            SecureSessionStore.clearSessionAndPin(ManagerApprovalActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }

                        if (!res.ok) {
                            Toast.makeText(ManagerApprovalActivity.this, res.message, Toast.LENGTH_LONG).show();
                            return;
                        }

                        parentDialog.dismiss();
                        showFeedback(res.message, false);
                        loadApprovalDataAsync(true);

                        if (!res.issuedAnm4Preview.isEmpty() && sourceItem != null) {
                            StaffModels.LicenseRequestItem updatedPreviewItem = new StaffModels.LicenseRequestItem(
                                    sourceItem.requestId,
                                    sourceItem.entityCode,
                                    deviceCode,
                                    sourceItem.winId,
                                    sourceItem.mbId,
                                    sourceItem.pcName,
                                    customerName,
                                    customerTaxId,
                                    sourceItem.customerEmail,
                                    sourceItem.customerPhone,
                                    approvedTier,
                                    sourceItem.currentTier,
                                    sourceItem.requestType,
                                    StaffModels.STATUS_APPROVED,
                                    sourceItem.quotedAmountVnd,
                                    contractOverrideVnd,
                                    sourceItem.batchCode,
                                    oldDeviceCode,
                                    expiryPolicy,
                                    sourceItem.createdAt,
                                    sourceItem.updatedAt,
                                    sourceItem.internalNote,
                                    sourceItem.escalationNote,
                                    sourceItem.escalatedBy,
                                    res.issuedAnm4Preview
                            );
                            showIssuedAnm4ReceiptDialog(updatedPreviewItem, res, isEn);
                        }
                    }
                });
            }
        });
    }

    private void showIssuedAnm4ReceiptDialog(
            final StaffModels.LicenseRequestItem approvedItem,
            final StaffModels.ManagerSignActionResult res,
            final boolean isEn) {

        String body = res.message
                + "\n\n• Thiết bị nhận Key: " + approvedItem.deviceCode
                + (res.revokedDeviceCode.isEmpty() ? "" : ("\n• Máy cũ đã khóa (Revoked): " + res.revokedDeviceCode))
                + "\n• Gói & Thời hạn: " + StaffModels.getTierDisplayName(approvedItem.requestedTier, isEn)
                + " (" + approvedItem.expiryPolicy + ")"
                + "\n• Chuỗi ANM4:\n" + res.issuedAnm4Preview;

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "✅ ANM4 License Signed & Issued" : "✅ Đã Ký số & Cấp License ANM4")
                .setMessage(body)
                .setPositiveButton(isEn ? "📋 Copy Zalo Delivery" : "📋 Chép Mã ANM4 gửi Zalo",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                copyToClipboard(
                                        "AnNguyen_Issued_ANM4",
                                        approvedItem.buildZaloIssuedLicenseDeliveryText(res.issuedAnm4Preview, isEn),
                                        isEn ? "Copied ANM4 activation message for Zalo!"
                                                : "Đã chép trọn bộ Mã kích hoạt ANM4 gửi Zalo cho khách!"
                                );
                            }
                        })
                .setNegativeButton(isEn ? "Done" : "Hoàn tất", null)
                .show();
    }

    private void styleChipGroup(Button[] buttons, String[] codes, String activeCode) {
        for (int i = 0; i < buttons.length; i++) {
            Button b = buttons[i];
            if (b == null) {
                continue;
            }
            if (codes[i].equalsIgnoreCase(activeCode)) {
                b.setTextColor(Color.WHITE);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(roundedBox(COLOR_NAVY, 8, COLOR_GOLD, 2));
            } else {
                b.setTextColor(COLOR_TEXT_DARK);
                b.setTypeface(Typeface.DEFAULT);
                b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 8, Color.parseColor("#C7D5DC"), 1));
            }
        }
    }

    private TextView createDialogLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(9), 0, dp(3));
        return tv;
    }

    private EditText createDialogInput(String hint, int inputType, boolean multiLine) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(!multiLine);
        et.setInputType(inputType);
        if (multiLine) {
            et.setMinLines(2);
            et.setMaxLines(3);
            et.setGravity(Gravity.TOP | Gravity.START);
        }
        et.setTextColor(COLOR_TEXT_DARK);
        et.setHintTextColor(Color.parseColor("#8FA3AD"));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 8, Color.parseColor("#C5D5DC"), 1));
        return et;
    }

    private Button createActionBtn(String label, int bgColor, int fgColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(3), dp(10), dp(3));
        b.setBackground(roundedBox(bgColor, 9, Color.parseColor("#B4D4E0"), bgColor == COLOR_NAVY ? 0 : 1));
        return b;
    }

    private void copyToClipboard(String label, String text, String toastMsg) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        }
    }
}
