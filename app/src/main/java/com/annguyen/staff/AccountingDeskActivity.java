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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Phan khu Ke toan - Doi soat Ngan hang ACB/MB & Hoa don Nhap 50 cot KCT tai nha
 * (Giai doan 3.2 - v1.2.0 Build 3):
 * - Giam sat So Bao Co Bank_Transactions (An Nguyen: ACB/MB 359061018 | Nam Thanh: MB 363155969).
 * - Khop lenh thu cong cac ca chuyen khoan sai cu phap VietQR / thieu ma ANM-... kem the [GIA_HD:...].
 * - Doi chieu So Tax_Ledger_KCT (tach bach Doanh thu phan mem KCT va Cap doi PC bao hanh 0 d).
 * - Kiem dinh Modulo-11 MST / Ma DVQHNS nguoi mua va day ngam Hoa don nhap 50 cot KCT len einvoice.com.vn.
 * - Theo doi Cong no Hop dong (Contract_Dossiers) va nhay 1 cham sang chup bu BBNT day Google Drive.
 */
public final class AccountingDeskActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "initial_tab";
    public static final String EXTRA_INITIAL_QUERY = "initial_query";
    public static final String EXTRA_FOCUS_RECORD_ID = "focus_record_id";

    public static final int TAB_BANK_UNMATCHED = 0;
    public static final int TAB_BANK_ALL = 1;
    public static final int TAB_EINVOICE_DRAFTS = 2;
    public static final int TAB_TAX_LEDGER_KCT = 3;
    public static final int TAB_RECEIVABLES_BBNT = 4;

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

    private int activeTab = TAB_BANK_UNMATCHED;
    private String currentSearchQuery = "";
    private String pendingFocusRecordId = "";
    private volatile boolean busyNetwork = false;

    private StaffModels.AccountingWorkspaceSnapshot currentAccSnap = null;
    private StaffModels.CsTechWorkspaceSnapshot currentCsSnap = null;

    // Persistent Top Widgets (Preserve IME focus on Vietnamese Telex/VNI typing)
    private TextView tvHeaderEntityLine;
    private Button btnSwitchEntityChip;
    private ProgressBar progressTop;
    private TextView tvFeedbackBanner;
    private EditText etSearchBox;
    private final Button[] tabButtons = new Button[5];
    private LinearLayout tabActionToolbar;
    private TextView tvResultSummaryBar;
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
            int initTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_BANK_UNMATCHED);
            if (initTab >= TAB_BANK_UNMATCHED && initTab <= TAB_RECEIVABLES_BBNT) {
                activeTab = initTab;
            }
            String q = intent.getStringExtra(EXTRA_INITIAL_QUERY);
            if (q != null) {
                currentSearchQuery = q.trim();
            }
            if (savedInstanceState == null) {
                String focusRec = intent.getStringExtra(EXTRA_FOCUS_RECORD_ID);
                if (focusRec != null) {
                    pendingFocusRecordId = focusRec.trim();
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
        if (!StaffConfig.ROLE_ACCOUNTANT.equals(sess.role)
                && !StaffConfig.ROLE_MANAGER_ADMIN.equals(sess.role)) {
            Toast.makeText(this,
                    StaffConfig.isEnglish(this)
                            ? "Account does not have Accounting Desk permission."
                            : "Tài khoản không thuộc phân quyền Kế toán / Quản lý.",
                    Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        refreshHeaderForSession(sess);

        RelayApiClient.hydrateMemoryCachesFromLocalDisk(this, sess, StaffConfig.isEnglish(this));
        StaffModels.AccountingWorkspaceSnapshot cachedAcc =
                RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        StaffModels.CsTechWorkspaceSnapshot cachedCs =
                RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        if (cachedAcc != null && cachedAcc.ok) {
            currentAccSnap = cachedAcc;
            currentCsSnap = cachedCs;
            refreshTabChipsAndList();
            checkPendingFocusRecordDialog();
            loadAccountingWorkspaceAsync(false);
        } else {
            loadAccountingWorkspaceAsync(true);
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
    // 1. Skeleton UI Builder (1-Hand Portrait Native Layout)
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
        tvTitle.setText(isEn ? "Accounting & KCT E-Invoice" : "Kế toán · Ngân hàng & HĐ KCT");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setPadding(dp(10), 0, dp(6), 0);
        navRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSwitchEntityChip = createHeaderChip("⇄ Nam Thanh");
        btnSwitchEntityChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleEntityWorkspace();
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
                loadAccountingWorkspaceAsync(true);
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

        // Persistent Search & 5-Tab Bar
        LinearLayout searchAndTabs = new LinearLayout(this);
        searchAndTabs.setOrientation(LinearLayout.VERTICAL);
        searchAndTabs.setBackgroundColor(Color.WHITE);
        searchAndTabs.setPadding(dp(12), dp(10), dp(12), dp(9));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        etSearchBox = new EditText(this);
        etSearchBox.setSingleLine(true);
        etSearchBox.setHint(isEn
                ? "Search ACB/MB content, amount, MST, ANM-..., EINV-..."
                : "Tìm nội dung CK, số tiền, MST, mã máy ANM-..., số HĐ...");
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
                refreshTabChipsAndList();
            }
        });
        searchRow.addView(etSearchBox, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button btnClearSearch = new Button(this);
        btnClearSearch.setAllCaps(false);
        btnClearSearch.setText("✕");
        btnClearSearch.setTextColor(COLOR_TEXT_MUTED);
        btnClearSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnClearSearch.setBackground(roundedBox(Color.parseColor("#EEF3F6"), 8, Color.parseColor("#CFDCE2"), 1));
        LinearLayout.LayoutParams lpClr = new LinearLayout.LayoutParams(dp(38), dp(40));
        lpClr.leftMargin = dp(6);
        btnClearSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etSearchBox.setText("");
            }
        });
        searchRow.addView(btnClearSearch, lpClr);
        searchAndTabs.addView(searchRow);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, dp(8), 0, 0);

        for (int i = 0; i < tabButtons.length; i++) {
            final int tabIdx = i;
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            chip.setPadding(dp(11), dp(2), dp(11), dp(2));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = tabIdx;
                    refreshTabChipsAndList();
                }
            });
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (i < tabButtons.length - 1) {
                lpChip.rightMargin = dp(6);
            }
            tabButtons[i] = chip;
            tabRow.addView(chip, lpChip);
        }
        tabScroll.addView(tabRow);
        searchAndTabs.addView(tabScroll);

        root.addView(searchAndTabs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#D5E2E8"));
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // Scrollable Results Area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout scrollContent = new LinearLayout(this);
        scrollContent.setOrientation(LinearLayout.VERTICAL);
        scrollContent.setPadding(dp(12), dp(10), dp(12), dp(26));

        tvFeedbackBanner = new TextView(this);
        tvFeedbackBanner.setVisibility(View.GONE);
        tvFeedbackBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvFeedbackBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lpFb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpFb.bottomMargin = dp(8);
        scrollContent.addView(tvFeedbackBanner, lpFb);

        tabActionToolbar = new LinearLayout(this);
        tabActionToolbar.setOrientation(LinearLayout.VERTICAL);
        scrollContent.addView(tabActionToolbar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvResultSummaryBar = new TextView(this);
        tvResultSummaryBar.setTextColor(COLOR_TEXT_MUTED);
        tvResultSummaryBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvResultSummaryBar.setTypeface(Typeface.DEFAULT_BOLD);
        tvResultSummaryBar.setPadding(dp(2), dp(4), dp(2), dp(8));
        scrollContent.addView(tvResultSummaryBar);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scrollContent.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(scrollContent);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshTabChipsAndList();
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
        String bankShort = LegalInfo.ENTITY_CODE_NAM_THANH.equals(sess.activeEntity)
                ? "MB 363155969"
                : "ACB / MB 359061018";
        String modeTag = sess.offlineDemoMode
                ? (isEn ? " · [TEST]" : " · [KIỂM THỬ]")
                : (isEn ? " · [LIVE]" : " · [TRỰC TUYẾN]");
        tvHeaderEntityLine.setText("🏢 " + LegalInfo.getEntityDisplayName(sess.activeEntity)
                + " · " + bankShort + modeTag);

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

    private void toggleEntityWorkspace() {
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
            currentAccSnap = RelayApiClient.getCachedAccountingSnapshot(updated.activeEntity);
            currentCsSnap = RelayApiClient.getCachedCsTechSnapshot(updated.activeEntity);
            refreshTabChipsAndList();
            loadAccountingWorkspaceAsync(false);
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
    // 2. Background Data Loader (Accounting Snapshot + Open Queue for Matching)
    // =========================================================================
    private void loadAccountingWorkspaceAsync(final boolean forceRefresh) {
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
                final StaffModels.AccountingWorkspaceSnapshot acc =
                        RelayApiClient.fetchAccountingWorkspace(
                                AccountingDeskActivity.this, sess, sess.activeEntity, forceRefresh, isEn);
                final StaffModels.CsTechWorkspaceSnapshot cs =
                        RelayApiClient.fetchCsTechWorkspace(
                                AccountingDeskActivity.this, sess, sess.activeEntity, forceRefresh, isEn);
                // Refresh executive cache too so MainActivity stays in sync on back-navigation
                RelayApiClient.fetchDualEntityExecutiveSnapshot(
                        AccountingDeskActivity.this, sess, forceRefresh, isEn);

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetwork = false;
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);
                        if (acc.sessionRevoked || cs.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(AccountingDeskActivity.this);
                            redirectToAuth(false, acc.sessionRevoked ? acc.message : cs.message);
                            return;
                        }
                        if (acc.ok) {
                            currentAccSnap = acc;
                            if (cs.ok) {
                                currentCsSnap = cs;
                            }
                            refreshTabChipsAndList();
                            checkPendingFocusRecordDialog();
                            if (forceRefresh) {
                                showFeedback(acc.message, false);
                            }
                        } else {
                            showFeedback(acc.message, true);
                        }
                    }
                });
            }
        });
    }

    private void checkPendingFocusRecordDialog() {
        if (pendingFocusRecordId == null || pendingFocusRecordId.isEmpty()
                || currentAccSnap == null || !currentAccSnap.ok) {
            return;
        }
        String target = pendingFocusRecordId;
        pendingFocusRecordId = "";
        for (StaffModels.BankTransactionItem tx : currentAccSnap.bankTransactions) {
            if (target.equalsIgnoreCase(tx.txId)) {
                showBankTxReconcileDialog(tx);
                return;
            }
        }
        for (StaffModels.EinvoiceDraftItem dr : currentAccSnap.einvoiceDrafts) {
            if (target.equalsIgnoreCase(dr.draftId)) {
                showEinvoiceDraftDetailDialog(dr);
                return;
            }
        }
        for (StaffModels.ContractReceivableItem cr : currentAccSnap.receivables) {
            if (target.equalsIgnoreCase(cr.contractNo)) {
                showReceivableDetailDialog(cr);
                return;
            }
        }
    }

    // =========================================================================
    // 3. Filter Tabs & List Renderer
    // =========================================================================
    private void refreshTabChipsAndList() {
        final boolean isEn = StaffConfig.isEnglish(this);

        int unmCnt = currentAccSnap != null ? currentAccSnap.unmatchedBankCount : 0;
        int allBankCnt = currentAccSnap != null ? currentAccSnap.bankTransactions.size() : 0;
        int einvPend = currentAccSnap != null ? currentAccSnap.pendingEinvoiceCount : 0;
        int einvTotal = currentAccSnap != null ? currentAccSnap.einvoiceDrafts.size() : 0;
        int ledgerCnt = currentAccSnap != null ? currentAccSnap.taxLedgerEntries.size() : 0;
        int recCnt = currentAccSnap != null ? currentAccSnap.receivables.size() : 0;

        String[] labels = isEn
                ? new String[]{
                "🔴 Unmatched (" + unmCnt + ")",
                "🏦 All Bank (" + allBankCnt + ")",
                "☁️ KCT Drafts (" + einvPend + "/" + einvTotal + ")",
                "📒 Tax_Ledger_KCT (" + ledgerCnt + ")",
                "📑 Receivables & BBNT (" + recCnt + ")"
        }
                : new String[]{
                "🔴 Chưa khớp (" + unmCnt + ")",
                "🏦 Sổ Báo Có (" + allBankCnt + ")",
                "☁️ HĐ Nháp KCT (" + einvPend + "/" + einvTotal + ")",
                "📒 Sổ Tax_Ledger_KCT (" + ledgerCnt + ")",
                "📑 Công nợ & BBNT (" + recCnt + ")"
        };

        for (int i = 0; i < tabButtons.length; i++) {
            Button b = tabButtons[i];
            if (b == null) {
                continue;
            }
            b.setText(labels[i]);
            boolean sel = (i == activeTab);
            if (sel) {
                b.setTextColor(Color.WHITE);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
            } else {
                b.setTextColor(COLOR_TEXT_DARK);
                b.setTypeface(Typeface.DEFAULT);
                b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 9, Color.parseColor("#C7D5DC"), 1));
            }
        }

        tabActionToolbar.removeAllViews();
        listContainer.removeAllViews();

        if (currentAccSnap == null || !currentAccSnap.ok) {
            tvResultSummaryBar.setText(isEn
                    ? "Loading ACB / MB Bank transactions & KCT E-Invoice drafts..."
                    : "Đang tải sổ báo Có ACB / MB Bank & danh sách Hóa đơn nháp KCT...");
            return;
        }

        String qLower = currentSearchQuery == null ? "" : currentSearchQuery.toLowerCase(Locale.getDefault()).trim();

        if (activeTab == TAB_BANK_UNMATCHED || activeTab == TAB_BANK_ALL) {
            TextView tvAcbFourStateBanner = new TextView(this);
            tvAcbFourStateBanner.setTextColor(COLOR_NAVY);
            tvAcbFourStateBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvAcbFourStateBanner.setBackground(roundedBox(Color.parseColor("#EDF7F9"), 10, Color.parseColor("#A7D8E2"), 1));
            tvAcbFourStateBanner.setPadding(dp(11), dp(8), dp(11), dp(8));
            int unmPure = Math.max(0, currentAccSnap.unmatchedBankCount - currentAccSnap.partialBankCount);
            tvAcbFourStateBanner.setText(isEn
                    ? ("🏦 ACB / MB 4-State Sync:  ✅ Auto 24/7: " + currentAccSnap.autoActivatedBankCount
                       + "  |  ⏳ Wait PIN: " + currentAccSnap.waitPinBankCount
                       + "\n⚠ Partial: " + currentAccSnap.partialBankCount
                       + "  |  ❓ Unmatched: " + unmPure
                       + "  |  ✓ Manual: " + currentAccSnap.manualMatchedBankCount)
                    : ("🏦 Đối soát ACB / MB:  ✅ Tự kích 24/7: " + currentAccSnap.autoActivatedBankCount
                       + "  |  ⏳ Đủ tiền chờ PIN: " + currentAccSnap.waitPinBankCount
                       + "\n⚠ Thiếu tiền: " + currentAccSnap.partialBankCount
                       + "  |  ❓ Chưa rõ mã máy: " + unmPure
                       + "  |  ✓ Khớp tay: " + currentAccSnap.manualMatchedBankCount));
            LinearLayout.LayoutParams lpAcbB = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpAcbB.bottomMargin = dp(8);
            tabActionToolbar.addView(tvAcbFourStateBanner, lpAcbB);
            boolean onlyActionable = (activeTab == TAB_BANK_UNMATCHED);
            List<StaffModels.BankTransactionItem> matched = new ArrayList<StaffModels.BankTransactionItem>();
            for (StaffModels.BankTransactionItem tx : currentAccSnap.bankTransactions) {
                if (onlyActionable && !tx.isActionRequired()) {
                    continue;
                }
                if (tx.matchesQuery(qLower)) {
                    matched.add(tx);
                }
            }

            tvResultSummaryBar.setText(onlyActionable
                    ? (isEn ? ("Showing " + matched.size() + " unmatched / syntax-missing credit(s)")
                    : ("Hiển thị " + matched.size() + " giao dịch báo Có chưa khớp / thiếu cú pháp VietQR"))
                    : (isEn ? ("Showing " + matched.size() + " ACB / MB Bank transaction(s)")
                    : ("Hiển thị " + matched.size() + " giao dịch báo Có ACB / MB Bank")));

            if (matched.isEmpty()) {
                listContainer.addView(buildEmptyCard(onlyActionable
                        ? (isEn ? "✅ Zero unmatched bank transfers! All VietQR payments are reconciled."
                        : "✅ Không còn giao dịch báo Có nào bị treo! Toàn bộ khoản thu đã khớp khách hàng.")
                        : (isEn ? "No bank transactions match your search."
                        : "Không có giao dịch báo Có nào khớp từ khóa tìm kiếm.")));
                return;
            }
            for (int i = 0; i < matched.size(); i++) {
                View card = buildBankTxCard(matched.get(i), isEn);
                listContainer.addView(card, itemMarginParams(i));
            }
            return;
        }

        if (activeTab == TAB_EINVOICE_DRAFTS) {
            if (currentAccSnap.pendingEinvoiceCount > 0) {
                Button btnPushAll = createActionBtn(
                        isEn ? ("☁️ Push All (" + currentAccSnap.pendingEinvoiceCount + ") Pending 50-Col KCT Drafts to einvoice.com.vn")
                                : ("☁️ Đẩy toàn bộ (" + currentAccSnap.pendingEinvoiceCount + ") Hóa đơn nháp 50 cột KCT lên einvoice.com.vn"),
                        COLOR_NAVY,
                        Color.WHITE
                );
                LinearLayout.LayoutParams lpAll = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
                lpAll.bottomMargin = dp(8);
                btnPushAll.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmBatchPushPendingKctDrafts(isEn);
                    }
                });
                tabActionToolbar.addView(btnPushAll, lpAll);
            }

            List<StaffModels.EinvoiceDraftItem> matched = new ArrayList<StaffModels.EinvoiceDraftItem>();
            for (StaffModels.EinvoiceDraftItem dr : currentAccSnap.einvoiceDrafts) {
                if (dr.matchesQuery(qLower)) {
                    matched.add(dr);
                }
            }
            tvResultSummaryBar.setText(isEn
                    ? ("Showing " + matched.size() + " KCT 50-col draft(s) · Saved on web: " + currentAccSnap.webSavedEinvoiceCount)
                    : ("Hiển thị " + matched.size() + " bản nháp 50 cột KCT · Đã ghi nháp trên web: " + currentAccSnap.webSavedEinvoiceCount));

            if (matched.isEmpty()) {
                listContainer.addView(buildEmptyCard(isEn
                        ? "No KCT E-Invoice drafts match your filter."
                        : "Chưa có bản nháp hóa đơn KCT nào khớp điều kiện lọc."));
                return;
            }
            for (int i = 0; i < matched.size(); i++) {
                listContainer.addView(buildEinvoiceDraftCard(matched.get(i), isEn), itemMarginParams(i));
            }
            return;
        }

        if (activeTab == TAB_TAX_LEDGER_KCT) {
            TextView tvKctBanner = new TextView(this);
            tvKctBanner.setTextColor(COLOR_NAVY);
            tvKctBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            tvKctBanner.setBackground(roundedBox(Color.parseColor("#EDF7F9"), 10, Color.parseColor("#A7D8E2"), 1));
            tvKctBanner.setPadding(dp(12), dp(9), dp(12), dp(9));
            tvKctBanner.setText((isEn
                    ? "📒 Non-VAT Software Revenue (KCT): "
                    : "📒 Tổng Doanh thu Phần mềm KCT: ")
                    + StaffModels.formatVnd(currentAccSnap.totalKctRevenueVnd, isEn)
                    + "\n" + (isEn
                    ? "• 0 VND Hardware Warranty PC Swaps (excluded from taxable revenue): "
                    : "• Số ca Cấp đổi PC hỏng phần cứng 0 đ (tách khỏi doanh thu tính thuế): ")
                    + currentAccSnap.zeroRevenueSwapCount);
            LinearLayout.LayoutParams lpKb = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpKb.bottomMargin = dp(7);
            tabActionToolbar.addView(tvKctBanner, lpKb);

            Button btnCopyCsv = createActionBtn(
                    isEn ? "📋 Copy Tax_Ledger_KCT Audit Summary (CSV / Zalo)"
                            : "📋 Chép Bảng Đối chiếu Sổ Giải trình Thuế KCT (CSV / Zalo)",
                    Color.parseColor("#E8F5F8"),
                    COLOR_TEAL
            );
            LinearLayout.LayoutParams lpCsv = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lpCsv.bottomMargin = dp(8);
            btnCopyCsv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyToClipboard("AnNguyen_Tax_Ledger_KCT",
                            currentAccSnap.buildTaxLedgerCsvAuditReport(isEn),
                            isEn ? "Copied Tax_Ledger_KCT summary!"
                                    : "Đã chép báo cáo đối chiếu sổ thuế phần mềm KCT!");
                }
            });
            tabActionToolbar.addView(btnCopyCsv, lpCsv);

            List<StaffModels.TaxLedgerKctItem> matched = new ArrayList<StaffModels.TaxLedgerKctItem>();
            for (StaffModels.TaxLedgerKctItem tl : currentAccSnap.taxLedgerEntries) {
                if (tl.matchesQuery(qLower)) {
                    matched.add(tl);
                }
            }
            tvResultSummaryBar.setText(isEn
                    ? ("Showing " + matched.size() + " Tax_Ledger_KCT record(s)")
                    : ("Hiển thị " + matched.size() + " bút toán trong sổ Tax_Ledger_KCT"));

            if (matched.isEmpty()) {
                listContainer.addView(buildEmptyCard(isEn
                        ? "No Tax_Ledger_KCT entries found."
                        : "Chưa có bút toán nào trong sổ Tax_Ledger_KCT."));
                return;
            }
            for (int i = 0; i < matched.size(); i++) {
                listContainer.addView(buildTaxLedgerCard(matched.get(i), isEn), itemMarginParams(i));
            }
            return;
        }

        // TAB_RECEIVABLES_BBNT
        List<StaffModels.ContractReceivableItem> matchedRec = new ArrayList<StaffModels.ContractReceivableItem>();
        for (StaffModels.ContractReceivableItem cr : currentAccSnap.receivables) {
            if (cr.matchesQuery(qLower)) {
                matchedRec.add(cr);
            }
        }
        tvResultSummaryBar.setText(isEn
                ? ("Showing " + matchedRec.size() + " contract receivable(s) · Missing BBNT: " + currentAccSnap.missingBbntCount)
                : ("Hiển thị " + matchedRec.size() + " hồ sơ công nợ hợp đồng · Thiếu BBNT Drive: " + currentAccSnap.missingBbntCount));

        if (matchedRec.isEmpty()) {
            listContainer.addView(buildEmptyCard(isEn
                    ? "No contract receivable records match your query."
                    : "Không có hồ sơ công nợ hợp đồng nào khớp tìm kiếm."));
            return;
        }
        for (int i = 0; i < matchedRec.size(); i++) {
            listContainer.addView(buildReceivableCard(matchedRec.get(i), isEn), itemMarginParams(i));
        }
    }

    private LinearLayout.LayoutParams itemMarginParams(int index) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (index > 0) {
            lp.topMargin = dp(9);
        }
        return lp;
    }

    private View buildEmptyCard(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(16), dp(20), dp(16), dp(20));
        tv.setBackground(roundedBox(Color.WHITE, 12, Color.parseColor("#D5E2E8"), 1));
        return tv;
    }

    // =========================================================================
    // 4. Individual Record Card Builders
    // =========================================================================
    private View buildBankTxCard(final StaffModels.BankTransactionItem tx, final boolean isEn) {
        boolean needAct = tx.isActionRequired();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(
                COLOR_CARD,
                12,
                needAct ? Color.parseColor("#FDA29B") : Color.parseColor("#D5E2E8"),
                needAct ? 2 : 1
        ));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvBank = new TextView(this);
        tvBank.setText("🏦 " + tx.bankName + " · " + tx.accountNumber + "  (" + tx.txTimestamp + ")");
        tvBank.setTextColor(COLOR_NAVY);
        tvBank.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvBank.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvBank, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean isWaitPin = StaffModels.BANK_MATCH_WAIT_PIN.equals(tx.matchStatus);
        int badgeBg = needAct ? Color.parseColor("#FEE4E2")
                : (isWaitPin ? Color.parseColor("#FEF0C7")
                : (StaffModels.BANK_MATCH_IGNORED.equals(tx.matchStatus)
                ? Color.parseColor("#F2F4F7") : Color.parseColor("#DCFAE6")));
        int badgeFg = needAct ? COLOR_DANGER
                : (isWaitPin ? COLOR_WARN
                : (StaffModels.BANK_MATCH_IGNORED.equals(tx.matchStatus)
                ? COLOR_TEXT_MUTED : COLOR_SUCCESS));
        topRow.addView(createPillBadge(tx.getStatusBadge(isEn), badgeBg, badgeFg));
        card.addView(topRow);

        TextView tvAmount = new TextView(this);
        String reqHint = (tx.requiredAmountVnd > 0L && tx.isActionRequired()) ? (" / " + StaffModels.formatVnd(tx.requiredAmountVnd, isEn)) : "";
        String tierHint = tx.issuedTier.isEmpty() ? "" : ("  ·  " + tx.issuedTier);
        tvAmount.setText("+" + StaffModels.formatVnd(tx.amountVnd, isEn) + reqHint + tierHint);
        tvAmount.setTextColor(COLOR_SUCCESS);
        tvAmount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvAmount.setTypeface(Typeface.DEFAULT_BOLD);
        tvAmount.setPadding(0, dp(4), 0, dp(3));
        card.addView(tvAmount);

        if (!tx.senderName.isEmpty()) {
            TextView tvSender = new TextView(this);
            tvSender.setText("👤 " + tx.senderName);
            tvSender.setTextColor(COLOR_TEXT_DARK);
            tvSender.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            tvSender.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(tvSender);
        }

        TextView tvMemo = new TextView(this);
        tvMemo.setText("💬 " + tx.transferContent);
        tvMemo.setTextColor(COLOR_TEXT_DARK);
        tvMemo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvMemo.setTypeface(Typeface.MONOSPACE);
        tvMemo.setBackground(roundedBox(Color.parseColor("#F6F9FB"), 8, Color.parseColor("#DCE6EC"), 1));
        tvMemo.setPadding(dp(9), dp(6), dp(9), dp(6));
        LinearLayout.LayoutParams lpMemo = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMemo.topMargin = dp(5);
        card.addView(tvMemo, lpMemo);

        if (!tx.matchedDeviceCode.isEmpty() || !tx.matchedRequestId.isEmpty()) {
            TextView tvMatched = new TextView(this);
            tvMatched.setText("🔗 " + (isEn ? "Linked: " : "Đã gắn hồ sơ: ")
                    + tx.matchedRequestId
                    + (tx.matchedDeviceCode.isEmpty() ? "" : (" · " + tx.matchedDeviceCode)));
            tvMatched.setTextColor(COLOR_TEAL);
            tvMatched.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvMatched.setTypeface(Typeface.DEFAULT_BOLD);
            tvMatched.setPadding(0, dp(5), 0, 0);
            card.addView(tvMatched);
        }

        if (!tx.note.isEmpty()) {
            TextView tvNote = new TextView(this);
            tvNote.setText("📝 " + tx.note);
            tvNote.setTextColor(COLOR_TEXT_MUTED);
            tvNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            tvNote.setPadding(0, dp(4), 0, 0);
            card.addView(tvNote);
        }

        TextView tvHint = new TextView(this);
        tvHint.setText(needAct
                ? (isEn ? "Tap to Manually Match Request / Attach [GIA_HD:...] →"
                : "Chạm để Khớp lệnh Thủ công vào Mã máy ANM-... / Gắn [GIA_HD:...] →")
                : (isEn ? "Tap for details or copy Zalo confirmation →"
                : "Chạm để xem chi tiết bút toán hoặc chép xác nhận Zalo →"));
        tvHint.setTextColor(needAct ? COLOR_DANGER : COLOR_TEAL);
        tvHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        tvHint.setTypeface(Typeface.DEFAULT_BOLD);
        tvHint.setPadding(0, dp(7), 0, 0);
        card.addView(tvHint);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBankTxReconcileDialog(tx);
            }
        });
        return card;
    }

    private View buildEinvoiceDraftCard(final StaffModels.EinvoiceDraftItem dr, final boolean isEn) {
        boolean pending = dr.isPendingCloudPush();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(
                COLOR_CARD,
                12,
                pending ? Color.parseColor("#FEC84B") : Color.parseColor("#D5E2E8"),
                pending ? 2 : 1
        ));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvId = new TextView(this);
        tvId.setText(dr.draftId + " · Ký hiệu " + dr.templateNo + "/" + dr.series
                + (dr.receiptNo.isEmpty() ? "" : (" #" + dr.receiptNo)));
        tvId.setTextColor(COLOR_NAVY);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvId.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(createPillBadge(
                dr.getStatusBadge(isEn),
                pending ? Color.parseColor("#FEF0C7") : Color.parseColor("#DCFAE6"),
                pending ? COLOR_WARN : COLOR_SUCCESS
        ));
        card.addView(topRow);

        TextView tvBuyer = new TextView(this);
        tvBuyer.setText(dr.buyerUnitName.isEmpty()
                ? (isEn ? "(Buyer Legal Name Pending)" : "(Chưa điền Tên đơn vị mua)")
                : dr.buyerUnitName);
        tvBuyer.setTextColor(COLOR_TEXT_DARK);
        tvBuyer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
        tvBuyer.setTypeface(Typeface.DEFAULT_BOLD);
        tvBuyer.setPadding(0, dp(5), 0, dp(2));
        card.addView(tvBuyer);

        TextView tvMeta = new TextView(this);
        tvMeta.setText((isEn ? "• Tax ID / DVQHNS: " : "• MST / Mã ĐVQHNS: ")
                + (dr.buyerTaxId.isEmpty() ? "—" : dr.buyerTaxId)
                + "  |  " + (isEn ? "Tax Rate: KCT (0% VAT)" : "Thuế suất: KCT (Không chịu thuế)")
                + "\n• " + dr.itemName
                + "\n• " + (isEn ? "Total Payment (KCT): " : "Tổng tiền thanh toán (KCT): ")
                + StaffModels.formatVnd(dr.amountVnd, isEn));
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        card.addView(tvMeta);

        if (!dr.syncNote.isEmpty()) {
            TextView tvSync = new TextView(this);
            tvSync.setText("📝 " + dr.syncNote);
            tvSync.setTextColor(pending ? COLOR_WARN : COLOR_SUCCESS);
            tvSync.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            tvSync.setPadding(0, dp(5), 0, 0);
            card.addView(tvSync);
        }

        TextView tvTap = new TextView(this);
        tvTap.setText(pending
                ? (isEn ? "Tap to Verify Buyer MST & Push 50-Col Draft to einvoice.com.vn →"
                : "Chạm để Kiểm tra MST Người mua & Đẩy Nháp 50 cột lên einvoice.com.vn →")
                : (isEn ? "Tap to inspect 50-col KCT draft details →"
                : "Chạm để xem chi tiết hóa đơn nháp đã ghi trên einvoice.com.vn →"));
        tvTap.setTextColor(COLOR_TEAL);
        tvTap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        tvTap.setTypeface(Typeface.DEFAULT_BOLD);
        tvTap.setPadding(0, dp(7), 0, 0);
        card.addView(tvTap);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEinvoiceDraftDetailDialog(dr);
            }
        });
        return card;
    }

    private View buildTaxLedgerCard(final StaffModels.TaxLedgerKctItem tl, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D5E2E8"), 1));
        card.setPadding(dp(13), dp(11), dp(13), dp(11));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvId = new TextView(this);
        tvId.setText(tl.ledgerId + " · " + tl.recordedAt);
        tvId.setTextColor(COLOR_TEAL);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvId.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(createPillBadge(
                tl.getCategoryBadge(isEn),
                tl.zeroRevenuePcSwap ? Color.parseColor("#F4F3FF") : Color.parseColor("#DCFAE6"),
                tl.zeroRevenuePcSwap ? COLOR_PURPLE : COLOR_SUCCESS
        ));
        card.addView(topRow);

        TextView tvCust = new TextView(this);
        tvCust.setText(tl.customerName);
        tvCust.setTextColor(COLOR_TEXT_DARK);
        tvCust.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvCust.setTypeface(Typeface.DEFAULT_BOLD);
        tvCust.setPadding(0, dp(4), 0, dp(2));
        card.addView(tvCust);

        TextView tvInfo = new TextView(this);
        tvInfo.setText("• Device: " + tl.deviceCode + " (" + tl.tier + ")"
                + (tl.buyerTaxId.isEmpty() ? "" : ("  |  MST: " + tl.buyerTaxId))
                + "\n• " + (isEn ? "KCT Revenue Recorded: " : "Doanh thu ghi sổ KCT: ")
                + StaffModels.formatVnd(tl.amountVnd, isEn)
                + (tl.einvoiceDraftId.isEmpty() ? "" : ("  |  HĐ: " + tl.einvoiceDraftId))
                + (tl.taxAuditNote.isEmpty() ? "" : ("\n• " + tl.taxAuditNote)));
        tvInfo.setTextColor(COLOR_TEXT_DARK);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        card.addView(tvInfo);

        return card;
    }

    private View buildReceivableCard(final StaffModels.ContractReceivableItem cr, final boolean isEn) {
        boolean ovd = cr.isOverdue();
        boolean noBbnt = cr.isMissingBbntAfterHandover();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(
                COLOR_CARD,
                12,
                ovd ? Color.parseColor("#FDA29B") : Color.parseColor("#D5E2E8"),
                ovd ? 2 : 1
        ));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvNo = new TextView(this);
        tvNo.setText("📑 " + cr.contractNo);
        tvNo.setTextColor(COLOR_NAVY);
        tvNo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvNo.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvNo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(createPillBadge(
                cr.getStatusBadge(isEn),
                ovd ? Color.parseColor("#FEE4E2") : Color.parseColor("#FEF0C7"),
                ovd ? COLOR_DANGER : COLOR_WARN
        ));
        card.addView(topRow);

        TextView tvCust = new TextView(this);
        tvCust.setText(cr.customerName);
        tvCust.setTextColor(COLOR_TEXT_DARK);
        tvCust.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.1f);
        tvCust.setTypeface(Typeface.DEFAULT_BOLD);
        tvCust.setPadding(0, dp(4), 0, dp(2));
        card.addView(tvCust);

        TextView tvMeta = new TextView(this);
        tvMeta.setText("• " + cr.projectTitle
                + "\n• " + (isEn ? "Total: " : "Giá trị HĐ: ") + StaffModels.formatVnd(cr.totalContractVnd, isEn)
                + "  |  " + (isEn ? "Paid: " : "Đã thu: ") + StaffModels.formatVnd(cr.collectedVnd, isEn)
                + "\n• " + (isEn ? "Balance Due: " : "Còn phải thu: ")
                + StaffModels.formatVnd(cr.outstandingVnd, isEn)
                + " (" + (isEn ? "Due " : "Hạn ") + cr.dueDateIso + ")"
                + "\n• BBNT Google Drive: "
                + (noBbnt
                ? (isEn ? "⚠ MISSING SIGNED BBNT" : "⚠ ĐÃ GIAO HÀNG — CHƯA TẢI BBNT")
                : (isEn ? "✓ Uploaded on Drive" : "✓ Đã lưu trữ đủ trên Drive")));
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        card.addView(tvMeta);

        TextView tvTap = new TextView(this);
        tvTap.setText(isEn
                ? "Tap to Copy Zalo Payment Reminder or Snap BBNT to Drive →"
                : "Chạm để Chép Nhắc Thanh toán Zalo hoặc Chụp BBNT đẩy Drive →");
        tvTap.setTextColor(COLOR_TEAL);
        tvTap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        tvTap.setTypeface(Typeface.DEFAULT_BOLD);
        tvTap.setPadding(0, dp(7), 0, 0);
        card.addView(tvTap);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showReceivableDetailDialog(cr);
            }
        });
        return card;
    }

    private TextView createPillBadge(String text, int bg, int fg) {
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
    // 5. Interactive Dialogs: Manual Bank Reconcile, 50-Col KCT Push & Receivables
    // =========================================================================
    private void showBankTxReconcileDialog(final StaffModels.BankTransactionItem tx) {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        String info = "• Mã GD: " + tx.txId + "  [" + tx.getStatusBadge(isEn) + "]\n"
                + "• Ngân hàng: " + tx.bankName + " — STK " + tx.accountNumber + "\n"
                + "• Số tiền báo Có: +" + StaffModels.formatVnd(tx.amountVnd, isEn) + "\n"
                + "• Thời điểm: " + tx.txTimestamp + " (" + tx.sourceChannel + ")\n"
                + (tx.senderName.isEmpty() ? "" : ("• Đơn vị chuyển: " + tx.senderName + "\n"))
                + "• Nội dung gốc: " + tx.transferContent;

        TextView tvInfo = new TextView(this);
        tvInfo.setText(info);
        tvInfo.setTextColor(COLOR_TEXT_DARK);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvInfo.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 10, Color.parseColor("#D0E0E8"), 1));
        tvInfo.setPadding(dp(11), dp(9), dp(11), dp(9));
        box.addView(tvInfo);

        Button btnCopyZalo = createActionBtn(
                isEn ? "📋 Copy Zalo Message Asking Customer for ANM-... Code"
                        : "📋 Chép Tin nhắn Zalo Hỏi xác nhận Mã máy ANM-...",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpZ = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(39));
        lpZ.topMargin = dp(9);
        btnCopyZalo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard("AnNguyen_Bank_Verify", tx.buildZaloVerifyMessage(isEn),
                        isEn ? "Copied verification message!" : "Đã chép tin nhắn xác nhận giao dịch gửi Zalo!");
            }
        });
        box.addView(btnCopyZalo, lpZ);

        // Quick candidate picker from Open Requests_Queue
        final EditText etReqId = createDialogInput(
                isEn ? "Request ID (e.g. REQ-261221-01)" : "Mã hồ sơ chờ (VD: REQ-261221-01)",
                InputType.TYPE_CLASS_TEXT, false);
        final EditText etDevCode = createDialogInput(
                "ANM-XXXX-XXXX-XXXX",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, false);
        etDevCode.setTypeface(Typeface.MONOSPACE);

        final EditText etCustomPrice = createDialogInput(
                isEn ? "Negotiated [GIA_HD:...] VND (optional)" : "Giá thỏa thuận [GIA_HD:...] VNĐ (mặc định lấy theo số tiền nhận)",
                InputType.TYPE_CLASS_NUMBER, false);
        etCustomPrice.setText(Long.toString(tx.amountVnd));

        if (!tx.matchedRequestId.isEmpty()) {
            etReqId.setText(tx.matchedRequestId);
        }
        if (!tx.matchedDeviceCode.isEmpty()) {
            etDevCode.setText(tx.matchedDeviceCode);
        }

        Button btnPickTicket = createActionBtn(
                isEn ? "🎯 Pick Open Ticket from Requests_Queue (Auto Amount Hint)"
                        : "🎯 Chọn nhanh Hồ sơ đang chờ trong Requests_Queue",
                Color.parseColor("#EEF4FF"),
                COLOR_NAVY
        );
        LinearLayout.LayoutParams lpPick = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpPick.topMargin = dp(8);
        btnPickTicket.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                presentOpenTicketCandidatePicker(tx, etReqId, etDevCode, isEn);
            }
        });
        box.addView(btnPickTicket, lpPick);

        box.addView(createDialogLabel(isEn ? "Target Request ID:" : "Mã Hồ sơ Yêu cầu (Request ID):"));
        box.addView(etReqId);

        box.addView(createDialogLabel(isEn ? "Target Device Code (ANM-...):" : "Mã Thiết bị Khớp lệnh (ANM-...):"));
        box.addView(etDevCode);

        box.addView(createDialogLabel(isEn ? "Confirmed Contract Price VND ([GIA_HD:...]):"
                : "Giá trị Đối soát Hợp đồng VNĐ ([GIA_HD:...]):"));
        box.addView(etCustomPrice);

        box.addView(createDialogLabel(isEn ? "Accountant Audit Note:" : "Ghi chú Đối soát Kế toán:"));
        final EditText etNote = createDialogInput(
                isEn ? "e.g. Verified UNC from Clinic Eye Dept..."
                        : "VD: Đã xác nhận UNC chuyển khoản từ Phòng khám qua Zalo...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        box.addView(etNote);

        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "🏦 Reconcile Bank Credit" : "🏦 Đối soát & Khớp lệnh Báo Có")
                .setView(scroll)
                .setPositiveButton(isEn ? "✅ Match & Create KCT Draft" : "✅ Khớp lệnh & Tạo Nháp KCT", null)
                .setNeutralButton(isEn ? "⏭️ Non-License" : "⏭️ Thu TBYT/Nội bộ", null)
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button bMatch = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                bMatch.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        long priceVal = -1L;
                        String rawP = etCustomPrice.getText().toString().replaceAll("[^0-9]", "");
                        if (!rawP.isEmpty()) {
                            try {
                                priceVal = Long.parseLong(rawP);
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        submitManualBankReconciliation(
                                dialog,
                                tx.txId,
                                etReqId.getText().toString(),
                                etDevCode.getText().toString(),
                                priceVal,
                                false,
                                etNote.getText().toString(),
                                isEn
                        );
                    }
                });

                Button bIgnore = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                bIgnore.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        submitManualBankReconciliation(
                                dialog,
                                tx.txId,
                                "",
                                "",
                                -1L,
                                true,
                                etNote.getText().toString(),
                                isEn
                        );
                    }
                });
            }
        });
        dialog.show();
    }

    private void presentOpenTicketCandidatePicker(
            StaffModels.BankTransactionItem tx,
            final EditText etReqId,
            final EditText etDevCode,
            final boolean isEn) {

        if (currentCsSnap == null || !currentCsSnap.ok || currentCsSnap.requests.isEmpty()) {
            Toast.makeText(this,
                    isEn ? "No open Requests_Queue items in active entity."
                            : "Không có hồ sơ chờ kích hoạt nào trong pháp nhân đang mở.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final Map<String, StaffModels.LicenseRequestItem> map =
                new LinkedHashMap<String, StaffModels.LicenseRequestItem>();
        for (StaffModels.LicenseRequestItem r : currentCsSnap.requests) {
            if (!r.isActionablePending()) {
                continue;
            }
            long reqVnd = r.getEffectiveAmountVnd();
            boolean exactMoney = (reqVnd > 0L && reqVnd == tx.amountVnd);
            String prefix = exactMoney ? "✅ [KHỚP SỐ TIỀN] " : "📋 ";
            String label = prefix + r.requestId + " · " + r.deviceCode
                    + "\n   " + r.customerName + " (" + r.requestedTier + " · "
                    + StaffModels.formatVnd(reqVnd, isEn) + ")";
            map.put(label, r);
        }

        if (map.isEmpty()) {
            Toast.makeText(this,
                    isEn ? "All queue tickets are already approved."
                            : "Tất cả hồ sơ trong hàng đợi đã được cấp phép.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final String[] keys = map.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "🎯 Select Matching License Ticket" : "🎯 Chọn Hồ sơ Bản quyền để Khớp lệnh")
                .setItems(keys, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StaffModels.LicenseRequestItem picked = map.get(keys[which]);
                        if (picked != null) {
                            etReqId.setText(picked.requestId);
                            etDevCode.setText(picked.deviceCode);
                        }
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Hủy", null)
                .show();
    }

    private void submitManualBankReconciliation(
            final AlertDialog parentDialog,
            final String txId,
            final String reqId,
            final String devCode,
            final long customPriceVnd,
            final boolean markNonLicense,
            final String note,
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

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.AccountingActionResult res =
                        RelayApiClient.reconcileBankTransactionManual(
                                AccountingDeskActivity.this,
                                sess,
                                txId,
                                reqId,
                                devCode,
                                customPriceVnd,
                                markNonLicense,
                                note,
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
                            SecureSessionStore.clearSessionAndPin(AccountingDeskActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        if (!res.ok) {
                            Toast.makeText(AccountingDeskActivity.this, res.message, Toast.LENGTH_LONG).show();
                            return;
                        }
                        parentDialog.dismiss();
                        showFeedback(res.message, false);
                        loadAccountingWorkspaceAsync(true);
                    }
                });
            }
        });
    }

    private void showEinvoiceDraftDetailDialog(final StaffModels.EinvoiceDraftItem dr) {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        String summary = "• Mã nháp: " + dr.draftId + "  [" + dr.getStatusBadge(isEn) + "]\n"
                + "• Mẫu số / Ký hiệu: " + dr.templateNo + " / " + dr.series
                + (dr.receiptNo.isEmpty() ? "" : (" — Số nháp: #" + dr.receiptNo)) + "\n"
                + "• Hàng hóa (KCT): " + dr.itemName + "\n"
                + "• Số lượng: " + dr.qty + "  |  Thành tiền (KCT): " + StaffModels.formatVnd(dr.amountVnd, isEn) + "\n"
                + "• Lưu ý ký số: App đẩy sẵn bản nháp 50 cột vào danh sách chờ trên web einvoice.com.vn; bước ký USB Token cấp mã CQT thực hiện trên máy tính văn phòng.";

        TextView tvSum = new TextView(this);
        tvSum.setText(summary);
        tvSum.setTextColor(COLOR_TEXT_DARK);
        tvSum.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f);
        tvSum.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 10, Color.parseColor("#D0E0E8"), 1));
        tvSum.setPadding(dp(11), dp(9), dp(11), dp(9));
        box.addView(tvSum);

        box.addView(createDialogLabel(isEn ? "Buyer Tax ID / 7-Digit DVQHNS:" : "MST / Mã ĐVQHNS Đơn vị mua:"));
        LinearLayout taxRow = new LinearLayout(this);
        taxRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText etBuyerTax = createDialogInput("0319261380 / 1056421", InputType.TYPE_CLASS_TEXT, false);
        etBuyerTax.setTypeface(Typeface.MONOSPACE);
        etBuyerTax.setText(dr.buyerTaxId);
        taxRow.addView(etBuyerTax, new LinearLayout.LayoutParams(0, dp(40), 1f));

        final EditText etBuyerName = createDialogInput(
                isEn ? "BUYER LEGAL ENTITY NAME (UPPERCASE)" : "TÊN ĐƠN VỊ MUA HÀNG (IN HOA CHUẨN NFC)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, false);
        etBuyerName.setText(dr.buyerUnitName);

        final EditText etBuyerAddr = createDialogInput(
                isEn ? "Registered Tax Address" : "Địa chỉ đăng ký thuế trên hóa đơn",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        etBuyerAddr.setText(dr.buyerAddress);

        final EditText etBuyerEmail = createDialogInput(
                "email@clinic.vn", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, false);
        etBuyerEmail.setText(dr.buyerEmail);

        Button btnLookupMst = createActionBtn(
                isEn ? "🔍 Verify MST" : "🔍 Tra MST",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpLk = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lpLk.leftMargin = dp(6);
        btnLookupMst.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lookupBuyerTaxInline(etBuyerTax, etBuyerName, etBuyerAddr, isEn);
            }
        });
        taxRow.addView(btnLookupMst, lpLk);
        box.addView(taxRow);

        box.addView(createDialogLabel(isEn ? "Buyer Legal Name (UPPERCASE NFC):" : "Tên Pháp nhân / Bệnh viện (IN HOA NFC):"));
        box.addView(etBuyerName);

        box.addView(createDialogLabel(isEn ? "Registered Address:" : "Địa chỉ xuất hóa đơn:"));
        box.addView(etBuyerAddr);

        box.addView(createDialogLabel(isEn ? "Invoice Receiver Email:" : "Email nhận hóa đơn điện tử:"));
        box.addView(etBuyerEmail);

        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "☁️ 50-Col KCT E-Invoice Draft" : "☁️ Hóa đơn Nháp 50 cột KCT (Thái Sơn)")
                .setView(scroll)
                .setPositiveButton(isEn ? "☁️ Push Draft to einvoice.com.vn" : "☁️ Đẩy Nháp lên einvoice.com.vn", null)
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button bPush = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                bPush.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        executePushSingleOrBatchEinvoice(
                                dialog,
                                dr.draftId,
                                false,
                                etBuyerName.getText().toString(),
                                etBuyerTax.getText().toString(),
                                etBuyerAddr.getText().toString(),
                                etBuyerEmail.getText().toString(),
                                isEn
                        );
                    }
                });
            }
        });
        dialog.show();
    }

    private void confirmBatchPushPendingKctDrafts(final boolean isEn) {
        if (currentAccSnap == null || currentAccSnap.pendingEinvoiceCount <= 0) {
            return;
        }
        int cnt = currentAccSnap.pendingEinvoiceCount;
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "☁️ Batch Push KCT Drafts" : "☁️ Đẩy Hàng loạt Hóa đơn Nháp KCT")
                .setMessage(isEn
                        ? ("Push all " + cnt + " pending 50-column KCT draft invoice(s) of "
                        + LegalInfo.getEntityShortName(currentAccSnap.entityCode)
                        + " straight to einvoice.com.vn web queue?")
                        : ("Đẩy toàn bộ " + cnt + " hóa đơn nháp 50 cột diện KCT của pháp nhân "
                        + LegalInfo.getEntityDisplayName(currentAccSnap.entityCode)
                        + " lên danh sách chờ ký trên web einvoice.com.vn?"))
                .setPositiveButton(isEn ? "☁️ Push Now" : "☁️ Đẩy ngay", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        executePushSingleOrBatchEinvoice(null, "", true, "", "", "", "", isEn);
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Hủy", null)
                .show();
    }

    private void executePushSingleOrBatchEinvoice(
            final AlertDialog optionalDialog,
            final String draftId,
            final boolean pushAllPending,
            final String buyerName,
            final String buyerTax,
            final String buyerAddr,
            final String buyerEmail,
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

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.AccountingActionResult res =
                        RelayApiClient.pushEinvoiceKctDraftToCloud(
                                AccountingDeskActivity.this,
                                sess,
                                draftId,
                                pushAllPending,
                                buyerName,
                                buyerTax,
                                buyerAddr,
                                buyerEmail,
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
                            if (optionalDialog != null) {
                                optionalDialog.dismiss();
                            }
                            SecureSessionStore.clearSessionAndPin(AccountingDeskActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        if (!res.ok) {
                            Toast.makeText(AccountingDeskActivity.this, res.message, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (optionalDialog != null) {
                            optionalDialog.dismiss();
                        }
                        showFeedback(res.message, false);
                        loadAccountingWorkspaceAsync(true);
                    }
                });
            }
        });
    }

    private void lookupBuyerTaxInline(
            final EditText etTax,
            final EditText etName,
            final EditText etAddr,
            final boolean isEn) {

        final String rawCode = etTax.getText().toString().trim();
        StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(rawCode, isEn);
        if (!chk.valid) {
            Toast.makeText(this, chk.message, Toast.LENGTH_LONG).show();
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        progressTop.setVisibility(View.VISIBLE);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.TaxLookupResult res =
                        RelayApiClient.lookupCustomerTaxId(AccountingDeskActivity.this, sess, rawCode, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);
                        if (!res.normalizedTaxId.isEmpty()) {
                            etTax.setText(res.normalizedTaxId);
                        }
                        if (!res.companyNameUpper.isEmpty()) {
                            etName.setText(res.companyNameUpper);
                        }
                        if (!res.registeredAddress.isEmpty()) {
                            etAddr.setText(res.registeredAddress);
                        }
                        Toast.makeText(AccountingDeskActivity.this, res.message, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void showReceivableDetailDialog(final StaffModels.ContractReceivableItem cr) {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(6));

        String details = "• Hợp đồng: " + cr.contractNo + "  [" + cr.getStatusBadge(isEn) + "]\n"
                + "• Dự án: " + cr.projectTitle + "\n"
                + "• Khách hàng: " + cr.customerName
                + (cr.customerTaxId.isEmpty() ? "" : (" (MST: " + cr.customerTaxId + ")")) + "\n"
                + "• Tổng giá trị: " + StaffModels.formatVnd(cr.totalContractVnd, isEn) + "\n"
                + "• Đã thu: " + StaffModels.formatVnd(cr.collectedVnd, isEn) + "\n"
                + "• Còn phải thu: " + StaffModels.formatVnd(cr.outstandingVnd, isEn)
                + " (Hạn: " + cr.dueDateIso + ")\n"
                + (cr.note.isEmpty() ? "" : ("• Ghi chú: " + cr.note));

        TextView tvD = new TextView(this);
        tvD.setText(details);
        tvD.setTextColor(COLOR_TEXT_DARK);
        tvD.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        box.addView(tvD);

        Button btnSnapBbnt = createActionBtn(
                isEn ? "📸 Snap / Attach Signed BBNT -> Google Drive"
                        : "📸 Chụp / Chọn PDF Biên bản BBNT đẩy Google Drive",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpDrv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
        lpDrv.topMargin = dp(10);
        btnSnapBbnt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent drv = new Intent(AccountingDeskActivity.this, DriveVoucherActivity.class);
                drv.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, DriveVoucherActivity.MODE_DRIVE_UPLOAD);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_CUSTOMER, cr.customerName);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_TAX_ID, cr.customerTaxId);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_RELATED_CODE, cr.contractNo);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_VOUCHER_TYPE, StaffModels.VOUCHER_BBNT);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_NOTE, cr.projectTitle);
                startActivity(drv);
            }
        });
        box.addView(btnSnapBbnt, lpDrv);

        Button btnPreviewA4 = createActionBtn(
                isEn ? "📄 Preview Merged Word A4 Contract & Export PDF"
                        : "📄 Xem Bản trộn Hợp đồng Word A4 & Xuất PDF",
                Color.parseColor("#EEF4FF"),
                COLOR_NAVY
        );
        LinearLayout.LayoutParams lpA4 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
        lpA4.topMargin = dp(6);
        btnPreviewA4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent p = new Intent(AccountingDeskActivity.this, PortalWebViewActivity.class);
                p.putExtra(PortalWebViewActivity.EXTRA_INITIAL_MODE, PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
                p.putExtra(PortalWebViewActivity.EXTRA_CONTRACT_NO, cr.contractNo);
                p.putExtra(PortalWebViewActivity.EXTRA_CUSTOMER_NAME, cr.customerName);
                p.putExtra(PortalWebViewActivity.EXTRA_CUSTOMER_TAX_ID, cr.customerTaxId);
                p.putExtra(PortalWebViewActivity.EXTRA_PROJECT_TITLE, cr.projectTitle);
                p.putExtra(PortalWebViewActivity.EXTRA_AMOUNT_VND, cr.totalContractVnd);
                startActivity(p);
            }
        });
        box.addView(btnPreviewA4, lpA4);

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "📑 Contract Receivable & BBNT" : "📑 Đối chiếu Công nợ Hợp đồng & BBNT")
                .setView(box)
                .setPositiveButton(isEn ? "📋 Copy Zalo Reminder" : "📋 Chép nhắc TT gửi Zalo",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                copyToClipboard("AnNguyen_Payment_Reminder",
                                        cr.buildZaloPaymentReminder(isEn),
                                        isEn ? "Copied payment reminder!"
                                                : "Đã chép thông báo nhắc hạn thanh toán gửi Zalo!");
                            }
                        })
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .show();
    }

    // =========================================================================
    // 6. Common Dialog & Clipboard Helpers
    // =========================================================================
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
        et.setInputType(inputType);
        et.setSingleLine(!multiLine);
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
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(3), dp(10), dp(3));
        b.setBackground(roundedBox(bgColor, 9, Color.parseColor("#A4D7E1"), bgColor == COLOR_NAVY ? 0 : 1));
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
