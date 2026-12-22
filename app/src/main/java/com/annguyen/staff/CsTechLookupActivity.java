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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Man hinh Nghiep vu Kinh doanh - CSKH - Ky thuat tai nha (Giai doan 2.2 - v1.1.0 Build 2):
 * - Tim kiem tuc thi (khong mat tieu diem bo go Telex/VNI) theo Ma may ANM-..., Ten Phong kham /
 *   Benh vien, Ma so thue / Ma DVQHNS, Ma Hop dong Lo (HDL-...) va So Serial Thiet bi (SN-...).
 * - 07 Tab loc nhanh: Tat ca Hang doi, Cho xu ly/TT, Da trinh Quan ly, Doi PC Bao hanh,
 *   So Dung thu 30 ngay, Hop dong Lo (so may con lai) va So Bao hanh Serial TBYT.
 * - Tich hop Hop thoai Xem chi tiet, Chep tin nhan phan hoi Zalo, Tao phieu de nghi moi
 *   (kem tach nhanh Clipboard + tra cuu MST Modulo-11) va nut Trinh Quan ly duyet kem [GIA_HD:...].
 */
public final class CsTechLookupActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "initial_tab";
    public static final String EXTRA_INITIAL_QUERY = "initial_query";
    public static final String EXTRA_FOCUS_RECORD_ID = "focus_record_id";
    public static final String EXTRA_AUTO_OPEN_NEW_PROPOSAL = "auto_open_new_proposal";

    public static final int TAB_ALL_QUEUE = 0;
    public static final int TAB_OPEN_PENDING = 1;
    public static final int TAB_ESCALATED = 2;
    public static final int TAB_REPLACE_PC = 3;
    public static final int TAB_TRIALS = 4;
    public static final int TAB_BATCHES = 5;
    public static final int TAB_WARRANTIES = 6;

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

    private static final Pattern WIN_ID_EXTRACT_PATTERN =
            Pattern.compile("(?:Windows\\s*ID|WIN)\\s*[:=]\\s*([A-Za-z0-9-]{8,64})", Pattern.CASE_INSENSITIVE);
    private static final Pattern MB_ID_EXTRACT_PATTERN =
            Pattern.compile("(?:Mainboard\\s*ID|MB)\\s*[:=]\\s*([A-Za-z0-9-]{8,64})", Pattern.CASE_INSENSITIVE);

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private int activeTab = TAB_ALL_QUEUE;
    private String currentSearchQuery = "";
    private String pendingFocusRecordId = "";
    private boolean pendingAutoOpenNewProposal = false;
    private volatile boolean loadingSnapshot = false;
    private StaffModels.CsTechWorkspaceSnapshot currentSnapshot = null;

    private TextView tvHeaderEntityLine;
    private Button btnSwitchEntityChip;
    private ProgressBar progressTop;
    private TextView tvInlineFeedback;
    private EditText etSearchBox;
    private LinearLayout filterChipsContainer;
    private TextView tvResultSummaryBar;
    private LinearLayout resultsListContainer;

    private final Button[] tabButtons = new Button[7];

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
            int initTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_ALL_QUEUE);
            if (initTab >= TAB_ALL_QUEUE && initTab <= TAB_WARRANTIES) {
                activeTab = initTab;
            }
            String initQ = intent.getStringExtra(EXTRA_INITIAL_QUERY);
            if (initQ != null) {
                currentSearchQuery = initQ.trim();
            }
            if (savedInstanceState == null) {
                if (intent.getBooleanExtra(EXTRA_AUTO_OPEN_NEW_PROPOSAL, false)) {
                    pendingAutoOpenNewProposal = true;
                }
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
        refreshHeaderForSession(sess);
        if (pendingAutoOpenNewProposal) {
            pendingAutoOpenNewProposal = false;
            showCreateProposalDialog(
                    StaffModels.REQ_TYPE_NEW,
                    "",
                    "",
                    "",
                    "",
                    StaffModels.TIER_PRO1,
                    "",
                    "",
                    ""
            );
        }

        RelayApiClient.hydrateMemoryCachesFromLocalDisk(this, sess, StaffConfig.isEnglish(this));
        StaffModels.CsTechWorkspaceSnapshot cached =
                RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        if (cached != null && cached.ok) {
            currentSnapshot = cached;
            refreshFilterChipsAndResults();
            checkPendingFocusRecordDialog();
            loadWorkspaceAsync(false);
        } else {
            loadWorkspaceAsync(true);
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
    // 1. Skeleton UI Construction (Preserves EditText Focus Across Searches)
    // =========================================================================
    private void buildScreenSkeleton() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        // Top Bar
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
        tvTitle.setText(isEn ? "CS & Tech Lookup" : "Tra cứu CSKH & Kỹ thuật");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setPadding(dp(10), 0, dp(6), 0);
        navRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefresh = createHeaderChip("🔄");
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadWorkspaceAsync(true);
            }
        });
        navRow.addView(btnRefresh);

        Button btnNewProposal = createHeaderChip(isEn ? "➕ New" : "➕ Phiếu mới");
        btnNewProposal.setBackground(roundedBox(COLOR_TEAL, 8, COLOR_GOLD, 1));
        LinearLayout.LayoutParams lpNew = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpNew.leftMargin = dp(6);
        btnNewProposal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreateProposalDialog(
                        StaffModels.REQ_TYPE_NEW,
                        "",
                        "",
                        "",
                        "",
                        StaffModels.TIER_PRO1,
                        "",
                        "",
                        ""
                );
            }
        });
        navRow.addView(btnNewProposal, lpNew);
        header.addView(navRow);

        LinearLayout entityRow = new LinearLayout(this);
        entityRow.setOrientation(LinearLayout.HORIZONTAL);
        entityRow.setGravity(Gravity.CENTER_VERTICAL);
        entityRow.setPadding(0, dp(8), 0, 0);

        tvHeaderEntityLine = new TextView(this);
        tvHeaderEntityLine.setTextColor(COLOR_GOLD);
        tvHeaderEntityLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvHeaderEntityLine.setTypeface(Typeface.DEFAULT_BOLD);
        entityRow.addView(tvHeaderEntityLine, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSwitchEntityChip = createHeaderChip("⇄ Nam Thanh");
        btnSwitchEntityChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleActiveEntityWorkspace();
            }
        });
        entityRow.addView(btnSwitchEntityChip);
        header.addView(entityRow);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressTop = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressTop.setIndeterminate(true);
        progressTop.setVisibility(View.GONE);
        root.addView(progressTop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        // Search & Filter Dock
        LinearLayout searchDock = new LinearLayout(this);
        searchDock.setOrientation(LinearLayout.VERTICAL);
        searchDock.setBackgroundColor(Color.WHITE);
        searchDock.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        etSearchBox = new EditText(this);
        etSearchBox.setSingleLine(true);
        etSearchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        etSearchBox.setHint(isEn
                ? "Search ANM-..., Clinic, Tax ID, Batch, Serial..."
                : "Tìm mã ANM-..., Phòng khám, MST, Mã Lô, Serial...");
        etSearchBox.setTextColor(COLOR_TEXT_DARK);
        etSearchBox.setHintTextColor(Color.parseColor("#8FA3AD"));
        etSearchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        etSearchBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        etSearchBox.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 10, Color.parseColor("#C5D5DC"), 1));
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
                currentSearchQuery = (s == null) ? "" : s.toString().trim();
                renderResultsOnly();
            }
        });
        searchRow.addView(etSearchBox, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button btnPasteQuery = new Button(this);
        btnPasteQuery.setAllCaps(false);
        btnPasteQuery.setText(isEn ? "📋 Paste" : "📋 Dán");
        btnPasteQuery.setTextColor(COLOR_TEAL);
        btnPasteQuery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnPasteQuery.setTypeface(Typeface.DEFAULT_BOLD);
        btnPasteQuery.setPadding(dp(10), 0, dp(10), 0);
        btnPasteQuery.setBackground(roundedBox(Color.parseColor("#E8F5F8"), 9, Color.parseColor("#A5D6E0"), 1));
        LinearLayout.LayoutParams lpPaste = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lpPaste.leftMargin = dp(6);
        btnPasteQuery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clip = readClipboardText();
                if (clip.isEmpty()) {
                    Toast.makeText(CsTechLookupActivity.this,
                            isEn ? "Clipboard is empty." : "Bộ nhớ tạm đang trống.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                String extractedDev = StaffModels.normalizeDeviceCode(clip);
                String q = StaffModels.isValidAnNguyenDeviceCode(extractedDev)
                        ? extractedDev
                        : StaffModels.normalizeNfc(clip);
                if (q.length() > 48) {
                    q = q.substring(0, 48).trim();
                }
                etSearchBox.setText(q);
                etSearchBox.setSelection(q.length());
            }
        });
        searchRow.addView(btnPasteQuery, lpPaste);

        Button btnClearQuery = new Button(this);
        btnClearQuery.setAllCaps(false);
        btnClearQuery.setText("✕");
        btnClearQuery.setTextColor(COLOR_TEXT_MUTED);
        btnClearQuery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnClearQuery.setBackground(roundedBox(Color.parseColor("#F2F4F7"), 9, Color.parseColor("#D0D7DE"), 1));
        LinearLayout.LayoutParams lpClr = new LinearLayout.LayoutParams(dp(38), dp(40));
        lpClr.leftMargin = dp(5);
        btnClearQuery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etSearchBox.setText("");
            }
        });
        searchRow.addView(btnClearQuery, lpClr);
        searchDock.addView(searchRow);

        // Horizontal 7-Tab Filter Strip
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams lpHsv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHsv.topMargin = dp(9);

        filterChipsContainer = new LinearLayout(this);
        filterChipsContainer.setOrientation(LinearLayout.HORIZONTAL);
        for (int idx = 0; idx < 7; idx++) {
            final int tabIdx = idx;
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.setPadding(dp(11), dp(2), dp(11), dp(2));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = tabIdx;
                    refreshFilterChipsAndResults();
                }
            });
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (idx < 6) {
                lpChip.rightMargin = dp(6);
            }
            tabButtons[idx] = chip;
            filterChipsContainer.addView(chip, lpChip);
        }
        hsv.addView(filterChipsContainer);
        searchDock.addView(hsv, lpHsv);

        root.addView(searchDock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Scrollable Results Area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout scrollInner = new LinearLayout(this);
        scrollInner.setOrientation(LinearLayout.VERTICAL);
        scrollInner.setPadding(dp(12), dp(10), dp(12), dp(26));

        tvInlineFeedback = new TextView(this);
        tvInlineFeedback.setVisibility(View.GONE);
        tvInlineFeedback.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvInlineFeedback.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lpFb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpFb.bottomMargin = dp(8);
        scrollInner.addView(tvInlineFeedback, lpFb);

        tvResultSummaryBar = new TextView(this);
        tvResultSummaryBar.setTextColor(COLOR_TEXT_MUTED);
        tvResultSummaryBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvResultSummaryBar.setPadding(dp(2), 0, dp(2), dp(8));
        scrollInner.addView(tvResultSummaryBar);

        resultsListContainer = new LinearLayout(this);
        resultsListContainer.setOrientation(LinearLayout.VERTICAL);
        scrollInner.addView(resultsListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(scrollInner);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshFilterChipsAndResults();
    }

    private Button createHeaderChip(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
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
                ? (isEn ? " · [TEST]" : " · [KIỂM THỬ]")
                : (isEn ? " · [LIVE]" : " · [TRỰC TUYẾN]");
        tvHeaderEntityLine.setText("🏢 " + LegalInfo.buildEntityHeaderBadge(sess.activeEntity) + modeTag);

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

    private void toggleActiveEntityWorkspace() {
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
            StaffModels.CsTechWorkspaceSnapshot cached = RelayApiClient.getCachedCsTechSnapshot(updated.activeEntity);
            if (cached != null) {
                currentSnapshot = cached;
                refreshFilterChipsAndResults();
            } else {
                loadWorkspaceAsync(true);
            }
        }
    }

    private void checkPendingFocusRecordDialog() {
        if (pendingFocusRecordId == null || pendingFocusRecordId.isEmpty()
                || currentSnapshot == null || !currentSnapshot.ok) {
            return;
        }
        String target = pendingFocusRecordId;
        pendingFocusRecordId = "";
        for (StaffModels.LicenseRequestItem r : currentSnapshot.requests) {
            if (target.equalsIgnoreCase(r.requestId) || target.equalsIgnoreCase(r.deviceCode)) {
                showLicenseRequestDetailDialog(r);
                return;
            }
        }
        for (StaffModels.TrialRegistryItem tr : currentSnapshot.trials) {
            if (target.equalsIgnoreCase(tr.trialId) || target.equalsIgnoreCase(tr.deviceCode)) {
                showTrialDetailDialog(tr);
                return;
            }
        }
        for (StaffModels.BatchContractItem bc : currentSnapshot.batches) {
            if (target.equalsIgnoreCase(bc.batchCode) || target.equalsIgnoreCase(bc.contractNo)) {
                showBatchContractDetailDialog(bc);
                return;
            }
        }
        for (StaffModels.EquipmentWarrantyItem wr : currentSnapshot.warranties) {
            if (target.equalsIgnoreCase(wr.serialNumber) || target.equalsIgnoreCase(wr.warrantyId)) {
                showWarrantyDetailDialog(wr);
                return;
            }
        }
    }

    private void showInlineBanner(String text, boolean isError) {
        if (tvInlineFeedback == null) {
            return;
        }
        tvInlineFeedback.setText(text);
        tvInlineFeedback.setTextColor(isError ? COLOR_DANGER : COLOR_SUCCESS);
        tvInlineFeedback.setBackground(roundedBox(
                isError ? Color.parseColor("#FEE4E2") : Color.parseColor("#DCFAE6"),
                9,
                isError ? Color.parseColor("#FDA29B") : Color.parseColor("#75E0A7"),
                1
        ));
        tvInlineFeedback.setVisibility(View.VISIBLE);
    }

    private void loadWorkspaceAsync(final boolean forceRefresh) {
        if (loadingSnapshot) {
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        loadingSnapshot = true;
        if (progressTop != null) {
            progressTop.setVisibility(View.VISIBLE);
        }

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.CsTechWorkspaceSnapshot snap =
                        RelayApiClient.fetchCsTechWorkspace(
                                CsTechLookupActivity.this,
                                sess,
                                sess.activeEntity,
                                forceRefresh,
                                isEn
                        );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        loadingSnapshot = false;
                        if (isFinishing()) {
                            return;
                        }
                        if (progressTop != null) {
                            progressTop.setVisibility(View.GONE);
                        }
                        if (snap.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(CsTechLookupActivity.this);
                            redirectToAuth(false, snap.message);
                            return;
                        }
                        if (snap.ok) {
                            currentSnapshot = snap;
                            refreshFilterChipsAndResults();
                            checkPendingFocusRecordDialog();
                        } else {
                            showInlineBanner(snap.message, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // 2. Filter Chip Labels & Instant Result List Renderer
    // =========================================================================
    private void refreshFilterChipsAndResults() {
        boolean isEn = StaffConfig.isEnglish(this);
        int allQ = 0;
        int openWait = 0;
        int escalated = 0;
        int replacePc = 0;
        int trials = 0;
        int batches = 0;
        int remSeats = 0;
        int warranties = 0;

        if (currentSnapshot != null) {
            allQ = currentSnapshot.requests.size();
            openWait = currentSnapshot.pendingQueueCount + currentSnapshot.waitingPaymentCount;
            escalated = currentSnapshot.escalatedManagerCount;
            for (StaffModels.LicenseRequestItem r : currentSnapshot.requests) {
                if (r.isReplacePcFlow()) {
                    replacePc++;
                }
            }
            trials = currentSnapshot.trials.size();
            batches = currentSnapshot.batches.size();
            remSeats = currentSnapshot.totalRemainingBatchSeats;
            warranties = currentSnapshot.warranties.size();
        }

        String[] labels = isEn
                ? new String[]{
                "All Queue (" + allQ + ")",
                "Pending · Pay (" + openWait + ")",
                "Escalated (" + escalated + ")",
                "PC Swap (" + replacePc + ")",
                "03h Trials (" + trials + ")",
                "Batches (" + (currentSnapshot != null ? currentSnapshot.batchSeatsSummary : "0/0") + " · " + remSeats + " left)",
                "Warranty (" + warranties + ")"
        }
                : new String[]{
                "Tất cả HĐ (" + allQ + ")",
                "Chờ xử lý (" + openWait + ")",
                "Trình QL (" + escalated + ")",
                "Đổi PC (" + replacePc + ")",
                "Dùng thử 03h (" + trials + ")",
                "HĐ Lô (" + (currentSnapshot != null ? currentSnapshot.batchSeatsSummary : "0/0") + " · còn " + remSeats + ")",
                "BH Serial (" + warranties + ")"
        };

        for (int i = 0; i < 7; i++) {
            Button b = tabButtons[i];
            if (b == null) {
                continue;
            }
            b.setText(labels[i]);
            boolean active = (i == activeTab);
            if (active) {
                b.setTextColor(Color.WHITE);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
            } else {
                b.setTextColor(COLOR_TEXT_DARK);
                b.setTypeface(Typeface.DEFAULT);
                b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 9, Color.parseColor("#C7D6DD"), 1));
            }
        }

        renderResultsOnly();
    }

    private void renderResultsOnly() {
        if (resultsListContainer == null) {
            return;
        }
        resultsListContainer.removeAllViews();
        final boolean isEn = StaffConfig.isEnglish(this);

        if (currentSnapshot == null) {
            tvResultSummaryBar.setText(isEn ? "Loading workspace records..." : "Đang đồng bộ dữ liệu phân khu CSKH & Kỹ thuật...");
            return;
        }

        int shownCount = 0;

        if (activeTab == TAB_TRIALS) {
            for (StaffModels.TrialRegistryItem tr : currentSnapshot.trials) {
                if (tr.matchesQuery(currentSearchQuery)) {
                    resultsListContainer.addView(buildTrialCard(tr, isEn), itemCardParams());
                    shownCount++;
                }
            }
        } else if (activeTab == TAB_BATCHES) {
            for (StaffModels.BatchContractItem bc : currentSnapshot.batches) {
                if (bc.matchesQuery(currentSearchQuery)) {
                    resultsListContainer.addView(buildBatchContractCard(bc, isEn), itemCardParams());
                    shownCount++;
                }
            }
        } else if (activeTab == TAB_WARRANTIES) {
            for (StaffModels.EquipmentWarrantyItem wr : currentSnapshot.warranties) {
                if (wr.matchesQuery(currentSearchQuery)) {
                    resultsListContainer.addView(buildWarrantyCard(wr, isEn), itemCardParams());
                    shownCount++;
                }
            }
        } else {
            for (StaffModels.LicenseRequestItem req : currentSnapshot.requests) {
                if (!matchesRequestTabFilter(req, activeTab)) {
                    continue;
                }
                if (req.matchesQuery(currentSearchQuery)) {
                    resultsListContainer.addView(buildLicenseRequestCard(req, isEn), itemCardParams());
                    shownCount++;
                }
            }
        }

        String syncLabel = currentSnapshot.offlineDemoData
                ? (isEn ? "Internal Test Data" : "Dữ liệu Kiểm thử")
                : (isEn ? "Live Sheets" : "Google Sheets");
        tvResultSummaryBar.setText((isEn
                ? "Showing " + shownCount + " record(s)  ·  Source: " + syncLabel + " (" + currentSnapshot.fetchedAtHm + ")"
                : "Hiển thị " + shownCount + " hồ sơ  ·  Nguồn: " + syncLabel + " (" + currentSnapshot.fetchedAtHm + ")"));

        if (shownCount == 0) {
            resultsListContainer.addView(buildEmptyStateBox(isEn));
        }
    }

    private boolean matchesRequestTabFilter(StaffModels.LicenseRequestItem req, int tab) {
        if (tab == TAB_OPEN_PENDING) {
            return StaffModels.STATUS_PENDING.equals(req.status)
                    || StaffModels.STATUS_WAITING_PAYMENT.equals(req.status);
        }
        if (tab == TAB_ESCALATED) {
            return StaffModels.STATUS_ESCALATED_MANAGER.equals(req.status);
        }
        if (tab == TAB_REPLACE_PC) {
            return req.isReplacePcFlow();
        }
        return true;
    }

    private LinearLayout.LayoutParams itemCardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private View buildEmptyStateBox(final boolean isEn) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D6E2E8"), 1));
        box.setPadding(dp(18), dp(22), dp(18), dp(22));

        TextView tvMsg = new TextView(this);
        tvMsg.setGravity(Gravity.CENTER);
        tvMsg.setTextColor(COLOR_TEXT_MUTED);
        tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvMsg.setText(currentSearchQuery.isEmpty()
                ? (isEn ? "No records in this category for the selected legal entity."
                : "Chưa có hồ sơ nào trong phân mục này của pháp nhân đang chọn.")
                : (isEn ? "No records matched \"" + currentSearchQuery + "\"."
                : "Không tìm thấy hồ sơ khớp từ khóa \"" + currentSearchQuery + "\"."));
        box.addView(tvMsg);
        return box;
    }

    // =========================================================================
    // 3. Card Renderers for 4 Domain Entities
    // =========================================================================
    private View buildLicenseRequestCard(final StaffModels.LicenseRequestItem item, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D5E2E8"), 1));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvType = new TextView(this);
        tvType.setText(item.requestId + " · " + item.getLocalizedTypeLabel(isEn));
        tvType.setTextColor(COLOR_TEAL);
        tvType.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tvType.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvType, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(createStatusBadgeView(item.status, item.getLocalizedStatusBadge(isEn)));
        card.addView(topRow);

        TextView tvCustomer = new TextView(this);
        tvCustomer.setText(item.customerName.isEmpty() ? (isEn ? "(Unnamed Clinic)" : "(Chưa rõ tên đơn vị)") : item.customerName);
        tvCustomer.setTextColor(COLOR_NAVY);
        tvCustomer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvCustomer.setTypeface(Typeface.DEFAULT_BOLD);
        tvCustomer.setPadding(0, dp(5), 0, dp(3));
        card.addView(tvCustomer);

        String priceText = StaffModels.formatVnd(item.getEffectiveAmountVnd(), isEn);
        if (item.contractOverrideVnd >= 0L) {
            priceText += isEn ? " [Contract]" : " [Giá HĐ]";
        }

        StringBuilder meta = new StringBuilder();
        meta.append("🖥️ ").append(item.deviceCode)
                .append("  ·  ").append(item.requestedTier)
                .append(" (").append(item.expiryPolicy).append(")")
                .append("  ·  ").append(priceText);
        if (!item.taxId.isEmpty()) {
            meta.append("\n🏛️ MST/ĐVQHNS: ").append(item.taxId);
            if (!item.customerPhone.isEmpty()) {
                meta.append("  |  📞 ").append(item.customerPhone);
            }
        }
        if (item.isReplacePcFlow() && !item.oldDeviceCode.isEmpty()) {
            meta.append(isEn ? "\n🔄 Swapping from old PC: " : "\n🔄 Đổi từ máy cũ: ").append(item.oldDeviceCode);
        }
        if (!item.batchCode.isEmpty()) {
            meta.append(isEn ? "\n🏥 Batch Code: " : "\n🏥 Mã Lô: ").append(item.batchCode);
        }

        TextView tvMeta = new TextView(this);
        tvMeta.setText(meta.toString());
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        card.addView(tvMeta);

        if (!item.escalationNote.isEmpty()) {
            TextView tvEsc = new TextView(this);
            tvEsc.setText("📨 " + item.escalationNote);
            tvEsc.setTextColor(COLOR_PURPLE);
            tvEsc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvEsc.setBackground(roundedBox(Color.parseColor("#F4F3FF"), 8, Color.parseColor("#D9D6FE"), 1));
            tvEsc.setPadding(dp(9), dp(6), dp(9), dp(6));
            LinearLayout.LayoutParams lpEsc = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpEsc.topMargin = dp(6);
            card.addView(tvEsc, lpEsc);
        } else if (!item.internalNote.isEmpty()) {
            TextView tvNote = new TextView(this);
            tvNote.setText("📝 " + item.internalNote);
            tvNote.setTextColor(COLOR_TEXT_MUTED);
            tvNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvNote.setPadding(0, dp(4), 0, 0);
            card.addView(tvNote);
        }

        TextView tvTapHint = new TextView(this);
        tvTapHint.setText(isEn
                ? "Tap for Hardware IDs, Zalo Copy & Escalate to Manager →"
                : "Chạm để xem Windows/MB ID, Chép Zalo hoặc Trình Quản lý duyệt →");
        tvTapHint.setTextColor(COLOR_TEAL);
        tvTapHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tvTapHint.setTypeface(Typeface.DEFAULT_BOLD);
        tvTapHint.setPadding(0, dp(7), 0, 0);
        card.addView(tvTapHint);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLicenseRequestDetailDialog(item);
            }
        });

        return card;
    }

    private View buildTrialCard(final StaffModels.TrialRegistryItem tr, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D5E2E8"), 1));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvId = new TextView(this);
        tvId.setText(tr.trialId + (tr.pcName.isEmpty() ? "" : (" · PC: " + tr.pcName)));
        tvId.setTextColor(COLOR_TEAL);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tvId.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String tone = ("EXPIRED".equals(tr.status) || tr.remainingMin == 0 || (tr.remainingMin < 0 && tr.daysRemaining < 0))
                ? StaffModels.STATUS_REJECTED
                : ((tr.remainingMin > 0 && tr.remainingMin <= 45) ? StaffModels.STATUS_WAITING_PAYMENT : StaffModels.STATUS_APPROVED);
        topRow.addView(createStatusBadgeView(tone, tr.getStatusBadge(isEn)));
        card.addView(topRow);

        TextView tvCust = new TextView(this);
        tvCust.setText(tr.customerName);
        tvCust.setTextColor(COLOR_NAVY);
        tvCust.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvCust.setTypeface(Typeface.DEFAULT_BOLD);
        tvCust.setPadding(0, dp(5), 0, dp(3));
        card.addView(tvCust);

        TextView tvMeta = new TextView(this);
        tvMeta.setText("🖥️ " + tr.deviceCode + "  ·  " + StaffModels.getTierDisplayName(tr.tier, isEn)
                + "\n📅 " + tr.startedAt + " -> " + tr.expiresAt
                + (tr.contactPhone.isEmpty() ? "" : ("  |  📞 " + tr.contactPhone))
                + (tr.note.isEmpty() ? "" : ("\n📝 " + tr.note)));
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        card.addView(tvMeta);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTrialDetailDialog(tr);
            }
        });
        return card;
    }

    private View buildBatchContractCard(final StaffModels.BatchContractItem bc, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D5E2E8"), 1));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvCode = new TextView(this);
        tvCode.setText("🏥 " + bc.batchCode + (bc.contractNo.isEmpty() ? "" : (" · " + bc.contractNo)));
        tvCode.setTextColor(COLOR_TEAL);
        tvCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvCode.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvCode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int rem = bc.getRemainingSeats();
        String remBadge = isEn ? (rem + " SEATS LEFT") : ("CÒN " + rem + " SUẤT");
        topRow.addView(createStatusBadgeView(
                rem > 0 ? StaffModels.STATUS_APPROVED : StaffModels.STATUS_WAITING_PAYMENT,
                remBadge
        ));
        card.addView(topRow);

        TextView tvCust = new TextView(this);
        tvCust.setText(bc.customerName);
        tvCust.setTextColor(COLOR_NAVY);
        tvCust.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvCust.setTypeface(Typeface.DEFAULT_BOLD);
        tvCust.setPadding(0, dp(5), 0, dp(4));
        card.addView(tvCust);

        ProgressBar seatBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        seatBar.setMax(Math.max(1, bc.totalSeats));
        seatBar.setProgress(Math.min(bc.totalSeats, bc.activatedSeats));
        card.addView(seatBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvQuota = new TextView(this);
        tvQuota.setText(bc.getSeatQuotaSummary(isEn)
                + "\n📦 " + StaffModels.getTierDisplayName(bc.tier, isEn)
                + " (" + bc.expiryPolicy + ")"
                + (bc.validUntil.isEmpty() ? "" : ("  |  📅 " + bc.validUntil)));
        tvQuota.setTextColor(COLOR_TEXT_DARK);
        tvQuota.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvQuota.setPadding(0, dp(4), 0, 0);
        card.addView(tvQuota);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBatchContractDetailDialog(bc);
            }
        });
        return card;
    }

    private View buildWarrantyCard(final StaffModels.EquipmentWarrantyItem wr, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D5E2E8"), 1));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvSn = new TextView(this);
        tvSn.setText("🔖 Serial: " + wr.serialNumber);
        tvSn.setTextColor(COLOR_TEAL);
        tvSn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvSn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        topRow.addView(tvSn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String tone = wr.daysRemaining < 0 ? StaffModels.STATUS_REJECTED
                : (wr.daysRemaining <= 30 ? StaffModels.STATUS_WAITING_PAYMENT : StaffModels.STATUS_APPROVED);
        topRow.addView(createStatusBadgeView(tone, wr.getStatusBadge(isEn)));
        card.addView(topRow);

        TextView tvEquip = new TextView(this);
        tvEquip.setText(wr.equipmentName + (wr.modelName.isEmpty() ? "" : (" (" + wr.modelName + ")")));
        tvEquip.setTextColor(COLOR_NAVY);
        tvEquip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tvEquip.setTypeface(Typeface.DEFAULT_BOLD);
        tvEquip.setPadding(0, dp(5), 0, dp(3));
        card.addView(tvEquip);

        TextView tvMeta = new TextView(this);
        tvMeta.setText("🏥 " + wr.customerName
                + (wr.contractNo.isEmpty() ? "" : ("\n📄 HĐ: " + wr.contractNo))
                + "\n📅 " + (isEn ? "Handover: " : "Bàn giao: ") + wr.handoverDate
                + "  ->  " + (isEn ? "Expiry: " : "Hết hạn BH: ") + wr.warrantyExpiryDate);
        tvMeta.setTextColor(COLOR_TEXT_DARK);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        card.addView(tvMeta);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWarrantyDetailDialog(wr);
            }
        });
        return card;
    }

    private TextView createStatusBadgeView(String statusKey, String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(8), dp(3), dp(8), dp(3));

        int fg;
        int bg;
        int border;
        if (StaffModels.STATUS_APPROVED.equals(statusKey)) {
            fg = COLOR_SUCCESS;
            bg = Color.parseColor("#DCFAE6");
            border = Color.parseColor("#75E0A7");
        } else if (StaffModels.STATUS_ESCALATED_MANAGER.equals(statusKey)) {
            fg = COLOR_PURPLE;
            bg = Color.parseColor("#F4F3FF");
            border = Color.parseColor("#C4B5FD");
        } else if (StaffModels.STATUS_REJECTED.equals(statusKey)
                || StaffModels.STATUS_REVOKED.equals(statusKey)
                || StaffModels.STATUS_REVOKED_REPLACED.equals(statusKey)) {
            fg = COLOR_DANGER;
            bg = Color.parseColor("#FEE4E2");
            border = Color.parseColor("#FDA29B");
        } else {
            fg = COLOR_WARN;
            bg = Color.parseColor("#FEF0C7");
            border = Color.parseColor("#FEC84B");
        }
        tv.setTextColor(fg);
        tv.setBackground(roundedBox(bg, 7, border, 1));
        return tv;
    }

    // =========================================================================
    // 4. Detail & Escalation Dialogs ("Trình Quản lý duyệt")
    // =========================================================================
    private void showLicenseRequestDetailDialog(final StaffModels.LicenseRequestItem item) {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(10));

        StringBuilder info = new StringBuilder();
        info.append(isEn ? "• Ticket ID: " : "• Mã hồ sơ: ").append(item.requestId)
                .append("  [").append(item.getLocalizedStatusBadge(isEn)).append("]\n")
                .append(isEn ? "• Legal Entity: " : "• Pháp nhân: ").append(LegalInfo.buildEntityHeaderBadge(item.entityCode)).append("\n")
                .append(isEn ? "• Customer: " : "• Đơn vị: ").append(item.customerName).append("\n");
        if (!item.taxId.isEmpty()) {
            info.append("• MST / ĐVQHNS: ").append(item.taxId).append("\n");
        }
        if (!item.customerPhone.isEmpty() || !item.customerEmail.isEmpty()) {
            info.append(isEn ? "• Contact: " : "• Liên hệ: ").append(item.customerPhone)
                    .append(item.customerEmail.isEmpty() ? "" : (" | " + item.customerEmail)).append("\n");
        }
        info.append(isEn ? "• Device Code: " : "• Mã thiết bị: ").append(item.deviceCode).append("\n");
        if (!item.winId.isEmpty()) {
            info.append("• Windows ID: ").append(item.winId).append("\n");
        }
        if (!item.mbId.isEmpty()) {
            info.append("• Mainboard ID: ").append(item.mbId).append("\n");
        }
        if (!item.pcName.isEmpty()) {
            info.append("• PC Name: ").append(item.pcName).append("\n");
        }
        if (!item.oldDeviceCode.isEmpty()) {
            info.append(isEn ? "• Replaces Old PC: " : "• Thu hồi PC cũ: ").append(item.oldDeviceCode).append("\n");
        }
        if (!item.batchCode.isEmpty()) {
            info.append(isEn ? "• Batch Contract: " : "• Mã Hợp đồng Lô: ").append(item.batchCode).append("\n");
        }
        info.append(isEn ? "• Package & Term: " : "• Gói & Thời hạn: ")
                .append(StaffModels.getTierDisplayName(item.requestedTier, isEn))
                .append(" · ").append(item.expiryPolicy).append("\n")
                .append(isEn ? "• Amount (KCT): " : "• Giá trị đối soát (KCT): ")
                .append(StaffModels.formatVnd(item.getEffectiveAmountVnd(), isEn));
        if (!item.createdAt.isEmpty()) {
            info.append("\n").append(isEn ? "• Created: " : "• Thời điểm gửi: ").append(item.createdAt);
        }

        TextView tvDetail = new TextView(this);
        tvDetail.setText(info.toString());
        tvDetail.setTextColor(COLOR_TEXT_DARK);
        tvDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvDetail.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 10, Color.parseColor("#D0E0E8"), 1));
        tvDetail.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.addView(tvDetail);

        Button btnCopyZalo = createActionBtn(
                isEn ? "📋 Copy Customer Status Reply (Zalo)" : "📋 Chép Tin nhắn Phản hồi Khách (Zalo)",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpCp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpCp.topMargin = dp(10);
        btnCopyZalo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard("AnNguyen_Ticket_Reply", item.buildZaloCustomerStatusText(isEn),
                        isEn ? "Copied customer status message!" : "Đã sao chép thông tin phản hồi gửi Zalo!");
            }
        });
        box.addView(btnCopyZalo, lpCp);

        Button btnAttachDrive = createActionBtn(
                isEn ? "📸 Snap BBNT / Payment Voucher to Google Drive"
                        : "📸 Chụp BBNT / Phiếu thu Hồ sơ này đẩy Google Drive",
                Color.parseColor("#EEF4FF"),
                COLOR_NAVY
        );
        LinearLayout.LayoutParams lpDrv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpDrv.topMargin = dp(6);
        btnAttachDrive.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent drv = new Intent(CsTechLookupActivity.this, DriveVoucherActivity.class);
                drv.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, DriveVoucherActivity.MODE_DRIVE_UPLOAD);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_CUSTOMER, item.customerName);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_TAX_ID, item.taxId);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_RELATED_CODE, item.deviceCode);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_VOUCHER_TYPE, StaffModels.VOUCHER_BBNT);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_NOTE, "Hồ sơ " + item.requestId + " (" + item.requestedTier + ")");
                startActivity(drv);
            }
        });
        box.addView(btnAttachDrive, lpDrv);

        Button btnContractA4 = createActionBtn(
                isEn ? "📄 Preview Word A4 Contract Draft for This Customer"
                        : "📄 Xem trước Bản trộn Hợp đồng Word A4 cho Đơn vị này",
                Color.parseColor("#F3F8FA"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpA4 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(39));
        lpA4.topMargin = dp(6);
        btnContractA4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent p = new Intent(CsTechLookupActivity.this, PortalWebViewActivity.class);
                p.putExtra(PortalWebViewActivity.EXTRA_INITIAL_MODE, PortalWebViewActivity.MODE_CONTRACT_A4_PREVIEW);
                p.putExtra(PortalWebViewActivity.EXTRA_CONTRACT_NO,
                        item.batchCode.isEmpty() ? ("HĐ-" + item.requestId) : item.batchCode);
                p.putExtra(PortalWebViewActivity.EXTRA_CUSTOMER_NAME, item.customerName);
                p.putExtra(PortalWebViewActivity.EXTRA_CUSTOMER_TAX_ID, item.taxId);
                p.putExtra(PortalWebViewActivity.EXTRA_PACKAGE_TIER, item.requestedTier);
                p.putExtra(PortalWebViewActivity.EXTRA_DEVICE_CODE, item.deviceCode);
                p.putExtra(PortalWebViewActivity.EXTRA_AMOUNT_VND, item.getEffectiveAmountVnd());
                startActivity(p);
            }
        });
        box.addView(btnContractA4, lpA4);

        SecureSessionStore.StaffSession activeSess = SecureSessionStore.loadSession(this);
        if (activeSess != null && StaffConfig.ROLE_MANAGER_ADMIN.equals(activeSess.role)) {
            Button btnMgrSignNow = createActionBtn(
                    isEn ? "✍️ Open Manager ANM4 PIN Signing Desk for This Ticket"
                            : "✍️ Mở Bàn Ký số PIN ANM4 cho Hồ sơ này (Quản lý)",
                    COLOR_NAVY,
                    Color.WHITE
            );
            LinearLayout.LayoutParams lpMs = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
            lpMs.topMargin = dp(6);
            btnMgrSignNow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent m = new Intent(CsTechLookupActivity.this, ManagerApprovalActivity.class);
                    m.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB,
                            item.isActionablePending()
                                    ? ManagerApprovalActivity.TAB_OPEN_QUEUE
                                    : ManagerApprovalActivity.TAB_ISSUED_ACTIVE);
                    m.putExtra(ManagerApprovalActivity.EXTRA_FOCUS_REQUEST_ID, item.requestId);
                    startActivity(m);
                }
            });
            box.addView(btnMgrSignNow, lpMs);
        }

        box.addView(createDialogFieldLabel(isEn
                ? "Negotiated Contract Price VND (optional [GIA_HD:...]):"
                : "Giá thỏa thuận theo Hợp đồng VNĐ (tùy chọn gắn [GIA_HD:...]):"));
        final EditText etOverridePrice = createDialogInput(
                isEn ? "Leave blank to keep standard KCT price" : "Để trống nếu áp dụng giá niêm yết KCT",
                InputType.TYPE_CLASS_NUMBER,
                false
        );
        if (item.contractOverrideVnd >= 0L) {
            etOverridePrice.setText(Long.toString(item.contractOverrideVnd));
        }
        box.addView(etOverridePrice);

        box.addView(createDialogFieldLabel(isEn
                ? "Internal Note / Escalation Note for Manager Approval:"
                : "Ghi chú nội bộ / Nội dung vướng mắc Trình Quản lý duyệt:"));
        final EditText etNote = createDialogInput(
                isEn ? "Explain payment proof, warranty PC swap reason, or special discount..."
                        : "Ghi rõ lý do đổi PC bảo hành, UNC chuyển khoản, hoặc đề xuất xin Giám đốc duyệt...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                true
        );
        String existingNote = !item.escalationNote.isEmpty() ? item.escalationNote : item.internalNote;
        if (!existingNote.isEmpty()) {
            etNote.setText(existingNote);
        }
        box.addView(etNote);

        sv.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "📋 License Request & Escalation" : "📋 Chi tiết Hồ sơ & Trình Quản lý")
                .setView(sv)
                .setPositiveButton(isEn ? "📨 Escalate to Manager" : "📨 Trình Quản lý duyệt", null)
                .setNeutralButton(isEn ? "💾 Save Note" : "💾 Lưu ghi chú", null)
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button btnEscalate = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                Button btnSaveNote = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);

                btnEscalate.setTextColor(COLOR_PURPLE);
                btnEscalate.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        long customVnd = parseOptionalLongVnd(etOverridePrice.getText().toString());
                        String noteTxt = etNote.getText().toString().trim();
                        submitTicketUpdateFromDialog(dialog, sess, item, customVnd, true, noteTxt, isEn);
                    }
                });

                btnSaveNote.setTextColor(COLOR_TEAL);
                btnSaveNote.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        long customVnd = parseOptionalLongVnd(etOverridePrice.getText().toString());
                        String noteTxt = etNote.getText().toString().trim();
                        submitTicketUpdateFromDialog(dialog, sess, item, customVnd, false, noteTxt, isEn);
                    }
                });
            }
        });
        dialog.show();
    }

    private void submitTicketUpdateFromDialog(
            final AlertDialog dialog,
            final SecureSessionStore.StaffSession sess,
            final StaffModels.LicenseRequestItem item,
            final long customContractVnd,
            final boolean escalateToManager,
            final String staffNote,
            final boolean isEn) {

        if (escalateToManager && staffNote.isEmpty()) {
            Toast.makeText(this,
                    isEn ? "Please enter a note for Manager review."
                            : "Vui lòng nhập ghi chú vướng mắc trước khi Trình Quản lý duyệt.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (progressTop != null) {
            progressTop.setVisibility(View.VISIBLE);
        }

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.TicketActionResult res = RelayApiClient.submitOrEscalateLicenseRequest(
                        CsTechLookupActivity.this,
                        sess,
                        item.requestId,
                        item.deviceCode,
                        item.winId,
                        item.mbId,
                        item.customerName,
                        item.taxId,
                        item.customerEmail,
                        item.customerPhone,
                        item.requestedTier,
                        item.expiryPolicy,
                        item.requestType,
                        item.oldDeviceCode,
                        item.batchCode,
                        customContractVnd,
                        escalateToManager,
                        staffNote,
                        isEn
                );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (progressTop != null) {
                            progressTop.setVisibility(View.GONE);
                        }
                        if (res.sessionRevoked) {
                            dialog.dismiss();
                            SecureSessionStore.clearSessionAndPin(CsTechLookupActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        if (!res.ok) {
                            Toast.makeText(CsTechLookupActivity.this, res.message, Toast.LENGTH_LONG).show();
                            return;
                        }
                        dialog.dismiss();
                        showInlineBanner(res.message, false);
                        loadWorkspaceAsync(true);
                    }
                });
            }
        });
    }

    private void showTrialDetailDialog(final StaffModels.TrialRegistryItem tr) {
        final boolean isEn = StaffConfig.isEnglish(this);
        String corp = LegalInfo.getEntityDisplayName(tr.entityCode);
        String bank = LegalInfo.getEntityBankSummary(tr.entityCode);
        final long suggestedPrice = StaffModels.getSuggestedKctPriceVnd(tr.tier, "PERPETUAL");

        String summary = (isEn ? "• Trial ID: " : "• Mã dùng thử: ") + tr.trialId + " (" + tr.getStatusBadge(isEn) + ")\n"
                + (isEn ? "• Clinic / Doctor: " : "• Phòng khám / Bác sĩ: ") + tr.customerName + "\n"
                + (isEn ? "• Device Code: " : "• Mã máy: ") + tr.deviceCode + "\n"
                + (isEn ? "• Trial Tier: " : "• Gói trải nghiệm: ") + StaffModels.getTierDisplayName(tr.tier, isEn) + "\n"
                + (tr.pcName.isEmpty() ? "" : ("• PC: " + tr.pcName + "\n"))
                + (isEn ? "• 03h Window: " : "• Khung 03 giờ: ") + tr.startedAt + " -> " + tr.expiresAt
                + (tr.remainingMin >= 0 ? (isEn ? (" (" + tr.remainingMin + "/180 min left)") : (" (Còn " + tr.remainingMin + "/180 phút)")) : "") + "\n"
                + (tr.contactPhone.isEmpty() ? "" : ("• SĐT: " + tr.contactPhone + "\n"))
                + (tr.note.isEmpty() ? "" : ("• Ghi chú: " + tr.note));

        final String zaloReminder = "Kính gửi " + tr.customerName + ",\n"
                + "Bản quyền dùng thử Phần mềm Bảng Thị Lực Số (" + StaffModels.getTierDisplayName(tr.tier, false)
                + ") trên thiết bị " + tr.deviceCode + " có hạn đến ngày " + tr.expiresAt + ".\n"
                + "Để nâng cấp lên bản quyền chính thức không gián đoạn ca khám (Mức phí KCT tham khảo: "
                + StaffModels.formatVnd(suggestedPrice, false) + " — Vĩnh viễn), Quý đơn vị vui lòng chuyển khoản về:\n"
                + "• Đơn vị: " + corp + "\n"
                + "• Tài khoản: " + bank + "\n"
                + "• Nội dung: " + tr.deviceCode + " thanh toan phan mem\n"
                + "Hotline hỗ trợ: " + LegalInfo.AN_HOTLINE + " — Trân trọng cảm ơn!";

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "⏱️ 03-Hour Hardware Trial Record" : "⏱️ Hồ sơ Dùng thử Phần cứng 03 Giờ")
                .setMessage(summary)
                .setPositiveButton(isEn ? "📨 Convert / Escalate" : "📨 Lập phiếu / Trình QL",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                showCreateProposalDialog(
                                        StaffModels.REQ_TYPE_NEW,
                                        tr.deviceCode,
                                        tr.customerName,
                                        "",
                                        tr.contactPhone,
                                        tr.tier,
                                        "",
                                        "",
                                        tr.note
                                );
                            }
                        })
                .setNeutralButton(isEn ? "📋 Copy Zalo Reminder" : "📋 Chép nhắc hạn Zalo",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                copyToClipboard("AnNguyen_Trial_Reminder", zaloReminder,
                                        isEn ? "Copied trial conversion message!" : "Đã chép tin nhắn nhắc gia hạn gửi Zalo!");
                            }
                        })
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .show();
    }

    private void showBatchContractDetailDialog(final StaffModels.BatchContractItem bc) {
        final boolean isEn = StaffConfig.isEnglish(this);
        final int rem = bc.getRemainingSeats();

        String details = (isEn ? "• Batch Code: " : "• Mã Hợp đồng Lô: ") + bc.batchCode + "\n"
                + (isEn ? "• Contract No: " : "• Số Hợp đồng: ") + bc.contractNo + "\n"
                + (isEn ? "• Hospital / Partner: " : "• Đơn vị thụ hưởng: ") + bc.customerName + "\n"
                + (bc.taxId.isEmpty() ? "" : ("• MST / ĐVQHNS: " + bc.taxId + "\n"))
                + (isEn ? "• Package: " : "• Gói bản quyền: ") + StaffModels.getTierDisplayName(bc.tier, isEn)
                + " (" + bc.expiryPolicy + ")\n"
                + "• " + bc.getSeatQuotaSummary(isEn) + "\n"
                + (bc.validUntil.isEmpty() ? "" : ((isEn ? "• Valid Until: " : "• Hiệu lực kích hoạt lô: ") + bc.validUntil + "\n"))
                + (bc.activatedDevicesCsv.isEmpty()
                ? ""
                : ((isEn ? "• Activated PCs: " : "• Các mã máy đã cấp: ") + bc.activatedDevicesCsv + "\n"))
                + (bc.note.isEmpty() ? "" : ("• Ghi chú: " + bc.note));

        final String clipReport = "[" + LegalInfo.getEntityDisplayName(bc.entityCode) + " — Đối chiếu Suất Hợp đồng Lô]\n"
                + "• Mã Lô: " + bc.batchCode + " (HĐ: " + bc.contractNo + ")\n"
                + "• Đơn vị: " + bc.customerName + "\n"
                + "• Gói: " + StaffModels.getTierDisplayName(bc.tier, false) + "\n"
                + "• Tiến độ cấp phép: Đã kích hoạt " + bc.activatedSeats + "/" + bc.totalSeats
                + " máy — Còn lại: " + rem + " suất"
                + (bc.activatedDevicesCsv.isEmpty() ? "" : ("\n• Mã máy đã kích hoạt: " + bc.activatedDevicesCsv));

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(isEn ? "🏥 Multi-Seat Batch Contract" : "🏥 Chi tiết Hợp đồng Cấp phép Theo Lô")
                .setMessage(details)
                .setNeutralButton(isEn ? "📋 Copy Quota Report" : "📋 Chép báo cáo Suất",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                copyToClipboard("AnNguyen_Batch_Quota", clipReport,
                                        isEn ? "Copied batch seat summary!" : "Đã chép báo cáo số suất Hợp đồng Lô!");
                            }
                        })
                .setNegativeButton(isEn ? "Close" : "Đóng", null);

        if (rem > 0) {
            builder.setPositiveButton(isEn ? "➕ Activate Next Seat" : "➕ Cấp thêm máy thuộc Lô",
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            showCreateProposalDialog(
                                    StaffModels.REQ_TYPE_BATCH_SEAT,
                                    "",
                                    bc.customerName,
                                    bc.taxId,
                                    "",
                                    bc.tier,
                                    "",
                                    bc.batchCode,
                                    isEn ? ("Activate seat #" + (bc.activatedSeats + 1) + " under batch " + bc.batchCode)
                                            : ("Đề nghị cấp suất thứ " + (bc.activatedSeats + 1) + " thuộc Lô " + bc.batchCode)
                            );
                        }
                    });
        }
        builder.show();
    }

    private void showWarrantyDetailDialog(final StaffModels.EquipmentWarrantyItem wr) {
        final boolean isEn = StaffConfig.isEnglish(this);

        String details = (isEn ? "• Serial Number: " : "• Số Serial: ") + wr.serialNumber
                + "  [" + wr.getStatusBadge(isEn) + "]\n"
                + (isEn ? "• Equipment: " : "• Thiết bị: ") + wr.equipmentName + "\n"
                + "• Model / Brand: " + wr.modelName + (wr.brandName.isEmpty() ? "" : (" — " + wr.brandName)) + "\n"
                + (isEn ? "• Customer: " : "• Khách hàng: ") + wr.customerName
                + (wr.customerPhone.isEmpty() ? "" : (" (" + wr.customerPhone + ")")) + "\n"
                + (wr.contractNo.isEmpty() ? "" : ((isEn ? "• Contract No: " : "• Số Hợp đồng: ") + wr.contractNo + "\n"))
                + (isEn ? "• Handover Date: " : "• Ngày bàn giao: ") + wr.handoverDate + "\n"
                + (isEn ? "• Warranty Expiry: " : "• Hạn bảo hành: ") + wr.warrantyExpiryDate
                + " (" + wr.warrantyMonths + (isEn ? " months" : " tháng") + ")\n"
                + (wr.driveFolderPath.isEmpty() ? "" : ("• Thư mục Drive: " + wr.driveFolderPath + "\n"))
                + (wr.note.isEmpty() ? "" : ("• Ghi chú KT: " + wr.note));

        LinearLayout wBox = new LinearLayout(this);
        wBox.setOrientation(LinearLayout.VERTICAL);
        wBox.setPadding(dp(18), dp(12), dp(18), dp(6));

        TextView tvW = new TextView(this);
        tvW.setText(details);
        tvW.setTextColor(COLOR_TEXT_DARK);
        tvW.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        wBox.addView(tvW);

        Button btnSnapSerial = createActionBtn(
                isEn ? "📸 Snap Serial Stamp / Warranty Record -> Google Drive"
                        : "📸 Chụp Tem Serial / Biên bản Bảo hành đẩy Google Drive",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpSn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpSn.topMargin = dp(10);
        btnSnapSerial.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent drv = new Intent(CsTechLookupActivity.this, DriveVoucherActivity.class);
                drv.putExtra(DriveVoucherActivity.EXTRA_INITIAL_MODE, DriveVoucherActivity.MODE_DRIVE_UPLOAD);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_CUSTOMER, wr.customerName);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_RELATED_CODE, wr.serialNumber);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_VOUCHER_TYPE, StaffModels.VOUCHER_SERIAL);
                drv.putExtra(DriveVoucherActivity.EXTRA_PREFILL_NOTE,
                        wr.equipmentName + " (" + wr.modelName + ") · HĐ " + wr.contractNo);
                startActivity(drv);
            }
        });
        wBox.addView(btnSnapSerial, lpSn);

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "🔖 Clinical Device Serial Warranty" : "🔖 Sổ Bảo hành Thiết bị theo Serial")
                .setView(wBox)
                .setPositiveButton(isEn ? "📋 Copy Zalo Warranty" : "📋 Chép phiếu BH gửi Zalo",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                copyToClipboard("AnNguyen_Serial_Warranty", wr.buildZaloWarrantySummary(isEn),
                                        isEn ? "Copied warranty info!" : "Đã chép thông tin bảo hành Serial gửi Zalo!");
                            }
                        })
                .setNeutralButton(isEn ? "📨 Request PC Swap" : "📨 Đề nghị Đổi PC BH",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                showCreateProposalDialog(
                                        StaffModels.REQ_TYPE_REPLACE_PC,
                                        "",
                                        wr.customerName,
                                        "",
                                        wr.customerPhone,
                                        StaffModels.TIER_PRO1,
                                        "",
                                        "",
                                        "Bảo hành theo Serial " + wr.serialNumber + " (HĐ " + wr.contractNo + "): "
                                );
                            }
                        })
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .show();
    }

    // =========================================================================
    // 5. Create New License Proposal / Escalation Dialog (with Smart Clipboard & Tax Check)
    // =========================================================================
    private void showCreateProposalDialog(
            String initReqType,
            String initDeviceCode,
            String initCustomer,
            String initTaxId,
            String initPhone,
            String initTier,
            String initOldDevice,
            String initBatchCode,
            String initNote) {

        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }

        final String[] selType = new String[]{
                (initReqType == null || initReqType.isEmpty()) ? StaffModels.REQ_TYPE_NEW : initReqType
        };
        final String[] selTier = new String[]{StaffModels.normalizeTier(initTier)};

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(8));

        Button btnSmartPaste = createActionBtn(
                isEn ? "📋 Smart Paste ANM-... / WinID / Mainboard from Clipboard"
                        : "📋 Dán nhanh Mã máy ANM-... / WinID / Mainboard từ Zalo",
                Color.parseColor("#E8F5F8"),
                COLOR_TEAL
        );
        box.addView(btnSmartPaste, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        // Request Type Selector Chips
        box.addView(createDialogFieldLabel(isEn ? "Request Type:" : "Loại phiếu đề nghị:"));
        LinearLayout typeRow = new LinearLayout(this);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button bTypeNew = createMiniToggleChip(isEn ? "New" : "Cấp mới", StaffModels.REQ_TYPE_NEW.equals(selType[0]));
        final Button bTypeUpg = createMiniToggleChip(isEn ? "Upgrade" : "Nâng gói", StaffModels.REQ_TYPE_UPGRADE.equals(selType[0]));
        final Button bTypeSwap = createMiniToggleChip(isEn ? "PC Swap" : "Đổi PC", StaffModels.REQ_TYPE_REPLACE_PC.equals(selType[0]));
        final Button bTypeBatch = createMiniToggleChip(isEn ? "Batch" : "Theo Lô", StaffModels.REQ_TYPE_BATCH_SEAT.equals(selType[0]));

        LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(0, dp(35), 1f);
        lp4.rightMargin = dp(4);
        LinearLayout.LayoutParams lp4Last = new LinearLayout.LayoutParams(0, dp(35), 1f);
        typeRow.addView(bTypeNew, lp4);
        typeRow.addView(bTypeUpg, lp4);
        typeRow.addView(bTypeSwap, lp4);
        typeRow.addView(bTypeBatch, lp4Last);
        box.addView(typeRow);

        // Package Tier Selector Chips
        box.addView(createDialogFieldLabel(isEn ? "Software Tier:" : "Gói phần mềm Bảng Thị Lực Số:"));
        LinearLayout tierRow = new LinearLayout(this);
        tierRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button bTierBasic = createMiniToggleChip("BASIC", StaffModels.TIER_BASIC.equals(selTier[0]));
        final Button bTierPro1 = createMiniToggleChip("PRO1", StaffModels.TIER_PRO1.equals(selTier[0]));
        final Button bTierPro2 = createMiniToggleChip("PRO2 (Full)", StaffModels.TIER_PRO2.equals(selTier[0]));

        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, dp(35), 1f);
        lp3.rightMargin = dp(5);
        LinearLayout.LayoutParams lp3Last = new LinearLayout.LayoutParams(0, dp(35), 1f);
        tierRow.addView(bTierBasic, lp3);
        tierRow.addView(bTierPro1, lp3);
        tierRow.addView(bTierPro2, lp3Last);
        box.addView(tierRow);

        // Tax ID + Inline Modulo-11 / Directory Lookup
        box.addView(createDialogFieldLabel(isEn
                ? "Customer Tax ID (10/13 digits) or Hospital DVQHNS (7 digits):"
                : "Mã số thuế (10/13 số) hoặc Mã ĐVQHNS Bệnh viện (7 số):"));
        LinearLayout taxRow = new LinearLayout(this);
        taxRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText etTax = createDialogInput("VD: 0319261380 / 1056421", InputType.TYPE_CLASS_TEXT, false);
        if (initTaxId != null && !initTaxId.isEmpty()) {
            etTax.setText(initTaxId);
        }
        taxRow.addView(etTax, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button btnCheckTax = createActionBtn(
                isEn ? "🔍 Lookup" : "🔍 Tra MST",
                Color.parseColor("#EEF4FF"),
                COLOR_NAVY
        );
        LinearLayout.LayoutParams lpTaxBtn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lpTaxBtn.leftMargin = dp(6);
        taxRow.addView(btnCheckTax, lpTaxBtn);
        box.addView(taxRow);

        final TextView tvTaxHint = new TextView(this);
        tvTaxHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tvTaxHint.setVisibility(View.GONE);
        tvTaxHint.setPadding(0, dp(3), 0, 0);
        box.addView(tvTaxHint);

        box.addView(createDialogFieldLabel(isEn ? "Clinic / Hospital / Company Name (*):" : "Tên Phòng khám / Bệnh viện / Công ty (*):"));
        final EditText etCustomer = createDialogInput(
                isEn ? "Customer or legal entity name" : "Nhập tên đơn vị nhận bản quyền",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        if (initCustomer != null && !initCustomer.isEmpty()) {
            etCustomer.setText(initCustomer);
        }
        box.addView(etCustomer);

        box.addView(createDialogFieldLabel(isEn ? "Device Code ANM-XXXX-XXXX-XXXX (*):" : "Mã thiết bị ANM-XXXX-XXXX-XXXX (*):"));
        final EditText etDevice = createDialogInput("ANM-XXXX-XXXX-XXXX", InputType.TYPE_CLASS_TEXT, false);
        etDevice.setTypeface(Typeface.MONOSPACE);
        if (initDeviceCode != null && !initDeviceCode.isEmpty()) {
            etDevice.setText(initDeviceCode);
        }
        box.addView(etDevice);

        box.addView(createDialogFieldLabel(isEn ? "Windows ID & Mainboard ID (optional if already in queue):"
                : "Windows ID & Mainboard ID (tùy chọn nếu máy đã gửi Relay):"));
        final EditText etWinId = createDialogInput("Windows ID (MachineGuid)", InputType.TYPE_CLASS_TEXT, false);
        etWinId.setTypeface(Typeface.MONOSPACE);
        box.addView(etWinId);

        final EditText etMbId = createDialogInput("Mainboard ID (UUID-...)", InputType.TYPE_CLASS_TEXT, false);
        etMbId.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams lpMb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMb.topMargin = dp(5);
        box.addView(etMbId, lpMb);

        // Conditional Old Device Code (for REPLACE_PC) & Batch Code (for BATCH_SEAT)
        final EditText etOldDev = createDialogInput(
                isEn ? "Old PC Device Code to revoke (ANM-...)" : "Mã máy PC cũ cần thu hồi (ANM-...)",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        etOldDev.setTypeface(Typeface.MONOSPACE);
        if (initOldDevice != null && !initOldDevice.isEmpty()) {
            etOldDev.setText(initOldDevice);
        }
        etOldDev.setVisibility(StaffModels.REQ_TYPE_REPLACE_PC.equals(selType[0]) ? View.VISIBLE : View.GONE);
        box.addView(etOldDev, lpMb);

        final EditText etBatch = createDialogInput(
                isEn ? "Batch Contract Code (e.g. HDL-AN-2026-005)" : "Mã Hợp đồng Lô (VD: HDL-AN-2026-005)",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        if (initBatchCode != null && !initBatchCode.isEmpty()) {
            etBatch.setText(initBatchCode);
        }
        etBatch.setVisibility(StaffModels.REQ_TYPE_BATCH_SEAT.equals(selType[0]) ? View.VISIBLE : View.GONE);
        box.addView(etBatch, lpMb);

        box.addView(createDialogFieldLabel(isEn ? "Customer Phone & Negotiated Price VND (optional):"
                : "SĐT Liên hệ & Giá Hợp đồng thỏa thuận VNĐ (nếu có):"));
        LinearLayout phonePriceRow = new LinearLayout(this);
        phonePriceRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText etPhone = createDialogInput(isEn ? "Phone" : "Số ĐT", InputType.TYPE_CLASS_PHONE, false);
        if (initPhone != null && !initPhone.isEmpty()) {
            etPhone.setText(initPhone);
        }
        final EditText etCustomVnd = createDialogInput(isEn ? "Contract VND" : "Giá HĐ (VNĐ)", InputType.TYPE_CLASS_NUMBER, false);
        LinearLayout.LayoutParams lpHalfL = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpHalfL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpHalfR = new LinearLayout.LayoutParams(0, dp(40), 1f);
        phonePriceRow.addView(etPhone, lpHalfL);
        phonePriceRow.addView(etCustomVnd, lpHalfR);
        box.addView(phonePriceRow);

        box.addView(createDialogFieldLabel(isEn ? "Internal Note / Reason for Manager Approval:"
                : "Ghi chú nội bộ / Đề xuất Trình Quản lý duyệt:"));
        final EditText etNote = createDialogInput(
                isEn ? "Details for Accounting / Director..." : "Ghi chú tình trạng thanh toán / bảo hành / đề xuất duyệt...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                true
        );
        if (initNote != null && !initNote.isEmpty()) {
            etNote.setText(initNote);
        }
        box.addView(etNote);

        // Wire Request Type chip clicks
        View.OnClickListener typeClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v == bTypeUpg) {
                    selType[0] = StaffModels.REQ_TYPE_UPGRADE;
                } else if (v == bTypeSwap) {
                    selType[0] = StaffModels.REQ_TYPE_REPLACE_PC;
                } else if (v == bTypeBatch) {
                    selType[0] = StaffModels.REQ_TYPE_BATCH_SEAT;
                } else {
                    selType[0] = StaffModels.REQ_TYPE_NEW;
                }
                styleMiniToggleChip(bTypeNew, StaffModels.REQ_TYPE_NEW.equals(selType[0]));
                styleMiniToggleChip(bTypeUpg, StaffModels.REQ_TYPE_UPGRADE.equals(selType[0]));
                styleMiniToggleChip(bTypeSwap, StaffModels.REQ_TYPE_REPLACE_PC.equals(selType[0]));
                styleMiniToggleChip(bTypeBatch, StaffModels.REQ_TYPE_BATCH_SEAT.equals(selType[0]));
                etOldDev.setVisibility(StaffModels.REQ_TYPE_REPLACE_PC.equals(selType[0]) ? View.VISIBLE : View.GONE);
                etBatch.setVisibility(StaffModels.REQ_TYPE_BATCH_SEAT.equals(selType[0]) ? View.VISIBLE : View.GONE);
            }
        };
        bTypeNew.setOnClickListener(typeClick);
        bTypeUpg.setOnClickListener(typeClick);
        bTypeSwap.setOnClickListener(typeClick);
        bTypeBatch.setOnClickListener(typeClick);

        // Wire Tier chip clicks
        View.OnClickListener tierClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v == bTierBasic) {
                    selTier[0] = StaffModels.TIER_BASIC;
                } else if (v == bTierPro2) {
                    selTier[0] = StaffModels.TIER_PRO2;
                } else {
                    selTier[0] = StaffModels.TIER_PRO1;
                }
                styleMiniToggleChip(bTierBasic, StaffModels.TIER_BASIC.equals(selTier[0]));
                styleMiniToggleChip(bTierPro1, StaffModels.TIER_PRO1.equals(selTier[0]));
                styleMiniToggleChip(bTierPro2, StaffModels.TIER_PRO2.equals(selTier[0]));
            }
        };
        bTierBasic.setOnClickListener(tierClick);
        bTierPro1.setOnClickListener(tierClick);
        bTierPro2.setOnClickListener(tierClick);

        // Wire Smart Clipboard Parser
        btnSmartPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clip = readClipboardText();
                if (clip.isEmpty()) {
                    Toast.makeText(CsTechLookupActivity.this,
                            isEn ? "Clipboard is empty." : "Chưa có nội dung tin nhắn trong bộ nhớ tạm.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                int matchedFields = 0;
                String dev = StaffModels.normalizeDeviceCode(clip);
                if (StaffModels.isValidAnNguyenDeviceCode(dev)) {
                    etDevice.setText(dev);
                    matchedFields++;
                }
                Matcher mWin = WIN_ID_EXTRACT_PATTERN.matcher(clip);
                if (mWin.find()) {
                    etWinId.setText(mWin.group(1).trim().toUpperCase(Locale.US));
                    matchedFields++;
                }
                Matcher mMb = MB_ID_EXTRACT_PATTERN.matcher(clip);
                if (mMb.find()) {
                    etMbId.setText(mMb.group(1).trim().toUpperCase(Locale.US));
                    matchedFields++;
                }
                String upperClip = clip.toUpperCase(Locale.US);
                if (upperClip.contains("PRO2")) {
                    bTierPro2.performClick();
                } else if (upperClip.contains("PRO1")) {
                    bTierPro1.performClick();
                } else if (upperClip.contains("BASIC")) {
                    bTierBasic.performClick();
                }
                Toast.makeText(CsTechLookupActivity.this,
                        matchedFields > 0
                                ? (isEn ? "Extracted " + matchedFields + " hardware ID field(s)!"
                                : "Đã tự tách " + matchedFields + " mã phần cứng từ tin nhắn!")
                                : (isEn ? "No ANM-.../WinID pattern found in clipboard."
                                : "Không tìm thấy định dạng ANM-... hoặc Windows ID trong Clipboard."),
                        Toast.LENGTH_SHORT).show();
            }
        });

        // Wire Inline Tax Lookup
        btnCheckTax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String rawTax = etTax.getText().toString().trim();
                tvTaxHint.setVisibility(View.VISIBLE);
                tvTaxHint.setTextColor(COLOR_TEXT_MUTED);
                tvTaxHint.setText(isEn ? "Checking Modulo-11 & directory..." : "Đang kiểm tra cấu trúc MST & tra danh bạ...");
                ioExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        final StaffModels.TaxLookupResult taxRes =
                                RelayApiClient.lookupCustomerTaxId(CsTechLookupActivity.this, sess, rawTax, isEn);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing()) {
                                    return;
                                }
                                if (!taxRes.normalizedTaxId.isEmpty()) {
                                    etTax.setText(taxRes.normalizedTaxId);
                                }
                                tvTaxHint.setTextColor(taxRes.validFormat ? COLOR_SUCCESS : COLOR_DANGER);
                                tvTaxHint.setText((taxRes.validFormat ? "✓ " : "✗ ") + taxRes.message);
                                if (!taxRes.companyNameUpper.isEmpty()) {
                                    etCustomer.setText(taxRes.companyNameUpper);
                                }
                            }
                        });
                    }
                });
            }
        });

        sv.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "➕ New License / Technical Ticket" : "➕ Lập Phiếu Đề nghị Cấp phép / Đổi PC")
                .setView(sv)
                .setPositiveButton(isEn ? "📨 Save & Escalate" : "📨 Lưu & Trình QL", null)
                .setNeutralButton(isEn ? "💾 Save to Queue" : "💾 Lưu Hàng đợi", null)
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button btnSaveEscalate = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                Button btnSaveQueue = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                btnSaveEscalate.setTextColor(COLOR_PURPLE);
                btnSaveQueue.setTextColor(COLOR_TEAL);

                View.OnClickListener submitHandler = new View.OnClickListener() {
                    @Override
                    public void onClick(final View clickedBtn) {
                        final boolean doEscalate = (clickedBtn == btnSaveEscalate);
                        final String cust = etCustomer.getText().toString().trim();
                        final String dev = etDevice.getText().toString().trim();
                        final String win = etWinId.getText().toString().trim();
                        final String mb = etMbId.getText().toString().trim();
                        final String tax = etTax.getText().toString().trim();
                        final String phone = etPhone.getText().toString().trim();
                        final String oldDev = etOldDev.getText().toString().trim();
                        final String batch = etBatch.getText().toString().trim();
                        final long customVnd = parseOptionalLongVnd(etCustomVnd.getText().toString());
                        final String note = etNote.getText().toString().trim();

                        if (!tax.isEmpty()) {
                            StaffModels.TaxFormatCheck tf = StaffModels.validateVietnamTaxOrDvqhns(tax, isEn);
                            if (!tf.valid) {
                                Toast.makeText(CsTechLookupActivity.this, tf.message, Toast.LENGTH_LONG).show();
                                return;
                            }
                        }

                        if (progressTop != null) {
                            progressTop.setVisibility(View.VISIBLE);
                        }

                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final StaffModels.TicketActionResult res =
                                        RelayApiClient.submitOrEscalateLicenseRequest(
                                                CsTechLookupActivity.this,
                                                sess,
                                                "",
                                                dev,
                                                win,
                                                mb,
                                                cust,
                                                tax,
                                                "",
                                                phone,
                                                selTier[0],
                                                "PERPETUAL",
                                                selType[0],
                                                oldDev,
                                                batch,
                                                customVnd,
                                                doEscalate,
                                                note,
                                                isEn
                                        );
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing()) {
                                            return;
                                        }
                                        if (progressTop != null) {
                                            progressTop.setVisibility(View.GONE);
                                        }
                                        if (res.sessionRevoked) {
                                            dialog.dismiss();
                                            SecureSessionStore.clearSessionAndPin(CsTechLookupActivity.this);
                                            redirectToAuth(false, res.message);
                                            return;
                                        }
                                        if (!res.ok) {
                                            Toast.makeText(CsTechLookupActivity.this, res.message, Toast.LENGTH_LONG).show();
                                            return;
                                        }
                                        dialog.dismiss();
                                        activeTab = doEscalate ? TAB_ESCALATED : TAB_ALL_QUEUE;
                                        showInlineBanner(res.message, false);
                                        loadWorkspaceAsync(true);
                                    }
                                });
                            }
                        });
                    }
                };
                btnSaveEscalate.setOnClickListener(submitHandler);
                btnSaveQueue.setOnClickListener(submitHandler);
            }
        });

        dialog.show();
    }

    // =========================================================================
    // 6. Small UI & Parsing Utilities
    // =========================================================================
    private long parseOptionalLongVnd(String raw) {
        if (raw == null) {
            return -1L;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return -1L;
        }
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private Button createMiniToggleChip(String text, boolean selected) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setPadding(dp(4), dp(2), dp(4), dp(2));
        styleMiniToggleChip(b, selected);
        return b;
    }

    private void styleMiniToggleChip(Button b, boolean selected) {
        if (selected) {
            b.setTextColor(Color.WHITE);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(roundedBox(COLOR_NAVY, 8, COLOR_GOLD, 2));
        } else {
            b.setTextColor(COLOR_TEXT_DARK);
            b.setTypeface(Typeface.DEFAULT);
            b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 8, Color.parseColor("#C6D5DC"), 1));
        }
    }

    private Button createActionBtn(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setBackground(roundedBox(bgColor, 9, Color.parseColor("#A5D6E0"), 1));
        return b;
    }

    private TextView createDialogFieldLabel(String text) {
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
            et.setMaxLines(4);
            et.setGravity(Gravity.TOP | Gravity.START);
        }
        et.setTextColor(COLOR_TEXT_DARK);
        et.setHintTextColor(Color.parseColor("#90A4AE"));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 8, Color.parseColor("#C5D5DC"), 1));
        return et;
    }

    private String readClipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null) {
            return "";
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip.getItemCount() <= 0 || clip.getItemAt(0) == null) {
            return "";
        }
        CharSequence cs = clip.getItemAt(0).coerceToText(this);
        return cs == null ? "" : cs.toString().trim();
    }

    private void copyToClipboard(String label, String content, String toastMsg) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, content));
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        }
    }
}
