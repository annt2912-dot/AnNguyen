package com.annguyen.staff;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Quet Ma QR & Phe duyet Dang nhap Cong Quan tri Web / WinApp (v1.5.0 Build 9 - Banking-Safe).
 * - Giu nguyen chuan 5 quyen an toan Ngan hang trong AndroidManifest.xml (KHONG xin quyen CAMERA
 *   trong Manifest de tuong thich co che quet RASP cua cac ung dung Mobile Banking).
 * - Ket noi truc tiep V86RpcBridgeClient.sendMobileQrLoginAction(...) va kho phien kep SecureSessionStore.
 * - Ho tro 3 kenh quet linh hoat:
 *     1) Google Play Services System Code Scanner (GmsBarcodeScanning qua Reflection dong).
 *     2) Deep-Link / Scanner Intent (annguyenstaff://qrlogin hoac ?view=qr_approve&cid=...&n=...).
 *     3) Nhap Ma ghep noi 6 ky tu (XXX-XXX) tu dong dinh dang hoac dan nhanh tu Clipboard.
 */
public class PortalQrLoginActivity extends Activity {

    public static final String EXTRA_INITIAL_QR_DATA = "extra_initial_qr_data";
    private static final int REQ_EXTERNAL_QR_SCAN = 8701;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private EditText etPairOrPayload;
    private ProgressBar progressBar;
    private TextView tvStatusBanner;
    private LinearLayout confirmBox;
    private TextView tvPcSummary;
    private Button btnApprove;
    private Button btnDeny;

    private String inspectedChallengeId = "";
    private String inspectedVerifyNonce = "";
    private boolean requestInFlight = false;
    private boolean formattingPairCode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildScreenLayout();

        String incoming = extractIncomingQrPayload(getIntent());
        if (!incoming.isEmpty()) {
            etPairOrPayload.setText(incoming);
            triggerInspectChallenge(incoming);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            Intent authIntent = new Intent(this, AuthActivity.class);
            authIntent.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, true);
            startActivity(authIntent);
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
        super.onDestroy();
    }

    private String extractIncomingQrPayload(Intent intent) {
        if (intent == null) {
            return "";
        }
        String extra = intent.getStringExtra(EXTRA_INITIAL_QR_DATA);
        if (extra != null && !extra.trim().isEmpty()) {
            return extra.trim();
        }
        Uri data = intent.getData();
        if (data != null) {
            String cid = data.getQueryParameter("cid");
            String n = data.getQueryParameter("n");
            if (cid != null && n != null && !cid.isEmpty() && !n.isEmpty()) {
                return "ANMQRLOGIN1|" + cid.trim() + "|" + n.trim();
            }
            String pair = data.getQueryParameter("pair");
            if (pair != null && !pair.trim().isEmpty()) {
                return pair.trim();
            }
            return data.toString();
        }
        return "";
    }

    private void buildScreenLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);

        ScrollView rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(COLOR_BG);
        rootScroll.setFillViewport(true);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(14), dp(14), dp(14), dp(28));

        // 1. Header Banner
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        header.setPadding(dp(16), dp(15), dp(16), dp(15));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn ? "📱 Scan QR to Sign In Web / PC" : "📱 Quét Mã QR Đăng Nhập Web / Máy Tính");
        header.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvSub.setPadding(0, dp(4), 0, 0);
        String accInfo = sess != null
                ? (sess.account + " · " + sess.getLocalizedRoleBadge(isEn))
                : (isEn ? "Not signed in" : "Chưa đăng nhập");
        tvSub.setText(accInfo);
        header.addView(tvSub);

        container.addView(header);

        // 2. Scanner & Pair Code Card
        LinearLayout scanCard = new LinearLayout(this);
        scanCard.setOrientation(LinearLayout.VERTICAL);
        scanCard.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#CBD5E1"), 1));
        scanCard.setPadding(dp(15), dp(14), dp(15), dp(15));
        LinearLayout.LayoutParams lpScan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpScan.topMargin = dp(12);
        scanCard.setLayoutParams(lpScan);

        Button btnOpenScanner = createStyledButton(
                isEn ? "📷 Open System QR Camera Scanner" : "📷 Mở Ống Kính Quét Mã QR Trên Màn Hình PC",
                COLOR_TEAL, Color.WHITE);
        btnOpenScanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchBankingSafeQrScanner(isEn);
            }
        });
        scanCard.addView(btnOpenScanner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        TextView tvOr = new TextView(this);
        tvOr.setTextColor(COLOR_TEXT_MUTED);
        tvOr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvOr.setPadding(0, dp(12), 0, dp(5));
        tvOr.setTypeface(Typeface.DEFAULT_BOLD);
        tvOr.setText(isEn
                ? "Or enter the 6-character Pair Code shown below the PC QR:"
                : "Hoặc nhập Mã ghép nối 6 ký tự dưới mã QR trên máy tính:");
        scanCard.addView(tvOr);

        etPairOrPayload = new EditText(this);
        etPairOrPayload.setHint(isEn ? "e.g. 8K4-P9M" : "VD: 8K4-P9M");
        etPairOrPayload.setTextColor(COLOR_NAVY);
        etPairOrPayload.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        etPairOrPayload.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etPairOrPayload.setGravity(Gravity.CENTER);
        etPairOrPayload.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        etPairOrPayload.setFilters(new InputFilter[]{new InputFilter.LengthFilter(340)});
        etPairOrPayload.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#94A3B8"), 1));
        etPairOrPayload.setPadding(dp(12), dp(10), dp(12), dp(10));
        etPairOrPayload.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (formattingPairCode || s == null) {
                    return;
                }
                String raw = s.toString();
                if (raw.length() <= 7 && !raw.contains("|") && !raw.contains(":")) {
                    String alnum = raw.toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
                    if (alnum.length() > 6) {
                        alnum = alnum.substring(0, 6);
                    }
                    String formatted = alnum.length() > 3
                            ? (alnum.substring(0, 3) + "-" + alnum.substring(3))
                            : alnum;
                    if (!formatted.equals(raw)) {
                        formattingPairCode = true;
                        etPairOrPayload.setText(formatted);
                        etPairOrPayload.setSelection(formatted.length());
                        formattingPairCode = false;
                    }
                }
            }
        });
        scanCard.addView(etPairOrPayload);

        LinearLayout rowActions = new LinearLayout(this);
        rowActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRow.topMargin = dp(10);
        rowActions.setLayoutParams(lpRow);

        Button btnPaste = createStyledButton(isEn ? "📋 Paste" : "📋 Dán mã",
                Color.parseColor("#F1F5F9"), COLOR_NAVY);
        LinearLayout.LayoutParams lpPaste = new LinearLayout.LayoutParams(0, dp(44), 0.38f);
        lpPaste.rightMargin = dp(8);
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });
        rowActions.addView(btnPaste, lpPaste);

        Button btnCheck = createStyledButton(
                isEn ? "🔍 Verify PC Code" : "🔍 Kiểm Tra Mã PC",
                COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpCheck = new LinearLayout.LayoutParams(0, dp(44), 0.62f);
        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerInspectChallenge(etPairOrPayload.getText().toString().trim());
            }
        });
        rowActions.addView(btnCheck, lpCheck);

        scanCard.addView(rowActions);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.topMargin = dp(10);
        scanCard.addView(progressBar, lpProg);

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvStatusBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        tvStatusBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpSt = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSt.topMargin = dp(10);
        tvStatusBanner.setLayoutParams(lpSt);
        scanCard.addView(tvStatusBanner);

        container.addView(scanCard);

        // 3. Confirmation Card
        confirmBox = new LinearLayout(this);
        confirmBox.setOrientation(LinearLayout.VERTICAL);
        confirmBox.setBackground(roundedBox(COLOR_CARD, 14, COLOR_GREEN, 2));
        confirmBox.setPadding(dp(15), dp(14), dp(15), dp(15));
        confirmBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpConf = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpConf.topMargin = dp(12);
        confirmBox.setLayoutParams(lpConf);

        TextView tvConfHdr = new TextView(this);
        tvConfHdr.setTextColor(COLOR_NAVY);
        tvConfHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvConfHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvConfHdr.setText(isEn ? "🛡️ Confirm PC Sign-In Request" : "🛡️ Xác Nhận Mở Cổng Trên Máy Tính");
        confirmBox.addView(tvConfHdr);

        tvPcSummary = new TextView(this);
        tvPcSummary.setTextColor(COLOR_TEXT_DARK);
        tvPcSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvPcSummary.setLineSpacing(0f, 1.25f);
        tvPcSummary.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#E2E8F0"), 1));
        tvPcSummary.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lpSum = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSum.topMargin = dp(9);
        lpSum.bottomMargin = dp(12);
        confirmBox.addView(tvPcSummary, lpSum);

        btnApprove = createStyledButton(
                isEn ? "✅ APPROVE SIGN-IN (1-HOUR SESSION)" : "✅ CHO PHÉP ĐĂNG NHẬP (MỞ PHIÊN 01 GIỜ)",
                COLOR_GREEN, Color.WHITE);
        btnApprove.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerApproveOrDeny(true);
            }
        });
        confirmBox.addView(btnApprove, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        btnDeny = createStyledButton(
                isEn ? "🚫 Deny & Cancel QR" : "🚫 Từ Chối & Hủy Mã QR Này",
                Color.parseColor("#FEF2F2"), COLOR_RED);
        LinearLayout.LayoutParams lpDeny = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lpDeny.topMargin = dp(8);
        btnDeny.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerApproveOrDeny(false);
            }
        });
        confirmBox.addView(btnDeny, lpDeny);

        container.addView(confirmBox);

        // 4. Back Button
        Button btnBack = createStyledButton(
                isEn ? "← Back to Workspace" : "← Quay lại Bàn Làm Việc",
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
        container.addView(btnBack, lpBack);

        rootScroll.addView(container);
        setContentView(rootScroll);
    }

    /**
     * Goi Google Play Services System Code Scanner (GmsBarcodeScanning) bang Reflection dong
     * de quet QR ma KHONG can xin quyen android.permission.CAMERA trong AndroidManifest.xml.
     */
    private void launchBankingSafeQrScanner(final boolean isEn) {
        try {
            Class<?> scanningCls = Class.forName("com.google.mlkit.vision.codescanner.GmsBarcodeScanning");
            Method getClientMethod = scanningCls.getMethod("getClient", Context.class);
            Object scannerClient = getClientMethod.invoke(null, this);
            Method startScanMethod = scannerClient.getClass().getMethod("startScan");
            Object taskObj = startScanMethod.invoke(scannerClient);

            Class<?> successListenerCls = Class.forName("com.google.android.gms.tasks.OnSuccessListener");
            Object successProxy = Proxy.newProxyInstance(
                    successListenerCls.getClassLoader(),
                    new Class<?>[]{successListenerCls},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                            if ("onSuccess".equals(method.getName()) && args != null && args.length > 0 && args[0] != null) {
                                Object barcodeObj = args[0];
                                Method getRawVal = barcodeObj.getClass().getMethod("getRawValue");
                                final String rawVal = (String) getRawVal.invoke(barcodeObj);
                                if (rawVal != null && !rawVal.trim().isEmpty()) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            etPairOrPayload.setText(rawVal.trim());
                                            triggerInspectChallenge(rawVal.trim());
                                        }
                                    });
                                }
                            }
                            return null;
                        }
                    });

            Class<?> failureListenerCls = Class.forName("com.google.android.gms.tasks.OnFailureListener");
            Object failProxy = Proxy.newProxyInstance(
                    failureListenerCls.getClassLoader(),
                    new Class<?>[]{failureListenerCls},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("onFailure".equals(method.getName())) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        showBanner(isEn
                                                ? "Scanner closed or initializing. You can also enter the 6-character Pair Code below."
                                                : "Đã đóng ống kính hoặc thiết bị đang tải mô-đun quét. Bạn có thể nhập nhanh Mã 6 ký tự bên dưới.",
                                                false);
                                    }
                                });
                            }
                            return null;
                        }
                    });

            taskObj.getClass().getMethod("addOnSuccessListener", successListenerCls).invoke(taskObj, successProxy);
            taskObj.getClass().getMethod("addOnFailureListener", failureListenerCls).invoke(taskObj, failProxy);
            return;
        } catch (Throwable ignoredNoGmsScanner) {
            // Chuyen sang Intent quet ma QR he thong hoac trang WebView ?view=qr_approve
        }

        try {
            Intent scanIntent = new Intent("com.google.zxing.client.android.SCAN");
            scanIntent.putExtra("SCAN_MODE", "QR_CODE_MODE");
            startActivityForResult(scanIntent, REQ_EXTERNAL_QR_SCAN);
        } catch (RuntimeException exNoScanner) {
            showBanner(isEn
                    ? "Enter the 6-character Pair Code shown below the PC QR code to approve sign-in immediately."
                    : "Hãy nhập 6 ký tự Mã ghép nối dưới mã QR trên màn hình máy tính để mở khóa ngay!",
                    false);
            etPairOrPayload.requestFocus();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXTERNAL_QR_SCAN && resultCode == RESULT_OK && data != null) {
            String contents = data.getStringExtra("SCAN_RESULT");
            if (contents != null && !contents.trim().isEmpty()) {
                etPairOrPayload.setText(contents.trim());
                triggerInspectChallenge(contents.trim());
            }
        }
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                String txt = clip.getItemAt(0).getText().toString().trim();
                etPairOrPayload.setText(txt);
                triggerInspectChallenge(txt);
            }
        }
    }

    private void triggerInspectChallenge(final String rawQrOrPair) {
        final boolean isEn = StaffConfig.isEnglish(this);
        if (requestInFlight) {
            return;
        }
        if (rawQrOrPair == null || rawQrOrPair.trim().isEmpty()) {
            showBanner(isEn ? "Please scan QR or enter the 6-character Pair Code."
                    : "Vui lòng quét mã QR hoặc nhập Mã ghép nối 6 ký tự.", true);
            return;
        }

        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            Toast.makeText(this,
                    isEn ? "Please sign in with an online staff account first."
                            : "Vui lòng đăng nhập tài khoản trực tuyến trên App trước khi duyệt QR.",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        requestInFlight = true;
        confirmBox.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        showBanner(isEn ? "Verifying PC QR challenge..." : "Đang kiểm tra mã QR máy tính...", false);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject resp = V86RpcBridgeClient.sendMobileQrLoginAction(
                            PortalQrLoginActivity.this,
                            "staff_mobile_qr_inspect",
                            rawQrOrPair.trim(),
                            "",
                            ""
                    );
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            progressBar.setVisibility(View.GONE);
                            handleInspectResponse(resp, isEn);
                        }
                    });
                } catch (final java.io.IOException | org.json.JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            progressBar.setVisibility(View.GONE);
                            showBanner((isEn ? "Connection error: " : "Lỗi kết nối: ") + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void handleInspectResponse(JSONObject resp, boolean isEn) {
        if (resp == null) {
            showBanner(isEn ? "Empty server response." : "Máy chủ không phản hồi.", true);
            return;
        }
        if (resp.optBoolean("revoked", false) || "SESSION_REVOKED".equalsIgnoreCase(resp.optString("errorCode"))) {
            SecureSessionStore.clearSessionAndPin(this);
            Intent i = new Intent(this, AuthActivity.class);
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON,
                    resp.optString("error", "Phiên thiết bị đã bị Quản trị viên thu hồi."));
            startActivity(i);
            finish();
            return;
        }
        if (!resp.optBoolean("ok", false)) {
            showBanner(resp.optString("error", resp.optString("message", "Mã QR không hợp lệ hoặc đã hết hạn.")), true);
            return;
        }

        inspectedChallengeId = resp.optString("challengeId", "");
        inspectedVerifyNonce = resp.optString("qrVerifyNonce", "");
        JSONObject pc = resp.optJSONObject("pcClient");
        JSONObject ap = resp.optJSONObject("approver");

        String browser = pc != null ? pc.optString("browserLabel", "Web Browser") : "Web Browser";
        String osLabel = pc != null ? pc.optString("osLabel", "Desktop PC") : "Desktop PC";
        String email   = ap != null ? ap.optString("email", "") : "";
        String roleLbl = ap != null ? ap.optString("roleLabel", ap.optString("role", "")) : "";
        String reqTime = resp.optString("requestedAtVn", "");

        String summary = (isEn ? "• Account: " : "• Tài khoản mở cổng: ") + email
                + "\n" + (isEn ? "• RBAC Role: " : "• Phân quyền RBAC: ") + roleLbl
                + "\n" + (isEn ? "• PC Browser: " : "• Trình duyệt PC: ") + browser
                + "\n" + (isEn ? "• PC System: " : "• Hệ điều hành PC: ") + osLabel
                + "\n" + (isEn ? "• Requested at: " : "• Thời điểm tạo mã: ") + reqTime;

        tvPcSummary.setText(summary);
        confirmBox.setVisibility(View.VISIBLE);
        showBanner(isEn
                ? "PC notified! Tap APPROVE below to open the 1-hour session."
                : "Màn hình máy tính đã nhận tín hiệu quét! Bấm CHO PHÉP bên dưới để mở khóa ngay.",
                false);
    }

    private void triggerApproveOrDeny(final boolean isApprove) {
        final boolean isEn = StaffConfig.isEnglish(this);
        if (requestInFlight || inspectedChallengeId.isEmpty() || inspectedVerifyNonce.isEmpty()) {
            return;
        }

        requestInFlight = true;
        btnApprove.setEnabled(false);
        btnDeny.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject resp = V86RpcBridgeClient.sendMobileQrLoginAction(
                            PortalQrLoginActivity.this,
                            isApprove ? "staff_mobile_qr_approve" : "staff_mobile_qr_deny",
                            "",
                            inspectedChallengeId,
                            inspectedVerifyNonce
                    );
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnApprove.setEnabled(true);
                            btnDeny.setEnabled(true);
                            progressBar.setVisibility(View.GONE);

                            if (resp != null && resp.optBoolean("ok", false)) {
                                confirmBox.setVisibility(View.GONE);
                                inspectedChallengeId = "";
                                inspectedVerifyNonce = "";
                                etPairOrPayload.setText("");
                                String msg = resp.optString("message",
                                        isApprove ? "Đã mở khóa Cổng Quản trị trên máy tính!" : "Đã từ chối mã QR.");
                                showBanner("✅ " + msg, false);
                                Toast.makeText(PortalQrLoginActivity.this, msg, Toast.LENGTH_LONG).show();
                            } else {
                                String err = resp != null ? resp.optString("error", "Lỗi xử lý yêu cầu.") : "Lỗi kết nối.";
                                showBanner(err, true);
                            }
                        }
                    });
                } catch (final java.io.IOException | org.json.JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnApprove.setEnabled(true);
                            btnDeny.setEnabled(true);
                            progressBar.setVisibility(View.GONE);
                            showBanner((isEn ? "Error: " : "Lỗi: ") + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void showBanner(String message, boolean isError) {
        tvStatusBanner.setText(message);
        tvStatusBanner.setTextColor(isError ? COLOR_RED : COLOR_GREEN);
        tvStatusBanner.setBackground(roundedBox(
                isError ? Color.parseColor("#FEF2F2") : Color.parseColor("#ECFDF5"),
                10,
                isError ? Color.parseColor("#FCA5A5") : Color.parseColor("#6EE7B7"),
                1));
        tvStatusBanner.setVisibility(View.VISIBLE);
    }

    private Button createStyledButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        int stroke = (bgColor == Color.WHITE) ? Color.parseColor("#CBD5E1") : bgColor;
        b.setBackground(roundedBox(bgColor, 11, stroke, 1));
        return b;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics());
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
