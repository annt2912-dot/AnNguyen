package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Xac thuc & Mo khoa Phien Sinh trac hoc / PIN 6 so (v1.5.0_Official Build 9).
 * - Ho tro Dang nhap phien kep v8.6 (stf_* + ANMSESS1.* han 01 gio) voi du 6 vai tro RBAC
 *   qua V86RpcBridgeClient.loginStaffDualV86(...) kem du phong Che do Kiem thu Noi bo.
 * - Tich hop nut mo truc tiep StaffOnboardingActivity (Tu dang ky Tai khoan & Ho so Nhan su OTP Gmail).
 * - Ho tro Mo khoa nhanh bang Van tay / Khuon mat (BiometricLockHelper) hoac Ma PIN 6 so.
 * - Tu xoa phien va hien thi canh bao ro rang khi may chu tra ma SESSION_REVOKED hoac PENDING_APPROVAL.
 */
public class AuthActivity extends Activity {

    public static final String EXTRA_FORCE_UNLOCK = "extra_force_unlock";
    public static final String EXTRA_REVOKED_REASON = "extra_revoked_reason";
    public static final String EXTRA_PREFILL_ACCOUNT = "extra_prefill_account";

    private static final int REQ_STAFF_ONBOARDING = 8602;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_AMBER      = Color.parseColor("#B45309");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private EditText etAccount;
    private EditText etPassword;
    private Spinner spEntity;
    private ProgressBar progressBar;
    private TextView tvStatusBanner;
    private EditText etUnlockPin;

    private boolean loginInFlight = false;
    private boolean biometricAutoPrompted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        boolean forceUnlock = intent != null && intent.getBooleanExtra(EXTRA_FORCE_UNLOCK, false);
        String revokedReason = intent != null ? intent.getStringExtra(EXTRA_REVOKED_REASON) : null;
        String prefillAcc = intent != null ? intent.getStringExtra(EXTRA_PREFILL_ACCOUNT) : null;

        if (revokedReason != null && !revokedReason.trim().isEmpty()) {
            SecureSessionStore.clearSessionAndPin(this);
            buildFullSignInUi(revokedReason.trim(), prefillAcc);
            return;
        }

        SecureSessionStore.StaffSession existing = SecureSessionStore.loadSession(this);
        if (existing != null) {
            if (!forceUnlock && !SecureSessionStore.isUnlockRequired(this)) {
                navigateToMainWorkspace();
                return;
            }
            if (SecureSessionStore.hasPinConfigured(this)) {
                buildQuickUnlockUi(existing);
                return;
            }
            buildPinSetupUi(existing);
            return;
        }

        buildFullSignInUi(null, prefillAcc);
    }

    @Override
    protected void onResume() {
        super.onResume();
        SecureSessionStore.StaffSession existing = SecureSessionStore.loadSession(this);
        if (existing != null
                && SecureSessionStore.hasPinConfigured(this)
                && SecureSessionStore.isBiometricEnabled(this)
                && !biometricAutoPrompted) {
            biometricAutoPrompted = true;
            triggerBiometricPrompt();
        }
    }

    @Override
    protected void onDestroy() {
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    // =========================================================================
    // CHE DO 1: MO KHOA NHANH BANG VAN TAY / KHUON MAT HOAC MA PIN 6 SO
    // =========================================================================
    private void buildQuickUnlockUi(final SecureSessionStore.StaffSession sess) {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(28));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 15, COLOR_TEAL, 1));
        hdr.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn ? "🔒 Quick Security Unlock" : "🔒 Mở Khóa Bảo Mật Phiên Nhân Sự");
        hdr.addView(tvTitle);

        TextView tvUser = new TextView(this);
        tvUser.setTextColor(Color.parseColor("#E6B828"));
        tvUser.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        tvUser.setTypeface(Typeface.DEFAULT_BOLD);
        tvUser.setPadding(0, dp(5), 0, 0);
        tvUser.setText(sess.fullName + " (" + sess.account + ")\n" + sess.getLocalizedRoleBadge(isEn));
        hdr.addView(tvUser);
        root.addView(hdr);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#CBD5E1"), 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCard.topMargin = dp(14);
        card.setLayoutParams(lpCard);

        if (BiometricLockHelper.isBiometricAvailable(this) && SecureSessionStore.isBiometricEnabled(this)) {
            Button btnBio = createStyledButton(
                    isEn ? "👆 Unlock with Fingerprint / Face" : "👆 Mở Khóa Bằng Vân Tay / Khuôn Mặt",
                    COLOR_TEAL, Color.WHITE);
            btnBio.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    triggerBiometricPrompt();
                }
            });
            card.addView(btnBio, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        }

        TextView lblPin = new TextView(this);
        lblPin.setTextColor(COLOR_TEXT_DARK);
        lblPin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lblPin.setTypeface(Typeface.DEFAULT_BOLD);
        lblPin.setPadding(0, dp(12), 0, dp(6));
        lblPin.setText(isEn ? "Or enter your 6-digit internal PIN:" : "Hoặc nhập Mã PIN 6 số nội bộ trên máy:");
        card.addView(lblPin);

        etUnlockPin = new EditText(this);
        etUnlockPin.setHint("• • • • • •");
        etUnlockPin.setTextColor(COLOR_NAVY);
        etUnlockPin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        etUnlockPin.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etUnlockPin.setGravity(Gravity.CENTER);
        etUnlockPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etUnlockPin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        etUnlockPin.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#94A3B8"), 1));
        etUnlockPin.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(etUnlockPin);

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tvStatusBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        tvStatusBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpBan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBan.topMargin = dp(10);
        tvStatusBanner.setLayoutParams(lpBan);
        card.addView(tvStatusBanner);

        Button btnVerifyPin = createStyledButton(
                isEn ? "🔓 Unlock Workspace" : "🔓 Mở Khóa Bàn Làm Việc",
                COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpVer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpVer.topMargin = dp(12);
        btnVerifyPin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long lockRem = SecureSessionStore.getPinLockoutRemainingSeconds(AuthActivity.this);
                if (lockRem > 0L) {
                    showBanner((isEn ? "Too many wrong PIN attempts. Wait " : "Nhập sai quá 5 lần. Vui lòng chờ ")
                            + lockRem + "s.", COLOR_RED, "#FEF2F2", "#FCA5A5");
                    return;
                }
                String candidate = etUnlockPin.getText().toString().trim();
                if (SecureSessionStore.verifyPin(AuthActivity.this, candidate)) {
                    navigateToMainWorkspace();
                } else {
                    etUnlockPin.setText("");
                    long nextRem = SecureSessionStore.getPinLockoutRemainingSeconds(AuthActivity.this);
                    if (nextRem > 0L) {
                        showBanner("Tạm khóa PIN 60 giây do nhập sai 5 lần liên tiếp.", COLOR_RED, "#FEF2F2", "#FCA5A5");
                    } else {
                        showBanner(isEn ? "Incorrect 6-digit PIN." : "Mã PIN 6 số không chính xác.",
                                COLOR_RED, "#FEF2F2", "#FCA5A5");
                    }
                }
            }
        });
        card.addView(btnVerifyPin, lpVer);

        Button btnSwitchAcc = createStyledButton(
                isEn ? "🚪 Sign Out / Switch Account" : "🚪 Đăng Xuất / Đổi Tài Khoản Khác",
                Color.parseColor("#FEF2F2"), COLOR_RED);
        LinearLayout.LayoutParams lpSw = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpSw.topMargin = dp(10);
        btnSwitchAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SecureSessionStore.clearSessionAndPin(AuthActivity.this);
                buildFullSignInUi(null, null);
            }
        });
        card.addView(btnSwitchAcc, lpSw);

        root.addView(card);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void triggerBiometricPrompt() {
        final boolean isEn = StaffConfig.isEnglish(this);
        BiometricLockHelper.promptBiometricUnlock(this, isEn, new BiometricLockHelper.Callback() {
            @Override
            public void onAuthenticated() {
                navigateToMainWorkspace();
            }

            @Override
            public void onFallbackToPin(String message) {
                if (message != null && !message.isEmpty() && tvStatusBanner != null) {
                    showBanner(message, COLOR_TEXT_MUTED, "#F8FAFC", "#CBD5E1");
                }
                if (etUnlockPin != null) {
                    etUnlockPin.requestFocus();
                }
            }
        });
    }

    // =========================================================================
    // CHE DO 2: DANG NHAP TAI KHOAN CLOUD v8.6 + DANG KY NHAN SU HR OTP GMAIL
    // =========================================================================
    private void buildFullSignInUi(String initialAlertOpt, String prefillAccountOpt) {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(15), dp(16), dp(15), dp(30));

        // Top Bar (Language & Server Config)
        LinearLayout topTools = new LinearLayout(this);
        topTools.setOrientation(LinearLayout.HORIZONTAL);
        topTools.setGravity(Gravity.END);

        Button btnLang = createStyledButton(isEn ? "🌐 Tiếng Việt" : "🌐 English", Color.WHITE, COLOR_NAVY);
        LinearLayout.LayoutParams lpLang = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        lpLang.rightMargin = dp(8);
        btnLang.setPadding(dp(12), 0, dp(12), 0);
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffConfig.toggleLanguage(AuthActivity.this);
                buildFullSignInUi(null, etAccount != null ? etAccount.getText().toString() : null);
            }
        });
        topTools.addView(btnLang, lpLang);

        Button btnSrv = createStyledButton(isEn ? "⚙️ Server" : "⚙️ Máy chủ", Color.WHITE, COLOR_TEXT_MUTED);
        btnSrv.setPadding(dp(12), 0, dp(12), 0);
        btnSrv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showServerEndpointDialog(isEn);
            }
        });
        topTools.addView(btnSrv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        root.addView(topTools);

        // Corporate Header Card
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 15, COLOR_TEAL, 1));
        hdr.setPadding(dp(17), dp(16), dp(17), dp(16));
        LinearLayout.LayoutParams lpHdr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHdr.topMargin = dp(10);
        hdr.setLayoutParams(lpHdr);

        TextView tvBrand = new TextView(this);
        tvBrand.setTextColor(Color.WHITE);
        tvBrand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvBrand.setTypeface(Typeface.DEFAULT_BOLD);
        tvBrand.setText("AN NGUYÊN STAFF WORKSTATION v" + StaffConfig.APP_SEMVER);
        hdr.addView(tvBrand);

        TextView tvLegal = new TextView(this);
        tvLegal.setTextColor(Color.parseColor("#E6B828"));
        tvLegal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvLegal.setTypeface(Typeface.DEFAULT_BOLD);
        tvLegal.setPadding(0, dp(4), 0, 0);
        tvLegal.setText("CÔNG TY TNHH TMDV TBYT AN NGUYÊN (0317818605)\nNAM THANH (0318438162) · Đồng bộ WebScript v8.6");
        hdr.addView(tvLegal);
        root.addView(hdr);

        // Login Form Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#CBD5E1"), 1));
        card.setPadding(dp(16), dp(15), dp(16), dp(16));
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCard.topMargin = dp(12);
        card.setLayoutParams(lpCard);

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tvStatusBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        tvStatusBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpBan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBan.bottomMargin = dp(10);
        tvStatusBanner.setLayoutParams(lpBan);
        card.addView(tvStatusBanner);

        if (initialAlertOpt != null && !initialAlertOpt.isEmpty()) {
            showBanner("⛔ " + initialAlertOpt, COLOR_RED, "#FEF2F2", "#FCA5A5");
        }

        card.addView(createLabel(isEn ? "1. Staff Email / Account (*)" : "1. Email Tài Khoản Nhân Sự / Quản Trị (*)"));
        etAccount = new EditText(this);
        etAccount.setHint(isEn ? "Enter your authorized email..." : "Nhập Email tài khoản được phân quyền...");
        etAccount.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        etAccount.setTextColor(COLOR_TEXT_DARK);
        etAccount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        etAccount.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 10, Color.parseColor("#CBD5E1"), 1));
        etAccount.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (prefillAccountOpt != null && !prefillAccountOpt.trim().isEmpty()) {
            etAccount.setText(prefillAccountOpt.trim());
        }
        card.addView(etAccount);

        card.addView(createLabel(isEn ? "2. Access Password (*)" : "2. Mật Khẩu Truy Cập (*)"));
        etPassword = new EditText(this);
        etPassword.setHint(isEn ? "Enter password..." : "Nhập mật khẩu đăng nhập...");
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setTextColor(COLOR_TEXT_DARK);
        etPassword.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        etPassword.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 10, Color.parseColor("#CBD5E1"), 1));
        etPassword.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(etPassword);

        card.addView(createLabel(isEn ? "3. Default Working Legal Entity" : "3. Pháp Nhân Làm Việc Mặc Định"));
        spEntity = new Spinner(this);
        String[] entities = new String[]{
                "🏥 AN NGUYÊN (MST: 0317818605)",
                "🌐 NAM THANH (MST: 0318438162)"
        };
        ArrayAdapter<String> entAdapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, entities);
        entAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spEntity.setAdapter(entAdapter);
        spEntity.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 10, Color.parseColor("#CBD5E1"), 1));
        spEntity.setPadding(dp(8), dp(6), dp(8), dp(6));
        card.addView(spEntity);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.topMargin = dp(10);
        card.addView(progressBar, lpProg);

        final Button btnSignIn = createStyledButton(
                isEn ? "🔐 SIGN IN WORKSPACE v1.5.0" : "🔐 ĐĂNG NHẬP HỆ THỐNG v1.5.0",
                COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpLogin = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpLogin.topMargin = dp(14);
        btnSignIn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeSignIn(btnSignIn, isEn);
            }
        });
        card.addView(btnSignIn, lpLogin);

        // Divider + Self-Registration HR OTP Button
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#E2E8F0"));
        LinearLayout.LayoutParams lpDiv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lpDiv.topMargin = dp(14);
        lpDiv.bottomMargin = dp(12);
        card.addView(divider, lpDiv);

        Button btnRegisterHr = createStyledButton(
                isEn ? "📝 Register Staff Account & HR Dossier (Gmail OTP)"
                        : "📝 Đăng Ký Tài Khoản & Hồ Sơ Nhân Viên (OTP Gmail)",
                Color.parseColor("#F0FDFA"), COLOR_TEAL);
        btnRegisterHr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent regIntent = new Intent(AuthActivity.this, StaffOnboardingActivity.class);
                startActivityForResult(regIntent, REQ_STAFF_ONBOARDING);
            }
        });
        card.addView(btnRegisterHr, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        root.addView(card);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void executeSignIn(final Button btnSignIn, final boolean isEn) {
        if (loginInFlight) {
            return;
        }
        final String acc = etAccount.getText().toString().trim();
        final String pwd = etPassword.getText().toString().trim();
        final String entity = spEntity.getSelectedItemPosition() == 1
                ? StaffConfig.ENTITY_NAM_THANH
                : StaffConfig.ENTITY_AN_NGUYEN;

        if (acc.isEmpty() || pwd.isEmpty()) {
            showBanner(isEn ? "Please enter both Account and Password."
                    : "Vui lòng nhập đầy đủ Email tài khoản và Mật khẩu.",
                    COLOR_RED, "#FEF2F2", "#FCA5A5");
            return;
        }

        // Che do Kiem thu Noi bo co kiem soat (giu tuong thich v1.0 - v1.4)
        if (RelayApiClient.INTERNAL_DEMO_ACCESS_KEY.equals(pwd) && acc.endsWith(".demo")) {
            String demoRole = acc.startsWith("quanly")
                    ? SecureSessionStore.ROLE_MANAGER_ADMIN
                    : (acc.startsWith("ketoan") ? SecureSessionStore.ROLE_ACCOUNTANT : SecureSessionStore.ROLE_STAFF_TECH_CS);
            SecureSessionStore.StaffSession demoSess = new SecureSessionStore.StaffSession(
                    "STF-DEMO",
                    acc,
                    "Tài khoản Kiểm thử Nội bộ",
                    demoRole,
                    entity,
                    StaffConfig.ENTITY_BOTH,
                    "demo_local_token",
                    "",
                    true
            );
            SecureSessionStore.saveSession(this, demoSess);
            buildPinSetupUi(demoSess);
            return;
        }

        loginInFlight = true;
        btnSignIn.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        tvStatusBanner.setVisibility(View.GONE);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.DualLoginResult res =
                        V86RpcBridgeClient.loginStaffDualV86(AuthActivity.this, acc, pwd, entity, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        loginInFlight = false;
                        btnSignIn.setEnabled(true);
                        progressBar.setVisibility(View.GONE);

                        if (res.ok && res.session != null) {
                            etPassword.setText("");
                            if (SecureSessionStore.hasPinConfigured(AuthActivity.this)) {
                                SecureSessionStore.markUnlockedNow(AuthActivity.this);
                                navigateToMainWorkspace();
                            } else {
                                buildPinSetupUi(res.session);
                            }
                            return;
                        }

                        if (res.pendingApproval) {
                            showBanner("⏳ " + res.message, COLOR_AMBER, "#FFFBEB", "#FCD34D");
                        } else {
                            showBanner("⛔ " + res.message, COLOR_RED, "#FEF2F2", "#FCA5A5");
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // CHE DO 3: THIET LAP MA PIN 6 SO & BAT SINH TRAC HOC LAN DAU
    // =========================================================================
    private void buildPinSetupUi(final SecureSessionStore.StaffSession sess) {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(28));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, COLOR_TEAL, 2));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn ? "🛡️ Create 6-Digit Quick Unlock PIN" : "🛡️ Tạo Mã PIN 6 Số Mở Nhanh Trên Điện Thoại");
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setTextColor(COLOR_TEXT_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        tvDesc.setText(isEn
                ? "Signed in as " + sess.account + " (" + sess.getLocalizedRoleBadge(true) + "). Set a 6-digit PIN so you can unlock quickly with Fingerprint/Face next time."
                : "Đã xác thực " + sess.account + " (" + sess.getLocalizedRoleBadge(false) + "). Hãy đặt 6 chữ số PIN nội bộ để những lần mở App sau chỉ cần chạm Vân tay / Khuôn mặt.");
        card.addView(tvDesc);

        final EditText etPin1 = new EditText(this);
        etPin1.setHint(isEn ? "Enter 6-digit PIN" : "Nhập 6 chữ số PIN mới");
        etPin1.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etPin1.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        etPin1.setGravity(Gravity.CENTER);
        etPin1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        etPin1.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etPin1.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#CBD5E1"), 1));
        etPin1.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(etPin1);

        final EditText etPin2 = new EditText(this);
        etPin2.setHint(isEn ? "Confirm 6-digit PIN" : "Nhập lại 6 chữ số PIN");
        etPin2.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etPin2.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        etPin2.setGravity(Gravity.CENTER);
        etPin2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        etPin2.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etPin2.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 10, Color.parseColor("#CBD5E1"), 1));
        etPin2.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lpP2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpP2.topMargin = dp(9);
        card.addView(etPin2, lpP2);

        final CheckBox chkBio = new CheckBox(this);
        chkBio.setChecked(BiometricLockHelper.isBiometricAvailable(this));
        chkBio.setTextColor(COLOR_TEXT_DARK);
        chkBio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chkBio.setText(isEn ? "Enable Fingerprint / Face unlock" : "Bật mở khóa nhanh bằng Vân tay / Khuôn mặt");
        LinearLayout.LayoutParams lpChk = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpChk.topMargin = dp(10);
        card.addView(chkBio, lpChk);

        Button btnSavePin = createStyledButton(
                isEn ? "✅ Save PIN & Enter Workspace" : "✅ Lưu Mã PIN & Vào Bàn Làm Việc",
                COLOR_GREEN, Color.WHITE);
        LinearLayout.LayoutParams lpSave = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpSave.topMargin = dp(14);
        btnSavePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String p1 = etPin1.getText().toString().trim();
                String p2 = etPin2.getText().toString().trim();
                if (!p1.matches("\\d{6}")) {
                    Toast.makeText(AuthActivity.this,
                            isEn ? "PIN must be exactly 6 digits." : "Mã PIN phải gồm đúng 6 chữ số.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!p1.equals(p2)) {
                    Toast.makeText(AuthActivity.this,
                            isEn ? "PIN confirmation does not match." : "Mã PIN nhập lại chưa khớp.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                SecureSessionStore.savePin(AuthActivity.this, p1);
                SecureSessionStore.setBiometricEnabled(AuthActivity.this, chkBio.isChecked());
                SecureSessionStore.markUnlockedNow(AuthActivity.this);
                navigateToMainWorkspace();
            }
        });
        card.addView(btnSavePin, lpSave);

        root.addView(card);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void showServerEndpointDialog(final boolean isEn) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        final EditText etUrl = new EditText(this);
        etUrl.setHint("https://...");
        etUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (StaffConfig.isUsingCustomRelayEndpoint(this)) {
            etUrl.setText(StaffConfig.getActiveRelayUrl(this));
        }
        box.addView(createLabel(isEn ? "Custom HTTPS Relay URL (blank = embedded default):"
                : "URL HTTPS WebScript tùy chỉnh (để trống = mặc định An Nguyên):"));
        box.addView(etUrl);

        final EditText etTok = new EditText(this);
        etTok.setHint("X-Relay-Token");
        etTok.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(createLabel(isEn ? "Custom Relay Secret Token (optional):"
                : "Khóa Relay Secret Token (để trống = mặc định):"));
        box.addView(etTok);

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "⚙️ HTTPS Relay Endpoint" : "⚙️ Cấu Hình Cổng Máy Chủ HTTPS")
                .setView(box)
                .setPositiveButton(isEn ? "Save" : "Lưu", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String u = etUrl.getText().toString().trim();
                        String t = etTok.getText().toString().trim();
                        if (!u.isEmpty() && !u.startsWith("https://")) {
                            Toast.makeText(AuthActivity.this, "URL bắt buộc bắt đầu bằng https://", Toast.LENGTH_LONG).show();
                            return;
                        }
                        StaffConfig.saveCustomRelayEndpoint(AuthActivity.this, u, t);
                        Toast.makeText(AuthActivity.this, "Đã lưu cấu hình máy chủ.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(isEn ? "Reset Default" : "Mặc định", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StaffConfig.resetToEmbeddedRelayEndpoint(AuthActivity.this);
                        Toast.makeText(AuthActivity.this, "Đã khôi phục cổng mặc định.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_STAFF_ONBOARDING && resultCode == RESULT_OK && data != null) {
            String regEmail = data.getStringExtra(StaffOnboardingActivity.EXTRA_REGISTERED_EMAIL);
            if (regEmail != null && !regEmail.isEmpty() && etAccount != null) {
                etAccount.setText(regEmail.trim().toLowerCase(Locale.US));
                if (etPassword != null) {
                    etPassword.requestFocus();
                }
            }
        }
    }

    private void navigateToMainWorkspace() {
        Intent i = new Intent(this, MainActivity.class);
        startActivity(i);
        finish();
    }

    private TextView createLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(9), 0, dp(4));
        return tv;
    }

    private Button createStyledButton(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        int stroke = (bg == Color.WHITE) ? Color.parseColor("#CBD5E1") : bg;
        b.setBackground(roundedBox(bg, 11, stroke, 1));
        return b;
    }

    private void showBanner(String msg, int textColor, String bgHex, String borderHex) {
        tvStatusBanner.setText(msg);
        tvStatusBanner.setTextColor(textColor);
        tvStatusBanner.setBackground(roundedBox(
                Color.parseColor(bgHex), 10, Color.parseColor(borderHex), 1));
        tvStatusBanner.setVisibility(View.VISIBLE);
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
