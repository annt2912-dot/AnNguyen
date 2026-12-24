package com.annguyen.staff;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Cong WebView Bao mat Noi bo tich hop Cau noi SSO 01 gio (AnNguyenStaffBridge — v1.5.0 Build 9).
 * - Chi cho phep ket noi HTTPS, chan tuyet doi file:// va http://.
 * - Tu dong bom phien ANMSESS1.* (han 01 gio) vao sessionStorage cua AdminPortal.html,
 *   StaffHRAdmin_Addon (?view=staff_hr_admin), StaffAdminCenter (?view=staff_admin) va
 *   QrMobileApprove (?view=qr_approve) de nhan su mo thang vao giao dien dieu hanh khong can go lai MK.
 * - Ho tro chon tep upload (file chooser SAF Intent) va tai tep xuat (.docx / .xlsx / .zip / .csv).
 */
public class PortalWebViewActivity extends Activity {

    public static final String EXTRA_TARGET_URL = "extra_target_url";
    public static final String EXTRA_VIEW_NAME = "extra_view_name";
    public static final String EXTRA_TITLE = "extra_title";

    private static final int REQ_WEBVIEW_FILE_CHOOSER = 8805;

    private static final int COLOR_NAVY = Color.parseColor("#155178");
    private static final int COLOR_TEAL = Color.parseColor("#0D6770");

    private WebView webView;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> pendingFilePathCallback;

    public static void openPortalHome(Context ctx, String titleOpt) {
        Intent i = new Intent(ctx, PortalWebViewActivity.class);
        i.putExtra(EXTRA_TARGET_URL, StaffConfig.getActiveRelayUrl(ctx));
        if (titleOpt != null && !titleOpt.isEmpty()) {
            i.putExtra(EXTRA_TITLE, titleOpt);
        }
        ctx.startActivity(i);
    }

    public static void openPortalView(Context ctx, String viewName, String extraQueryOpt, String titleOpt) {
        Intent i = new Intent(ctx, PortalWebViewActivity.class);
        i.putExtra(EXTRA_TARGET_URL, StaffConfig.buildPortalViewUrl(ctx, viewName, extraQueryOpt));
        if (titleOpt != null && !titleOpt.isEmpty()) {
            i.putExtra(EXTRA_TITLE, titleOpt);
        }
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUiAndInitWebView();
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
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private String resolveTargetHttpsUrl(Intent intent) {
        if (intent != null) {
            String direct = intent.getStringExtra(EXTRA_TARGET_URL);
            if (direct == null || direct.trim().isEmpty()) {
                direct = intent.getStringExtra("url");
            }
            if (direct != null && direct.trim().startsWith("https://")) {
                return direct.trim();
            }
            String view = intent.getStringExtra(EXTRA_VIEW_NAME);
            if (view == null || view.trim().isEmpty()) {
                view = intent.getStringExtra("view");
            }
            if (view != null && !view.trim().isEmpty()) {
                return StaffConfig.buildPortalViewUrl(this, view.trim(), null);
            }
        }
        return StaffConfig.getActiveRelayUrl(this);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void buildUiAndInitWebView() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final String targetUrl = resolveTargetHttpsUrl(getIntent());
        String customTitle = getIntent() != null ? getIntent().getStringExtra(EXTRA_TITLE) : null;
        if (customTitle == null || customTitle.trim().isEmpty()) {
            customTitle = getIntent() != null ? getIntent().getStringExtra("title") : null;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(COLOR_NAVY);
        topBar.setPadding(dp(10), dp(8), dp(10), dp(8));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setText((customTitle != null && !customTitle.trim().isEmpty())
                ? ("🔒 " + customTitle.trim())
                : (isEn ? "🔒 AdminPortal Web v8.6" : "🔒 Cổng Điều Hành Web v8.6"));
        topBar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnQr = createMiniTopButton("📱 QR PC", COLOR_TEAL);
        LinearLayout.LayoutParams lpQr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        lpQr.rightMargin = dp(6);
        btnQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(PortalWebViewActivity.this, PortalQrLoginActivity.class));
            }
        });
        topBar.addView(btnQr, lpQr);

        Button btnReload = createMiniTopButton("🔄", Color.parseColor("#1E3A8A"));
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        lpRel.rightMargin = dp(6);
        btnReload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null) {
                    webView.reload();
                }
            }
        });
        topBar.addView(btnReload, lpRel);

        Button btnClose = createMiniTopButton(isEn ? "✕ Close" : "✕ Đóng", Color.parseColor("#991B1B"));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topBar.addView(btnClose, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUserAgentString(ws.getUserAgentString() + " AnNguyenStaffMobile/" + StaffConfig.APP_SEMVER);

        webView.addJavascriptInterface(new AnNguyenStaffJsBridge(), "AnNguyenStaffBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                if (uri == null) {
                    return false;
                }
                String scheme = uri.getScheme();
                if ("annguyenstaff".equalsIgnoreCase(scheme)) {
                    Intent qrIntent = new Intent(PortalWebViewActivity.this, PortalQrLoginActivity.class);
                    qrIntent.setData(uri);
                    startActivity(qrIntent);
                    return true;
                }
                if (!"https".equalsIgnoreCase(scheme)) {
                    Toast.makeText(PortalWebViewActivity.this,
                            "Chặn kết nối không phải HTTPS bảo mật.", Toast.LENGTH_SHORT).show();
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                injectPortalSessionSsoIfTrusted(view, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectPortalSessionSsoIfTrusted(view, url);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar != null) {
                    progressBar.setProgress(newProgress);
                    progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> filePathCallback,
                    FileChooserParams fileChooserParams) {
                if (pendingFilePathCallback != null) {
                    pendingFilePathCallback.onReceiveValue(null);
                }
                pendingFilePathCallback = filePathCallback;
                try {
                    Intent pickIntent = fileChooserParams != null
                            ? fileChooserParams.createIntent()
                            : new Intent(Intent.ACTION_GET_CONTENT).setType("*/*");
                    startActivityForResult(pickIntent, REQ_WEBVIEW_FILE_CHOOSER);
                    return true;
                } catch (RuntimeException ex) {
                    pendingFilePathCallback = null;
                    return false;
                }
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(
                    String url,
                    String userAgent,
                    String contentDisposition,
                    String mimetype,
                    long contentLength) {
                if (url != null && url.startsWith("https://")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        });

        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        webView.loadUrl(targetUrl);
    }

    /**
     * Tu dong bom token ANMSESS1.* (01 gio) vao sessionStorage cho khung Google Apps Script HtmlService
     * de AdminPortal.html / StaffHRAdmin_Addon mo thang khong can dang nhap lai.
     */
    private void injectPortalSessionSsoIfTrusted(WebView view, String currentUrl) {
        if (view == null || currentUrl == null || !currentUrl.startsWith("https://")) {
            return;
        }
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode || !sess.hasValidPortalToken1H()) {
            return;
        }
        Uri uri = Uri.parse(currentUrl);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        boolean isTrustedGasFrame = host.endsWith(".googleusercontent.com")
                || host.endsWith(".google.com")
                || currentUrl.startsWith(StaffConfig.getActiveRelayUrl(this));
        if (!isTrustedGasFrame) {
            return;
        }

        String safeTok = sess.portalSessionToken.replace("\\", "\\\\").replace("'", "\\'");
        long expMs = sess.portalSessionExpiresAtMs > 0L
                ? sess.portalSessionExpiresAtMs
                : (System.currentTimeMillis() + StaffConfig.PORTAL_SESSION_TTL_MS);

        String js = "(function(){try{"
                + "var cur=sessionStorage.getItem('anm_portal_sess_v64');"
                + "if(!cur){"
                + "sessionStorage.setItem('anm_portal_sess_v64','" + safeTok + "');"
                + "sessionStorage.setItem('anm_portal_sess_exp_v71','" + expMs + "');"
                + "}"
                + "}catch(e){}})();";
        view.evaluateJavascript(js, null);
    }

    private final class AnNguyenStaffJsBridge {

        @JavascriptInterface
        public String getSessionJson() {
            SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(PortalWebViewActivity.this);
            if (sess == null) {
                return "{}";
            }
            return sess.toWebViewBridgeJson(PortalWebViewActivity.this);
        }

        @JavascriptInterface
        public String getActiveEntity() {
            SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(PortalWebViewActivity.this);
            return sess != null ? sess.activeEntity : StaffConfig.ENTITY_AN_NGUYEN;
        }

        @JavascriptInterface
        public void openNativeQrScanner() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startActivity(new Intent(PortalWebViewActivity.this, PortalQrLoginActivity.class));
                }
            });
        }

        @JavascriptInterface
        public void closePortalWebView() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    finish();
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_WEBVIEW_FILE_CHOOSER) {
            if (pendingFilePathCallback != null) {
                Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                pendingFilePathCallback.onReceiveValue(results);
                pendingFilePathCallback = null;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    private Button createMiniTopButton(String label, int bgColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(8));
        b.setBackground(gd);
        return b;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
