package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Man hinh Cong cu Thuc dia tai nha Giai doan 2.3 (v1.1.0 Build 2):
 * 1) MODE_TAX_LOOKUP   : Kiem dinh Modulo-11 & tra cuu nhanh Ma so thue (10/13/12 so) hoac
 *    Ma DVQHNS Benh vien (7 so), chuan hoa Unicode NFC Ten Phap nhan IN HOA & Dia chi thue.
 * 2) MODE_DRIVE_UPLOAD : Chup anh Bien ban ban giao (BBNT) / Tem Serial / Phieu thu UNC qua
 *    Intent Camera he thong (ApkFileProvider) hoac chon tep PDF (ACTION_GET_CONTENT) — giu nguyen
 *    0 quyen Camera / 0 quyen Storage trong AndroidManifest.xml — tu thu nho & nen anh JPEG tren
 *    RAM va day thang vao cay thu muc Cong ty -> Nam -> Khach hang tren Google Drive.
 */
public final class DriveVoucherActivity extends Activity {

    public static final String EXTRA_INITIAL_MODE = "initial_mode";
    public static final int MODE_TAX_LOOKUP = 0;
    public static final int MODE_DRIVE_UPLOAD = 1;

    public static final String EXTRA_PREFILL_CUSTOMER = "prefill_customer";
    public static final String EXTRA_PREFILL_TAX_ID = "prefill_tax_id";
    public static final String EXTRA_PREFILL_RELATED_CODE = "prefill_related_code";
    public static final String EXTRA_PREFILL_VOUCHER_TYPE = "prefill_voucher_type";
    public static final String EXTRA_PREFILL_NOTE = "prefill_note";

    private static final int REQ_CAPTURE_PHOTO = 2301;
    private static final int REQ_PICK_DOCUMENT = 2302;

    private static final int MAX_DOC_IMAGE_EDGE_PX = 1800;
    private static final int PREVIEW_THUMB_EDGE_PX = 520;
    private static final int TARGET_COMPRESSED_JPEG_BYTES = 460 * 1024;
    private static final long MAX_RAW_IMAGE_STREAM_BYTES = 28L * 1024L * 1024L;
    private static final long MAX_PDF_UPLOAD_BYTES = 4400L * 1024L;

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

    private static final Pattern BRANCH_13_PATTERN =
            Pattern.compile("(?<![0-9])([0-9]{10}-[0-9]{3}|[0-9]{13})(?![0-9])");
    private static final Pattern DIGIT_TOKEN_PATTERN =
            Pattern.compile("(?<![0-9])([0-9]{7,13})(?![0-9])");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private int activeMode = MODE_TAX_LOOKUP;
    private String selectedVoucherType = StaffModels.VOUCHER_BBNT;
    private String selectedFiscalYear = "2026";

    private volatile boolean busyNetworkOrMedia = false;
    private boolean awaitingExternalPickerOrCamera = false;
    private long externalLaunchElapsedMs = 0L;
    private File pendingCameraTempFile = null;

    // Prepared voucher payload in RAM
    private String preparedBase64 = "";
    private String preparedMimeType = "image/jpeg";
    private String preparedExtension = ".jpg";
    private String preparedSourceName = "";
    private long originalMediaBytes = 0L;
    private long preparedMediaBytes = 0L;
    private int preparedImgWidth = 0;
    private int preparedImgHeight = 0;
    private Bitmap previewThumbnailBitmap = null;

    private final List<String> sessionUploadReceipts = new ArrayList<String>();

    // Shared Top UI References
    private TextView tvHeaderEntityBadge;
    private Button btnSwitchEntityChip;
    private Button btnModeTaxTab;
    private Button btnModeDriveTab;
    private ProgressBar progressTop;
    private TextView tvFeedbackBanner;

    // Mode Panels
    private LinearLayout panelTaxLookup;
    private LinearLayout panelDriveUpload;

    // Tax Lookup Mode Widgets
    private EditText etTaxLookupCode;
    private TextView tvTaxChecksumStatus;
    private EditText etTaxCompanyUpper;
    private EditText etTaxAddress;
    private EditText etTaxRepresentative;

    // Drive Upload Mode Widgets
    private final Button[] voucherTypeChips = new Button[5];
    private final String[] voucherTypeCodes = new String[]{
            StaffModels.VOUCHER_BBNT,
            StaffModels.VOUCHER_SERIAL,
            StaffModels.VOUCHER_PAYMENT,
            StaffModels.VOUCHER_CONTRACT,
            StaffModels.VOUCHER_WARRANTY
    };
    private final Button[] yearChips = new Button[3];
    private final String[] yearValues = new String[]{"2025", "2026", "2027"};

    private EditText etDriveCustomerName;
    private EditText etDriveTaxId;
    private EditText etDriveRelatedCode;
    private EditText etDriveNote;
    private TextView tvDrivePathPreview;
    private ImageView ivVoucherPreview;
    private TextView tvMediaStatsLabel;
    private Button btnUploadToDrive;
    private LinearLayout historyContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(COLOR_NAVY);
        }

        String preCustomer = "";
        String preTax = "";
        String preRelCode = "";
        String preNote = "";

        Intent intent = getIntent();
        if (intent != null) {
            activeMode = intent.getIntExtra(EXTRA_INITIAL_MODE, MODE_TAX_LOOKUP);
            if (activeMode != MODE_TAX_LOOKUP && activeMode != MODE_DRIVE_UPLOAD) {
                activeMode = MODE_TAX_LOOKUP;
            }
            String vt = intent.getStringExtra(EXTRA_PREFILL_VOUCHER_TYPE);
            if (vt != null && !vt.trim().isEmpty()) {
                selectedVoucherType = vt.trim().toUpperCase(Locale.US);
            }
            preCustomer = safe(intent.getStringExtra(EXTRA_PREFILL_CUSTOMER));
            preTax = safe(intent.getStringExtra(EXTRA_PREFILL_TAX_ID));
            preRelCode = safe(intent.getStringExtra(EXTRA_PREFILL_RELATED_CODE));
            preNote = safe(intent.getStringExtra(EXTRA_PREFILL_NOTE));
        }

        buildScreenLayout();

        if (!preTax.isEmpty()) {
            etTaxLookupCode.setText(preTax);
            etDriveTaxId.setText(preTax);
        }
        if (!preCustomer.isEmpty()) {
            etTaxCompanyUpper.setText(StaffModels.normalizeNfc(preCustomer).toUpperCase(Locale.getDefault()));
            etDriveCustomerName.setText(StaffModels.normalizeNfc(preCustomer));
        }
        if (!preRelCode.isEmpty()) {
            etDriveRelatedCode.setText(StaffModels.normalizeNfc(preRelCode));
        }
        if (!preNote.isEmpty()) {
            etDriveNote.setText(StaffModels.normalizeMultilineNfc(preNote));
        }

        applyModeVisibility();
        refreshVoucherAndYearChips();
        refreshLiveDrivePathPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (awaitingExternalPickerOrCamera) {
            long awayMs = SystemClock.elapsedRealtime() - externalLaunchElapsedMs;
            awaitingExternalPickerOrCamera = false;
            if (awayMs < SecureSessionStore.DEFAULT_AUTO_LOCK_TIMEOUT_MS
                    && SecureSessionStore.hasActiveSession(this)) {
                SecureSessionStore.markUnlockedNow(this);
            }
        }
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
        refreshLiveDrivePathPreview();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!awaitingExternalPickerOrCamera) {
            SecureSessionStore.markAppBackgroundedNow(this);
        }
    }

    @Override
    protected void onDestroy() {
        ApkFileProvider.cleanTempCameraPhotos(this, null);
        recyclePreviewBitmapQuietly();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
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

    private void recyclePreviewBitmapQuietly() {
        if (ivVoucherPreview != null) {
            ivVoucherPreview.setImageBitmap(null);
        }
        if (previewThumbnailBitmap != null && !previewThumbnailBitmap.isRecycled()) {
            previewThumbnailBitmap.recycle();
        }
        previewThumbnailBitmap = null;
    }

    // =========================================================================
    // 1. Main Layout Construction (2 Integrated Modes: Tax Lookup + Drive Push)
    // =========================================================================
    private void buildScreenLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        // Corporate Top Header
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
        tvTitle.setText(isEn ? "Tax ID & Drive Vouchers" : "Tra MST & Chứng từ Drive");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setPadding(dp(10), 0, dp(6), 0);
        navRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSwitchEntityChip = createHeaderChip("⇄ Nam Thanh");
        btnSwitchEntityChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleActiveEntityWorkspace();
            }
        });
        navRow.addView(btnSwitchEntityChip);
        header.addView(navRow);

        tvHeaderEntityBadge = new TextView(this);
        tvHeaderEntityBadge.setTextColor(COLOR_GOLD);
        tvHeaderEntityBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvHeaderEntityBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeaderEntityBadge.setPadding(0, dp(7), 0, dp(8));
        header.addView(tvHeaderEntityBadge);

        // Dual Mode Switcher inside Header
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);

        btnModeTaxTab = new Button(this);
        btnModeTaxTab.setAllCaps(false);
        btnModeTaxTab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnModeTaxTab.setText(isEn ? "🏛️ 1. Tax / DVQHNS Lookup" : "🏛️ 1. Tra cứu & Chuẩn MST");
        btnModeTaxTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeMode = MODE_TAX_LOOKUP;
                applyModeVisibility();
            }
        });

        btnModeDriveTab = new Button(this);
        btnModeDriveTab.setAllCaps(false);
        btnModeDriveTab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnModeDriveTab.setText(isEn ? "📸 2. Snap BBNT -> Drive" : "📸 2. Chụp Chứng từ Drive");
        btnModeDriveTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeMode = MODE_DRIVE_UPLOAD;
                applyModeVisibility();
                refreshLiveDrivePathPreview();
            }
        });

        LinearLayout.LayoutParams lpTabL = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpTabL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpTabR = new LinearLayout.LayoutParams(0, dp(38), 1f);
        modeRow.addView(btnModeTaxTab, lpTabL);
        modeRow.addView(btnModeDriveTab, lpTabR);
        header.addView(modeRow);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressTop = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressTop.setIndeterminate(true);
        progressTop.setVisibility(View.GONE);
        root.addView(progressTop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout scrollBody = new LinearLayout(this);
        scrollBody.setOrientation(LinearLayout.VERTICAL);
        scrollBody.setPadding(dp(14), dp(12), dp(14), dp(28));

        tvFeedbackBanner = new TextView(this);
        tvFeedbackBanner.setVisibility(View.GONE);
        tvFeedbackBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvFeedbackBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lpBanner = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBanner.bottomMargin = dp(10);
        scrollBody.addView(tvFeedbackBanner, lpBanner);

        panelTaxLookup = buildTaxLookupPanel(isEn);
        panelDriveUpload = buildDriveUploadPanel(isEn);

        scrollBody.addView(panelTaxLookup);
        scrollBody.addView(panelDriveUpload);

        scroll.addView(scrollBody);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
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

    private void applyModeVisibility() {
        boolean isTax = (activeMode == MODE_TAX_LOOKUP);
        if (panelTaxLookup != null) {
            panelTaxLookup.setVisibility(isTax ? View.VISIBLE : View.GONE);
        }
        if (panelDriveUpload != null) {
            panelDriveUpload.setVisibility(isTax ? View.GONE : View.VISIBLE);
        }
        styleTopModeButton(btnModeTaxTab, isTax);
        styleTopModeButton(btnModeDriveTab, !isTax);
    }

    private void styleTopModeButton(Button btn, boolean active) {
        if (btn == null) {
            return;
        }
        if (active) {
            btn.setTextColor(COLOR_NAVY);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setBackground(roundedBox(COLOR_GOLD, 9, Color.WHITE, 1));
        } else {
            btn.setTextColor(Color.WHITE);
            btn.setTypeface(Typeface.DEFAULT);
            btn.setBackground(roundedBox(Color.parseColor("#185C7A"), 9, Color.parseColor("#4C90AE"), 1));
        }
    }

    private void refreshHeaderForSession(SecureSessionStore.StaffSession sess) {
        boolean isEn = StaffConfig.isEnglish(this);
        String modeTag = sess.offlineDemoMode
                ? (isEn ? " · [TEST MODE]" : " · [KIỂM THỬ]")
                : (isEn ? " · [LIVE SERVER]" : " · [MÁY CHỦ THẬT]");
        tvHeaderEntityBadge.setText("🏢 " + LegalInfo.getEntityDisplayName(sess.activeEntity)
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
            refreshLiveDrivePathPreview();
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
    // 2. Panel A: Tax ID / Hospital Budget Code (DVQHNS) Validator & NFC Lookup
    // =========================================================================
    private LinearLayout buildTaxLookupPanel(final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(15), dp(14), dp(15), dp(16));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn
                ? "🏛️ Vietnam Tax ID (Modulo-11) & Hospital DVQHNS Lookup"
                : "🏛️ Kiểm tra Cấu trúc & Tra cứu Nhanh MST / Mã ĐVQHNS");
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(isEn
                ? "Verifies 10-digit Enterprise MST, 13-digit Branch MST, 12-digit CCCD Tax ID, or 7-digit Public Hospital DVQHNS code and normalizes Unicode NFC for KCT E-Invoicing."
                : "Tự kiểm tra chữ số Modulo-11 (MST 10/13 số), MST cá nhân 12 số hoặc Mã ĐVQHNS 7 số của bệnh viện công lập và chuẩn hóa Unicode NFC phục vụ xuất Hóa đơn KCT / Hợp đồng.");
        tvSub.setTextColor(COLOR_TEXT_MUTED);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvSub.setPadding(0, dp(4), 0, dp(10));
        card.addView(tvSub);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        etTaxLookupCode = createInputBox(
                isEn ? "Enter 10/13/12/7-digit code" : "Nhập MST (10/13/12 số) hoặc ĐVQHNS (7 số)",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        etTaxLookupCode.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etTaxLookupCode.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                updateInstantModulo11Badge(s == null ? "" : s.toString(), isEn);
            }
        });
        inputRow.addView(etTaxLookupCode, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button btnPasteTax = createSecondaryBtn(isEn ? "📋 Paste" : "📋 Dán");
        LinearLayout.LayoutParams lpPaste = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        lpPaste.leftMargin = dp(6);
        btnPasteTax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clip = readClipboardText();
                if (clip.isEmpty()) {
                    Toast.makeText(DriveVoucherActivity.this,
                            isEn ? "Clipboard is empty." : "Bộ nhớ tạm đang trống.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                String extracted = extractSmartTaxOrDvqhnsFromText(clip);
                etTaxLookupCode.setText(extracted);
                etTaxLookupCode.setSelection(extracted.length());
                executeTaxDirectoryLookup();
            }
        });
        inputRow.addView(btnPasteTax, lpPaste);

        Button btnRunLookup = createPrimaryBtn(isEn ? "🔍 Lookup" : "🔍 Tra cứu", COLOR_TEAL);
        LinearLayout.LayoutParams lpLook = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        lpLook.leftMargin = dp(6);
        btnRunLookup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeTaxDirectoryLookup();
            }
        });
        inputRow.addView(btnRunLookup, lpLook);
        card.addView(inputRow);

        tvTaxChecksumStatus = new TextView(this);
        tvTaxChecksumStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvTaxChecksumStatus.setPadding(dp(10), dp(7), dp(10), dp(7));
        tvTaxChecksumStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpChk = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpChk.topMargin = dp(7);
        card.addView(tvTaxChecksumStatus, lpChk);

        // Quick Sample Chips Row
        TextView tvSampleLbl = createFieldLabel(isEn
                ? "Quick Sample Lookup (1-Tap Test):"
                : "Chạm thử nghiệm nhanh các Mã chuẩn trong danh bạ:");
        card.addView(tvSampleLbl);

        HorizontalScrollView sampleScroll = new HorizontalScrollView(this);
        sampleScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sampleRow = new LinearLayout(this);
        sampleRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] samples = new String[][]{
                {"0319261380", "0319261380 · PK Ánh Sáng"},
                {"1056421", "1056421 · BV Linh Xuân"},
                {"5901191207", "5901191207 · VIECAM"},
                {"0317818605", "0317818605 · An Nguyên"},
                {"0318438162", "0318438162 · Nam Thanh"}
        };
        for (int i = 0; i < samples.length; i++) {
            final String codeVal = samples[i][0];
            Button chip = createSecondaryBtn(samples[i][1]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (i < samples.length - 1) {
                lpS.rightMargin = dp(6);
            }
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    etTaxLookupCode.setText(codeVal);
                    executeTaxDirectoryLookup();
                }
            });
            sampleRow.addView(chip, lpS);
        }
        sampleScroll.addView(sampleRow);
        card.addView(sampleScroll);

        // Editable NFC Corporate Profile Output
        LinearLayout nameLabelRow = new LinearLayout(this);
        nameLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        nameLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lblComp = createFieldLabel(isEn
                ? "Legal Entity / Hospital Name (UPPERCASE NFC):"
                : "Tên Pháp nhân / Đơn vị xuất Hóa đơn (IN HOA NFC):");
        nameLabelRow.addView(lblComp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnNfcUpper = createSecondaryBtn("Aa NFC");
        btnNfcUpper.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
        btnNfcUpper.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clean = StaffModels.normalizeNfc(etTaxCompanyUpper.getText().toString())
                        .toUpperCase(Locale.getDefault());
                etTaxCompanyUpper.setText(clean);
                etTaxAddress.setText(StaffModels.normalizeNfc(etTaxAddress.getText().toString()));
                Toast.makeText(DriveVoucherActivity.this,
                        isEn ? "Normalized Unicode NFC!" : "Đã chuẩn hóa tiếng Việt Unicode NFC!",
                        Toast.LENGTH_SHORT).show();
            }
        });
        nameLabelRow.addView(btnNfcUpper, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
        card.addView(nameLabelRow);

        etTaxCompanyUpper = createInputBox(
                isEn ? "COMPANY / HOSPITAL LEGAL NAME" : "CÔNG TY / BỆNH VIỆN / PHÒNG KHÁM...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
                false
        );
        card.addView(etTaxCompanyUpper);

        card.addView(createFieldLabel(isEn ? "Registered Tax Address:" : "Địa chỉ đăng ký thuế / Trụ sở:"));
        etTaxAddress = createInputBox(
                isEn ? "Registered address for KCT E-Invoice" : "Địa chỉ ghi trên Hóa đơn điện tử KCT / Hợp đồng",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                true
        );
        card.addView(etTaxAddress);

        card.addView(createFieldLabel(isEn ? "Legal Representative (optional):" : "Người đại diện pháp luật (tùy chọn):"));
        etTaxRepresentative = createInputBox(
                isEn ? "Director / Doctor in charge" : "Giám đốc / Bác sĩ phụ trách",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        card.addView(etTaxRepresentative);

        // Action Buttons on Verified Tax Profile
        Button btnCopyKctBlock = createSecondaryBtn(isEn
                ? "📋 Copy Verified Billing Info for Zalo / Accounting"
                : "📋 Chép Khối Thông tin Xuất Hóa đơn KCT gửi Zalo");
        LinearLayout.LayoutParams lpAct1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpAct1.topMargin = dp(12);
        btnCopyKctBlock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String code = StaffModels.normalizeTaxOrDvqhns(etTaxLookupCode.getText().toString());
                String comp = StaffModels.normalizeNfc(etTaxCompanyUpper.getText().toString()).toUpperCase(Locale.getDefault());
                String addr = StaffModels.normalizeNfc(etTaxAddress.getText().toString());
                String rep = StaffModels.normalizeNfc(etTaxRepresentative.getText().toString());
                if (code.isEmpty() && comp.isEmpty()) {
                    Toast.makeText(DriveVoucherActivity.this,
                            isEn ? "Lookup or enter Tax ID first." : "Vui lòng tra cứu hoặc nhập MST / Tên đơn vị trước.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder sb = new StringBuilder();
                sb.append("THÔNG TIN XUẤT HÓA ĐƠN ĐIỆN TỬ (KCT):\n");
                if (!comp.isEmpty()) {
                    sb.append("• Đơn vị: ").append(comp).append("\n");
                }
                if (!code.isEmpty()) {
                    sb.append("• Mã số thuế / ĐVQHNS: ").append(code).append("\n");
                }
                if (!addr.isEmpty()) {
                    sb.append("• Địa chỉ: ").append(addr).append("\n");
                }
                if (!rep.isEmpty()) {
                    sb.append("• Đại diện: ").append(rep);
                }
                copyToClipboard("AnNguyen_Tax_Profile", sb.toString().trim(),
                        isEn ? "Copied KCT billing profile!" : "Đã chép thông tin xuất hóa đơn KCT!");
            }
        });
        card.addView(btnCopyKctBlock, lpAct1);

        Button btnUseForDrive = createPrimaryBtn(isEn
                ? "📸 Use This Customer -> Snap Voucher to Google Drive"
                : "📸 Đẩy Chứng từ BBNT / Serial cho Đơn vị này lên Drive", COLOR_NAVY);
        LinearLayout.LayoutParams lpAct2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lpAct2.topMargin = dp(8);
        btnUseForDrive.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String code = StaffModels.normalizeTaxOrDvqhns(etTaxLookupCode.getText().toString());
                String comp = StaffModels.normalizeNfc(etTaxCompanyUpper.getText().toString()).toUpperCase(Locale.getDefault());
                if (!code.isEmpty()) {
                    etDriveTaxId.setText(code);
                }
                if (!comp.isEmpty()) {
                    etDriveCustomerName.setText(comp);
                }
                activeMode = MODE_DRIVE_UPLOAD;
                applyModeVisibility();
                refreshLiveDrivePathPreview();
            }
        });
        card.addView(btnUseForDrive, lpAct2);

        Button btnJumpQueue = createSecondaryBtn(isEn
                ? "🔎 Search This Tax ID in Requests_Queue / Batches"
                : "🔎 Mở Tra cứu Hồ sơ Bản quyền của Mã số thuế này");
        LinearLayout.LayoutParams lpAct3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpAct3.topMargin = dp(8);
        btnJumpQueue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String q = StaffModels.normalizeTaxOrDvqhns(etTaxLookupCode.getText().toString());
                if (q.isEmpty()) {
                    q = StaffModels.normalizeNfc(etTaxCompanyUpper.getText().toString());
                }
                Intent i = new Intent(DriveVoucherActivity.this, CsTechLookupActivity.class);
                i.putExtra(CsTechLookupActivity.EXTRA_INITIAL_TAB, CsTechLookupActivity.TAB_ALL_QUEUE);
                i.putExtra(CsTechLookupActivity.EXTRA_INITIAL_QUERY, q);
                startActivity(i);
            }
        });
        card.addView(btnJumpQueue, lpAct3);

        return card;
    }

    private void updateInstantModulo11Badge(String rawInput, boolean isEn) {
        if (tvTaxChecksumStatus == null) {
            return;
        }
        String trimmed = rawInput == null ? "" : rawInput.trim();
        if (trimmed.isEmpty()) {
            tvTaxChecksumStatus.setVisibility(View.GONE);
            return;
        }
        StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(trimmed, isEn);
        tvTaxChecksumStatus.setVisibility(View.VISIBLE);
        tvTaxChecksumStatus.setText((chk.valid ? "✓ " : "⚠ ") + chk.message);
        tvTaxChecksumStatus.setTextColor(chk.valid ? COLOR_SUCCESS : COLOR_WARN);
        tvTaxChecksumStatus.setBackground(roundedBox(
                chk.valid ? Color.parseColor("#ECFDF3") : Color.parseColor("#FFFAEB"),
                8,
                chk.valid ? Color.parseColor("#75E0A7") : Color.parseColor("#FEC84B"),
                1
        ));
    }

    private void executeTaxDirectoryLookup() {
        if (busyNetworkOrMedia) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        final String rawCode = etTaxLookupCode.getText().toString().trim();
        StaffModels.TaxFormatCheck localCheck = StaffModels.validateVietnamTaxOrDvqhns(rawCode, isEn);
        updateInstantModulo11Badge(rawCode, isEn);
        if (!localCheck.valid) {
            showFeedback(localCheck.message, true);
            return;
        }

        busyNetworkOrMedia = true;
        progressTop.setVisibility(View.VISIBLE);
        tvFeedbackBanner.setVisibility(View.GONE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.TaxLookupResult res =
                        RelayApiClient.lookupCustomerTaxId(DriveVoucherActivity.this, sess, rawCode, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetworkOrMedia = false;
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);
                        if (res.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(DriveVoucherActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        if (!res.normalizedTaxId.isEmpty()) {
                            etTaxLookupCode.setText(res.normalizedTaxId);
                            etTaxLookupCode.setSelection(res.normalizedTaxId.length());
                        }
                        if (!res.companyNameUpper.isEmpty()) {
                            etTaxCompanyUpper.setText(res.companyNameUpper);
                        }
                        if (!res.registeredAddress.isEmpty()) {
                            etTaxAddress.setText(res.registeredAddress);
                        }
                        if (!res.representative.isEmpty()) {
                            etTaxRepresentative.setText(res.representative);
                        }
                        showFeedback(res.message
                                + (res.sourceLabel.isEmpty() ? "" : (" [" + res.sourceLabel + "]")), !res.validFormat);
                    }
                });
            }
        });
    }

    private String extractSmartTaxOrDvqhnsFromText(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return "";
        }
        Matcher m13 = BRANCH_13_PATTERN.matcher(rawText);
        while (m13.find()) {
            String cand = m13.group(1);
            StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(cand, false);
            if (chk.valid) {
                return chk.normalizedCode;
            }
        }
        String firstDigitsFallback = "";
        Matcher mDigits = DIGIT_TOKEN_PATTERN.matcher(rawText);
        while (mDigits.find()) {
            String cand = mDigits.group(1);
            if (firstDigitsFallback.isEmpty()) {
                firstDigitsFallback = cand;
            }
            StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(cand, false);
            if (chk.valid) {
                return chk.normalizedCode;
            }
        }
        return firstDigitsFallback.isEmpty() ? StaffModels.normalizeTaxOrDvqhns(rawText) : firstDigitsFallback;
    }

    // =========================================================================
    // 3. Panel B: Snap BBNT / Serial Stamp / Pick PDF -> Google Drive Tree
    // =========================================================================
    private LinearLayout buildDriveUploadPanel(final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(15), dp(14), dp(15), dp(16));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn
                ? "📸 Snap BBNT / Serial Stamp Straight to Google Drive"
                : "📸 Chụp BBNT / Tem Serial Đẩy Thẳng Cây Thư mục Drive");
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(isEn
                ? "Uses standard OS Camera & Photos permissions. Automatically downscales & compresses photos in RAM (~200–450 KB) and files into Entity -> Year -> Customer on Google Drive."
                : "Sử dụng quyền Máy ảnh & Ảnh chứng từ chuẩn hệ điều hành. Tự thu phóng rõ chữ A4 & nén JPEG ngay trên RAM (~200–450 KB) rồi đẩy thẳng vào thư mục Công ty ➔ Năm ➔ Khách hàng.");
        tvSub.setTextColor(COLOR_TEXT_MUTED);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvSub.setPadding(0, dp(4), 0, dp(10));
        card.addView(tvSub);

        Button btnPickExistingCust = createSecondaryBtn(isEn
                ? "🏥 Quick-Fill Customer from Open Queue / Serial Warranty"
                : "🏥 Chọn nhanh Khách hàng từ Hồ sơ Bản quyền / Bảo hành");
        btnPickExistingCust.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQuickCustomerPickerDialog(isEn);
            }
        });
        card.addView(btnPickExistingCust, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        // Voucher Type Horizontal Chips
        card.addView(createFieldLabel(isEn ? "1. Select Document / Voucher Type:" : "1. Chọn Loại Chứng từ Lưu trữ:"));
        HorizontalScrollView vtScroll = new HorizontalScrollView(this);
        vtScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout vtRow = new LinearLayout(this);
        vtRow.setOrientation(LinearLayout.HORIZONTAL);

        String[] vtShortLabels = isEn
                ? new String[]{"📄 BBNT Handover", "🔖 Serial Stamp", "💳 Payment UNC", "📑 Signed Contract", "🛠️ Warranty"}
                : new String[]{"📄 Biên bản BBNT", "🔖 Tem Serial", "💳 Phiếu thu / UNC", "📑 Hợp đồng ký", "🛠️ Hồ sơ BH"};

        for (int i = 0; i < voucherTypeCodes.length; i++) {
            final String code = voucherTypeCodes[i];
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setText(vtShortLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
            chip.setPadding(dp(11), dp(2), dp(11), dp(2));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedVoucherType = code;
                    refreshVoucherAndYearChips();
                    refreshLiveDrivePathPreview();
                }
            });
            LinearLayout.LayoutParams lpVt = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(35));
            if (i < voucherTypeCodes.length - 1) {
                lpVt.rightMargin = dp(6);
            }
            voucherTypeChips[i] = chip;
            vtRow.addView(chip, lpVt);
        }
        vtScroll.addView(vtRow);
        card.addView(vtScroll);

        // Fiscal Year Chips
        card.addView(createFieldLabel(isEn ? "2. Fiscal Year Folder:" : "2. Năm Hồ sơ Tài chính:"));
        LinearLayout yrRow = new LinearLayout(this);
        yrRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < yearValues.length; i++) {
            final String yr = yearValues[i];
            Button bYr = new Button(this);
            bYr.setAllCaps(false);
            bYr.setText("📅 " + yr);
            bYr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            bYr.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedFiscalYear = yr;
                    refreshVoucherAndYearChips();
                    refreshLiveDrivePathPreview();
                }
            });
            LinearLayout.LayoutParams lpY = new LinearLayout.LayoutParams(0, dp(35), 1f);
            if (i < yearValues.length - 1) {
                lpY.rightMargin = dp(6);
            }
            yearChips[i] = bYr;
            yrRow.addView(bYr, lpY);
        }
        card.addView(yrRow);

        // Customer Tax ID + Inline Auto-Fill Name Button
        card.addView(createFieldLabel(isEn
                ? "3. Customer Tax ID / DVQHNS (optional — prefixes folder name):"
                : "3. MST / Mã ĐVQHNS Khách hàng (nếu có — giúp đặt tên thư mục chuẩn):"));
        LinearLayout driveTaxRow = new LinearLayout(this);
        driveTaxRow.setOrientation(LinearLayout.HORIZONTAL);
        etDriveTaxId = createInputBox("VD: 0319261380 / 1056421", InputType.TYPE_CLASS_TEXT, false);
        etDriveTaxId.setTypeface(Typeface.MONOSPACE);
        TextWatcher pathWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                refreshLiveDrivePathPreview();
            }
        };
        etDriveTaxId.addTextChangedListener(pathWatcher);
        driveTaxRow.addView(etDriveTaxId, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button btnAutoNameFromTax = createSecondaryBtn(isEn ? "🔍 Fill Name" : "🔍 Điền Tên");
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lpAuto.leftMargin = dp(6);
        btnAutoNameFromTax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lookupTaxIntoDriveForm();
            }
        });
        driveTaxRow.addView(btnAutoNameFromTax, lpAuto);
        card.addView(driveTaxRow);

        card.addView(createFieldLabel(isEn
                ? "4. Customer / Clinic / Hospital Name (*):"
                : "4. Tên Khách hàng / Phòng khám / Bệnh viện (*):"));
        etDriveCustomerName = createInputBox(
                isEn ? "Required for customer folder on Google Drive" : "Nhập tên đơn vị để tạo thư mục Khách hàng trên Drive",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        etDriveCustomerName.addTextChangedListener(pathWatcher);
        card.addView(etDriveCustomerName);

        card.addView(createFieldLabel(isEn
                ? "5. Reference Code (ANM-..., Serial SN-..., or Contract No):"
                : "5. Mã tham chiếu (Mã máy ANM-..., Số Serial SN-... hoặc Số HĐ):"));
        etDriveRelatedCode = createInputBox(
                "VD: ANM-8C41-2B9E-7710 / SN-CV26-884102",
                InputType.TYPE_CLASS_TEXT,
                false
        );
        etDriveRelatedCode.setTypeface(Typeface.MONOSPACE);
        etDriveRelatedCode.addTextChangedListener(pathWatcher);
        card.addView(etDriveRelatedCode);

        card.addView(createFieldLabel(isEn ? "6. Internal Voucher Note (optional):" : "6. Ghi chú hồ sơ / Người bàn giao (tùy chọn):"));
        etDriveNote = createInputBox(
                isEn ? "e.g. Handed over 03 AIO monitors at Eye Dept..." : "VD: Đã ký nhận đủ BBNT & chụp tem Serial máy tại Khoa Mắt...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                true
        );
        card.addView(etDriveNote);

        // Live Google Drive Folder Routing Preview Box
        tvDrivePathPreview = new TextView(this);
        tvDrivePathPreview.setTextColor(COLOR_NAVY);
        tvDrivePathPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvDrivePathPreview.setTypeface(Typeface.MONOSPACE);
        tvDrivePathPreview.setBackground(roundedBox(Color.parseColor("#EDF7F9"), 10, Color.parseColor("#A7D8E2"), 1));
        tvDrivePathPreview.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lpTree = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTree.topMargin = dp(10);
        lpTree.bottomMargin = dp(10);
        card.addView(tvDrivePathPreview, lpTree);

        // Capture Camera & File Picker Row
        LinearLayout captureRow = new LinearLayout(this);
        captureRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnSnapCamera = createPrimaryBtn(
                isEn ? "📸 Snap Photo" : "📸 Chụp Ảnh Chứng từ",
                COLOR_TEAL
        );
        btnSnapCamera.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchSystemCameraCapture(isEn);
            }
        });

        Button btnPickFile = createSecondaryBtn(
                isEn ? "📁 Pick Image / PDF" : "📁 Chọn Ảnh / PDF"
        );
        btnPickFile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchSystemDocumentPicker(isEn);
            }
        });

        LinearLayout.LayoutParams lpCapL = new LinearLayout.LayoutParams(0, dp(44), 1.08f);
        lpCapL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpCapR = new LinearLayout.LayoutParams(0, dp(44), 0.92f);
        captureRow.addView(btnSnapCamera, lpCapL);
        captureRow.addView(btnPickFile, lpCapR);
        card.addView(captureRow);

        // Thumbnail & RAM Compression Stats Card
        LinearLayout mediaBox = new LinearLayout(this);
        mediaBox.setOrientation(LinearLayout.VERTICAL);
        mediaBox.setGravity(Gravity.CENTER_HORIZONTAL);
        mediaBox.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#D5E1E8"), 1));
        mediaBox.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lpMedia = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMedia.topMargin = dp(10);
        lpMedia.bottomMargin = dp(12);
        mediaBox.setLayoutParams(lpMedia);

        ivVoucherPreview = new ImageView(this);
        ivVoucherPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ivVoucherPreview.setAdjustViewBounds(true);
        ivVoucherPreview.setMaxHeight(dp(210));
        ivVoucherPreview.setVisibility(View.GONE);
        mediaBox.addView(ivVoucherPreview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvMediaStatsLabel = new TextView(this);
        tvMediaStatsLabel.setGravity(Gravity.CENTER);
        tvMediaStatsLabel.setTextColor(COLOR_TEXT_MUTED);
        tvMediaStatsLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvMediaStatsLabel.setText(isEn
                ? "No photo or PDF attached yet. Tap 'Snap Photo' or 'Pick Image / PDF' above."
                : "Chưa có ảnh hoặc tệp PDF đính kèm. Bấm 'Chụp Ảnh Chứng từ' hoặc 'Chọn Ảnh / PDF' ở trên.");
        mediaBox.addView(tvMediaStatsLabel);
        card.addView(mediaBox);

        // Primary Push to Google Drive Button
        btnUploadToDrive = createPrimaryBtn(
                isEn ? "☁️ PUSH VOUCHER STRAIGHT TO GOOGLE DRIVE"
                        : "☁️ ĐẨY CHỨNG TỪ THẲNG LÊN GOOGLE DRIVE CÔNG TY",
                COLOR_NAVY
        );
        btnUploadToDrive.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeUploadVoucherToDrive();
            }
        });
        card.addView(btnUploadToDrive, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Session Upload History Container
        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpHist = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHist.topMargin = dp(12);
        card.addView(historyContainer, lpHist);

        return card;
    }

    private void refreshVoucherAndYearChips() {
        for (int i = 0; i < voucherTypeChips.length; i++) {
            Button b = voucherTypeChips[i];
            if (b == null) {
                continue;
            }
            styleSelectableChip(b, voucherTypeCodes[i].equals(selectedVoucherType));
        }
        for (int i = 0; i < yearChips.length; i++) {
            Button b = yearChips[i];
            if (b == null) {
                continue;
            }
            styleSelectableChip(b, yearValues[i].equals(selectedFiscalYear));
        }
    }

    private void styleSelectableChip(Button b, boolean selected) {
        if (selected) {
            b.setTextColor(Color.WHITE);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
        } else {
            b.setTextColor(COLOR_TEXT_DARK);
            b.setTypeface(Typeface.DEFAULT);
            b.setBackground(roundedBox(Color.parseColor("#F3F7F9"), 9, Color.parseColor("#C6D5DC"), 1));
        }
    }

    private String composeStandardVoucherFileName() {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        String rel = etDriveRelatedCode == null ? "" : StaffModels.normalizeNfc(etDriveRelatedCode.getText().toString());
        String cleanRel = rel.replaceAll("[^A-Za-z0-9_-]", "");
        if (cleanRel.length() > 24) {
            cleanRel = cleanRel.substring(0, 24);
        }
        String ext = (preparedExtension == null || preparedExtension.isEmpty()) ? ".jpg" : preparedExtension;
        if (cleanRel.isEmpty()) {
            return selectedVoucherType + "_" + ts + ext;
        }
        return selectedVoucherType + "_" + cleanRel + "_" + ts + ext;
    }

    private void refreshLiveDrivePathPreview() {
        if (tvDrivePathPreview == null) {
            return;
        }
        boolean isEn = StaffConfig.isEnglish(this);
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        String entity = sess != null ? sess.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        String cust = etDriveCustomerName == null ? "" : etDriveCustomerName.getText().toString().trim();
        String tax = etDriveTaxId == null ? "" : etDriveTaxId.getText().toString().trim();
        if (cust.isEmpty()) {
            cust = isEn ? "<Customer_Folder>" : "<Tên_Đơn_Vị_Khách_Hàng>";
        }

        StaffModels.DriveVoucherUploadRequest previewReq = new StaffModels.DriveVoucherUploadRequest(
                entity,
                selectedFiscalYear,
                cust,
                tax,
                selectedVoucherType,
                etDriveRelatedCode == null ? "" : etDriveRelatedCode.getText().toString(),
                composeStandardVoucherFileName(),
                preparedMimeType,
                "",
                preparedMediaBytes,
                ""
        );

        String header = isEn ? "📂 Target Google Drive Routing:" : "📂 Đường dẫn Thư mục Google Drive Đích:";
        tvDrivePathPreview.setText(header
                + "\n" + previewReq.buildTargetDriveTreePreview()
                + "\n📄 " + previewReq.fileName);
    }

    private void lookupTaxIntoDriveForm() {
        if (busyNetworkOrMedia) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final String rawTax = etDriveTaxId.getText().toString().trim();
        StaffModels.TaxFormatCheck chk = StaffModels.validateVietnamTaxOrDvqhns(rawTax, isEn);
        if (!chk.valid) {
            showFeedback(chk.message, true);
            return;
        }

        busyNetworkOrMedia = true;
        progressTop.setVisibility(View.VISIBLE);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.TaxLookupResult res =
                        RelayApiClient.lookupCustomerTaxId(DriveVoucherActivity.this, sess, rawTax, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetworkOrMedia = false;
                        if (isFinishing()) {
                            return;
                        }
                        progressTop.setVisibility(View.GONE);
                        if (!res.normalizedTaxId.isEmpty()) {
                            etDriveTaxId.setText(res.normalizedTaxId);
                        }
                        if (!res.companyNameUpper.isEmpty()) {
                            etDriveCustomerName.setText(res.companyNameUpper);
                        }
                        refreshLiveDrivePathPreview();
                        showFeedback(res.message, !res.validFormat);
                    }
                });
            }
        });
    }

    private void showQuickCustomerPickerDialog(final boolean isEn) {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        StaffModels.CsTechWorkspaceSnapshot snap = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);
        if (snap == null) {
            progressTop.setVisibility(View.VISIBLE);
            ioExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final StaffModels.CsTechWorkspaceSnapshot loaded =
                            RelayApiClient.fetchCsTechWorkspace(DriveVoucherActivity.this, sess, sess.activeEntity, false, isEn);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) {
                                return;
                            }
                            progressTop.setVisibility(View.GONE);
                            presentCustomerPickerFromSnapshot(loaded, isEn);
                        }
                    });
                }
            });
            return;
        }
        presentCustomerPickerFromSnapshot(snap, isEn);
    }

    private void presentCustomerPickerFromSnapshot(
            StaffModels.CsTechWorkspaceSnapshot snap,
            final boolean isEn) {

        if (snap == null || !snap.ok) {
            Toast.makeText(this,
                    isEn ? "No open workspace records available." : "Chưa tải được danh sách hồ sơ đang mở.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        // Map key -> [customerName, taxId, relatedCode, suggestedVoucherType]
        final Map<String, String[]> candidates = new LinkedHashMap<String, String[]>();
        for (StaffModels.LicenseRequestItem r : snap.requests) {
            if (!r.customerName.isEmpty()) {
                String label = "📋 " + r.customerName + "\n   " + r.deviceCode
                        + (r.taxId.isEmpty() ? "" : (" · MST " + r.taxId));
                candidates.put(label, new String[]{r.customerName, r.taxId, r.deviceCode, StaffModels.VOUCHER_BBNT});
            }
        }
        for (StaffModels.EquipmentWarrantyItem w : snap.warranties) {
            if (!w.customerName.isEmpty()) {
                String label = "🔖 " + w.customerName + "\n   Serial: " + w.serialNumber
                        + (w.contractNo.isEmpty() ? "" : (" · " + w.contractNo));
                candidates.put(label, new String[]{w.customerName, "", w.serialNumber, StaffModels.VOUCHER_SERIAL});
            }
        }
        for (StaffModels.BatchContractItem b : snap.batches) {
            if (!b.customerName.isEmpty()) {
                String label = "🏥 " + b.customerName + "\n   " + b.batchCode
                        + (b.taxId.isEmpty() ? "" : (" · MST " + b.taxId));
                candidates.put(label, new String[]{b.customerName, b.taxId, b.batchCode, StaffModels.VOUCHER_CONTRACT});
            }
        }

        if (candidates.isEmpty()) {
            Toast.makeText(this,
                    isEn ? "No customer records in active entity." : "Chưa có hồ sơ khách hàng trong pháp nhân đang mở.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final String[] displayItems = candidates.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "🏥 Select Customer from Workspace" : "🏥 Chọn Khách hàng từ Hồ sơ đang mở")
                .setItems(displayItems, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String[] vals = candidates.get(displayItems[which]);
                        if (vals != null) {
                            etDriveCustomerName.setText(vals[0]);
                            if (!vals[1].isEmpty()) {
                                etDriveTaxId.setText(vals[1]);
                            }
                            etDriveRelatedCode.setText(vals[2]);
                            selectedVoucherType = vals[3];
                            refreshVoucherAndYearChips();
                            refreshLiveDrivePathPreview();
                        }
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    // =========================================================================
    // 4. OS Runtime-Verified System Camera & File Picker + RAM JPEG Compression
    // =========================================================================
    private void launchSystemCameraCapture(boolean isEn) {
        if (busyNetworkOrMedia) {
            return;
        }
        if (!AppPermissionsHelper.hasCameraPermission(this)) {
            awaitingExternalPickerOrCamera = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            AppPermissionsHelper.ensureCameraPermissionOrRequest(this);
            return;
        }
        openVerifiedCameraIntent(isEn);
    }

    private void openVerifiedCameraIntent(boolean isEn) {
        try {
            ApkFileProvider.cleanTempCameraPhotos(this, null);
            pendingCameraTempFile = ApkFileProvider.createTempCameraPhotoFile(this);
            Intent camIntent = ApkFileProvider.buildSystemCameraCaptureIntent(this, pendingCameraTempFile);
            awaitingExternalPickerOrCamera = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            startActivityForResult(camIntent, REQ_CAPTURE_PHOTO);
        } catch (IOException | ActivityNotFoundException | SecurityException ex) {
            awaitingExternalPickerOrCamera = false;
            showFeedback((isEn ? "Cannot open system Camera: " : "Không mở được ứng dụng Camera trên máy: ")
                    + ex.getMessage(), true);
        }
    }

    private void launchSystemDocumentPicker(boolean isEn) {
        if (busyNetworkOrMedia) {
            return;
        }
        if (!AppPermissionsHelper.hasMediaReadPermission(this)) {
            awaitingExternalPickerOrCamera = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            AppPermissionsHelper.ensureMediaPermissionOrRequest(this);
            return;
        }
        openSystemDocumentChooser(isEn);
    }

    private void openSystemDocumentChooser(boolean isEn) {
        try {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("*/*");
            pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            awaitingExternalPickerOrCamera = true;
            externalLaunchElapsedMs = SystemClock.elapsedRealtime();
            startActivityForResult(
                    Intent.createChooser(pick, isEn ? "Select Voucher Photo or PDF" : "Chọn Ảnh chứng từ hoặc tệp PDF"),
                    REQ_PICK_DOCUMENT
            );
        } catch (ActivityNotFoundException ex) {
            awaitingExternalPickerOrCamera = false;
            showFeedback((isEn ? "No file picker found: " : "Thiết bị không có trình chọn tệp: ") + ex.getMessage(), true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        awaitingExternalPickerOrCamera = false;
        boolean isEn = StaffConfig.isEnglish(this);
        boolean granted = (grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED);

        if (requestCode == AppPermissionsHelper.REQ_CAMERA_FOR_VOUCHER) {
            if (granted || AppPermissionsHelper.hasCameraPermission(this)) {
                openVerifiedCameraIntent(isEn);
            } else {
                showFeedback(isEn
                        ? "Camera permission denied. Please allow Camera access in Settings to capture BBNT / Serial."
                        : "Chưa cấp quyền Máy ảnh. Vui lòng bấm Cho phép quyền Máy ảnh để chụp BBNT / Tem Serial.",
                        true);
            }
        } else if (requestCode == AppPermissionsHelper.REQ_MEDIA_FOR_VOUCHER) {
            openSystemDocumentChooser(isEn);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        awaitingExternalPickerOrCamera = false;
        final boolean isEn = StaffConfig.isEnglish(this);

        if (resultCode != RESULT_OK) {
            return;
        }

        if (requestCode == REQ_CAPTURE_PHOTO) {
            final File capturedFile = pendingCameraTempFile;
            Bitmap fallbackExtraBmp = null;
            if ((capturedFile == null || !capturedFile.isFile() || capturedFile.length() < 128L)
                    && data != null && data.getExtras() != null) {
                Object rawExtra = data.getExtras().get("data");
                if (rawExtra instanceof Bitmap) {
                    fallbackExtraBmp = (Bitmap) rawExtra;
                }
            }
            processCameraCaptureAsync(capturedFile, fallbackExtraBmp, isEn);
        } else if (requestCode == REQ_PICK_DOCUMENT) {
            Uri pickedUri = (data != null) ? data.getData() : null;
            if (pickedUri != null) {
                processPickedUriAsync(pickedUri, isEn);
            }
        }
    }

    private void processCameraCaptureAsync(
            final File capturedFile,
            final Bitmap fallbackBitmap,
            final boolean isEn) {

        busyNetworkOrMedia = true;
        progressTop.setVisibility(View.VISIBLE);
        tvFeedbackBanner.setVisibility(View.GONE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] rawJpegBytes;
                    if (capturedFile != null && capturedFile.isFile() && capturedFile.length() >= 128L) {
                        rawJpegBytes = readFileBytesBounded(capturedFile, MAX_RAW_IMAGE_STREAM_BYTES);
                    } else if (fallbackBitmap != null) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        fallbackBitmap.compress(Bitmap.CompressFormat.JPEG, 90, bos);
                        rawJpegBytes = bos.toByteArray();
                    } else {
                        throw new IOException(isEn
                                ? "Camera returned empty image buffer."
                                : "Ứng dụng Camera không trả về dữ liệu ảnh chụp.");
                    }

                    final CompressedImageBundle bundle = compressDocumentImageOnRam(rawJpegBytes);
                    ApkFileProvider.cleanTempCameraPhotos(DriveVoucherActivity.this, null);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyNetworkOrMedia = false;
                            if (isFinishing()) {
                                bundle.recycleThumb();
                                return;
                            }
                            progressTop.setVisibility(View.GONE);
                            applyPreparedImageBundle(bundle, "Camera_Capture.jpg", isEn);
                        }
                    });
                } catch (final IOException | SecurityException ex) {
                    ApkFileProvider.cleanTempCameraPhotos(DriveVoucherActivity.this, null);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyNetworkOrMedia = false;
                            if (isFinishing()) {
                                return;
                            }
                            progressTop.setVisibility(View.GONE);
                            showFeedback((isEn ? "Photo processing failed: " : "Lỗi xử lý ảnh chụp: ") + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void processPickedUriAsync(final Uri uri, final boolean isEn) {
        busyNetworkOrMedia = true;
        progressTop.setVisibility(View.VISIBLE);
        tvFeedbackBanner.setVisibility(View.GONE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ContentResolver cr = getContentResolver();
                    String detectedMime = cr.getType(uri);
                    String dispName = queryDisplayName(cr, uri);
                    boolean isPdf = (detectedMime != null && detectedMime.toLowerCase(Locale.US).contains("pdf"))
                            || dispName.toLowerCase(Locale.US).endsWith(".pdf");

                    if (isPdf) {
                        final byte[] pdfBytes;
                        try (InputStream is = cr.openInputStream(uri)) {
                            pdfBytes = readStreamBytesBounded(is, MAX_PDF_UPLOAD_BYTES);
                        }
                        if (pdfBytes.length < 32) {
                            throw new IOException(isEn ? "Selected PDF is empty." : "Tệp PDF được chọn bị rỗng.");
                        }
                        final String b64 = Base64.encodeToString(pdfBytes, Base64.NO_WRAP);
                        final String finalName = dispName.isEmpty() ? "Voucher.pdf" : dispName;

                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                busyNetworkOrMedia = false;
                                if (isFinishing()) {
                                    return;
                                }
                                progressTop.setVisibility(View.GONE);
                                recyclePreviewBitmapQuietly();
                                ivVoucherPreview.setVisibility(View.GONE);

                                preparedBase64 = b64;
                                preparedMimeType = "application/pdf";
                                preparedExtension = ".pdf";
                                preparedSourceName = finalName;
                                originalMediaBytes = pdfBytes.length;
                                preparedMediaBytes = pdfBytes.length;
                                preparedImgWidth = 0;
                                preparedImgHeight = 0;

                                tvMediaStatsLabel.setTextColor(COLOR_SUCCESS);
                                tvMediaStatsLabel.setText("📑 PDF: " + finalName + " (" + formatByteSize(pdfBytes.length) + ")\n"
                                        + (isEn ? "Ready to push straight to Google Drive."
                                        : "Đã nạp vào bộ đệm RAM — Sẵn sàng đẩy lên Google Drive."));
                                refreshLiveDrivePathPreview();
                            }
                        });
                        return;
                    }

                    final byte[] rawImgBytes;
                    try (InputStream is = cr.openInputStream(uri)) {
                        rawImgBytes = readStreamBytesBounded(is, MAX_RAW_IMAGE_STREAM_BYTES);
                    }
                    final CompressedImageBundle bundle = compressDocumentImageOnRam(rawImgBytes);
                    final String finalImgName = dispName.isEmpty() ? "Selected_Image.jpg" : dispName;

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyNetworkOrMedia = false;
                            if (isFinishing()) {
                                bundle.recycleThumb();
                                return;
                            }
                            progressTop.setVisibility(View.GONE);
                            applyPreparedImageBundle(bundle, finalImgName, isEn);
                        }
                    });

                } catch (final IOException | SecurityException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busyNetworkOrMedia = false;
                            if (isFinishing()) {
                                return;
                            }
                            progressTop.setVisibility(View.GONE);
                            showFeedback((isEn ? "Cannot load selected file: " : "Không đọc được tệp đã chọn: ")
                                    + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void applyPreparedImageBundle(CompressedImageBundle bundle, String sourceLabel, boolean isEn) {
        recyclePreviewBitmapQuietly();
        previewThumbnailBitmap = bundle.previewThumb;
        if (previewThumbnailBitmap != null) {
            ivVoucherPreview.setImageBitmap(previewThumbnailBitmap);
            ivVoucherPreview.setVisibility(View.VISIBLE);
        } else {
            ivVoucherPreview.setVisibility(View.GONE);
        }

        preparedBase64 = bundle.jpegBase64;
        preparedMimeType = "image/jpeg";
        preparedExtension = ".jpg";
        preparedSourceName = sourceLabel;
        originalMediaBytes = bundle.rawBytesCount;
        preparedMediaBytes = bundle.compressedBytesCount;
        preparedImgWidth = bundle.finalWidth;
        preparedImgHeight = bundle.finalHeight;

        tvMediaStatsLabel.setTextColor(COLOR_SUCCESS);
        tvMediaStatsLabel.setText("✓ " + sourceLabel + "\n"
                + (isEn ? "RAM Optimized: " : "Đã nén rõ nét trên RAM: ")
                + formatByteSize(originalMediaBytes) + " ➔ " + formatByteSize(preparedMediaBytes)
                + " (" + preparedImgWidth + "×" + preparedImgHeight + " px · Q" + bundle.usedQuality + ")");
        refreshLiveDrivePathPreview();
    }

    private static final class CompressedImageBundle {
        final String jpegBase64;
        final long rawBytesCount;
        final long compressedBytesCount;
        final int finalWidth;
        final int finalHeight;
        final int usedQuality;
        final Bitmap previewThumb;

        CompressedImageBundle(
                String jpegBase64,
                long rawBytesCount,
                long compressedBytesCount,
                int finalWidth,
                int finalHeight,
                int usedQuality,
                Bitmap previewThumb) {
            this.jpegBase64 = jpegBase64;
            this.rawBytesCount = rawBytesCount;
            this.compressedBytesCount = compressedBytesCount;
            this.finalWidth = finalWidth;
            this.finalHeight = finalHeight;
            this.usedQuality = usedQuality;
            this.previewThumb = previewThumb;
        }

        void recycleThumb() {
            if (previewThumb != null && !previewThumb.isRecycled()) {
                previewThumb.recycle();
            }
        }
    }

    private static CompressedImageBundle compressDocumentImageOnRam(byte[] rawBytes) throws IOException {
        if (rawBytes == null || rawBytes.length < 64) {
            throw new IOException("Image byte stream is empty.");
        }

        // 1. Read bounds only to prevent OutOfMemoryError on 48MP/108MP phone cameras
        BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
        boundsOpts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, boundsOpts);
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            throw new IOException("Unrecognized image format.");
        }

        int sampleSize = 1;
        int maxOrigEdge = Math.max(boundsOpts.outWidth, boundsOpts.outHeight);
        while ((maxOrigEdge / sampleSize) > (MAX_DOC_IMAGE_EDGE_PX * 2)) {
            sampleSize *= 2;
        }

        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = sampleSize;
        decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, decodeOpts);
        if (decoded == null) {
            throw new IOException("Failed to decode bitmap in RAM.");
        }

        // 2. Read EXIF rotation angle (Android Framework ExifInterface API 24+)
        int rotationDeg = readExifRotationDegrees(rawBytes);

        // 3. Apply rotation + smooth downscale to MAX_DOC_IMAGE_EDGE_PX (1800 px)
        int curW = decoded.getWidth();
        int curH = decoded.getHeight();
        int rotW = (rotationDeg == 90 || rotationDeg == 270) ? curH : curW;
        int rotH = (rotationDeg == 90 || rotationDeg == 270) ? curW : curH;

        float scale = 1.0f;
        int longest = Math.max(rotW, rotH);
        if (longest > MAX_DOC_IMAGE_EDGE_PX) {
            scale = ((float) MAX_DOC_IMAGE_EDGE_PX) / ((float) longest);
        }

        Bitmap working = decoded;
        if (rotationDeg != 0 || scale < 0.999f) {
            Matrix m = new Matrix();
            if (rotationDeg != 0) {
                m.postRotate(rotationDeg);
            }
            if (scale < 0.999f) {
                m.postScale(scale, scale);
            }
            Bitmap transformed = Bitmap.createBitmap(decoded, 0, 0, curW, curH, m, true);
            if (transformed != decoded) {
                decoded.recycle();
                working = transformed;
            }
        }

        int finalW = working.getWidth();
        int finalH = working.getHeight();

        // 4. Adaptive JPEG compression targeting ~180–460 KB for fast 4G Google Apps Script upload
        int[] qualities = new int[]{84, 74, 64, 54};
        byte[] jpegOut = null;
        int chosenQ = 84;
        for (int q : qualities) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            working.compress(Bitmap.CompressFormat.JPEG, q, bos);
            jpegOut = bos.toByteArray();
            chosenQ = q;
            if (jpegOut.length <= TARGET_COMPRESSED_JPEG_BYTES) {
                break;
            }
        }

        // 5. Build lightweight UI preview thumbnail (~520 px) & free full-res working bitmap immediately
        Bitmap thumb;
        int maxWorkEdge = Math.max(finalW, finalH);
        if (maxWorkEdge > PREVIEW_THUMB_EDGE_PX) {
            float tScale = ((float) PREVIEW_THUMB_EDGE_PX) / ((float) maxWorkEdge);
            int tw = Math.max(1, Math.round(finalW * tScale));
            int th = Math.max(1, Math.round(finalH * tScale));
            thumb = Bitmap.createScaledBitmap(working, tw, th, true);
            if (thumb != working) {
                working.recycle();
            }
        } else {
            thumb = working;
        }

        String b64 = Base64.encodeToString(jpegOut, Base64.NO_WRAP);
        return new CompressedImageBundle(
                b64,
                rawBytes.length,
                jpegOut.length,
                finalW,
                finalH,
                chosenQ,
                thumb
        );
    }

    private static int readExifRotationDegrees(byte[] rawBytes) {
        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(rawBytes));
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
            );
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
                return 90;
            }
            if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                return 180;
            }
            if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
                return 270;
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return 0;
    }

    // =========================================================================
    // 5. Execute Google Drive Upload & Render Session Receipt History
    // =========================================================================
    private void executeUploadVoucherToDrive() {
        if (busyNetworkOrMedia) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }

        String custName = StaffModels.normalizeNfc(etDriveCustomerName.getText().toString());
        String taxId = StaffModels.normalizeTaxOrDvqhns(etDriveTaxId.getText().toString());
        String relCode = StaffModels.normalizeNfc(etDriveRelatedCode.getText().toString());
        String note = StaffModels.normalizeMultilineNfc(etDriveNote.getText().toString());

        if (custName.isEmpty()) {
            showFeedback(isEn
                    ? "Please enter or quick-select Customer / Hospital Name."
                    : "Vui lòng nhập hoặc chọn nhanh Tên Khách hàng / Bệnh viện.", true);
            etDriveCustomerName.requestFocus();
            return;
        }
        if (!taxId.isEmpty()) {
            StaffModels.TaxFormatCheck tf = StaffModels.validateVietnamTaxOrDvqhns(taxId, isEn);
            if (!tf.valid) {
                showFeedback(tf.message, true);
                return;
            }
        }
        if (preparedBase64.isEmpty()) {
            showFeedback(isEn
                    ? "Please snap a voucher photo or pick a PDF file before uploading."
                    : "Vui lòng chụp ảnh chứng từ hoặc chọn tệp PDF trước khi bấm Đẩy lên Google Drive.", true);
            return;
        }

        final StaffModels.DriveVoucherUploadRequest uploadReq = new StaffModels.DriveVoucherUploadRequest(
                sess.activeEntity,
                selectedFiscalYear,
                custName,
                taxId,
                selectedVoucherType,
                relCode,
                composeStandardVoucherFileName(),
                preparedMimeType,
                preparedBase64,
                preparedMediaBytes,
                note
        );

        busyNetworkOrMedia = true;
        btnUploadToDrive.setEnabled(false);
        progressTop.setVisibility(View.VISIBLE);
        tvFeedbackBanner.setVisibility(View.GONE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final StaffModels.DriveVoucherUploadResult res =
                        RelayApiClient.uploadCustomerVoucherToDrive(
                                DriveVoucherActivity.this,
                                sess,
                                uploadReq,
                                isEn
                        );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busyNetworkOrMedia = false;
                        if (isFinishing()) {
                            return;
                        }
                        btnUploadToDrive.setEnabled(true);
                        progressTop.setVisibility(View.GONE);

                        if (res.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(DriveVoucherActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }

                        if (!res.ok) {
                            showFeedback(res.message, true);
                            return;
                        }

                        showFeedback(res.message, false);
                        String hm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
                        String receipt = "[" + hm + "] "
                                + StaffModels.getVoucherTypeLabel(uploadReq.voucherType, isEn)
                                + "\n📂 " + res.driveFolderPath
                                + "\n📄 " + uploadReq.fileName
                                + " (" + formatByteSize(res.uploadedBytes) + " · ID: " + res.driveFileId + ")";
                        sessionUploadReceipts.add(0, receipt);
                        renderUploadHistory(isEn);
                    }
                });
            }
        });
    }

    private void renderUploadHistory(final boolean isEn) {
        if (historyContainer == null) {
            return;
        }
        historyContainer.removeAllViews();
        if (sessionUploadReceipts.isEmpty()) {
            return;
        }

        TextView tvHead = createFieldLabel(isEn
                ? "✅ Uploaded in This Session (" + sessionUploadReceipts.size() + "):"
                : "✅ Chứng từ Đã Đẩy lên Drive trong Phiên (" + sessionUploadReceipts.size() + "):");
        historyContainer.addView(tvHead);

        for (int i = 0; i < sessionUploadReceipts.size(); i++) {
            final String rec = sessionUploadReceipts.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(roundedBox(Color.parseColor("#ECFDF3"), 9, Color.parseColor("#75E0A7"), 1));
            row.setPadding(dp(11), dp(8), dp(11), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            row.setLayoutParams(lp);

            TextView tvRec = new TextView(this);
            tvRec.setText(rec);
            tvRec.setTextColor(COLOR_TEXT_DARK);
            tvRec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            row.addView(tvRec);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyToClipboard("AnNguyen_Drive_Receipt", rec,
                            isEn ? "Copied Drive filing receipt!" : "Đã chép biên nhận lưu trữ Google Drive!");
                }
            });
            historyContainer.addView(row);
        }
    }

    // =========================================================================
    // 6. Low-Level File / Stream / UI Helpers
    // =========================================================================
    private static byte[] readFileBytesBounded(File f, long maxBytes) throws IOException {
        if (f.length() > maxBytes) {
            throw new IOException("File size exceeds safety limit (" + (maxBytes / (1024 * 1024)) + " MB).");
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            return readStreamBytesBounded(fis, maxBytes);
        }
    }

    private static byte[] readStreamBytesBounded(InputStream is, long maxBytes) throws IOException {
        if (is == null) {
            throw new IOException("Null input stream.");
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0L;
        int n;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("Selected file exceeds " + formatByteSize(maxBytes) + " limit.");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String queryDisplayName(ContentResolver cr, Uri uri) {
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null) {
                    return name.trim();
                }
            }
        } catch (RuntimeException ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "" : last.trim();
    }

    private static String formatByteSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return Math.max(1L, Math.round(bytes / 1024.0)) + " KB";
        }
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private TextView createFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(10), 0, dp(4));
        return tv;
    }

    private EditText createInputBox(String hint, int inputType, boolean multiLine) {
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
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        et.setPadding(dp(11), dp(9), dp(11), dp(9));
        et.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, Color.parseColor("#C5D5DC"), 1));
        return et;
    }

    private Button createPrimaryBtn(String label, int bgColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), dp(4), dp(12), dp(4));
        b.setBackground(roundedBox(bgColor, 10, bgColor, 0));
        return b;
    }

    private Button createSecondaryBtn(String label) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(COLOR_TEAL);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setBackground(roundedBox(Color.parseColor("#E8F5F8"), 9, Color.parseColor("#A4D7E1"), 1));
        return b;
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
