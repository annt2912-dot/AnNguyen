package com.annguyen.staff;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Cong Web Mo rong Bao mat trong App & Trinh Xem truoc Ban tron Hop dong Word A4
 * (Giai doan 3.3 - v1.2.0 Build 3):
 * - MODE_CONTRACT_A4_PREVIEW (0): Dung trang giay Hop dong A4 sac net chuan phap nhan
 *   An Nguyen (0317818605) hoac Nam Thanh (0318438162) kem dieu khoan thue suat KCT,
 *   cho phep chon nhanh ho so Khach hang, phong to 2 ngon tay va Xuat/Luu PDF A4 qua
 *   PrintManager goc cua Android (0 can quyen Storage!).
 * - MODE_LIVE_WEB_PORTAL (1): Mo giao dien Cong Web day du qua HTTPS WebView khoa chat
 *   whitelist ten mien Google Apps Script / Google Docs, tat 100% truy cap file:// va
 *   truyen san ngu canh phien nhan vien qua URI Fragment an toan.
 */
public final class PortalWebViewActivity extends Activity {

    public static final String EXTRA_INITIAL_MODE = "initial_mode";
    public static final int MODE_CONTRACT_A4_PREVIEW = 0;
    public static final int MODE_LIVE_WEB_PORTAL = 1;

    public static final String EXTRA_CONTRACT_NO = "contract_no";
    public static final String EXTRA_CUSTOMER_NAME = "customer_name";
    public static final String EXTRA_CUSTOMER_TAX_ID = "customer_tax_id";
    public static final String EXTRA_CUSTOMER_ADDRESS = "customer_address";
    public static final String EXTRA_PROJECT_TITLE = "project_title";
    public static final String EXTRA_PACKAGE_TIER = "package_tier";
    public static final String EXTRA_DEVICE_CODE = "device_code";
    public static final String EXTRA_AMOUNT_VND = "amount_vnd";

    private static final String LOCAL_A4_BASE_ORIGIN = "https://portal.annguyenmed.local/";

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_BG = Color.parseColor("#E5ECF0");
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");

    private int activeMode = MODE_CONTRACT_A4_PREVIEW;
    private boolean awaitingSystemPrintSpooler = false;
    private long printLaunchElapsedMs = 0L;

    // Active Word A4 Contract Merge State
    private String mergedContractNo = "2112/2026/HĐPM-ANM";
    private String mergedBuyerName = "CÔNG TY TNHH PHÒNG KHÁM CHUYÊN KHOA MẮT ÁNH SÁNG";
    private String mergedBuyerTaxId = "0319261380";
    private String mergedBuyerAddress = "Quận 3, Thành phố Hồ Chí Minh, Việt Nam";
    private String mergedItemTitle = "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — Gói Nâng cao 2 (PRO2)";
    private String mergedDeviceCode = "ANM-8C41-2B9E-7710";
    private long mergedTotalKctVnd = 12500000L;

    // UI References
    private TextView tvHeaderEntityLine;
    private Button btnSwitchEntityChip;
    private Button btnTabContractA4;
    private Button btnTabLivePortal;
    private LinearLayout contractToolbarRow;
    private LinearLayout portalToolbarRow;
    private ProgressBar progressWeb;
    private TextView tvSecurityBanner;
    private WebView secureWebView;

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
            activeMode = intent.getIntExtra(EXTRA_INITIAL_MODE, MODE_CONTRACT_A4_PREVIEW);
            if (activeMode != MODE_CONTRACT_A4_PREVIEW && activeMode != MODE_LIVE_WEB_PORTAL) {
                activeMode = MODE_CONTRACT_A4_PREVIEW;
            }
            String cNo = safe(intent.getStringExtra(EXTRA_CONTRACT_NO));
            if (!cNo.isEmpty()) {
                mergedContractNo = cNo;
            }
            String cName = safe(intent.getStringExtra(EXTRA_CUSTOMER_NAME));
            if (!cName.isEmpty()) {
                mergedBuyerName = StaffModels.normalizeNfc(cName).toUpperCase(Locale.getDefault());
            }
            String cTax = safe(intent.getStringExtra(EXTRA_CUSTOMER_TAX_ID));
            if (!cTax.isEmpty()) {
                mergedBuyerTaxId = StaffModels.normalizeTaxOrDvqhns(cTax);
            }
            String cAddr = safe(intent.getStringExtra(EXTRA_CUSTOMER_ADDRESS));
            if (!cAddr.isEmpty()) {
                mergedBuyerAddress = StaffModels.normalizeNfc(cAddr);
            }
            String pTitle = safe(intent.getStringExtra(EXTRA_PROJECT_TITLE));
            String pTier = safe(intent.getStringExtra(EXTRA_PACKAGE_TIER));
            if (!pTitle.isEmpty()) {
                mergedItemTitle = StaffModels.normalizeNfc(pTitle);
            } else if (!pTier.isEmpty()) {
                mergedItemTitle = "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — "
                        + StaffModels.getTierDisplayName(pTier, false);
            }
            String dev = safe(intent.getStringExtra(EXTRA_DEVICE_CODE));
            if (!dev.isEmpty()) {
                mergedDeviceCode = StaffModels.normalizeDeviceCode(dev);
            }
            long amt = intent.getLongExtra(EXTRA_AMOUNT_VND, -1L);
            if (amt >= 0L) {
                mergedTotalKctVnd = amt;
            }
        }

        buildScreenLayout();
        configureHardenedWebView();
        applyActiveModeContent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (awaitingSystemPrintSpooler) {
            long awayMs = SystemClock.elapsedRealtime() - printLaunchElapsedMs;
            awaitingSystemPrintSpooler = false;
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
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!awaitingSystemPrintSpooler) {
            SecureSessionStore.markAppBackgroundedNow(this);
        }
    }

    @Override
    public void onBackPressed() {
        if (activeMode == MODE_LIVE_WEB_PORTAL && secureWebView != null && secureWebView.canGoBack()) {
            secureWebView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (secureWebView != null) {
            try {
                secureWebView.stopLoading();
                secureWebView.clearHistory();
                secureWebView.clearFormData();
                secureWebView.clearCache(true);
                ViewGroup parent = (ViewGroup) secureWebView.getParent();
                if (parent != null) {
                    parent.removeView(secureWebView);
                }
                secureWebView.destroy();
            } catch (RuntimeException ignored) {
            }
            secureWebView = null;
        }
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

    // =========================================================================
    // 1. Screen Layout (Header + Dual Tab Switcher + Action Strip + WebView)
    // =========================================================================
    private void buildScreenLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(14), dp(14), dp(14), dp(11));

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
        tvTitle.setText(isEn ? "Web Portal & Word A4" : "Cổng Web & Hợp đồng A4");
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
        header.addView(navRow);

        tvHeaderEntityLine = new TextView(this);
        tvHeaderEntityLine.setTextColor(COLOR_GOLD);
        tvHeaderEntityLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvHeaderEntityLine.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeaderEntityLine.setPadding(0, dp(6), 0, dp(8));
        header.addView(tvHeaderEntityLine);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);

        btnTabContractA4 = new Button(this);
        btnTabContractA4.setAllCaps(false);
        btnTabContractA4.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnTabContractA4.setText(isEn ? "📄 1. Word A4 Contract Preview" : "📄 1. Xem Bản trộn HĐ Word A4");
        btnTabContractA4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeMode = MODE_CONTRACT_A4_PREVIEW;
                applyActiveModeContent();
            }
        });

        btnTabLivePortal = new Button(this);
        btnTabLivePortal.setAllCaps(false);
        btnTabLivePortal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnTabLivePortal.setText(isEn ? "🌐 2. Full HTTPS Web Portal" : "🌐 2. Mở Cổng Web Đầy đủ");
        btnTabLivePortal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeMode = MODE_LIVE_WEB_PORTAL;
                applyActiveModeContent();
            }
        });

        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(37), 1f);
        lpL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(0, dp(37), 1f);
        modeRow.addView(btnTabContractA4, lpL);
        modeRow.addView(btnTabLivePortal, lpR);
        header.addView(modeRow);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Sub-toolbar for Contract A4 Mode
        contractToolbarRow = new LinearLayout(this);
        contractToolbarRow.setOrientation(LinearLayout.HORIZONTAL);
        contractToolbarRow.setBackgroundColor(Color.WHITE);
        contractToolbarRow.setPadding(dp(10), dp(7), dp(10), dp(7));

        Button btnPickDossier = createToolbarBtn(isEn ? "🏥 Pick Dossier" : "🏥 Chọn Hồ sơ KH");
        btnPickDossier.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPickDossierForContractDialog(isEn);
            }
        });

        Button btnExportPdf = createToolbarBtn(isEn ? "🖨️ Save A4 PDF" : "🖨️ Xuất PDF A4");
        btnExportPdf.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerSystemPrintA4Pdf(isEn);
            }
        });

        Button btnCopyDraft = createToolbarBtn(isEn ? "📋 Copy Zalo" : "📋 Chép Zalo");
        btnCopyDraft.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyContractSummaryToZalo(isEn);
            }
        });

        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(35), 1.12f);
        lpT1.rightMargin = dp(5);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(35), 1.0f);
        lpT2.rightMargin = dp(5);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, dp(35), 0.88f);
        contractToolbarRow.addView(btnPickDossier, lpT1);
        contractToolbarRow.addView(btnExportPdf, lpT2);
        contractToolbarRow.addView(btnCopyDraft, lpT3);
        root.addView(contractToolbarRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Sub-toolbar for Live HTTPS Web Portal Mode
        portalToolbarRow = new LinearLayout(this);
        portalToolbarRow.setOrientation(LinearLayout.HORIZONTAL);
        portalToolbarRow.setBackgroundColor(Color.WHITE);
        portalToolbarRow.setPadding(dp(10), dp(7), dp(10), dp(7));
        portalToolbarRow.setVisibility(View.GONE);

        Button btnWebBack = createToolbarBtn(isEn ? "◀ Back" : "◀ Lùi trang");
        btnWebBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (secureWebView != null && secureWebView.canGoBack()) {
                    secureWebView.goBack();
                }
            }
        });

        Button btnWebReload = createToolbarBtn(isEn ? "🔄 Reload Portal" : "🔄 Tải lại Cổng");
        btnWebReload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadLiveAuthenticatedWebPortal();
            }
        });

        LinearLayout.LayoutParams lpW1 = new LinearLayout.LayoutParams(0, dp(35), 0.8f);
        lpW1.rightMargin = dp(6);
        LinearLayout.LayoutParams lpW2 = new LinearLayout.LayoutParams(0, dp(35), 1.2f);
        portalToolbarRow.addView(btnWebBack, lpW1);
        portalToolbarRow.addView(btnWebReload, lpW2);
        root.addView(portalToolbarRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressWeb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressWeb.setMax(100);
        progressWeb.setVisibility(View.GONE);
        root.addView(progressWeb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        tvSecurityBanner = new TextView(this);
        tvSecurityBanner.setVisibility(View.GONE);
        tvSecurityBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvSecurityBanner.setTextColor(COLOR_DANGER);
        tvSecurityBanner.setBackgroundColor(Color.parseColor("#FEE4E2"));
        tvSecurityBanner.setPadding(dp(12), dp(7), dp(12), dp(7));
        root.addView(tvSecurityBanner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        secureWebView = new WebView(this);
        root.addView(secureWebView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private Button createHeaderChip(String label) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setMinimumHeight(dp(32));
        b.setMinHeight(dp(32));
        b.setBackground(roundedBox(Color.parseColor("#1D6484"), 8, Color.parseColor("#549BB8"), 1));
        return b;
    }

    private Button createToolbarBtn(String label) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(COLOR_TEAL);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        b.setBackground(roundedBox(Color.parseColor("#E8F5F8"), 8, Color.parseColor("#9FD3DF"), 1));
        return b;
    }

    private void refreshHeaderForSession(SecureSessionStore.StaffSession sess) {
        boolean isEn = StaffConfig.isEnglish(this);
        tvHeaderEntityLine.setText("🔒 HTTPS · " + LegalInfo.getEntityDisplayName(sess.activeEntity)
                + " (" + LegalInfo.getEntityTaxId(sess.activeEntity) + ")");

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
        if (activeMode == MODE_CONTRACT_A4_PREVIEW) {
            renderWordA4ContractPreview();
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
            boolean isNt = LegalInfo.ENTITY_CODE_NAM_THANH.equals(updated.activeEntity);
            mergedContractNo = isNt ? "2112/2026/HĐPM-NTM" : "2112/2026/HĐPM-ANM";
            refreshHeaderForSession(updated);
            applyActiveModeContent();
        }
    }

    private void styleModeTab(Button btn, boolean active) {
        if (active) {
            btn.setTextColor(COLOR_NAVY);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setBackground(roundedBox(COLOR_GOLD, 8, Color.WHITE, 1));
        } else {
            btn.setTextColor(Color.WHITE);
            btn.setTypeface(Typeface.DEFAULT);
            btn.setBackground(roundedBox(Color.parseColor("#185C7A"), 8, Color.parseColor("#4C90AE"), 1));
        }
    }

    // =========================================================================
    // 2. Hardened WebView Configuration (Zero File Access + Strict Domain Guard)
    // =========================================================================
    @SuppressLint("SetJavaScriptEnabled")
    private void configureHardenedWebView() {
        if (secureWebView == null) {
            return;
        }
        WebSettings ws = secureWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setSafeBrowsingEnabled(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSaveFormData(false);

        CookieManager cm = CookieManager.getInstance();
        if (cm != null) {
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(secureWebView, false);
        }

        secureWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressWeb == null) {
                    return;
                }
                if (newProgress < 100) {
                    progressWeb.setVisibility(View.VISIBLE);
                    progressWeb.setProgress(newProgress);
                } else {
                    progressWeb.setVisibility(View.GONE);
                }
            }
        });

        secureWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                if (isAllowedHttpsPortalUri(uri)) {
                    return false;
                }
                boolean isEn = StaffConfig.isEnglish(PortalWebViewActivity.this);
                Toast.makeText(PortalWebViewActivity.this,
                        isEn ? "Blocked external / non-HTTPS link outside An Nguyen Portal."
                                : "Đã chặn liên kết ngoài phạm vi Cổng HTTPS bảo mật An Nguyên.",
                        Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (tvSecurityBanner != null) {
                    tvSecurityBanner.setVisibility(View.GONE);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame() && tvSecurityBanner != null) {
                    boolean isEn = StaffConfig.isEnglish(PortalWebViewActivity.this);
                    tvSecurityBanner.setText(isEn
                            ? "⚠ Portal connection interrupted. You can still inspect & export Word A4 Contracts in Tab 1."
                            : "⚠ Kết nối Cổng Web tạm gián đoạn. Bạn vẫn xem trước & xuất PDF Hợp đồng Word A4 bình thường ở Tab 1.");
                    tvSecurityBanner.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private boolean isAllowedHttpsPortalUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(scheme) || host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.US);
        if ("portal.annguyenmed.local".equals(h)
                || h.endsWith(".google.com")
                || "google.com".equals(h)
                || h.endsWith(".googleusercontent.com")) {
            return true;
        }
        Uri configured = Uri.parse(StaffConfig.getActiveRelayUrl(this));
        String cfgHost = configured.getHost();
        return cfgHost != null && cfgHost.equalsIgnoreCase(h);
    }

    private void applyActiveModeContent() {
        boolean isContractMode = (activeMode == MODE_CONTRACT_A4_PREVIEW);
        styleModeTab(btnTabContractA4, isContractMode);
        styleModeTab(btnTabLivePortal, !isContractMode);
        contractToolbarRow.setVisibility(isContractMode ? View.VISIBLE : View.GONE);
        portalToolbarRow.setVisibility(isContractMode ? View.GONE : View.VISIBLE);
        tvSecurityBanner.setVisibility(View.GONE);

        if (isContractMode) {
            renderWordA4ContractPreview();
        } else {
            loadLiveAuthenticatedWebPortal();
        }
    }

    // =========================================================================
    // 3. Mode 1: Crisp A4 Word Contract Merge Preview & Native PDF Export
    // =========================================================================
    private void renderWordA4ContractPreview() {
        if (secureWebView == null) {
            return;
        }
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        String entity = sess != null ? sess.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        String html = buildWordA4ContractHtml(entity);
        secureWebView.loadDataWithBaseURL(LOCAL_A4_BASE_ORIGIN, html, "text/html", "UTF-8", null);
    }

    private static String escHtml(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private String buildWordA4ContractHtml(String entityCode) {
        boolean isNt = LegalInfo.ENTITY_CODE_NAM_THANH.equals(entityCode);
        String sellerName = LegalInfo.getEntityDisplayName(entityCode);
        String sellerTax = LegalInfo.getEntityTaxId(entityCode);
        String sellerAddr = isNt ? LegalInfo.NT_REGISTERED_ADDRESS : LegalInfo.AN_REGISTERED_ADDRESS;
        String sellerRep = isNt ? LegalInfo.NT_LEGAL_REP_VI : LegalInfo.AN_LEGAL_REP_VI;
        String sellerBank = LegalInfo.getEntityBankSummary(entityCode);
        String sellerPhone = isNt ? LegalInfo.NT_HOTLINE : LegalInfo.AN_HOTLINE;
        String todayStr = new SimpleDateFormat("'ngày' dd 'tháng' MM 'năm' yyyy", Locale.US).format(new Date());
        String priceStr = StaffModels.formatVnd(mergedTotalKctVnd, false);

        return "<!DOCTYPE html><html lang=\"vi\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=820, initial-scale=0.46, minimum-scale=0.35, maximum-scale=2.5, user-scalable=yes\">"
                + "<style>"
                + "body{margin:0;padding:18px;background:#DCE5EA;font-family:'Times New Roman',Georgia,serif;color:#111;}"
                + ".a4-sheet{width:760px;min-height:1060px;margin:0 auto;background:#FFF;padding:44px 52px;"
                + "box-shadow:0 8px 24px rgba(15,76,104,0.18);border:1px solid #C8D6DE;box-sizing:border-box;line-height:1.48;font-size:14.5px;}"
                + ".nat-head{text-align:center;font-weight:bold;font-size:14.5px;line-height:1.35;}"
                + ".nat-sub{text-align:center;font-weight:bold;font-size:14px;text-decoration:underline;margin-bottom:14px;}"
                + ".doc-title{text-align:center;font-weight:bold;font-size:18px;color:#0F4C68;margin:14px 0 4px 0;}"
                + ".doc-no{text-align:center;font-style:italic;font-size:13.8px;margin-bottom:16px;}"
                + ".sec{font-weight:bold;color:#0F4C68;margin-top:14px;margin-bottom:5px;text-transform:uppercase;font-size:14.2px;}"
                + "table.spec{width:100%;border-collapse:collapse;margin:10px 0;font-size:13.6px;}"
                + "table.spec th{background:#0F4C68;color:#FFF;padding:7px 8px;border:1px solid #0F4C68;text-align:center;}"
                + "table.spec td{padding:7px 8px;border:1px solid #99AEB8;vertical-align:top;}"
                + ".kct-note{background:#F3F9FB;border-left:4px solid #007C92;padding:8px 11px;font-size:13px;margin:10px 0;}"
                + "table.sig{width:100%;margin-top:24px;text-align:center;font-weight:bold;font-size:14px;}"
                + "table.sig td{width:50%;vertical-align:top;padding-bottom:72px;}"
                + "@media print{body{background:#FFF;padding:0;}.a4-sheet{box-shadow:none;border:none;width:100%;padding:12mm 15mm;}}"
                + "</style></head><body><div class=\"a4-sheet\">"
                + "<div class=\"nat-head\">CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM</div>"
                + "<div class=\"nat-sub\">Độc lập – Tự do – Hạnh phúc</div>"
                + "<div style=\"text-align:right;font-style:italic;font-size:13.5px;\">Thành phố Hồ Chí Minh, " + escHtml(todayStr) + "</div>"
                + "<div class=\"doc-title\">HỢP ĐỒNG CUNG CẤP BẢN QUYỀN PHẦN MỀM NHÃN KHOA</div>"
                + "<div class=\"doc-no\">Số: " + escHtml(mergedContractNo) + "</div>"
                + "<div><i>- Căn cứ Bộ luật Dân sự số 91/2015/QH13 và Luật Thương mại số 36/2005/QH11;</i><br>"
                + "<i>- Căn cứ Luật Thuế GTGT số 48/2024/QH15 (quy định sản phẩm phần mềm thuộc đối tượng Không chịu thuế GTGT - KCT);</i><br>"
                + "<i>- Căn cứ nhu cầu trang bị phần mềm chuyên khoa Mắt của Bên B.</i></div>"
                + "<div class=\"sec\">I. ĐẠI DIỆN BÊN CUNG CẤP BẢN QUYỀN (BÊN A): " + escHtml(sellerName) + "</div>"
                + "<div>• Mã số thuế: <b>" + escHtml(sellerTax) + "</b> &nbsp;|&nbsp; Điện thoại: " + escHtml(sellerPhone) + "<br>"
                + "• Địa chỉ trụ sở: " + escHtml(sellerAddr) + "<br>"
                + "• Đại diện pháp luật: <b>" + escHtml(sellerRep) + "</b><br>"
                + "• Tài khoản thụ hưởng: <b>" + escHtml(sellerBank) + "</b></div>"
                + "<div class=\"sec\">II. ĐẠI DIỆN BÊN SỬ DỤNG BẢN QUYỀN (BÊN B): " + escHtml(mergedBuyerName) + "</div>"
                + "<div>• Mã số thuế / Mã ĐVQHNS: <b>" + escHtml(mergedBuyerTaxId.isEmpty() ? "........................" : mergedBuyerTaxId) + "</b><br>"
                + "• Địa chỉ đơn vị: " + escHtml(mergedBuyerAddress) + "</div>"
                + "<div class=\"sec\">III. NỘI DUNG CẤP PHÉP PHẦN MỀM &amp; GIÁ TRỊ HỢP ĐỒNG (DIỆN KCT)</div>"
                + "<table class=\"spec\"><thead><tr>"
                + "<th style=\"width:7%\">STT</th><th style=\"width:47%\">Tên Phần mềm &amp; Định danh Thiết bị</th>"
                + "<th style=\"width:10%\">ĐVT</th><th style=\"width:14%\">Thuế GTGT</th><th style=\"width:22%\">Thành tiền (VNĐ)</th>"
                + "</tr></thead><tbody><tr>"
                + "<td style=\"text-align:center\">01</td>"
                + "<td><b>" + escHtml(mergedItemTitle) + "</b><br>"
                + "<span style=\"font-size:12.6px;color:#334;\">• Định danh cấp khóa RSA-2048 (ANM4): <code>" + escHtml(mergedDeviceCode) + "</code><br>"
                + "• Giao diện Song ngữ Việt / Anh · Vận hành Offline trên Windows 10/11</span></td>"
                + "<td style=\"text-align:center\">Gói</td>"
                + "<td style=\"text-align:center;font-weight:bold;color:#0E763C\">KCT</td>"
                + "<td style=\"text-align:right;font-weight:bold\">" + escHtml(priceStr) + "</td>"
                + "</tr><tr>"
                + "<td colspan=\"4\" style=\"text-align:right;font-weight:bold\">TỔNG GIÁ TRỊ THANH TOÁN (KHÔNG CHỊU THUẾ GTGT - KCT):</td>"
                + "<td style=\"text-align:right;font-weight:bold;color:#0F4C68\">" + escHtml(priceStr) + "</td>"
                + "</tr></tbody></table>"
                + "<div class=\"kct-note\"><b>Điều khoản Thuế &amp; Bảo hành Bản quyền:</b> Phần mềm chuyển giao độc lập (không kèm thiết bị phần cứng trên cùng dòng hóa đơn) thuộc đối tượng <b>Không chịu thuế GTGT (KCT)</b>. Bên A xuất hóa đơn điện tử hợp lệ, bảo hành kỹ thuật 12–24 tháng và hỗ trợ cấp đổi mã ANM4 miễn phí (0 đ) khi máy tính thay thế linh kiện bảo hành có xác nhận kỹ thuật.</div>"
                + "<table class=\"sig\"><tr>"
                + "<td>ĐẠI DIỆN BÊN B<br><span style=\"font-weight:normal;font-style:italic;font-size:12.5px\">(Ký, ghi rõ họ tên &amp; đóng dấu)</span></td>"
                + "<td>ĐẠI DIỆN BÊN A<br><span style=\"font-weight:normal;font-style:italic;font-size:12.5px\">(Ký, ghi rõ họ tên &amp; đóng dấu)</span></td>"
                + "</tr></table>"
                + "</div></body></html>";
    }

    private void showPickDossierForContractDialog(final boolean isEn) {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            return;
        }
        StaffModels.AccountingWorkspaceSnapshot acc = RelayApiClient.getCachedAccountingSnapshot(sess.activeEntity);
        StaffModels.CsTechWorkspaceSnapshot cs = RelayApiClient.getCachedCsTechSnapshot(sess.activeEntity);

        // key -> [contractNo, buyerName, buyerTax, itemTitle, deviceCode, amountStr]
        final Map<String, String[]> options = new LinkedHashMap<String, String[]>();
        if (acc != null && acc.ok) {
            for (StaffModels.ContractReceivableItem cr : acc.receivables) {
                String lbl = "📑 " + cr.contractNo + " · " + cr.customerName
                        + "\n   " + StaffModels.formatVnd(cr.totalContractVnd, isEn);
                options.put(lbl, new String[]{
                        cr.contractNo,
                        cr.customerName,
                        cr.customerTaxId,
                        cr.projectTitle,
                        "THEO-PHU-LUC-LO",
                        Long.toString(cr.totalContractVnd)
                });
            }
        }
        if (cs != null && cs.ok) {
            for (StaffModels.LicenseRequestItem r : cs.requests) {
                String cNo = r.batchCode.isEmpty() ? ("HĐ-" + r.requestId) : r.batchCode;
                String lbl = "🖥️ " + r.deviceCode + " · " + r.customerName
                        + "\n   " + r.requestedTier + " · " + StaffModels.formatVnd(r.getEffectiveAmountVnd(), isEn);
                options.put(lbl, new String[]{
                        cNo,
                        r.customerName,
                        r.taxId,
                        "Bản quyền phần mềm Bảng Thị Lực Số An Nguyên v6.0 — "
                                + StaffModels.getTierDisplayName(r.requestedTier, false),
                        r.deviceCode,
                        Long.toString(r.getEffectiveAmountVnd())
                });
            }
        }

        if (options.isEmpty()) {
            Toast.makeText(this,
                    isEn ? "Open CS/Accounting desk once to cache customer dossiers."
                            : "Chưa có hồ sơ trong bộ đệm — đang hiển thị bản trộn mẫu chuẩn.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final String[] keys = options.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "🏥 Merge Customer into Word A4 Preview" : "🏥 Chọn Hồ sơ Khách hàng để Trộn Hợp đồng A4")
                .setItems(keys, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String[] v = options.get(keys[which]);
                        if (v != null) {
                            mergedContractNo = v[0];
                            mergedBuyerName = v[1].toUpperCase(Locale.getDefault());
                            mergedBuyerTaxId = v[2];
                            mergedItemTitle = v[3];
                            mergedDeviceCode = v[4];
                            try {
                                mergedTotalKctVnd = Long.parseLong(v[5]);
                            } catch (NumberFormatException ignored) {
                            }
                            renderWordA4ContractPreview();
                        }
                    }
                })
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .show();
    }

    private void triggerSystemPrintA4Pdf(boolean isEn) {
        if (secureWebView == null) {
            return;
        }
        PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (pm == null) {
            Toast.makeText(this,
                    isEn ? "System Print service unavailable." : "Thiết bị không hỗ trợ dịch vụ In / Xuất PDF.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String cleanNo = mergedContractNo.replaceAll("[^A-Za-z0-9_-]", "_");
        String jobName = "HopDong_AnNguyen_" + cleanNo;
        PrintDocumentAdapter adapter = secureWebView.createPrintDocumentAdapter(jobName);
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
        awaitingSystemPrintSpooler = true;
        printLaunchElapsedMs = SystemClock.elapsedRealtime();
        pm.print(jobName, adapter, attrs);
    }

    private void copyContractSummaryToZalo(boolean isEn) {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        String ent = sess != null ? sess.activeEntity : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        String text = "BẢN THẢO HỢP ĐỒNG PHẦN MỀM NHÃN KHOA (" + mergedContractNo + ")\n"
                + "• Bên A: " + LegalInfo.getEntityDisplayName(ent) + " (MST: " + LegalInfo.getEntityTaxId(ent) + ")\n"
                + "• Bên B: " + mergedBuyerName + (mergedBuyerTaxId.isEmpty() ? "" : (" (MST: " + mergedBuyerTaxId + ")")) + "\n"
                + "• Hạng mục: " + mergedItemTitle + " [" + mergedDeviceCode + "]\n"
                + "• Giá trị thanh toán (KCT): " + StaffModels.formatVnd(mergedTotalKctVnd, isEn) + "\n"
                + "• Tài khoản thụ hưởng: " + LegalInfo.getEntityBankSummary(ent);
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("AnNguyen_Contract_Draft", text));
            Toast.makeText(this,
                    isEn ? "Copied contract summary for Zalo!" : "Đã chép tóm tắt bản thảo Hợp đồng gửi Zalo!",
                    Toast.LENGTH_SHORT).show();
        }
    }

    // =========================================================================
    // 4. Mode 2: Live Authenticated HTTPS Portal (AdminPortal.html)
    // =========================================================================
    private void loadLiveAuthenticatedWebPortal() {
        if (secureWebView == null) {
            return;
        }
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        String baseUrl = StaffConfig.getActiveRelayUrl(this);
        if (!baseUrl.startsWith("https://")) {
            tvSecurityBanner.setText("Blocked non-HTTPS portal endpoint.");
            tvSecurityBanner.setVisibility(View.VISIBLE);
            return;
        }

        try {
            JSONObject ctxJson = new JSONObject();
            ctxJson.put("client", "AN_NGUYEN_STAFF_ANDROID");
            ctxJson.put("appSemVer", StaffConfig.APP_SEMVER);
            ctxJson.put("account", sess.account);
            ctxJson.put("role", sess.role);
            ctxJson.put("entityCode", sess.activeEntity);
            ctxJson.put("staffSessionToken", sess.sessionToken);

            String fragmentPayload = Base64.encodeToString(
                    ctxJson.toString().getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            );
            String sep = baseUrl.contains("?") ? "&" : "?";
            String fullPortalUrl = baseUrl + sep + "view=staff_mobile_portal&entity="
                    + Uri.encode(sess.activeEntity)
                    + "#staff_ctx=" + fragmentPayload;

            secureWebView.loadUrl(fullPortalUrl);
        } catch (JSONException e) {
            secureWebView.loadUrl(baseUrl);
        }
    }
}
