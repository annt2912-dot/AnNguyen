package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trung tam Tiep Nhan Ho So Da Dinh Dang (Smart File Intake) & Tro ly Gemini PDF AI Grounded
 * tren dien thoai Android (v1.5.0_Official Build 9 - Banking-Safe RASP Clean).
 * - KHONG xin quyen CAMERA hay READ/WRITE_EXTERNAL_STORAGE trong AndroidManifest.xml:
 *     + Chon 1 hoac nhieu tep (.pdf, .xml, .docx, .xlsx, .xls, .csv, .jpg, .png) qua SAF ACTION_OPEN_DOCUMENT.
 *     + Nhan truc tiep tep chia se tu Zalo / Gmail qua Intent.ACTION_SEND / ACTION_SEND_MULTIPLE.
 *     + Chup chung tu qua Intent.ACTION_IMAGE_CAPTURE + tu thu nho & nen JPEG tren RAM.
 * - Ket noi toan trinh voi SI_4A_SmartIntakeCoreSync.gs & SI_4B_GeminiPdfGroundedEngine.gs:
 *     1) Bam SHA-256 cuc bo & kiem tra chong trung lo tren may chu.
 *     2) Goi Gemini AI Grounded doc PDF/Anh/Tai lieu doi chieu Danh ba song (Customer_Directory, Contract_Dossiers).
 *     3) Luu vao cay thu muc Google Drive 3 tang + Lien thong tu dong 10 bang nghiep vu.
 *     4) Nhan ban doi ung 1 cham (HD_BAN <-> HD_MUA) cho giao dich noi bo An Nguyen <-> Nam Thanh.
 *     5) Tra cuu Smart_Intake_Registry & Dieu chuyen 1 cham tep trong 00_HopThu_ChoPhanLoai.
 */
public class SmartIntakeAiActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final int TAB_UPLOAD_AI = 0;
    public static final int TAB_REGISTRY  = 1;
    public static final int TAB_HOLDING   = 2;

    private static final int REQ_PICK_DOCUMENTS = 8901;
    private static final int REQ_CAPTURE_PHOTO  = 8902;
    private static final long MAX_SINGLE_FILE_BYTES = 15L * 1024L * 1024L;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_AMBER      = Color.parseColor("#B45309");
    private static final int COLOR_PURPLE     = Color.parseColor("#5B21B6");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private final List<SmartIntakeV86Models.StagedIntakeItem> stagedQueue =
            new ArrayList<SmartIntakeV86Models.StagedIntakeItem>();
    private final List<SmartIntakeV86Models.RegistryRecordItem> registryRecords =
            new ArrayList<SmartIntakeV86Models.RegistryRecordItem>();
    private final List<SmartIntakeV86Models.RegistryRecordItem> holdingRecords =
            new ArrayList<SmartIntakeV86Models.RegistryRecordItem>();

    private String activeCompanyId = StaffConfig.ENTITY_AN_NGUYEN;
    private int currentTab = TAB_UPLOAD_AI;
    private boolean busyInFlight = false;
    private File pendingCameraTempFile = null;

    private SmartIntakeV86Models.GeminiStatusSummary geminiStatus =
            new SmartIntakeV86Models.GeminiStatusSummary(true, false, "gemini-3.8-flash", "AUTO");
    private int statTotalActive = 0;
    private int statSyncedCount = 0;
    private int statHoldingCount = 0;
    private int statAnmCount = 0;
    private int statNtiCount = 0;
    private String registrySearchQuery = "";

    private TextView tvGeminiBadge;
    private Button btnEntityAnm;
    private Button btnEntityNti;
    private Button btnTabUpload;
    private Button btnTabRegistry;
    private Button btnTabHolding;
    private ProgressBar progressBar;
    private TextView tvStatusBanner;
    private LinearLayout contentHost;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null) {
            activeCompanyId = sess.activeEntity;
            if ("VIEWER".equals(sess.portalRole)) {
                currentTab = TAB_REGISTRY;
            }
        }
        if (getIntent() != null && getIntent().hasExtra(EXTRA_INITIAL_TAB)) {
            currentTab = getIntent().getIntExtra(EXTRA_INITIAL_TAB, currentTab);
        }

        buildScaffoldLayout();
        probeGeminiStatusAndRegistrySilent();
        handleIncomingShareIntentIfPresent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            Intent auth = new Intent(this, AuthActivity.class);
            auth.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, true);
            startActivity(auth);
            finish();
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
        cleanupPendingCameraFile();
        super.onDestroy();
    }

    private void buildScaffoldLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean isViewer = sess != null && "VIEWER".equals(sess.portalRole);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(28));

        // 1. Header Card
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "📥 Smart File Intake & Gemini PDF AI"
                : "📥 Hộp Tiếp Nhận Hồ Sơ & Gemini PDF AI");
        hdr.addView(tvTitle);

        tvGeminiBadge = new TextView(this);
        tvGeminiBadge.setTextColor(Color.parseColor("#A7F3D0"));
        tvGeminiBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvGeminiBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvGeminiBadge.setPadding(0, dp(4), 0, dp(8));
        tvGeminiBadge.setText(isEn
                ? "🤖 Checking Gemini AI Grounded Engine..."
                : "🤖 Đang kiểm tra động cơ Gemini AI & Danh bạ sống...");
        hdr.addView(tvGeminiBadge);

        // Entity Switcher Row
        LinearLayout entRow = new LinearLayout(this);
        entRow.setOrientation(LinearLayout.HORIZONTAL);

        btnEntityAnm = createSmallPillButton("🏥 AN NGUYÊN", true);
        LinearLayout.LayoutParams lpE1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpE1.rightMargin = dp(6);
        btnEntityAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchDefaultEntity(StaffConfig.ENTITY_AN_NGUYEN);
            }
        });
        entRow.addView(btnEntityAnm, lpE1);

        btnEntityNti = createSmallPillButton("🌐 NAM THANH", false);
        LinearLayout.LayoutParams lpE2 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        btnEntityNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchDefaultEntity(StaffConfig.ENTITY_NAM_THANH);
            }
        });
        entRow.addView(btnEntityNti, lpE2);
        hdr.addView(entRow);

        root.addView(hdr);

        // 2. 3-Tab Navigation Bar
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabUpload = createTabButton(isEn ? "📥 Intake AI" : "📥 Nạp & AI");
        btnTabRegistry = createTabButton(isEn ? "🗂️ Registry" : "🗂️ Sổ Đã Nạp");
        btnTabHolding = createTabButton(isEn ? "🟡 Holding" : "🟡 Chờ PL");

        if (!isViewer) {
            LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lpT1.rightMargin = dp(5);
            btnTabUpload.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(TAB_UPLOAD_AI);
                }
            });
            tabBar.addView(btnTabUpload, lpT1);
        }

        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpT2.rightMargin = dp(5);
        btnTabRegistry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_REGISTRY);
                loadRegistryFromServer(false);
            }
        });
        tabBar.addView(btnTabRegistry, lpT2);

        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        btnTabHolding.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_HOLDING);
                loadRegistryFromServer(false);
            }
        });
        tabBar.addView(btnTabHolding, lpT3);
        root.addView(tabBar);

        // Progress + Status Banner
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.topMargin = dp(8);
        root.addView(progressBar, lpProg);

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        tvStatusBanner.setPadding(dp(11), dp(8), dp(11), dp(8));
        tvStatusBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpBan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBan.topMargin = dp(8);
        root.addView(tvStatusBanner, lpBan);

        // Dynamic Content Host
        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpHost = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHost.topMargin = dp(10);
        root.addView(contentHost, lpHost);

        // Back Button
        Button btnBack = createActionBtn(
                isEn ? "← Back to Staff Workspace" : "← Quay lại Bàn Làm Việc Chính",
                Color.WHITE, COLOR_TEXT_MUTED);
        LinearLayout.LayoutParams lpBack = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpBack.topMargin = dp(14);
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(btnBack, lpBack);

        scroll.addView(root);
        setContentView(scroll);

        refreshHeaderAndTabButtons();
        renderActiveTabContent();
    }

    private void switchDefaultEntity(String nextEntity) {
        activeCompanyId = StaffConfig.normalizeEntityCode(nextEntity);
        SecureSessionStore.updateActiveEntity(this, activeCompanyId);
        refreshHeaderAndTabButtons();
        renderActiveTabContent();
    }

    private void switchTab(int nextTab) {
        currentTab = nextTab;
        refreshHeaderAndTabButtons();
        renderActiveTabContent();
    }

    private void refreshHeaderAndTabButtons() {
        boolean isAnm = StaffConfig.ENTITY_AN_NGUYEN.equals(activeCompanyId);
        styleEntityPill(btnEntityAnm, isAnm);
        styleEntityPill(btnEntityNti, !isAnm);

        styleTabBtn(btnTabUpload, currentTab == TAB_UPLOAD_AI);
        styleTabBtn(btnTabRegistry, currentTab == TAB_REGISTRY);
        styleTabBtn(btnTabHolding, currentTab == TAB_HOLDING);

        boolean isEn = StaffConfig.isEnglish(this);
        btnTabUpload.setText((isEn ? "📥 Intake (" : "📥 Nạp (") + stagedQueue.size() + ")");
        btnTabRegistry.setText((isEn ? "🗂️ Saved (" : "🗂️ Đã lưu (") + statTotalActive + ")");
        btnTabHolding.setText((isEn ? "🟡 Hold (" : "🟡 Chờ PL (") + statHoldingCount + ")");
    }

    private void renderActiveTabContent() {
        contentHost.removeAllViews();
        if (currentTab == TAB_UPLOAD_AI) {
            renderUploadAndAiTab();
        } else if (currentTab == TAB_REGISTRY) {
            renderRegistryTab(false);
        } else {
            renderRegistryTab(true);
        }
    }

    // =========================================================================
    // TAB 1: NAP TEP DA DINH DANG, QUET SHA-256 & PHAN TICH GEMINI AI GROUNDED
    // =========================================================================
    private void renderUploadAndAiTab() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean isTechOnly = sess != null && sess.isFieldTechnicianOnly();

        LinearLayout pickCard = createCard();
        TextView tvIntro = new TextView(this);
        tvIntro.setTextColor(COLOR_TEXT_DARK);
        tvIntro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        tvIntro.setText(isTechOnly
                ? "🔧 Chế độ Kỹ thuật viên: Chọn hoặc chụp Ảnh Biên bản Bàn giao (BBNT) & Tem Serial đẩy thẳng về Kho Drive Công ty."
                : (isEn
                ? "Pick multiple files (.pdf, .xml, .docx, .xlsx, .xls, photos) or share directly from Zalo/Gmail. Gemini AI matches live Customer_Directory & Contract_Dossiers."
                : "Chọn cùng lúc nhiều tệp (.pdf, .xml, .docx, .xlsx, .xls, ảnh chụp) hoặc bấm Chia sẻ trực tiếp từ Zalo/Gmail. Gemini AI tự đọc đối chiếu Danh bạ sống & chống trùng SHA-256."));
        pickCard.addView(tvIntro);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRow.topMargin = dp(10);
        btnRow.setLayoutParams(lpRow);

        Button btnPickFiles = createActionBtn(
                isEn ? "📂 Pick Files (PDF/XML/Office)" : "📂 Chọn Tệp (PDF·XML·Word·Excel)",
                COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, dp(46), 0.58f);
        lpB1.rightMargin = dp(7);
        btnPickFiles.setEnabled(!busyInFlight);
        btnPickFiles.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSystemMultiDocumentPicker();
            }
        });
        btnRow.addView(btnPickFiles, lpB1);

        Button btnCamera = createActionBtn(
                isEn ? "📸 Snap Photo" : "📸 Chụp Ảnh",
                COLOR_TEAL, Color.WHITE);
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(0, dp(46), 0.42f);
        btnCamera.setEnabled(!busyInFlight);
        btnCamera.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openBankingSafeCameraCapture();
            }
        });
        btnRow.addView(btnCamera, lpB2);
        pickCard.addView(btnRow);
        contentHost.addView(pickCard);

        if (stagedQueue.isEmpty()) {
            LinearLayout emptyBox = createCard();
            TextView tvEmpty = new TextView(this);
            tvEmpty.setTextColor(COLOR_TEXT_MUTED);
            tvEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvEmpty.setGravity(Gravity.CENTER);
            tvEmpty.setPadding(dp(8), dp(14), dp(8), dp(14));
            tvEmpty.setText(isEn
                    ? "Queue is empty. Tap 'Pick Files' above or share a PDF/XML/Excel file from Zalo to start."
                    : "Hàng đợi đang trống.\nBấm [📂 Chọn Tệp] hoặc [📸 Chụp Ảnh] phía trên để bóc tách tự động bằng Gemini AI.");
            emptyBox.addView(tvEmpty);
            contentHost.addView(emptyBox);
            return;
        }

        // Batch Action Strip
        int selectedCount = 0;
        for (SmartIntakeV86Models.StagedIntakeItem it : stagedQueue) {
            if (it.selectedForSync && !it.savedSuccess) {
                selectedCount++;
            }
        }

        LinearLayout batchCard = createCard();
        LinearLayout batchTop = new LinearLayout(this);
        batchTop.setOrientation(LinearLayout.HORIZONTAL);

        Button btnRunAiAll = createActionBtn(
                isEn ? "🤖 Analyze All with Gemini AI" : "🤖 Đọc Toàn Bộ Bằng Gemini AI",
                COLOR_PURPLE, Color.WHITE);
        btnRunAiAll.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lpAi = new LinearLayout.LayoutParams(0, dp(44), 0.65f);
        lpAi.rightMargin = dp(6);
        btnRunAiAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runGeminiAnalysisBatch();
            }
        });
        batchTop.addView(btnRunAiAll, lpAi);

        Button btnClear = createActionBtn(isEn ? "🗑 Clear" : "🗑 Xóa lô",
                Color.parseColor("#FEF2F2"), COLOR_RED);
        btnClear.setEnabled(!busyInFlight);
        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stagedQueue.clear();
                refreshHeaderAndTabButtons();
                renderActiveTabContent();
            }
        });
        batchTop.addView(btnClear, new LinearLayout.LayoutParams(0, dp(44), 0.35f));
        batchCard.addView(batchTop);

        Button btnCommitAll = createActionBtn(
                (isEn ? "🚀 Save to Drive & Sync ERP (" : "🚀 Lưu Kho Drive & Liên Thông 10 Bảng (")
                        + selectedCount + ")",
                COLOR_GREEN, Color.WHITE);
        btnCommitAll.setEnabled(!busyInFlight && selectedCount > 0);
        LinearLayout.LayoutParams lpCommit = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpCommit.topMargin = dp(8);
        btnCommitAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeCommitSelectedQueue();
            }
        });
        batchCard.addView(btnCommitAll, lpCommit);
        contentHost.addView(batchCard);

        // Render Each Staged Item Card
        for (int idx = 0; idx < stagedQueue.size(); idx++) {
            final SmartIntakeV86Models.StagedIntakeItem item = stagedQueue.get(idx);
            contentHost.addView(buildStagedItemCard(item, idx + 1, isEn, isTechOnly));
        }
    }

    private View buildStagedItemCard(
            final SmartIntakeV86Models.StagedIntakeItem item,
            int index1,
            final boolean isEn,
            final boolean isTechOnly) {
        int borderCol = item.savedSuccess ? COLOR_GREEN
                : (item.duplicateOnServer ? COLOR_AMBER : Color.parseColor("#CBD5E1"));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 13, borderCol, item.savedSuccess || item.duplicateOnServer ? 2 : 1));
        card.setPadding(dp(13), dp(12), dp(13), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(9);
        card.setLayoutParams(lp);

        // Row 1: Checkbox + File Name + Confidence Badge
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        CheckBox chk = new CheckBox(this);
        chk.setChecked(item.selectedForSync && !item.savedSuccess);
        chk.setEnabled(!busyInFlight && !item.savedSuccess);
        chk.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                item.selectedForSync = isChecked;
                renderActiveTabContent();
            }
        });
        topRow.addView(chk);

        TextView tvFn = new TextView(this);
        tvFn.setTextColor(COLOR_NAVY);
        tvFn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        tvFn.setTypeface(Typeface.DEFAULT_BOLD);
        tvFn.setText("#" + index1 + " " + item.formatBadge + " · " + item.fileName);
        topRow.addView(tvFn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(topRow);

        // Row 2: Size + SHA-256 + AI Tag
        TextView tvMeta = new TextView(this);
        tvMeta.setTextColor(COLOR_TEXT_MUTED);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        String shaShort = item.sha256Hex.length() >= 12 ? item.sha256Hex.substring(0, 12) : item.sha256Hex;
        String aiTag = item.aiAnalyzed
                ? (" · 🤖 " + (item.aiModelUsed.isEmpty() ? item.aiEngineUsed : item.aiModelUsed) + " (" + item.confidencePct + "%)")
                : (" · Tin cậy sơ bộ: " + item.confidencePct + "%");
        tvMeta.setText(SmartIntakeV86Models.formatSizeKb(item.rawBytes != null ? item.rawBytes.length : 0)
                + " · SHA256:" + shaShort + aiTag);
        card.addView(tvMeta);

        // Duplicate warning banner
        if (item.duplicateOnServer) {
            TextView tvDup = new TextView(this);
            tvDup.setTextColor(COLOR_AMBER);
            tvDup.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            tvDup.setTypeface(Typeface.DEFAULT_BOLD);
            tvDup.setPadding(0, dp(5), 0, 0);
            tvDup.setText("⚠️ Trùng SHA-256 với tệp đã lưu tại: " + item.duplicateExistingPath
                    + " (Tích chọn ô trên nếu vẫn muốn lưu bản mới).");
            card.addView(tvDup);
        }

        // Extracted Routing & Business Metadata Box
        TextView tvSummary = new TextView(this);
        tvSummary.setTextColor(COLOR_TEXT_DARK);
        tvSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        tvSummary.setLineSpacing(0f, 1.22f);
        tvSummary.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, Color.parseColor("#E2E8F0"), 1));
        tvSummary.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lpSum = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSum.topMargin = dp(7);

        String compTag = StaffConfig.ENTITY_NAM_THANH.equals(item.companyId)
                ? "🌐 NAM THANH (0318438162)" : "🏥 AN NGUYÊN (0317818605)";
        StringBuilder sb = new StringBuilder();
        sb.append("• Pháp nhân & Năm: ").append(compTag).append(" · Năm ").append(item.fiscalYear);
        sb.append("\n• Tuyến đích: ").append(SmartIntakeV86Models.getRouteLabel(item.routeCode, isEn));
        if (!item.partnerName.isEmpty() || !item.partnerTax.isEmpty()) {
            sb.append("\n• Đối tác: ").append(item.partnerName.isEmpty() ? "—" : item.partnerName);
            if (!item.partnerTax.isEmpty()) {
                sb.append(" [MST: ").append(item.partnerTax).append("]");
            }
            if (!item.matchedCustomerId.isEmpty()) {
                sb.append(" ✓Khớp Danh bạ");
            }
        }
        if (!item.docNumber.isEmpty() || !item.signDate.isEmpty()) {
            sb.append("\n• Số hiệu: ").append(item.docNumber.isEmpty() ? "—" : item.docNumber);
            if (!item.signDate.isEmpty()) {
                sb.append(" · Ngày: ").append(item.signDate);
            }
        }
        if (!item.parentContractNo.isEmpty()) {
            sb.append("\n• Căn cứ HĐ gốc: ").append(item.parentContractNo);
        }
        if (item.amountVnd > 0L) {
            sb.append("\n• Giá trị: ").append(SmartIntakeV86Models.formatVnd(item.amountVnd))
                    .append(" (").append(item.vatMode).append(")");
        }
        if (!item.serialNumbersCsv.isEmpty()) {
            sb.append("\n• Serial (S/N): ").append(item.serialNumbersCsv);
        }
        if (item.isInternalBetweenTwoCompanies) {
            sb.append("\n• ⇄ Giao dịch nội bộ 2 công ty (Hỗ trợ tạo bản đối ứng 1 chạm)");
        }
        if (!item.aiReasoningVi.isEmpty()) {
            sb.append("\n• Lý giải AI: ").append(item.aiReasoningVi);
        }
        tvSummary.setText(sb.toString());
        card.addView(tvSummary, lpSum);

        // Saved Result Banner or Error Banner
        if (item.savedSuccess) {
            TextView tvOk = new TextView(this);
            tvOk.setTextColor(COLOR_GREEN);
            tvOk.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvOk.setTypeface(Typeface.DEFAULT_BOLD);
            tvOk.setPadding(0, dp(6), 0, 0);
            tvOk.setText("✅ Đã lưu [" + item.savedIntakeId + "] ➔ " + item.savedDrivePath
                    + (item.savedSyncedTablesSummary.isEmpty() ? "" : ("\n📊 Liên thông: " + item.savedSyncedTablesSummary)));
            card.addView(tvOk);
        } else if (!item.errorMessage.isEmpty()) {
            TextView tvErr = new TextView(this);
            tvErr.setTextColor(COLOR_RED);
            tvErr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvErr.setPadding(0, dp(6), 0, 0);
            tvErr.setText("❌ " + item.errorMessage);
            card.addView(tvErr);
        }

        // Bottom Action Buttons for Item
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpAct = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpAct.topMargin = dp(8);
        actRow.setLayoutParams(lpAct);

        if (!item.savedSuccess) {
            if (!isTechOnly) {
                Button btnAiOne = createActionBtn("🤖 Đọc AI", Color.parseColor("#F5F3FF"), COLOR_PURPLE);
                btnAiOne.setEnabled(!busyInFlight);
                LinearLayout.LayoutParams lpA1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
                lpA1.rightMargin = dp(6);
                btnAiOne.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        runGeminiSingleItem(item);
                    }
                });
                actRow.addView(btnAiOne, lpA1);
            }

            Button btnEdit = createActionBtn(isEn ? "✏️ Edit Route" : "✏️ Xem / Sửa Đích",
                    Color.parseColor("#EFF6FF"), COLOR_NAVY);
            btnEdit.setEnabled(!busyInFlight);
            LinearLayout.LayoutParams lpA2 = new LinearLayout.LayoutParams(0, dp(38), 1.2f);
            btnEdit.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showEditStagedItemDialog(item, isTechOnly);
                }
            });
            actRow.addView(btnEdit, lpA2);
        } else {
            if (!item.savedDriveUrl.isEmpty()) {
                Button btnOpenDrive = createActionBtn("📁 Mở File Drive", Color.parseColor("#F0FDFA"), COLOR_TEAL);
                LinearLayout.LayoutParams lpD = new LinearLayout.LayoutParams(0, dp(38), 1f);
                lpD.rightMargin = dp(6);
                btnOpenDrive.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openExternalHttpsUrl(item.savedDriveUrl);
                    }
                });
                actRow.addView(btnOpenDrive, lpD);
            }
            if (item.isInternalBetweenTwoCompanies && !item.mirroredToCounterpart && !isTechOnly) {
                Button btnMirror = createActionBtn("⇄ Lưu Bản Đối Ứng", Color.parseColor("#FFFBEB"), COLOR_AMBER);
                btnMirror.setEnabled(!busyInFlight);
                LinearLayout.LayoutParams lpM = new LinearLayout.LayoutParams(0, dp(38), 1.2f);
                btnMirror.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        triggerMirrorInternalRecord(item.savedIntakeId, item);
                    }
                });
                actRow.addView(btnMirror, lpM);
            }
        }

        card.addView(actRow);
        return card;
    }

    // =========================================================================
    // TAB 2 & TAB 3: SO SMART_INTAKE_REGISTRY & HOP CHO PHAN LOAI (00_HOPTHU)
    // =========================================================================
    private void renderRegistryTab(final boolean holdingOnly) {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean canReroute = sess != null && !"VIEWER".equals(sess.portalRole) && !sess.isFieldTechnicianOnly();

        // KPI Summary Card
        LinearLayout kpiCard = createCard();
        TextView tvKpi = new TextView(this);
        tvKpi.setTextColor(COLOR_NAVY);
        tvKpi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvKpi.setTypeface(Typeface.DEFAULT_BOLD);
        tvKpi.setText("📊 Tổng sổ: " + statTotalActive + " tệp · Đã liên thông bảng: " + statSyncedCount
                + "\n🏥 An Nguyên: " + statAnmCount + " · 🌐 Nam Thanh: " + statNtiCount
                + " · 🟡 Chờ phân loại: " + statHoldingCount);
        kpiCard.addView(tvKpi);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpSr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSr.topMargin = dp(9);
        searchRow.setLayoutParams(lpSr);

        final EditText etSearch = createDialogInput(
                isEn ? "Search file, partner, MST, contract..." : "Tìm tên tệp, đối tác, MST, số HĐ, Serial...");
        etSearch.setText(registrySearchQuery);
        LinearLayout.LayoutParams lpInp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpInp.rightMargin = dp(6);
        searchRow.addView(etSearch, lpInp);

        Button btnReload = createActionBtn("🔄 Tải lại", COLOR_TEAL, Color.WHITE);
        btnReload.setEnabled(!busyInFlight);
        btnReload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                registrySearchQuery = etSearch.getText().toString().trim();
                loadRegistryFromServer(true);
            }
        });
        searchRow.addView(btnReload, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        kpiCard.addView(searchRow);
        contentHost.addView(kpiCard);

        List<SmartIntakeV86Models.RegistryRecordItem> sourceList = holdingOnly ? holdingRecords : registryRecords;
        String qFold = SmartIntakeV86Models.foldVi(registrySearchQuery);

        int shown = 0;
        for (final SmartIntakeV86Models.RegistryRecordItem rec : sourceList) {
            if (!qFold.isEmpty()) {
                String hay = SmartIntakeV86Models.foldVi(
                        rec.fileName + " " + rec.partnerName + " " + rec.partnerTax
                                + " " + rec.docNumber + " " + rec.serialNumbers + " " + rec.intakeId);
                if (!hay.contains(qFold)) {
                    continue;
                }
            }
            shown++;
            LinearLayout itemCard = createCard();
            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(rec.isHolding ? COLOR_AMBER : COLOR_NAVY);
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvHdr.setText((rec.isHolding ? "🟡 " : "🟢 ") + rec.fileName);
            itemCard.addView(tvHdr);

            TextView tvBody = new TextView(this);
            tvBody.setTextColor(COLOR_TEXT_DARK);
            tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvBody.setPadding(0, dp(4), 0, dp(6));
            StringBuilder sb = new StringBuilder();
            sb.append("• Mã: ").append(rec.intakeId).append(" · ").append(rec.createdAt);
            sb.append("\n• Kho Drive: ").append(rec.drivePathDisplay);
            if (!rec.partnerName.isEmpty() || !rec.partnerTax.isEmpty()) {
                sb.append("\n• Đối tác: ").append(rec.partnerName);
                if (!rec.partnerTax.isEmpty()) {
                    sb.append(" (").append(rec.partnerTax).append(")");
                }
            }
            if (!rec.docNumber.isEmpty() || rec.amountVnd > 0L) {
                sb.append("\n• Số hiệu: ").append(rec.docNumber.isEmpty() ? "—" : rec.docNumber);
                if (rec.amountVnd > 0L) {
                    sb.append(" · ").append(SmartIntakeV86Models.formatVnd(rec.amountVnd));
                }
            }
            if (!rec.syncedTablesDisplay.isEmpty()) {
                sb.append("\n• Bảng đã ghi: ").append(rec.syncedTablesDisplay);
            }
            tvBody.setText(sb.toString());
            itemCard.addView(tvBody);

            LinearLayout rowBtns = new LinearLayout(this);
            rowBtns.setOrientation(LinearLayout.HORIZONTAL);

            if (!rec.driveFileUrl.isEmpty()) {
                Button btnOpen = createActionBtn("📁 Mở Drive", Color.parseColor("#F0FDFA"), COLOR_TEAL);
                LinearLayout.LayoutParams lpO = new LinearLayout.LayoutParams(0, dp(36), 1f);
                lpO.rightMargin = dp(6);
                btnOpen.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openExternalHttpsUrl(rec.driveFileUrl);
                    }
                });
                rowBtns.addView(btnOpen, lpO);
            }

            if (canReroute) {
                Button btnMove = createActionBtn(
                        rec.isHolding ? "✅ Phân luồng ngay" : "📁 Đổi thư mục",
                        rec.isHolding ? COLOR_GREEN : Color.parseColor("#EFF6FF"),
                        rec.isHolding ? Color.WHITE : COLOR_NAVY);
                LinearLayout.LayoutParams lpM = new LinearLayout.LayoutParams(0, dp(36), 1.2f);
                btnMove.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showRerouteRegistryRecordDialog(rec);
                    }
                });
                rowBtns.addView(btnMove, lpM);

                if (!rec.isHolding && rec.isPotentialInterCompany()) {
                    Button btnMir = createActionBtn("⇄ Đối ứng", Color.parseColor("#FFFBEB"), COLOR_AMBER);
                    LinearLayout.LayoutParams lpMir = new LinearLayout.LayoutParams(0, dp(36), 0.9f);
                    lpMir.leftMargin = dp(6);
                    btnMir.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            triggerMirrorInternalRecord(rec.intakeId, null);
                        }
                    });
                    rowBtns.addView(btnMir, lpMir);
                }
            }

            itemCard.addView(rowBtns);
            contentHost.addView(itemCard);
            if (shown >= 60) {
                break;
            }
        }

        if (shown == 0) {
            LinearLayout empty = createCard();
            TextView tv = new TextView(this);
            tv.setTextColor(COLOR_TEXT_MUTED);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(10), dp(14), dp(10), dp(14));
            tv.setText(holdingOnly
                    ? "✅ Hộp thư 00_HopThu_ChoPhanLoai hiện sạch 100% — không có hồ sơ tồn đọng!"
                    : "Chưa có hồ sơ khớp bộ lọc trong Smart_Intake_Registry.");
            empty.addView(tv);
            contentHost.addView(empty);
        }
    }

    // =========================================================================
    // CHON TEP SAF, NHAN CHIA SE ZALO/GMAIL & CHUP ANH SACH QUYEN NGAN HANG
    // =========================================================================
    private void openSystemMultiDocumentPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQ_PICK_DOCUMENTS);
        } catch (RuntimeException ex) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType("*/*");
            fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(fallback, REQ_PICK_DOCUMENTS);
        }
    }

    private void openBankingSafeCameraCapture() {
        cleanupPendingCameraFile();
        Intent camIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        try {
            File camDir = new File(getCacheDir(), "camera_staging");
            if (!camDir.exists()) {
                camDir.mkdirs();
            }
            File tempImg = new File(camDir, "BBNT_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg");
            Uri providerUri = tryBuildApkFileProviderUri(tempImg);
            if (providerUri != null) {
                pendingCameraTempFile = tempImg;
                camIntent.putExtra(MediaStore.EXTRA_OUTPUT, providerUri);
                camIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            startActivityForResult(camIntent, REQ_CAPTURE_PHOTO);
        } catch (RuntimeException ex) {
            cleanupPendingCameraFile();
            showBanner("Không mở được ứng dụng Máy ảnh hệ thống: " + ex.getMessage(), true);
        }
    }

    private Uri tryBuildApkFileProviderUri(File targetFile) {
        try {
            Class<?> provCls = Class.forName("com.annguyen.staff.ApkFileProvider");
            for (String mName : new String[]{"getUriForFile", "buildUriForFile", "createTempCaptureUri"}) {
                try {
                    Method m = provCls.getMethod(mName, Context.class, File.class);
                    Object res = m.invoke(null, this, targetFile);
                    if (res instanceof Uri) {
                        return (Uri) res;
                    }
                } catch (NoSuchMethodException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void cleanupPendingCameraFile() {
        if (pendingCameraTempFile != null && pendingCameraTempFile.exists()) {
            pendingCameraTempFile.delete();
        }
        pendingCameraTempFile = null;
    }

    private void handleIncomingShareIntentIfPresent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        List<Uri> sharedUris = new ArrayList<Uri>();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri single = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (single != null) {
                sharedUris.add(single);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> multi = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (multi != null) {
                sharedUris.addAll(multi);
            }
        }
        if (!sharedUris.isEmpty()) {
            ingestUriListAsync(sharedUris);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            cleanupPendingCameraFile();
            return;
        }

        if (requestCode == REQ_PICK_DOCUMENTS && data != null) {
            List<Uri> picked = new ArrayList<Uri>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) {
                        picked.add(u);
                    }
                }
            } else if (data.getData() != null) {
                picked.add(data.getData());
            }
            if (!picked.isEmpty()) {
                ingestUriListAsync(picked);
            }
            return;
        }

        if (requestCode == REQ_CAPTURE_PHOTO) {
            if (pendingCameraTempFile != null && pendingCameraTempFile.exists() && pendingCameraTempFile.length() > 512L) {
                final File capturedFile = pendingCameraTempFile;
                pendingCameraTempFile = null;
                ingestCapturedPhotoFileAsync(capturedFile);
            } else if (data != null && data.getExtras() != null) {
                Object bmpObj = data.getExtras().get("data");
                if (bmpObj instanceof Bitmap) {
                    Bitmap bmp = (Bitmap) bmpObj;
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, bos);
                    byte[] jpgBytes = bos.toByteArray();
                    String fn = "AnhChup_ChungTu_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
                    ingestSingleByteArrayAsync(fn, "image/jpeg", jpgBytes);
                }
            }
        }
    }

    private void ingestCapturedPhotoFileAsync(final File file) {
        setBusy(true, "⏳ Đang nén ảnh chụp & tính mã băm SHA-256...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] bytes = readFileBytes(file, MAX_SINGLE_FILE_BYTES);
                    final String fn = file.getName();
                    file.delete();
                    addPreScannedBytesToQueue(fn, "image/jpeg", bytes);
                    checkBatchDuplicatesOnServerInternal();
                } catch (final IOException ex) {
                    file.delete();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "");
                            showBanner("Lỗi đọc ảnh chụp: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void ingestSingleByteArrayAsync(final String fileName, final String mimeType, final byte[] bytes) {
        setBusy(true, "⏳ Đang xử lý ảnh chứng từ...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                addPreScannedBytesToQueue(fileName, mimeType, bytes);
                checkBatchDuplicatesOnServerInternal();
            }
        });
    }

    private void ingestUriListAsync(final List<Uri> uris) {
        setBusy(true, "⏳ Đang quét sơ bộ trên RAM & băm SHA-256 (" + uris.size() + " tệp)...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<String> skipped = new ArrayList<String>();
                for (Uri uri : uris) {
                    try {
                        String fn = queryDisplayName(uri);
                        String mime = getContentResolver().getType(uri);
                        byte[] raw = readUriBytes(uri, MAX_SINGLE_FILE_BYTES);
                        addPreScannedBytesToQueue(fn, mime == null ? "" : mime, raw);
                    } catch (IOException ex) {
                        skipped.add(ex.getMessage());
                    }
                }
                checkBatchDuplicatesOnServerInternal();
                if (!skipped.isEmpty()) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showBanner("Một số tệp bị bỏ qua: " + skipped.get(0), true);
                        }
                    });
                }
            }
        });
    }

    private void addPreScannedBytesToQueue(String fileName, String mimeType, byte[] rawBytes) {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        boolean isTechOnly = sess != null && sess.isFieldTechnicianOnly();
        String localId = UUID.randomUUID().toString().substring(0, 8);

        SmartIntakeV86Models.StagedIntakeItem item = SmartIntakeV86Models.preScanFileBytesOnRam(
                localId,
                fileName,
                mimeType,
                rawBytes,
                activeCompanyId,
                isTechOnly
        );

        synchronized (stagedQueue) {
            for (SmartIntakeV86Models.StagedIntakeItem existing : stagedQueue) {
                if (existing.sha256Hex.equals(item.sha256Hex)) {
                    return;
                }
            }
            stagedQueue.add(0, item);
        }
    }

    private void checkBatchDuplicatesOnServerInternal() {
        JSONArray shaList = new JSONArray();
        synchronized (stagedQueue) {
            for (SmartIntakeV86Models.StagedIntakeItem it : stagedQueue) {
                if (!it.savedSuccess && !it.sha256Hex.isEmpty()) {
                    shaList.put(it.sha256Hex);
                }
            }
        }

        final V86RpcBridgeClient.RpcOutcome dupOut = shaList.length() > 0
                ? V86RpcBridgeClient.checkSmartIntakeDuplicates(this, shaList)
                : null;

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                int dupHits = 0;
                if (dupOut != null && dupOut.ok && dupOut.dataObj != null) {
                    JSONObject map = dupOut.dataObj.optJSONObject("duplicatesBySha256");
                    if (map != null) {
                        for (SmartIntakeV86Models.StagedIntakeItem it : stagedQueue) {
                            JSONObject hit = map.optJSONObject(it.sha256Hex);
                            if (hit != null) {
                                it.duplicateOnServer = true;
                                it.duplicateIntakeId = hit.optString("intakeId", "");
                                it.duplicateExistingPath = hit.optString("drivePathDisplay", "");
                                it.selectedForSync = false;
                                dupHits++;
                            }
                        }
                    }
                }
                setBusy(false, "");
                currentTab = TAB_UPLOAD_AI;
                refreshHeaderAndTabButtons();
                renderActiveTabContent();
                if (dupHits > 0) {
                    showBanner("⚠️ Phát hiện " + dupHits + " tệp trùng SHA-256 trên Kho Drive (đã tự bỏ tích để chống lưu trùng).", false);
                } else {
                    showBanner("✓ Đã nạp tệp vào Bảng Xem Trước! Bấm [🤖 Đọc Toàn Bộ Bằng Gemini AI] để bóc tách tự động.", false);
                }
            }
        });
    }

    // =========================================================================
    // GOI GEMINI PDF AI GROUNDED & LUU LIEN THONG 10 BANG NGHIEP VU
    // =========================================================================
    private void runGeminiSingleItem(final SmartIntakeV86Models.StagedIntakeItem item) {
        if (busyInFlight || item == null) {
            return;
        }
        setBusy(true, "🤖 Gemini AI đang đọc '" + item.fileName + "' cùng Danh bạ sống...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out = callGeminiForStagedItem(item);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionExpiryIfNeeded(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            item.applyGeminiAnalysisResult(out.dataObj);
                            item.errorMessage = "";
                            showBanner("✓ Gemini AI (" + item.aiModelUsed + ") đã phân loại: "
                                    + SmartIntakeV86Models.getRouteLabel(item.routeCode, false), false);
                        } else {
                            item.errorMessage = out.errorMessage;
                            showBanner("Thông báo phân tích AI: " + out.errorMessage, true);
                        }
                        renderActiveTabContent();
                    }
                });
            }
        });
    }

    private void runGeminiAnalysisBatch() {
        if (busyInFlight || stagedQueue.isEmpty()) {
            return;
        }
        final List<SmartIntakeV86Models.StagedIntakeItem> targets =
                new ArrayList<SmartIntakeV86Models.StagedIntakeItem>();
        for (SmartIntakeV86Models.StagedIntakeItem it : stagedQueue) {
            if (!it.savedSuccess) {
                targets.add(it);
            }
        }
        if (targets.isEmpty()) {
            return;
        }

        setBusy(true, "🤖 Gemini AI đang đọc lô " + targets.size() + " hồ sơ...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                int okCnt = 0;
                for (int i = 0; i < targets.size(); i++) {
                    final SmartIntakeV86Models.StagedIntakeItem it = targets.get(i);
                    final int step = i + 1;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showBanner("🤖 Gemini AI đang phân tích (" + step + "/" + targets.size() + "): " + it.fileName, false);
                        }
                    });
                    V86RpcBridgeClient.RpcOutcome out = callGeminiForStagedItem(it);
                    if (out.ok && out.dataObj != null) {
                        it.applyGeminiAnalysisResult(out.dataObj);
                        it.errorMessage = "";
                        okCnt++;
                    } else {
                        it.errorMessage = out.errorMessage;
                    }
                }
                final int finalOk = okCnt;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        showBanner("✓ Đã phân tích hoàn tất " + finalOk + "/" + targets.size()
                                + " hồ sơ bằng Gemini AI Grounded! Hãy kiểm tra và bấm Lưu Kho Drive.", false);
                        renderActiveTabContent();
                    }
                });
            }
        });
    }

    private V86RpcBridgeClient.RpcOutcome callGeminiForStagedItem(SmartIntakeV86Models.StagedIntakeItem item) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("companyId", item.companyId);
            payload.put("fileName", item.fileName);
            payload.put("mimeType", item.mimeType);
            payload.put("fileBase64", Base64.encodeToString(item.rawBytes, Base64.NO_WRAP));
            if (!item.clientExtractedText.isEmpty()) {
                payload.put("clientExtractedText", item.clientExtractedText);
            }
        } catch (JSONException ignored) {
        }
        return V86RpcBridgeClient.analyzePdfWithGroundedGemini(this, payload);
    }

    private void executeCommitSelectedQueue() {
        if (busyInFlight) {
            return;
        }
        final List<SmartIntakeV86Models.StagedIntakeItem> toCommit =
                new ArrayList<SmartIntakeV86Models.StagedIntakeItem>();
        for (SmartIntakeV86Models.StagedIntakeItem it : stagedQueue) {
            if (it.selectedForSync && !it.savedSuccess) {
                toCommit.add(it);
            }
        }
        if (toCommit.isEmpty()) {
            return;
        }

        setBusy(true, "🚀 Đang lưu vào Kho Google Drive & liên thông bảng...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                int savedCnt = 0;
                for (int i = 0; i < toCommit.size(); i++) {
                    final SmartIntakeV86Models.StagedIntakeItem it = toCommit.get(i);
                    final int idx1 = i + 1;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showBanner("🚀 Đang lưu (" + idx1 + "/" + toCommit.size() + "): " + it.fileName, false);
                        }
                    });

                    JSONObject syncPayload = buildFullSyncPayload(it);
                    V86RpcBridgeClient.RpcOutcome out = V86RpcBridgeClient.executeSmartIntakeFullSync(
                            SmartIntakeAiActivity.this, syncPayload);
                    // Tu dong thu lai 1 lan neu mang 4G chap chon
                    if (!out.ok && "NETWORK_OR_JSON_ERROR".equals(out.errorCode)) {
                        out = V86RpcBridgeClient.executeSmartIntakeFullSync(
                                SmartIntakeAiActivity.this, syncPayload);
                    }

                    if (out.ok && out.dataObj != null && out.dataObj.optBoolean("ok", false)) {
                        it.savedSuccess = true;
                        it.selectedForSync = false;
                        it.errorMessage = "";
                        it.savedIntakeId = out.dataObj.optString("intakeId", "");
                        it.savedDriveUrl = out.dataObj.optString("driveFileUrl", "");
                        it.savedDrivePath = out.dataObj.optString("drivePathDisplay", "");
                        JSONObject meta = out.dataObj.optJSONObject("linkedMeta");
                        if (meta != null) {
                            JSONArray tbls = meta.optJSONArray("syncedTables");
                            if (tbls != null && tbls.length() > 0) {
                                StringBuilder sb = new StringBuilder();
                                for (int t = 0; t < tbls.length(); t++) {
                                    if (t > 0) {
                                        sb.append(", ");
                                    }
                                    sb.append(tbls.optString(t, ""));
                                }
                                it.savedSyncedTablesSummary = sb.toString();
                            }
                        }
                        savedCnt++;
                    } else if (out.dataObj != null && out.dataObj.optBoolean("duplicateBlocked", false)) {
                        it.duplicateOnServer = true;
                        it.selectedForSync = false;
                        it.errorMessage = out.dataObj.optString("message", "Tệp trùng SHA-256 trên máy chủ.");
                    } else {
                        it.errorMessage = out.errorMessage.isEmpty() ? "Lỗi lưu hồ sơ." : out.errorMessage;
                    }
                }

                final int finalSaved = savedCnt;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        showBanner("✅ Đã lưu thành công " + finalSaved + "/" + toCommit.size()
                                + " hồ sơ lên Kho Google Drive & cập nhật bảng nghiệp vụ!", finalSaved == 0);
                        renderActiveTabContent();
                        probeGeminiStatusAndRegistrySilent();
                    }
                });
            }
        });
    }

    private JSONObject buildFullSyncPayload(SmartIntakeV86Models.StagedIntakeItem it) {
        JSONObject p = new JSONObject();
        try {
            p.put("fileName", it.fileName);
            p.put("mimeType", it.mimeType);
            p.put("formatLabel", it.formatBadge);
            p.put("fileBase64", Base64.encodeToString(it.rawBytes, Base64.NO_WRAP));
            p.put("companyId", it.companyId);
            p.put("fiscalYear", it.fiscalYear);
            p.put("routeCode", it.routeCode);
            p.put("userLockedRoute", true);
            p.put("confidence", Math.max(85, it.confidencePct));
            p.put("partnerName", it.partnerName);
            p.put("partnerTax", it.partnerTax);
            p.put("matchedCustomerId", it.matchedCustomerId);
            p.put("docNumber", it.docNumber);
            p.put("docTitle", it.docTitle.isEmpty() ? it.fileName : it.docTitle);
            p.put("signDate", it.signDate);
            p.put("parentContractNo", it.parentContractNo);
            p.put("amountVnd", it.amountVnd);
            p.put("vatMode", it.vatMode);
            if (!it.serialNumbersCsv.isEmpty()) {
                JSONArray snArr = new JSONArray();
                for (String part : it.serialNumbersCsv.split("[,;]+")) {
                    String s = part.trim();
                    if (!s.isEmpty()) {
                        snArr.put(s);
                    }
                }
                p.put("serialNumbers", snArr);
            }
            if (!it.clientExtractedText.isEmpty()) {
                p.put("clientExtractedText", it.clientExtractedText);
            }
            if (it.duplicateOnServer) {
                p.put("allowOverwriteDuplicate", true);
            }
        } catch (JSONException ignored) {
        }
        return p;
    }

    private void triggerMirrorInternalRecord(
            final String intakeId,
            final SmartIntakeV86Models.StagedIntakeItem sourceStagedOpt) {
        if (busyInFlight || intakeId == null || intakeId.trim().isEmpty()) {
            return;
        }
        setBusy(true, "⇄ Đang nhân bản hồ sơ đối ứng sang pháp nhân liên kết...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.mirrorInternalContractToCounterpart(SmartIntakeAiActivity.this, intakeId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionExpiryIfNeeded(out)) {
                            return;
                        }
                        if (out.ok) {
                            if (sourceStagedOpt != null) {
                                sourceStagedOpt.mirroredToCounterpart = true;
                            }
                            String path = out.dataObj != null ? out.dataObj.optString("drivePathDisplay", "") : "";
                            Toast.makeText(SmartIntakeAiActivity.this,
                                    "✓ Đã tạo bản lưu đối ứng thành công" + (path.isEmpty() ? "!" : (": " + path)),
                                    Toast.LENGTH_LONG).show();
                            renderActiveTabContent();
                            probeGeminiStatusAndRegistrySilent();
                        } else {
                            showBanner("Lỗi tạo bản đối ứng: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // HOP THOAI CHINH SUA NHANH TREN STAGING & DIEU CHUYEN 00_HOPTHU_CHOPHANLOAI
    // =========================================================================
    private void showEditStagedItemDialog(
            final SmartIntakeV86Models.StagedIntakeItem item,
            final boolean isTechOnly) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final Spinner spComp = createDialogSpinner(new String[]{
                "🏥 AN NGUYÊN (0317818605)",
                "🌐 NAM THANH (0318438162)"
        });
        spComp.setSelection(StaffConfig.ENTITY_NAM_THANH.equals(item.companyId) ? 1 : 0);
        box.addView(createDialogLabel("1. Pháp nhân sở hữu:"));
        box.addView(spComp);

        String[] routeLabels = new String[SmartIntakeV86Models.ROUTE_CATALOG.length];
        for (int i = 0; i < SmartIntakeV86Models.ROUTE_CATALOG.length; i++) {
            routeLabels[i] = SmartIntakeV86Models.ROUTE_CATALOG[i].labelVi;
        }
        final Spinner spRoute = createDialogSpinner(routeLabels);
        spRoute.setSelection(SmartIntakeV86Models.findRouteIndex(item.routeCode));
        spRoute.setEnabled(!isTechOnly);
        box.addView(createDialogLabel("2. Tuyến phân luồng & Thư mục Drive:"));
        box.addView(spRoute);

        final EditText etYear = createDialogInput("2026");
        etYear.setInputType(InputType.TYPE_CLASS_NUMBER);
        etYear.setText(item.fiscalYear);
        box.addView(createDialogLabel("3. Năm lưu hồ sơ (YYYY):"));
        box.addView(etYear);

        final EditText etPartner = createDialogInput("Tên Bệnh viện / Khách hàng / NCC...");
        etPartner.setText(item.partnerName);
        box.addView(createDialogLabel("4. Tên Đối tác / Khách hàng / NCC:"));
        box.addView(etPartner);

        final TextView tvTaxCheck = new TextView(this);
        tvTaxCheck.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        final EditText etTax = createDialogInput("MST 10/13 số, CCCD 12 số hoặc ĐVQHNS 7 số");
        etTax.setText(item.partnerTax);
        etTax.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String code = s == null ? "" : s.toString().trim();
                if (code.isEmpty()) {
                    tvTaxCheck.setText("");
                } else if (SmartIntakeV86Models.isValidVietnamTaxCode(code)) {
                    tvTaxCheck.setTextColor(COLOR_GREEN);
                    tvTaxCheck.setText("✓ Cấu trúc MST / CCCD / ĐVQHNS hợp lệ (Modulo-11)");
                } else {
                    tvTaxCheck.setTextColor(COLOR_AMBER);
                    tvTaxCheck.setText("⚠️ Mã chưa khớp Modulo-11 chuẩn 10 số — vui lòng kiểm tra lại");
                }
            }
        });
        box.addView(createDialogLabel("5. Mã số thuế / CCCD / ĐVQHNS (giữ số 0 đầu):"));
        box.addView(etTax);
        box.addView(tvTaxCheck);

        final EditText etDocNo = createDialogInput("VD: 1512/HĐKT/PNT-AN hoặc C26TAN#186");
        etDocNo.setText(item.docNumber);
        box.addView(createDialogLabel("6. Số hiệu Hợp đồng / Biên bản / Hóa đơn:"));
        box.addView(etDocNo);

        final EditText etDate = createDialogInput("YYYY-MM-DD");
        etDate.setText(item.signDate);
        box.addView(createDialogLabel("7. Ngày ký / Ngày lập (YYYY-MM-DD):"));
        box.addView(etDate);

        final EditText etAmt = createDialogInput("0");
        etAmt.setInputType(InputType.TYPE_CLASS_NUMBER);
        etAmt.setText(String.valueOf(item.amountVnd));
        box.addView(createDialogLabel("8. Tổng giá trị thanh toán (VNĐ):"));
        box.addView(etAmt);

        final Spinner spVat = createDialogSpinner(SmartIntakeV86Models.VAT_MODES);
        spVat.setSelection(SmartIntakeV86Models.findVatIndex(item.vatMode));
        box.addView(createDialogLabel("9. Chế độ Thuế GTGT:"));
        box.addView(spVat);

        final EditText etSerials = createDialogInput("VD: SN001, SN002");
        etSerials.setText(item.serialNumbersCsv);
        box.addView(createDialogLabel("10. Số Serial Thiết bị Y tế (cách nhau dấu phẩy):"));
        box.addView(etSerials);

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("✏️ Chỉnh Đích Lưu: " + item.fileName)
                .setView(sv)
                .setPositiveButton("💾 Cập nhật", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        item.companyId = spComp.getSelectedItemPosition() == 1
                                ? StaffConfig.ENTITY_NAM_THANH : StaffConfig.ENTITY_AN_NGUYEN;
                        item.routeCode = SmartIntakeV86Models.ROUTE_CATALOG[spRoute.getSelectedItemPosition()].code;
                        String yr = etYear.getText().toString().trim();
                        if (yr.matches("20\\d{2}")) {
                            item.fiscalYear = yr;
                        }
                        item.partnerName = etPartner.getText().toString().trim();
                        item.partnerTax = etTax.getText().toString().trim();
                        item.docNumber = etDocNo.getText().toString().trim();
                        item.signDate = etDate.getText().toString().trim();
                        try {
                            item.amountVnd = Long.parseLong(etAmt.getText().toString().replaceAll("[^0-9]", ""));
                        } catch (NumberFormatException ex) {
                            item.amountVnd = 0L;
                        }
                        item.vatMode = SmartIntakeV86Models.VAT_MODES[spVat.getSelectedItemPosition()];
                        item.serialNumbersCsv = etSerials.getText().toString().trim();
                        item.confidencePct = Math.max(92, item.confidencePct);
                        renderActiveTabContent();
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void showRerouteRegistryRecordDialog(final SmartIntakeV86Models.RegistryRecordItem rec) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final Spinner spComp = createDialogSpinner(new String[]{
                "🏥 AN NGUYÊN (0317818605)",
                "🌐 NAM THANH (0318438162)"
        });
        spComp.setSelection(StaffConfig.ENTITY_NAM_THANH.equals(rec.companyId) ? 1 : 0);
        box.addView(createDialogLabel("1. Chuyển sang Pháp nhân:"));
        box.addView(spComp);

        String[] routeLabels = new String[SmartIntakeV86Models.ROUTE_CATALOG.length];
        for (int i = 0; i < SmartIntakeV86Models.ROUTE_CATALOG.length; i++) {
            routeLabels[i] = SmartIntakeV86Models.ROUTE_CATALOG[i].labelVi;
        }
        final Spinner spRoute = createDialogSpinner(routeLabels);
        int defaultIdx = SmartIntakeV86Models.findRouteIndex(rec.routeCode);
        if ("HOLDING_INBOX".equals(rec.routeCode)) {
            defaultIdx = 0;
        }
        spRoute.setSelection(defaultIdx);
        box.addView(createDialogLabel("2. Tuyến phân luồng mới:"));
        box.addView(spRoute);

        final EditText etYear = createDialogInput("2026");
        etYear.setInputType(InputType.TYPE_CLASS_NUMBER);
        etYear.setText(rec.fiscalYear.isEmpty() ? "2026" : rec.fiscalYear);
        box.addView(createDialogLabel("3. Năm hồ sơ:"));
        box.addView(etYear);

        final EditText etPartner = createDialogInput("Tên Khách hàng / Bệnh viện / NCC...");
        etPartner.setText(rec.partnerName);
        box.addView(createDialogLabel("4. Tên Đối tác:"));
        box.addView(etPartner);

        final EditText etTax = createDialogInput("Mã số thuế / CCCD / ĐVQHNS");
        etTax.setText(rec.partnerTax);
        box.addView(createDialogLabel("5. Mã số thuế Đối tác:"));
        box.addView(etTax);

        final EditText etDocNo = createDialogInput("Số hiệu văn bản...");
        etDocNo.setText(rec.docNumber);
        box.addView(createDialogLabel("6. Số hiệu Hợp đồng / Hóa đơn:"));
        box.addView(etDocNo);

        final EditText etAmt = createDialogInput("0");
        etAmt.setInputType(InputType.TYPE_CLASS_NUMBER);
        etAmt.setText(String.valueOf(rec.amountVnd));
        box.addView(createDialogLabel("7. Giá trị (VNĐ):"));
        box.addView(etAmt);

        if (!rec.driveFileId.isEmpty()) {
            Button btnAiReRead = createActionBtn(
                    "🤖 Nhờ Gemini AI Đọc Lại Trực Tiếp Từ Drive",
                    Color.parseColor("#F5F3FF"), COLOR_PURPLE);
            LinearLayout.LayoutParams lpAi = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lpAi.topMargin = dp(10);
            btnAiReRead.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Toast.makeText(SmartIntakeAiActivity.this,
                            "⏳ Gemini AI đang đọc tệp từ Drive...", Toast.LENGTH_SHORT).show();
                    ioExecutor.execute(new Runnable() {
                        @Override
                        public void run() {
                            JSONObject req = new JSONObject();
                            try {
                                req.put("driveFileId", rec.driveFileId);
                                req.put("fileName", rec.fileName);
                                req.put("companyId", rec.companyId);
                            } catch (JSONException ignored) {
                            }
                            final V86RpcBridgeClient.RpcOutcome out =
                                    V86RpcBridgeClient.analyzePdfWithGroundedGemini(SmartIntakeAiActivity.this, req);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (out.ok && out.dataObj != null) {
                                        JSONObject cl = out.dataObj.optJSONObject("classified");
                                        if (cl != null) {
                                            spComp.setSelection("NAM_THANH".equalsIgnoreCase(cl.optString("companyId")) ? 1 : 0);
                                            spRoute.setSelection(SmartIntakeV86Models.findRouteIndex(cl.optString("routeCode")));
                                            etYear.setText(cl.optString("fiscalYear", etYear.getText().toString()));
                                            etPartner.setText(cl.optString("partnerName", ""));
                                            etTax.setText(cl.optString("partnerTax", ""));
                                            etDocNo.setText(cl.optString("docNumber", ""));
                                            etAmt.setText(String.valueOf(cl.optLong("amountVnd", 0L)));
                                            Toast.makeText(SmartIntakeAiActivity.this,
                                                    "✓ Gemini AI đã điền thông tin!", Toast.LENGTH_SHORT).show();
                                        }
                                    } else {
                                        Toast.makeText(SmartIntakeAiActivity.this,
                                                "Chưa đọc được AI: " + out.errorMessage, Toast.LENGTH_LONG).show();
                                    }
                                }
                            });
                        }
                    });
                }
            });
            box.addView(btnAiReRead, lpAi);
        }

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("📁 Điều Chuyển & Liên Thông: " + rec.intakeId)
                .setView(sv)
                .setPositiveButton("✅ Chuyển Thư Mục & Ghi Sổ", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        JSONObject upd = new JSONObject();
                        try {
                            upd.put("intakeId", rec.intakeId);
                            upd.put("companyId", spComp.getSelectedItemPosition() == 1
                                    ? StaffConfig.ENTITY_NAM_THANH : StaffConfig.ENTITY_AN_NGUYEN);
                            upd.put("routeCode", SmartIntakeV86Models.ROUTE_CATALOG[spRoute.getSelectedItemPosition()].code);
                            upd.put("fiscalYear", etYear.getText().toString().trim());
                            upd.put("partnerName", etPartner.getText().toString().trim());
                            upd.put("partnerTax", etTax.getText().toString().trim());
                            upd.put("docNumber", etDocNo.getText().toString().trim());
                            long amt = 0L;
                            try {
                                amt = Long.parseLong(etAmt.getText().toString().replaceAll("[^0-9]", ""));
                            } catch (NumberFormatException ignored) {
                            }
                            upd.put("amountVnd", amt);
                            upd.put("runStage3Sync", true);
                        } catch (JSONException ignored) {
                        }
                        executeRerouteOnServer(upd);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void executeRerouteOnServer(final JSONObject updPayload) {
        setBusy(true, "⏳ Đang di chuyển tệp trên Google Drive & liên thông bảng...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.rerouteSmartIntakeRecord(SmartIntakeAiActivity.this, updPayload);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionExpiryIfNeeded(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            JSONObject dash = out.dataObj.optJSONObject("registryDashboard");
                            if (dash != null) {
                                applyRegistryDashboardJson(dash);
                            } else {
                                loadRegistryFromServer(false);
                            }
                            showBanner("✅ Đã điều chuyển tới: " + out.dataObj.optString("newPathDisplay", "Kho Drive"), false);
                            refreshHeaderAndTabButtons();
                            renderActiveTabContent();
                        } else {
                            showBanner("Lỗi điều chuyển hồ sơ: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // DONG BO TRANG THAI GEMINI & SO SMART_INTAKE_REGISTRY
    // =========================================================================
    private void probeGeminiStatusAndRegistrySilent() {
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome gemOut =
                        V86RpcBridgeClient.getGeminiEngineStatus(SmartIntakeAiActivity.this);
                JSONObject flt = new JSONObject();
                try {
                    flt.put("companyId", "ALL");
                    flt.put("limit", 120);
                } catch (JSONException ignored) {
                }
                final V86RpcBridgeClient.RpcOutcome regOut =
                        V86RpcBridgeClient.getSmartIntakeRegistryDashboard(SmartIntakeAiActivity.this, flt);

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (gemOut.ok && gemOut.dataObj != null) {
                            geminiStatus = SmartIntakeV86Models.GeminiStatusSummary.fromJson(gemOut.dataObj);
                            updateGeminiHeaderText();
                        } else {
                            tvGeminiBadge.setText("🔄 Động cơ Phân loại: Hybrid OCR + Quy tắc ERP");
                        }
                        if (regOut.ok && regOut.dataObj != null) {
                            applyRegistryDashboardJson(regOut.dataObj);
                            refreshHeaderAndTabButtons();
                            if (currentTab != TAB_UPLOAD_AI) {
                                renderActiveTabContent();
                            }
                        }
                    }
                });
            }
        });
    }

    private void loadRegistryFromServer(final boolean showLoadingUi) {
        if (busyInFlight) {
            return;
        }
        if (showLoadingUi) {
            setBusy(true, "⏳ Đang tải Sổ Smart_Intake_Registry...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject flt = new JSONObject();
                try {
                    flt.put("companyId", "ALL");
                    flt.put("searchQuery", registrySearchQuery);
                    flt.put("limit", 150);
                } catch (JSONException ignored) {
                }
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.getSmartIntakeRegistryDashboard(SmartIntakeAiActivity.this, flt);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showLoadingUi) {
                            setBusy(false, "");
                        }
                        if (handleSessionExpiryIfNeeded(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            applyRegistryDashboardJson(out.dataObj);
                            refreshHeaderAndTabButtons();
                            renderActiveTabContent();
                        } else if (showLoadingUi) {
                            showBanner("Lỗi tải sổ hồ sơ: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void applyRegistryDashboardJson(JSONObject dash) {
        JSONObject st = dash.optJSONObject("stats");
        if (st != null) {
            statTotalActive = st.optInt("totalActive", 0);
            statHoldingCount = st.optInt("holdingCount", 0);
            statSyncedCount = st.optInt("syncedCount", 0);
            statAnmCount = st.optInt("anmCount", 0);
            statNtiCount = st.optInt("ntiCount", 0);
        }
        registryRecords.clear();
        registryRecords.addAll(SmartIntakeV86Models.parseRegistryList(dash.optJSONArray("records")));
        holdingRecords.clear();
        holdingRecords.addAll(SmartIntakeV86Models.parseRegistryList(dash.optJSONArray("holdingItems")));
    }

    private void updateGeminiHeaderText() {
        boolean isEn = StaffConfig.isEnglish(this);
        if (geminiStatus.enabled && (geminiStatus.hasApiKey || !geminiStatus.activeModel.isEmpty())) {
            String model = geminiStatus.activeModel.isEmpty() ? "gemini-3.8-flash" : geminiStatus.activeModel;
            tvGeminiBadge.setText(isEn
                    ? ("🤖 Gemini Grounded AI Ready · Model: " + model)
                    : ("🤖 Gemini AI Sẵn sàng · Model: " + model + " (Đọc cùng Danh bạ sống)"));
        } else {
            tvGeminiBadge.setText(isEn
                    ? "🔄 Hybrid Drive OCR & Rule Engine Ready"
                    : "🔄 Chế độ Hybrid Google Drive OCR Tiếng Việt sẵn sàng");
        }
    }

    // =========================================================================
    // TIEN ICH DOC STREAM, GIAO DIEN & BAO MAT PHIEN
    // =========================================================================
    private boolean handleSessionExpiryIfNeeded(V86RpcBridgeClient.RpcOutcome out) {
        if (out == null) {
            return false;
        }
        if (out.sessionRevoked) {
            SecureSessionStore.clearSessionAndPin(this);
            Intent i = new Intent(this, AuthActivity.class);
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON, out.errorMessage);
            startActivity(i);
            finish();
            return true;
        }
        if (out.sessionExpired1H) {
            Toast.makeText(this,
                    "⏰ Phiên 01 giờ trên Cổng đã hết hạn. Vui lòng đăng nhập làm mới phiên.",
                    Toast.LENGTH_LONG).show();
            SecureSessionStore.clearSessionOnly(this);
            startActivity(new Intent(this, AuthActivity.class));
            finish();
            return true;
        }
        return false;
    }

    private String queryDisplayName(Uri uri) {
        String result = "";
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            Cursor cursor = null;
            try {
                cursor = getContentResolver().query(uri, null, null, null, null);
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        result = cursor.getString(idx);
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
        }
        if (result == null || result.trim().isEmpty()) {
            String path = uri.getPath();
            if (path != null) {
                int slash = path.lastIndexOf('/');
                result = slash >= 0 ? path.substring(slash + 1) : path;
            }
        }
        return (result == null || result.trim().isEmpty()) ? "HoSo_TaiLen.pdf" : result.trim();
    }

    private byte[] readUriBytes(Uri uri, long maxBytes) throws IOException {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) {
            throw new IOException("Không mở được luồng dữ liệu tệp.");
        }
        try {
            return readStreamWithLimit(is, maxBytes);
        } finally {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static byte[] readFileBytes(File f, long maxBytes) throws IOException {
        InputStream is = new FileInputStream(f);
        try {
            return readStreamWithLimit(is, maxBytes);
        } finally {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static byte[] readStreamWithLimit(InputStream is, long maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() > maxBytes) {
                throw new IOException("Tệp vượt quá giới hạn an toàn 15 MB trên di động.");
            }
        }
        return bos.toByteArray();
    }

    private void openExternalHttpsUrl(String url) {
        if (url == null || !url.startsWith("https://")) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Không mở được liên kết Drive.", Toast.LENGTH_SHORT).show();
        }
    }

    private void setBusy(boolean busy, String statusMsg) {
        busyInFlight = busy;
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (statusMsg != null && !statusMsg.isEmpty()) {
            showBanner(statusMsg, false);
        }
    }

    private void showBanner(String msg, boolean isError) {
        tvStatusBanner.setText(msg);
        tvStatusBanner.setTextColor(isError ? COLOR_RED : COLOR_GREEN);
        tvStatusBanner.setBackground(roundedBox(
                isError ? Color.parseColor("#FEF2F2") : Color.parseColor("#ECFDF5"),
                10,
                isError ? Color.parseColor("#FCA5A5") : Color.parseColor("#6EE7B7"),
                1));
        tvStatusBanner.setVisibility(View.VISIBLE);
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 13, Color.parseColor("#CBD5E1"), 1));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    private Button createSmallPillButton(String text, boolean active) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        styleEntityPill(b, active);
        return b;
    }

    private void styleEntityPill(Button b, boolean active) {
        if (b == null) {
            return;
        }
        b.setTextColor(active ? COLOR_NAVY : Color.WHITE);
        b.setBackground(roundedBox(
                active ? Color.parseColor("#E6B828") : Color.parseColor("#1D6490"),
                9,
                active ? Color.parseColor("#E6B828") : Color.parseColor("#5EEAD4"),
                1));
    }

    private Button createTabButton(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        return b;
    }

    private void styleTabBtn(Button b, boolean active) {
        if (b == null) {
            return;
        }
        b.setTextColor(active ? Color.WHITE : COLOR_NAVY);
        b.setBackground(roundedBox(
                active ? COLOR_TEAL : Color.WHITE,
                10,
                active ? COLOR_TEAL : Color.parseColor("#CBD5E1"),
                1));
    }

    private Button createActionBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        int stroke = (bg == Color.WHITE) ? Color.parseColor("#CBD5E1") : bg;
        b.setBackground(roundedBox(bg, 10, stroke, 1));
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private TextView createDialogLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(8), 0, dp(3));
        return tv;
    }

    private EditText createDialogInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextColor(COLOR_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        et.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        return et;
    }

    private Spinner createDialogSpinner(String[] items) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(adapter);
        sp.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        sp.setPadding(dp(8), dp(5), dp(8), dp(5));
        return sp;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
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
}
