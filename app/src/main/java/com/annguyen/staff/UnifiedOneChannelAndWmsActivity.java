package com.annguyen.staff;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trung tam 1 Kenh Upload Tap trung (>10MB cat manh <=4MB), Lien ket XML -> BCTC & Dau thau e-GP,
 * va Quan ly Luu kho Hang hoa WMS tren Dien thoai (Phan 6.1 / Giai doan 6 - v2.0.0 WebScript v9.6):
 * - TAB_ONE_CHANNEL_UPLOAD : Nap Sao ke Excel/CSV da ngan hang (MB, ACB, Techcombank, VCB, BIDV...),
 *   Hoa don/To khai .xml, Hop dong/BBNT .pdf/.docx va Anh chup Camera vao pheu 1 Kenh duy nhat.
 *   Chi phan manh khi tep > 10 MB (toi da 4 MB / manh) + Hang doi Ngoai tuyen tu day khi co song.
 * - TAB_XML_BCTC_EGP & TAB_WMS_WAREHOUSE : Phoi hop truc tiep voi XmlBctcAndWmsPanelsV96 (Phan 6.2).
 * - TAB_CACHED_30D_VAULT   : Quan sat & bao tri kho du lieu tam (Mail 15 ngay & Tai nguyen 1 thang).
 */
public final class UnifiedOneChannelAndWmsActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_v96_hub_tab";
    public static final String EXTRA_INITIAL_QUERY = "extra_v96_hub_query";

    public static final int TAB_ONE_CHANNEL_UPLOAD = 0;
    public static final int TAB_XML_BCTC_EGP = 1;
    public static final int TAB_WMS_WAREHOUSE = 2;
    public static final int TAB_CACHED_30D_VAULT = 3;

    private static final int REQ_PICK_ANY_DOCUMENT = 6101;
    private static final int REQ_CAPTURE_CAMERA_DOC = 6102;
    private static final long EXTERNAL_PICKER_GRACE_MS = 180L * 1000L;

    static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    static final int COLOR_TEAL = Color.parseColor("#007C92");
    static final int COLOR_GOLD = Color.parseColor("#E6B828");
    static final int COLOR_BG = Color.parseColor("#F2F6F8");
    static final int COLOR_CARD = Color.WHITE;
    static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    static final int COLOR_DANGER = Color.parseColor("#B42318");
    static final int COLOR_WARN = Color.parseColor("#B54708");
    static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    private final ExecutorService hubExecutor = Executors.newSingleThreadExecutor();

    private int activeTab = TAB_ONE_CHANNEL_UPLOAD;
    private String currentFilterQuery = "";
    private volatile boolean busyIo = false;
    private volatile boolean awaitingExternalIntent = false;
    private volatile long externalLaunchElapsedMs = 0L;

    private File pendingCameraFile = null;
    private byte[] stagedFileBytes = null;
    private String stagedFileName = "";
    private String stagedMimeType = "";
    private String stagedSha256Short = "";

    private TextView tvHeaderSub;
    private Button btnEntitySwitch;
    private ProgressBar progressTop;
    private TextView tvBanner;
    private final Button[] tabButtons = new Button[4];
    private LinearLayout searchWrap;
    private EditText etSearchFilter;
    private LinearLayout contentContainer;

    private ProgressBar uploadProgressBar = null;
    private TextView tvUploadProgressStage = null;
    private CheckBox chkBankStatementMode = null;
    private EditText etUploadNote = null;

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
            int initTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_ONE_CHANNEL_UPLOAD);
            if (initTab >= TAB_ONE_CHANNEL_UPLOAD && initTab <= TAB_CACHED_30D_VAULT) {
                activeTab = initTab;
            }
            String initQ = intent.getStringExtra(EXTRA_INITIAL_QUERY);
            if (initQ != null) {
                currentFilterQuery = initQ.trim();
            }
        }

        buildPersistentScaffold();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (awaitingExternalIntent
                && (SystemClock.elapsedRealtime() - externalLaunchElapsedMs) < EXTERNAL_PICKER_GRACE_MS) {
            SecureSessionStore.markUnlockedNow(this);
        } else if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(false, null);
            return;
        }

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }

        // 1. Nap ngay tu DB tam 30 ngay tren dien thoai
        RelayApiClient.hydrateRamFromLocalVault30d(this, sess);
        refreshHeaderAndRenderTab(sess);

        // 2. Dong bo vi sai ngam phia sau ma khong chan giao dien
        if (!busyIo) {
            triggerBackgroundDeltaSync(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!awaitingExternalIntent) {
            SecureSessionStore.markAppBackgroundedNow(this);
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
    protected void onDestroy() {
        hubExecutor.shutdownNow();
        super.onDestroy();
    }

    void redirectToAuth(boolean clearAll, String msg) {
        if (clearAll) {
            SecureSessionStore.clearSessionAndPin(this);
        }
        Intent i = new Intent(this, AuthActivity.class);
        if (msg != null && !msg.isEmpty()) {
            i.putExtra("auth_notice", msg);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    ExecutorService getHubExecutor() {
        return hubExecutor;
    }

    String getCurrentFilterQuery() {
        return currentFilterQuery;
    }

    LinearLayout getContentContainer() {
        return contentContainer;
    }

    // =========================================================================
    // 1. Persistent Top Scaffold & 4-Tab Bar
    // =========================================================================

    private void buildPersistentScaffold() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(14), dp(12), dp(14), dp(11));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnBack = new Button(this);
        btnBack.setAllCaps(false);
        btnBack.setText(isEn ? "← Back" : "← Về bàn chính");
        btnBack.setTextColor(Color.WHITE);
        btnBack.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnBack.setTypeface(Typeface.DEFAULT_BOLD);
        btnBack.setPadding(dp(10), dp(2), dp(10), dp(2));
        btnBack.setBackground(roundedBox(Color.parseColor("#186182"), 8, Color.parseColor("#3B84A5"), 1));
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topRow.addView(btnBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn ? "  📥 1-Channel Hub · XML & WMS" : "  📥 1 Kênh Upload · XML & Kho WMS");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnEntitySwitch = new Button(this);
        btnEntitySwitch.setAllCaps(false);
        btnEntitySwitch.setTextColor(COLOR_NAVY);
        btnEntitySwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnEntitySwitch.setTypeface(Typeface.DEFAULT_BOLD);
        btnEntitySwitch.setPadding(dp(9), dp(2), dp(9), dp(2));
        btnEntitySwitch.setBackground(roundedBox(COLOR_GOLD, 8, COLOR_GOLD, 0));
        btnEntitySwitch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SecureSessionStore.StaffSession cur = SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                if (cur == null) return;
                String nextEnt = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(cur.activeEntity)
                        ? LegalInfo.ENTITY_CODE_NAM_THANH : LegalInfo.ENTITY_CODE_AN_NGUYEN;
                if (!cur.canAccessEntity(nextEnt)) {
                    Toast.makeText(UnifiedOneChannelAndWmsActivity.this,
                            isEn ? "Account restricted to single entity." : "Tài khoản chỉ được phân quyền trên 1 pháp nhân.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                SecureSessionStore.StaffSession updated =
                        SecureSessionStore.updateActiveEntity(UnifiedOneChannelAndWmsActivity.this, nextEnt);
                if (updated != null) {
                    refreshHeaderAndRenderTab(updated);
                    triggerBackgroundDeltaSync(false);
                }
            }
        });
        topRow.addView(btnEntitySwitch, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        header.addView(topRow);

        tvHeaderSub = new TextView(this);
        tvHeaderSub.setTextColor(Color.parseColor("#CBE4EE"));
        tvHeaderSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvHeaderSub.setPadding(0, dp(6), 0, 0);
        header.addView(tvHeaderSub);
        root.addView(header);

        progressTop = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressTop.setIndeterminate(true);
        progressTop.setVisibility(View.GONE);
        root.addView(progressTop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        tvBanner = new TextView(this);
        tvBanner.setVisibility(View.GONE);
        tvBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvBanner.setPadding(dp(14), dp(7), dp(14), dp(7));
        root.addView(tvBanner);

        LinearLayout barCard = new LinearLayout(this);
        barCard.setOrientation(LinearLayout.VERTICAL);
        barCard.setBackgroundColor(Color.WHITE);
        barCard.setPadding(dp(10), dp(8), dp(10), dp(8));

        HorizontalScrollView hsvTabs = new HorizontalScrollView(this);
        hsvTabs.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);

        String[] labels = isEn
                ? new String[]{"📥 1-Channel Upload", "📊 XML · BCTC & e-GP", "🏭 Warehouse WMS", "🗂️ 30-Day Cache"}
                : new String[]{"📥 1 Kênh Upload", "📊 XML · BCTC & e-GP", "🏭 Kho Hàng WMS", "🗂️ Kho Tạm 30 Ngày"};

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(labels[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            b.setPadding(dp(11), dp(4), dp(11), dp(4));
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = idx;
                    updateTabVisuals();
                    SecureSessionStore.StaffSession s = SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                    if (s != null) refreshHeaderAndRenderTab(s);
                }
            });
            LinearLayout.LayoutParams lpT = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            lpT.rightMargin = dp(6);
            tabButtons[i] = b;
            tabRow.addView(b, lpT);
        }
        hsvTabs.addView(tabRow);
        barCard.addView(hsvTabs);

        searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.VERTICAL);
        searchWrap.setPadding(0, dp(7), 0, 0);
        etSearchFilter = new EditText(this);
        etSearchFilter.setSingleLine(true);
        etSearchFilter.setHint(isEn
                ? "🔍 Instant filter (SKU, equipment name, serial, partner, XML file)..."
                : "🔍 Lọc nhanh (Mã hàng SKU, tên máy, Serial, đối tác, tên file XML)...");
        etSearchFilter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        etSearchFilter.setTextColor(COLOR_TEXT_DARK);
        etSearchFilter.setPadding(dp(11), dp(7), dp(11), dp(7));
        etSearchFilter.setBackground(roundedBox(Color.parseColor("#F5F8FA"), 9, Color.parseColor("#CBD8E0"), 1));
        if (!currentFilterQuery.isEmpty()) {
            etSearchFilter.setText(currentFilterQuery);
        }
        etSearchFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentFilterQuery = s != null ? s.toString().trim() : "";
                SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                if (sess != null && (activeTab == TAB_XML_BCTC_EGP || activeTab == TAB_WMS_WAREHOUSE)) {
                    renderActiveTabBody(sess);
                }
            }
        });
        searchWrap.addView(etSearchFilter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
        barCard.addView(searchWrap);
        root.addView(barCard);

        ScrollView sv = new ScrollView(this);
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setPadding(dp(12), dp(10), dp(12), dp(28));
        sv.addView(contentContainer);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        updateTabVisuals();
    }

    private void updateTabVisuals() {
        for (int i = 0; i < tabButtons.length; i++) {
            Button b = tabButtons[i];
            if (b == null) continue;
            boolean sel = (i == activeTab);
            b.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setTextColor(sel ? Color.WHITE : COLOR_NAVY);
            b.setBackground(roundedBox(
                    sel ? COLOR_NAVY : Color.parseColor("#EEF4F7"),
                    8,
                    sel ? COLOR_GOLD : Color.parseColor("#CFDCE2"),
                    1
            ));
        }
    }

    void refreshHeaderAndRenderTab(SecureSessionStore.StaffSession sess) {
        boolean isEn = StaffConfig.isEnglish(this);
        btnEntitySwitch.setText(LegalInfo.getEntityShortName(sess.activeEntity) + " ⇄");
        int outboxCnt = StaffLocalVaultDbV96.getInstance(this).getPendingOutboxCount(sess.account);
        tvHeaderSub.setText(LegalInfo.getEntityDisplayName(sess.activeEntity)
                + " (MST: " + LegalInfo.getEntityTaxId(sess.activeEntity) + ")"
                + (outboxCnt > 0
                ? (isEn ? (" · Outbox: " + outboxCnt) : (" · Hàng đợi: " + outboxCnt))
                : ""));
        searchWrap.setVisibility((activeTab == TAB_XML_BCTC_EGP || activeTab == TAB_WMS_WAREHOUSE)
                ? View.VISIBLE : View.GONE);
        renderActiveTabBody(sess);
    }

    void showBanner(String msg, boolean isErr) {
        if (tvBanner == null || msg == null || msg.trim().isEmpty()) return;
        tvBanner.setVisibility(View.VISIBLE);
        tvBanner.setBackgroundColor(isErr ? Color.parseColor("#FEE4E2") : Color.parseColor("#ECFDF3"));
        tvBanner.setTextColor(isErr ? COLOR_DANGER : COLOR_SUCCESS);
        tvBanner.setText(StaffConfig.scrubEndpointAndOtaSecrets(msg, StaffConfig.isEnglish(this)));
    }

    void triggerBackgroundDeltaSync(final boolean showFeedback) {
        if (busyIo) return;
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) return;
        final boolean isEn = StaffConfig.isEnglish(this);

        busyIo = true;
        progressTop.setVisibility(View.VISIBLE);

        hubExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V96SyncAndUploadEngine.DeltaSyncResult res =
                        V96SyncAndUploadEngine.syncSmartDeltaBundleV96(
                                UnifiedOneChannelAndWmsActivity.this, sess, sess.activeEntity, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyIo = false;
                        if (isFinishing()) return;
                        progressTop.setVisibility(View.GONE);
                        if (res.sessionRevoked) {
                            redirectToAuth(true, res.message);
                            return;
                        }
                        SecureSessionStore.StaffSession latest =
                                SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                        if (latest != null) refreshHeaderAndRenderTab(latest);
                        if (showFeedback) showBanner(res.message, !res.ok);
                    }
                });
            }
        });
    }

    private void renderActiveTabBody(SecureSessionStore.StaffSession sess) {
        contentContainer.removeAllViews();
        boolean isEn = StaffConfig.isEnglish(this);
        if (activeTab == TAB_ONE_CHANNEL_UPLOAD) {
            renderOneChannelUploadTab(sess, isEn);
        } else if (activeTab == TAB_XML_BCTC_EGP) {
            XmlBctcAndWmsPanelsV96.renderXmlBctcEgpTab(this, sess, isEn);
        } else if (activeTab == TAB_WMS_WAREHOUSE) {
            XmlBctcAndWmsPanelsV96.renderWmsWarehouseTab(this, sess, isEn);
        } else {
            renderCached30dVaultTab(sess, isEn);
        }
    }

    // =========================================================================
    // 2. TAB 0: 1 Kenh Upload Tap Trung (<= 10 MB 1 luot | > 10 MB cat manh <= 4 MB)
    // =========================================================================

    private void renderOneChannelUploadTab(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCard();
        card.addView(createTitle(isEn
                ? "📥 Unified 1-Channel Smart Upload (WebScript v9.6)"
                : "📥 Cổng 1 Kênh Upload Tập trung (Chuẩn WebScript v9.6)"));

        TextView tvDesc = new TextView(this);
        tvDesc.setTextColor(COLOR_TEXT_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvDesc.setPadding(0, dp(4), 0, dp(10));
        tvDesc.setText(isEn
                ? "• Drop any Bank Statement Excel/CSV (MB, ACB, Techcombank, VCB...), E-Invoice/Tax/BCTC .xml, Contract/BBNT .pdf/.docx or Camera photo.\n"
                  + "• Transport rule: Single pass for files <= 10 MB; auto-sliced into <= 4 MB chunks only when > 10 MB."
                : "• Nạp mọi tệp Sao kê Ngân hàng Excel/CSV (MB, ACB, Techcombank, VCB...), Hóa đơn/BCTC .xml, Hợp đồng/BBNT .pdf/.docx hoặc Ảnh chụp chứng từ.\n"
                  + "• Quy tắc vận chuyển: Tệp <= 10 MB đẩy nguyên 1 lượt; chỉ tự cắt mảnh <= 4 MB/mảnh khi tệp > 10 MB.");
        card.addView(tvDesc);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnPickFile = createPrimaryButton(
                isEn ? "📂 Select File (Excel/XML/PDF...)" : "📂 Chọn Tệp (Sao kê/XML/PDF...)",
                COLOR_TEAL);
        btnPickFile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openMultiFormatFilePicker(isEn);
            }
        });

        Button btnCamera = createPrimaryButton(
                isEn ? "📷 Capture Photo" : "📷 Chụp Chứng từ",
                COLOR_NAVY);
        btnCamera.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchCameraCapture(isEn);
            }
        });

        LinearLayout.LayoutParams lpP1 = new LinearLayout.LayoutParams(0, dp(42), 1.25f);
        lpP1.rightMargin = dp(6);
        LinearLayout.LayoutParams lpP2 = new LinearLayout.LayoutParams(0, dp(42), 0.95f);
        pickRow.addView(btnPickFile, lpP1);
        pickRow.addView(btnCamera, lpP2);
        card.addView(pickRow);

        LinearLayout stageBox = new LinearLayout(this);
        stageBox.setOrientation(LinearLayout.VERTICAL);
        stageBox.setBackground(roundedBox(Color.parseColor("#F5FAFC"), 10, Color.parseColor("#B8DCE6"), 1));
        stageBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lpSt = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSt.topMargin = dp(10);
        stageBox.setLayoutParams(lpSt);

        TextView tvStageInfo = new TextView(this);
        tvStageInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        if (stagedFileBytes != null && stagedFileBytes.length > 0) {
            boolean willChunk = stagedFileBytes.length > StaffConfig.UPLOAD_CHUNK_THRESHOLD_BYTES;
            int chunks = willChunk
                    ? (int) ((stagedFileBytes.length + StaffConfig.UPLOAD_MAX_CHUNK_BYTES - 1L)
                    / StaffConfig.UPLOAD_MAX_CHUNK_BYTES) : 1;
            String sizeLabel = formatBytes(stagedFileBytes.length);
            String modeLabel = willChunk
                    ? (isEn ? ("🧩 > 10 MB: Will slice into " + chunks + " chunks (<= 4 MB each)")
                    : ("🧩 Tệp > 10 MB: Tự động cắt " + chunks + " mảnh (<= 4 MB/mảnh)"))
                    : (isEn ? "⚡ <= 10 MB: Single-pass direct upload (0 slicing)"
                    : "⚡ Tệp <= 10 MB: Đẩy nguyên tệp 1 lượt (không phân mảnh)");
            tvStageInfo.setTextColor(COLOR_NAVY);
            tvStageInfo.setTypeface(Typeface.DEFAULT_BOLD);
            tvStageInfo.setText("📄 " + stagedFileName + " (" + sizeLabel + ")\n"
                    + "SHA-256: " + stagedSha256Short + "...\n" + modeLabel);
        } else {
            tvStageInfo.setTextColor(COLOR_TEXT_MUTED);
            tvStageInfo.setText(isEn
                    ? "No file selected yet. Choose an Excel bank statement, XML, PDF, Word or capture a photo above."
                    : "Chưa chọn tệp. Hãy bấm Chọn Tệp (Excel sao kê, XML, PDF, Word, ZIP) hoặc Chụp Chứng từ ở trên.");
        }
        stageBox.addView(tvStageInfo);
        card.addView(stageBox);

        chkBankStatementMode = new CheckBox(this);
        chkBankStatementMode.setTextColor(COLOR_TEXT_DARK);
        chkBankStatementMode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        chkBankStatementMode.setText(isEn
                ? "🏦 Parse as Multi-Bank Statement Excel/CSV (MB · ACB · Techcombank · VCB...)"
                : "🏦 Đọc ghi sổ Sao kê Ngân hàng Excel/CSV (MB · ACB · Techcombank · VCB...)");
        String lowFn = stagedFileName.toLowerCase(Locale.US);
        boolean autoBankGuess = lowFn.matches(".*\\.(xlsx|xls|csv)$")
                && (lowFn.contains("saoke") || lowFn.contains("sao_ke") || lowFn.contains("statement")
                || lowFn.contains("mb") || lowFn.contains("acb") || lowFn.contains("tcb") || lowFn.contains("bank"));
        chkBankStatementMode.setChecked(autoBankGuess);
        LinearLayout.LayoutParams lpChk = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpChk.topMargin = dp(8);
        card.addView(chkBankStatementMode, lpChk);

        etUploadNote = new EditText(this);
        etUploadNote.setSingleLine(true);
        etUploadNote.setHint(isEn ? "Optional note / customer / contract ref..."
                : "Ghi chú thêm / tên khách hàng / mã hợp đồng (tùy chọn)...");
        etUploadNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        etUploadNote.setTextColor(COLOR_TEXT_DARK);
        etUploadNote.setPadding(dp(11), dp(8), dp(11), dp(8));
        etUploadNote.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, Color.parseColor("#CBD8E0"), 1));
        LinearLayout.LayoutParams lpNote = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpNote.topMargin = dp(8);
        card.addView(etUploadNote, lpNote);

        uploadProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        uploadProgressBar.setMax(100);
        uploadProgressBar.setProgress(0);
        uploadProgressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.topMargin = dp(10);
        card.addView(uploadProgressBar, lpProg);

        tvUploadProgressStage = new TextView(this);
        tvUploadProgressStage.setTextColor(COLOR_TEAL);
        tvUploadProgressStage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvUploadProgressStage.setVisibility(View.GONE);
        card.addView(tvUploadProgressStage);

        final Button btnSubmitUpload = createPrimaryButton(
                isEn ? "🚀 UPLOAD TO 1-CHANNEL AI HUB" : "🚀 ĐẨY LÊN 1 KÊNH UPLOAD (AI TỰ PHÂN LOẠI)",
                COLOR_SUCCESS);
        btnSubmitUpload.setEnabled(stagedFileBytes != null && stagedFileBytes.length > 0 && !busyIo);
        LinearLayout.LayoutParams lpSub = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(45));
        lpSub.topMargin = dp(10);
        btnSubmitUpload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeStagedOneChannelUpload(sess, btnSubmitUpload, isEn);
            }
        });
        card.addView(btnSubmitUpload, lpSub);
        contentContainer.addView(card);

        int pendingOutbox = StaffLocalVaultDbV96.getInstance(this).getPendingOutboxCount(sess.account);
        if (pendingOutbox > 0) {
            LinearLayout obCard = createCard();
            obCard.addView(createTitle(isEn
                    ? ("📦 Encrypted Offline Outbox (" + pendingOutbox + " queued)")
                    : ("📦 Hàng đợi Ngoại tuyến Mã hóa (" + pendingOutbox + " mục chờ gửi)")));
            Button btnFlush = createPrimaryButton(
                    isEn ? "🔄 Flush Queued Items Now" : "🔄 Đẩy toàn bộ Hàng đợi lên ngay",
                    COLOR_WARN);
            LinearLayout.LayoutParams lpFl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lpFl.topMargin = dp(8);
            btnFlush.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    triggerBackgroundDeltaSync(true);
                }
            });
            obCard.addView(btnFlush, lpFl);
            contentContainer.addView(obCard);
        }
    }

    private void executeStagedOneChannelUpload(
            final SecureSessionStore.StaffSession sess,
            final Button btnSubmit,
            final boolean isEn) {
        if (busyIo || stagedFileBytes == null || stagedFileBytes.length == 0) return;
        final byte[] payloadBytes = stagedFileBytes;
        final String fName = stagedFileName;
        final String fMime = stagedMimeType;
        final boolean preferBank = chkBankStatementMode != null && chkBankStatementMode.isChecked();
        final String noteVal = etUploadNote != null ? etUploadNote.getText().toString().trim() : "";

        busyIo = true;
        btnSubmit.setEnabled(false);
        if (uploadProgressBar != null) {
            uploadProgressBar.setProgress(5);
            uploadProgressBar.setVisibility(View.VISIBLE);
        }
        if (tvUploadProgressStage != null) {
            tvUploadProgressStage.setVisibility(View.VISIBLE);
            tvUploadProgressStage.setText(isEn ? "5% — Preparing secure transport..." : "5% — Đang khởi tạo luồng tải bảo mật...");
        }

        hubExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V96SyncAndUploadEngine.OneChannelUploadResult res =
                        V96SyncAndUploadEngine.uploadOneChannelSmartBytes(
                                UnifiedOneChannelAndWmsActivity.this,
                                sess,
                                fName,
                                fMime,
                                payloadBytes,
                                preferBank,
                                noteVal,
                                preferBank ? "MOBILE_BANK_STATEMENT_1CH" : "MOBILE_UNIFIED_1CH",
                                isEn,
                                new V96SyncAndUploadEngine.UploadProgressListener() {
                                    @Override
                                    public void onProgress(int chunkIndex, int totalChunks, final int percent, final String stageText) {
                                        runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (isFinishing()) return;
                                                if (uploadProgressBar != null) uploadProgressBar.setProgress(percent);
                                                if (tvUploadProgressStage != null) {
                                                    tvUploadProgressStage.setText(percent + "% — " + stageText);
                                                }
                                            }
                                        });
                                    }
                                }
                        );
                if (res.ok && !res.queuedOffline) {
                    V96SyncAndUploadEngine.syncSmartDeltaBundleV96(
                            UnifiedOneChannelAndWmsActivity.this, sess, sess.activeEntity, isEn);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyIo = false;
                        if (isFinishing()) return;
                        if (res.sessionRevoked) {
                            redirectToAuth(true, res.message);
                            return;
                        }
                        if (res.ok) {
                            stagedFileBytes = null;
                            stagedFileName = "";
                            stagedMimeType = "";
                            stagedSha256Short = "";
                        }
                        showBanner(res.message, !res.ok);
                        refreshHeaderAndRenderTab(sess);
                    }
                });
            }
        });
    }

    // =========================================================================
    // 3. TAB 3: Quan Tri Kho Du Lieu Tam (Mail 15 Ngay & Tai Nguyen 30 Ngay)
    // =========================================================================

    private void renderCached30dVaultTab(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(this);
        int activeSnaps30d = vault.getActiveSnapshotCount(sess.account);
        int cachedMails15d = vault.getTotalCachedMailBodiesCount15d(this, sess.account);
        int outboxCnt = vault.getPendingOutboxCount(sess.account);
        int mailWindowDays = StaffConfig.getConfiguredMailPrefetchDays(this);
        ResourceBlobCacheV96.CacheStats blobStats =
                ResourceBlobCacheV96.getAccountCacheStats30d(this, sess.account);

        LinearLayout card = createCard();
        card.addView(createTitle(isEn
                ? "🗂️ Local Encrypted Workstation Database (AES-256-GCM)"
                : "🗂️ Cơ sở Dữ liệu Tạm Mã hóa Trên Điện thoại (AES-256-GCM)"));

        TextView tvInfo = new TextView(this);
        tvInfo.setTextColor(COLOR_TEXT_DARK);
        tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        tvInfo.setPadding(0, dp(8), 0, dp(10));
        tvInfo.setText(isEn
                ? ("• Instant Login Hydration: ENABLED (GZIP + AndroidKeyStore AES-256-GCM)\n"
                  + "• Company Mail Preload (" + mailWindowDays + " days): " + cachedMails15d + " emails ready offline\n"
                  + "• 1-Month (30-Day) ERP Module Snapshots: " + activeSnaps30d + " active scopes\n"
                  + "• 1-Month (30-Day) Cached Files/Attachments: " + blobStats.activeFileCount
                  + " files (" + formatBytes(blobStats.totalEncryptedBytes) + ")\n"
                  + "• Queued Offline Outbox Actions: " + outboxCnt)
                : ("• Nạp bàn làm việc nhanh khi Đăng nhập: ĐANG BẬT (Nén GZIP + Mã hóa phần cứng AES-256-GCM)\n"
                  + "• Kho Mail Công ty tải sẵn (" + mailWindowDays + " ngày): " + cachedMails15d + " thư đọc nhanh không chờ tải\n"
                  + "• Phân khu Dữ liệu Nghiệp vụ lưu tạm 1 tháng (30 ngày): " + activeSnaps30d + " phân khu\n"
                  + "• Tệp Tài nguyên & Đính kèm lưu tạm 1 tháng (30 ngày): " + blobStats.activeFileCount
                  + " tệp (" + formatBytes(blobStats.totalEncryptedBytes) + ")\n"
                  + "• Hàng đợi thao tác ngoại tuyến chờ đẩy: " + outboxCnt + " mục"));
        card.addView(tvInfo);

        Button btnSyncNow = createPrimaryButton(
                isEn ? "⚡ Run Smart Delta Sync & Renew 30-Day Cache"
                        : "⚡ Đồng bộ Vi sai & Làm tươi Kho tạm 30 Ngày",
                COLOR_TEAL);
        btnSyncNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerBackgroundDeltaSync(true);
            }
        });
        card.addView(btnSyncNow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(43)));

        Button btnPurgeExpired = createPrimaryButton(
                isEn ? "🧹 Sweep Expired Items (>15d Mail / >30d Resources)"
                        : "🧹 Dọn mục quá hạn (Mail > 15 ngày & Tài nguyên > 1 tháng)",
                COLOR_NAVY);
        LinearLayout.LayoutParams lpSw = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
        lpSw.topMargin = dp(8);
        btnPurgeExpired.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffLocalVaultDbV96.VaultCleanupSummary sum =
                        StaffLocalVaultDbV96.getInstance(UnifiedOneChannelAndWmsActivity.this)
                                .purgeExpiredMail15dAndResources30d(UnifiedOneChannelAndWmsActivity.this);
                String msg = isEn
                        ? ("✓ Swept expired cache: " + sum.purgedMailCount + " old mails, "
                          + sum.purgedBlobCount + " expired files.")
                        : ("✓ Đã dọn mục hết hạn: " + sum.purgedMailCount + " thư cũ, "
                          + sum.purgedBlobCount + " tệp quá 30 ngày.");
                showBanner(msg, false);
                renderActiveTabBody(sess);
            }
        });
        card.addView(btnPurgeExpired, lpSw);
        contentContainer.addView(card);
    }

    // =========================================================================
    // 4. File Picker & System Camera Staging
    // =========================================================================

    private void openMultiFormatFilePicker(boolean isEn) {
        if (busyIo) return;
        try {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("*/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            awaitingExternalIntent = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            startActivityForResult(
                    Intent.createChooser(pick, isEn ? "Select File for 1-Channel Hub" : "Chọn tệp nạp vào 1 Kênh Upload"),
                    REQ_PICK_ANY_DOCUMENT
            );
        } catch (ActivityNotFoundException ex) {
            awaitingExternalIntent = false;
            showBanner(isEn ? "No file picker available on device." : "Thiết bị không có trình quản lý tệp.", true);
        }
    }

    private void launchCameraCapture(boolean isEn) {
        if (busyIo) return;
        if (!AppPermissionsHelper.hasCameraPermission(this)) {
            awaitingExternalIntent = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            AppPermissionsHelper.ensureCameraPermissionOrRequest(this);
            return;
        }
        try {
            ApkFileProvider.cleanTempCameraPhotos(this, null);
            pendingCameraFile = ApkFileProvider.createTempCameraPhotoFile(this);
            Intent cam = ApkFileProvider.buildSystemCameraCaptureIntent(this, pendingCameraFile);
            awaitingExternalIntent = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            startActivityForResult(cam, REQ_CAPTURE_CAMERA_DOC);
        } catch (IOException | ActivityNotFoundException | SecurityException ex) {
            awaitingExternalIntent = false;
            showBanner(isEn ? "Unable to launch Camera." : "Không mở được ứng dụng Máy ảnh.", true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        awaitingExternalIntent = false;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == AppPermissionsHelper.REQ_CAMERA_FOR_VOUCHER && granted) {
            launchCameraCapture(StaffConfig.isEnglish(this));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        awaitingExternalIntent = false;
        if (resultCode != RESULT_OK) return;

        final boolean isEn = StaffConfig.isEnglish(this);
        if (requestCode == REQ_PICK_ANY_DOCUMENT && data != null && data.getData() != null) {
            stagePickedUriAsync(data.getData(), isEn);
        } else if (requestCode == REQ_CAPTURE_CAMERA_DOC) {
            Bitmap fallbackBmp = null;
            if ((pendingCameraFile == null || !pendingCameraFile.isFile() || pendingCameraFile.length() < 128L)
                    && data != null && data.getExtras() != null) {
                Object raw = data.getExtras().get("data");
                if (raw instanceof Bitmap) fallbackBmp = (Bitmap) raw;
            }
            stageCapturedPhotoAsync(pendingCameraFile, fallbackBmp, isEn);
        }
    }

    private void stagePickedUriAsync(final Uri uri, final boolean isEn) {
        busyIo = true;
        progressTop.setVisibility(View.VISIBLE);
        hubExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final String name = V96SyncAndUploadEngine.queryDisplayNameFromUri(
                            UnifiedOneChannelAndWmsActivity.this, uri);
                    String mime = getContentResolver().getType(uri);
                    if (mime == null || mime.trim().isEmpty()) {
                        mime = ApkFileProvider.guessMimeTypeFromFileName(name);
                    }
                    final String finalMime = mime;
                    final byte[] raw = V96SyncAndUploadEngine.readBytesFromContentUri(
                            UnifiedOneChannelAndWmsActivity.this, uri, 64L * 1024L * 1024L);
                    final String sha = StaffConfig.sha256HexUpper(raw);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyIo = false;
                            if (isFinishing()) return;
                            progressTop.setVisibility(View.GONE);
                            stagedFileBytes = raw;
                            stagedFileName = name;
                            stagedMimeType = finalMime;
                            stagedSha256Short = sha.length() >= 16 ? sha.substring(0, 16) : sha;
                            SecureSessionStore.StaffSession s =
                                    SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                            if (s != null) renderActiveTabBody(s);
                        }
                    });
                } catch (final IOException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyIo = false;
                            if (isFinishing()) return;
                            progressTop.setVisibility(View.GONE);
                            showBanner(ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void stageCapturedPhotoAsync(final File photoFile, final Bitmap fallbackBmp, final boolean isEn) {
        busyIo = true;
        progressTop.setVisibility(View.VISIBLE);
        hubExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final byte[] raw;
                    if (photoFile != null && photoFile.isFile() && photoFile.length() >= 128L) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        try (FileInputStream fis = new FileInputStream(photoFile)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
                        }
                        raw = bos.toByteArray();
                    } else if (fallbackBmp != null) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        fallbackBmp.compress(Bitmap.CompressFormat.JPEG, 90, bos);
                        raw = bos.toByteArray();
                    } else {
                        throw new IOException(isEn ? "Empty camera image." : "Không nhận được dữ liệu ảnh từ Máy ảnh.");
                    }
                    final String fName = photoFile != null ? photoFile.getName() : ("ANM_DOC_" + System.currentTimeMillis() + ".jpg");
                    final String sha = StaffConfig.sha256HexUpper(raw);
                    ApkFileProvider.cleanTempCameraPhotos(UnifiedOneChannelAndWmsActivity.this, null);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyIo = false;
                            if (isFinishing()) return;
                            progressTop.setVisibility(View.GONE);
                            stagedFileBytes = raw;
                            stagedFileName = fName;
                            stagedMimeType = "image/jpeg";
                            stagedSha256Short = sha.length() >= 16 ? sha.substring(0, 16) : sha;
                            SecureSessionStore.StaffSession s =
                                    SecureSessionStore.loadSession(UnifiedOneChannelAndWmsActivity.this);
                            if (s != null) renderActiveTabBody(s);
                        }
                    });
                } catch (final IOException ex) {
                    ApkFileProvider.cleanTempCameraPhotos(UnifiedOneChannelAndWmsActivity.this, null);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyIo = false;
                            if (isFinishing()) return;
                            progressTop.setVisibility(View.GONE);
                            showBanner(ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    // =========================================================================
    // Package-Shared UI Helpers for XmlBctcAndWmsPanelsV96 (Part 6.2)
    // =========================================================================

    static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return Math.max(1L, Math.round(bytes / 1024.0)) + " KB";
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(14), dp(12), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    TextView createTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    Button createPrimaryButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setBackground(roundedBox(bgColor, 9, bgColor, 0));
        return b;
    }

    Button createSmallBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setBackground(roundedBox(bg, 8, Color.parseColor("#BFD4DE"), 1));
        return b;
    }

    View buildInfoCard(String title, String subtitle) {
        LinearLayout card = createCard();
        card.addView(createTitle(title));
        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(COLOR_TEXT_MUTED);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setPadding(0, dp(5), 0, 0);
        card.addView(sub);
        return card;
    }

    int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    GradientDrawable roundedBox(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(strokeDp), strokeColor);
        }
        return gd;
    }
}
