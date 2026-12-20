package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Xac thuc Phan quyen & Mo khoa Nhanh (Giai doan 1.2):
 * 1) MODE_LOGIN     : Dang nhap 3 nhom vai tro (CSKH-Ky thuat / Ke toan / Quan ly-GD) & chon Phap nhan.
 * 2) MODE_SETUP_PIN : Tao ma PIN 6 so ma hoa PBKDF2 + bat mo khoa Van tay / Khuon mat.
 * 3) MODE_UNLOCK    : Mo khoa 1 cham bang BiometricPrompt hoac PIN 6 so + tu dong quet thu hoi phien tu xa.
 */
public final class AuthActivity extends Activity {

    public static final String EXTRA_FORCE_UNLOCK = "force_unlock";
    public static final String EXTRA_REVOKED_REASON = "revoked_reason";

    private static final int MODE_LOGIN = 1;
    private static final int MODE_SETUP_PIN = 2;
    private static final int MODE_UNLOCK = 3;

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_BG = Color.parseColor("#F2F6F8");
    private static final int COLOR_CARD = Color.WHITE;
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");
    private static final int COLOR_SUCCESS = Color.parseColor("#0E763C");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private int currentMode = MODE_LOGIN;
    private String selectedRole = StaffConfig.ROLE_STAFF_TECH_CS;
    private String selectedEntity = LegalInfo.ENTITY_CODE_AN_NGUYEN;
    private SecureSessionStore.StaffSession pendingPinSession = null;

    private CancellationSignal activeBiometricSignal = null;
    private boolean autoPromptedBiometricThisResume = false;

    private LinearLayout rootContent;
    private TextView tvStatusBanner;
    private ProgressBar progressInline;
    private EditText etUnlockPinField;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureStatusBar();

        if (SecureSessionStore.hasActiveSession(this)) {
            if (!SecureSessionStore.hasQuickPin(this)) {
                pendingPinSession = SecureSessionStore.loadSession(this);
                currentMode = MODE_SETUP_PIN;
            } else if (!SecureSessionStore.isUnlockRequired(this)
                    && !getIntent().getBooleanExtra(EXTRA_FORCE_UNLOCK, false)) {
                navigateToMainWorkspace();
                return;
            } else {
                currentMode = MODE_UNLOCK;
            }
        } else {
            currentMode = MODE_LOGIN;
        }

        rebuildScreenUi();

        String revokedMsg = getIntent().getStringExtra(EXTRA_REVOKED_REASON);
        if (revokedMsg != null && !revokedMsg.trim().isEmpty()) {
            showBanner(revokedMsg, true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentMode == MODE_UNLOCK) {
            runSilentRevocationCheck();
            if (!autoPromptedBiometricThisResume
                    && SecureSessionStore.isBiometricEnabled(this)
                    && BiometricLockHelper.canUseBiometricUnlock(this)) {
                autoPromptedBiometricThisResume = true;
                triggerBiometricPrompt();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        cancelActiveBiometricPrompt();
        autoPromptedBiometricThisResume = false;
    }

    @Override
    protected void onDestroy() {
        cancelActiveBiometricPrompt();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private void configureStatusBar() {
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(COLOR_NAVY);
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }

    private GradientDrawable roundedBox(int fillColor, int cornerDp, int strokeColor, int strokeWidthDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(cornerDp));
        if (strokeWidthDp > 0) {
            gd.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return gd;
    }

    private void rebuildScreenUi() {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BG);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(COLOR_BG);

        // 1. Corporate Top Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(18), dp(18), dp(18), dp(18));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvAppTitle = new TextView(this);
        tvAppTitle.setText(isEn ? "AN NGUYEN STAFF MOBILE" : "AN NGUYÊN STAFF MOBILE");
        tvAppTitle.setTextColor(Color.WHITE);
        tvAppTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvAppTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lpTitle = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topRow.addView(tvAppTitle, lpTitle);

        Button btnLang = createHeaderActionChip(isEn ? "🌐 VI" : "🌐 EN");
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffConfig.setAppLang(AuthActivity.this, isEn ? "vi" : "en");
                rebuildScreenUi();
            }
        });
        topRow.addView(btnLang);

        Button btnServer = createHeaderActionChip(isEn ? "⚙️ Server" : "⚙️ Máy chủ");
        LinearLayout.LayoutParams lpSrv = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lpSrv.leftMargin = dp(6);
        btnServer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRelayServerConfigDialog();
            }
        });
        topRow.addView(btnServer, lpSrv);
        header.addView(topRow);

        TextView tvLegal = new TextView(this);
        tvLegal.setText(LegalInfo.AN_COMPANY_NAME_VI + "  ·  MST: " + LegalInfo.AN_TAX_ID);
        tvLegal.setTextColor(COLOR_GOLD);
        tvLegal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvLegal.setTypeface(Typeface.DEFAULT_BOLD);
        tvLegal.setPadding(0, dp(6), 0, dp(2));
        header.addView(tvLegal);

        TextView tvSub = new TextView(this);
        tvSub.setText(isEn
                ? "v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ") · Banking-Safe RASP Clean · AES-256 Keystore"
                : "Bản v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ") · Sạch quyền Ngân hàng · Khóa phần cứng AES-256");
        tvSub.setTextColor(Color.parseColor("#CBE4EE"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        header.addView(tvSub);

        outer.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Main Body Container
        rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setPadding(dp(16), dp(14), dp(16), dp(24));

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setVisibility(View.GONE);
        tvStatusBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams lpBanner = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBanner.bottomMargin = dp(12);
        rootContent.addView(tvStatusBanner, lpBanner);

        progressInline = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressInline.setIndeterminate(true);
        progressInline.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.bottomMargin = dp(10);
        rootContent.addView(progressInline, lpProg);

        if (currentMode == MODE_SETUP_PIN) {
            buildSetupPinCard(rootContent, isEn);
        } else if (currentMode == MODE_UNLOCK) {
            buildQuickUnlockCard(rootContent, isEn);
        } else {
            buildLoginCard(rootContent, isEn);
        }

        buildFooterNoticeBar(rootContent, isEn);

        outer.addView(rootContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(outer);
        setContentView(scroll);
    }

    private Button createHeaderActionChip(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setMinimumHeight(dp(32));
        b.setMinHeight(dp(32));
        b.setBackground(roundedBox(Color.parseColor("#1D6484"), 8, Color.parseColor("#549BB8"), 1));
        return b;
    }

    private void showBanner(String message, boolean isError) {
        if (tvStatusBanner == null) {
            return;
        }
        tvStatusBanner.setText(message);
        tvStatusBanner.setTextColor(isError ? COLOR_DANGER : COLOR_SUCCESS);
        tvStatusBanner.setBackground(roundedBox(
                isError ? Color.parseColor("#FEE4E2") : Color.parseColor("#DCFAE6"),
                10,
                isError ? Color.parseColor("#FDA29B") : Color.parseColor("#75E0A7"),
                1
        ));
        tvStatusBanner.setVisibility(View.VISIBLE);
    }

    // -------------------------------------------------------------------------
    // MODE 1: Role-Based Login Screen
    // -------------------------------------------------------------------------
    private void buildLoginCard(LinearLayout parent, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(18));

        TextView tvCardTitle = new TextView(this);
        tvCardTitle.setText(isEn
                ? "1. Staff Sign-In (Work-From-Home Mobile Desk)"
                : "1. Đăng nhập Nhân sự Làm việc tại nhà");
        tvCardTitle.setTextColor(COLOR_NAVY);
        tvCardTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvCardTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvCardTitle);

        TextView tvDevice = new TextView(this);
        tvDevice.setText((isEn ? "Device ID: " : "Mã định danh App: ")
                + SecureSessionStore.getOrCreateDeviceInstallId(this));
        tvDevice.setTextColor(COLOR_TEXT_MUTED);
        tvDevice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvDevice.setTypeface(Typeface.MONOSPACE);
        tvDevice.setPadding(0, dp(4), 0, dp(12));
        card.addView(tvDevice);

        // Role Selector Chips
        card.addView(createFieldLabel(isEn ? "Select Department / Role:" : "Chọn Phân khu / Vai trò làm việc:"));
        LinearLayout roleRow = new LinearLayout(this);
        roleRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button chipCs = createSelectableChip(isEn ? "CS · Tech" : "CSKH · KT",
                StaffConfig.ROLE_STAFF_TECH_CS.equals(selectedRole));
        final Button chipAcc = createSelectableChip(isEn ? "Accounting" : "Kế toán",
                StaffConfig.ROLE_ACCOUNTANT.equals(selectedRole));
        final Button chipMgr = createSelectableChip(isEn ? "Manager" : "Quản lý · GĐ",
                StaffConfig.ROLE_MANAGER_ADMIN.equals(selectedRole));

        LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpChip.rightMargin = dp(6);
        LinearLayout.LayoutParams lpChipLast = new LinearLayout.LayoutParams(0, dp(38), 1f);
        roleRow.addView(chipCs, lpChip);
        roleRow.addView(chipAcc, lpChip);
        roleRow.addView(chipMgr, lpChipLast);
        card.addView(roleRow);

        View.OnClickListener roleClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v == chipMgr) {
                    selectedRole = StaffConfig.ROLE_MANAGER_ADMIN;
                } else if (v == chipAcc) {
                    selectedRole = StaffConfig.ROLE_ACCOUNTANT;
                } else {
                    selectedRole = StaffConfig.ROLE_STAFF_TECH_CS;
                }
                styleSelectableChip(chipCs, StaffConfig.ROLE_STAFF_TECH_CS.equals(selectedRole));
                styleSelectableChip(chipAcc, StaffConfig.ROLE_ACCOUNTANT.equals(selectedRole));
                styleSelectableChip(chipMgr, StaffConfig.ROLE_MANAGER_ADMIN.equals(selectedRole));
            }
        };
        chipCs.setOnClickListener(roleClick);
        chipAcc.setOnClickListener(roleClick);
        chipMgr.setOnClickListener(roleClick);

        // Legal Entity Workspace Selector
        card.addView(createFieldLabel(isEn ? "Default Legal Entity Workspace:" : "Không gian Pháp nhân mặc định:"));
        LinearLayout entityRow = new LinearLayout(this);
        entityRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button chipAn = createSelectableChip("An Nguyên (0317818605)",
                LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(selectedEntity));
        final Button chipNt = createSelectableChip("Nam Thanh (0318438162)",
                LegalInfo.ENTITY_CODE_NAM_THANH.equals(selectedEntity));
        LinearLayout.LayoutParams lpEntLeft = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpEntLeft.rightMargin = dp(6);
        LinearLayout.LayoutParams lpEntRight = new LinearLayout.LayoutParams(0, dp(38), 1f);
        entityRow.addView(chipAn, lpEntLeft);
        entityRow.addView(chipNt, lpEntRight);
        card.addView(entityRow);

        chipAn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedEntity = LegalInfo.ENTITY_CODE_AN_NGUYEN;
                styleSelectableChip(chipAn, true);
                styleSelectableChip(chipNt, false);
            }
        });
        chipNt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedEntity = LegalInfo.ENTITY_CODE_NAM_THANH;
                styleSelectableChip(chipAn, false);
                styleSelectableChip(chipNt, true);
            }
        });

        // Account & Secret Inputs
        card.addView(createFieldLabel(isEn ? "Staff Email or Employee Code:" : "Email công ty hoặc Mã nhân viên:"));
        final EditText etAccount = createStyledInput(
                isEn ? "e.g. cskh@annguyenmed.vn" : "VD: cskh@annguyenmed.vn",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        );
        card.addView(etAccount);

        card.addView(createFieldLabel(isEn ? "Access Password / Portal Key:" : "Mật khẩu / Khóa truy cập nội bộ:"));
        final EditText etSecret = createStyledInput(
                isEn ? "Enter staff password" : "Nhập mật khẩu nhân viên",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
        );
        card.addView(etSecret);

        // Pre-Stage-4 Controlled Internal Test Mode Switch + Quick Fill Buttons
        final CheckBox cbTestMode = new CheckBox(this);
        cbTestMode.setChecked(SecureSessionStore.isInternalTestModeAllowed(this));
        cbTestMode.setTextColor(COLOR_TEXT_DARK);
        cbTestMode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        cbTestMode.setText(isEn
                ? "Allow Pre-Stage-4 Controlled Test Login (Key: AnNguyen@2026)"
                : "Cho phép Đăng nhập Kiểm thử Nội bộ trước GĐ 4 (Mã mẫu: AnNguyen@2026)");
        cbTestMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SecureSessionStore.setInternalTestModeAllowed(AuthActivity.this, cbTestMode.isChecked());
            }
        });
        LinearLayout.LayoutParams lpCb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCb.topMargin = dp(8);
        card.addView(cbTestMode, lpCb);

        LinearLayout demoRow = new LinearLayout(this);
        demoRow.setOrientation(LinearLayout.HORIZONTAL);
        demoRow.setPadding(0, dp(6), 0, dp(12));
        Button btnFillCs = createMiniDemoFillBtn(isEn ? "Fill CS/Tech" : "Mẫu CSKH");
        Button btnFillAcc = createMiniDemoFillBtn(isEn ? "Fill Acc" : "Mẫu Kế toán");
        Button btnFillMgr = createMiniDemoFillBtn(isEn ? "Fill Manager" : "Mẫu Quản lý");
        btnFillCs.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etAccount.setText("cskh@annguyenmed.vn");
                etSecret.setText(RelayApiClient.INTERNAL_DEMO_ACCESS_KEY);
                chipCs.performClick();
            }
        });
        btnFillAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etAccount.setText("ketoan@annguyenmed.vn");
                etSecret.setText(RelayApiClient.INTERNAL_DEMO_ACCESS_KEY);
                chipAcc.performClick();
            }
        });
        btnFillMgr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etAccount.setText("quanly@annguyenmed.vn");
                etSecret.setText(RelayApiClient.INTERNAL_DEMO_ACCESS_KEY);
                chipMgr.performClick();
            }
        });
        demoRow.addView(btnFillCs, lpChip);
        demoRow.addView(btnFillAcc, lpChip);
        demoRow.addView(btnFillMgr, lpChipLast);
        card.addView(demoRow);

        final Button btnLogin = createPrimaryButton(
                isEn ? "🔐 SIGN IN & ENCRYPT SESSION" : "🔐 ĐĂNG NHẬP & MÃ HÓA PHIÊN LÀM VIỆC",
                COLOR_TEAL
        );
        btnLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                performStaffLogin(
                        etAccount.getText().toString(),
                        etSecret.getText().toString(),
                        cbTestMode.isChecked(),
                        btnLogin,
                        isEn
                );
            }
        });
        card.addView(btnLogin);

        parent.addView(card);
    }

    private void performStaffLogin(
            final String account,
            final String secret,
            final boolean allowDemo,
            final Button btnLogin,
            final boolean isEn) {

        btnLogin.setEnabled(false);
        progressInline.setVisibility(View.VISIBLE);
        tvStatusBanner.setVisibility(View.GONE);

        final String roleSnap = selectedRole;
        final String entitySnap = selectedEntity;

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final RelayApiClient.LoginResult res = RelayApiClient.loginStaff(
                        AuthActivity.this,
                        account,
                        secret,
                        roleSnap,
                        entitySnap,
                        allowDemo,
                        isEn
                );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        btnLogin.setEnabled(true);
                        progressInline.setVisibility(View.GONE);

                        if (!res.ok || res.session == null) {
                            showBanner(res.message, true);
                            return;
                        }

                        boolean saved = SecureSessionStore.saveSession(AuthActivity.this, res.session);
                        if (!saved) {
                            showBanner(isEn
                                    ? "Hardware AndroidKeyStore failed to encrypt session."
                                    : "Không thể khởi tạo khóa mã hóa phần cứng AndroidKeyStore.", true);
                            return;
                        }

                        pendingPinSession = res.session;
                        currentMode = MODE_SETUP_PIN;
                        rebuildScreenUi();
                        showBanner(res.message, false);
                    }
                });
            }
        });
    }

    // -------------------------------------------------------------------------
    // MODE 2: First-Time 6-Digit Quick PIN + Biometric Setup
    // -------------------------------------------------------------------------
    private void buildSetupPinCard(LinearLayout parent, final boolean isEn) {
        SecureSessionStore.StaffSession sess = pendingPinSession != null
                ? pendingPinSession
                : SecureSessionStore.loadSession(this);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(18));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn
                ? "2. Set Up 6-Digit Quick PIN & Biometric Lock"
                : "2. Thiết lập Mã PIN 6 số & Mở khóa Vân tay");
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        String who = sess != null ? (sess.fullName + " (" + StaffConfig.getRoleShortBadge(sess.role, isEn) + ")") : "";
        tvDesc.setText((isEn
                ? "Signed in as: " + who + ". Create a 6-digit PIN so you can unlock quickly at home without re-entering your long password."
                : "Đã xác thực: " + who + ". Hãy tạo mã PIN 6 chữ số để mở nhanh ứng dụng ở nhà mà không phải nhập lại mật khẩu dài."));
        tvDesc.setTextColor(COLOR_TEXT_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        card.addView(tvDesc);

        card.addView(createFieldLabel(isEn ? "Enter 6-Digit Quick PIN:" : "Nhập Mã PIN mở nhanh (6 chữ số):"));
        final EditText etPin1 = createSixDigitPinInput(isEn ? "6 digits (0-9)" : "Nhập 6 chữ số (0-9)");
        card.addView(etPin1);

        card.addView(createFieldLabel(isEn ? "Confirm 6-Digit Quick PIN:" : "Nhập lại Mã PIN 6 chữ số:"));
        final EditText etPin2 = createSixDigitPinInput(isEn ? "Re-enter 6 digits" : "Xác nhận lại 6 chữ số");
        card.addView(etPin2);

        final boolean bioSupported = BiometricLockHelper.canUseBiometricUnlock(this);
        final CheckBox cbBio = new CheckBox(this);
        cbBio.setChecked(bioSupported);
        cbBio.setEnabled(bioSupported);
        cbBio.setTextColor(COLOR_TEXT_DARK);
        cbBio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        cbBio.setText(bioSupported
                ? (isEn ? "Enable Fingerprint / Face Unlock (BiometricPrompt)"
                : "Bật mở khóa nhanh bằng Vân tay / Khuôn mặt (BiometricPrompt)")
                : (isEn ? "Biometric not enrolled on this phone (6-digit PIN will be used)"
                : "Điện thoại chưa cài Vân tay / Khuôn mặt (sẽ mở khóa bằng PIN 6 số)"));
        LinearLayout.LayoutParams lpBio = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBio.topMargin = dp(10);
        lpBio.bottomMargin = dp(14);
        card.addView(cbBio, lpBio);

        Button btnSavePin = createPrimaryButton(
                isEn ? "✅ SAVE QUICK LOCK & ENTER WORKSPACE" : "✅ LƯU KHÓA NHANH & VÀO BÀN LÀM VIỆC",
                COLOR_NAVY
        );
        btnSavePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String p1 = etPin1.getText().toString().trim();
                String p2 = etPin2.getText().toString().trim();
                if (!SecureSessionStore.isValidSixDigitPin(p1)) {
                    showBanner(isEn ? "Quick PIN must be exactly 6 digits (0-9)."
                            : "Mã PIN mở nhanh phải gồm đúng 6 chữ số (0-9).", true);
                    return;
                }
                if (!p1.equals(p2)) {
                    showBanner(isEn ? "Confirmation PIN does not match."
                            : "Hai ô Mã PIN 6 số chưa trùng khớp nhau.", true);
                    return;
                }
                if (!SecureSessionStore.setupQuickPin(AuthActivity.this, p1)) {
                    showBanner(isEn ? "Could not save PIN hash." : "Lỗi lưu mã băm PIN bảo mật.", true);
                    return;
                }
                SecureSessionStore.setBiometricEnabled(AuthActivity.this, bioSupported && cbBio.isChecked());
                navigateToMainWorkspace();
            }
        });
        card.addView(btnSavePin);

        Button btnCancel = createOutlineButton(isEn ? "Sign Out & Choose Another Account" : "Hủy & Đăng nhập tài khoản khác");
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SecureSessionStore.clearSessionAndPin(AuthActivity.this);
                pendingPinSession = null;
                currentMode = MODE_LOGIN;
                rebuildScreenUi();
            }
        });
        LinearLayout.LayoutParams lpCancel = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpCancel.topMargin = dp(10);
        card.addView(btnCancel, lpCancel);

        parent.addView(card);
    }

    // -------------------------------------------------------------------------
    // MODE 3: Quick Biometric / 6-Digit PIN Unlock Screen
    // -------------------------------------------------------------------------
    private void buildQuickUnlockCard(LinearLayout parent, final boolean isEn) {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            currentMode = MODE_LOGIN;
            buildLoginCard(parent, isEn);
            return;
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(18));

        TextView tvWelcome = new TextView(this);
        tvWelcome.setText(isEn ? "Welcome back," : "Xin chào trở lại,");
        tvWelcome.setTextColor(COLOR_TEXT_MUTED);
        tvWelcome.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        card.addView(tvWelcome);

        TextView tvName = new TextView(this);
        tvName.setText(sess.fullName);
        tvName.setTextColor(COLOR_NAVY);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setPadding(0, dp(2), 0, dp(6));
        card.addView(tvName);

        TextView tvBadges = new TextView(this);
        String modeTag = sess.offlineDemoMode
                ? (isEn ? " · [TEST MODE]" : " · [KIỂM THỬ]")
                : (isEn ? " · [LIVE SERVER]" : " · [MÁY CHỦ THẬT]");
        tvBadges.setText("👤 " + StaffConfig.getRoleDisplayName(sess.role, isEn)
                + "\n🏢 " + LegalInfo.buildEntityHeaderBadge(sess.activeEntity) + modeTag
                + "\n📱 " + SecureSessionStore.getOrCreateDeviceInstallId(this));
        tvBadges.setTextColor(COLOR_TEXT_DARK);
        tvBadges.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvBadges.setBackground(roundedBox(Color.parseColor("#EEF5F8"), 10, Color.parseColor("#CBE0E9"), 1));
        tvBadges.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.addView(tvBadges);

        boolean canBio = SecureSessionStore.isBiometricEnabled(this)
                && BiometricLockHelper.canUseBiometricUnlock(this);

        if (canBio) {
            Button btnBio = createPrimaryButton(
                    isEn ? "🫆 UNLOCK WITH FINGERPRINT / FACE" : "🫆 MỞ KHÓA BẰNG VÂN TAY / KHUÔN MẶT",
                    COLOR_TEAL
            );
            LinearLayout.LayoutParams lpBioBtn = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            lpBioBtn.topMargin = dp(14);
            btnBio.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    triggerBiometricPrompt();
                }
            });
            card.addView(btnBio, lpBioBtn);
        }

        card.addView(createFieldLabel(isEn
                ? "Or enter your 6-Digit Quick PIN:"
                : "Hoặc nhập Mã PIN 6 số nội bộ:"));

        etUnlockPinField = createSixDigitPinInput("••••••");
        etUnlockPinField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (s != null && s.length() == 6) {
                    attemptPinUnlock(s.toString(), isEn);
                }
            }
        });
        card.addView(etUnlockPinField);

        Button btnUnlockPin = createPrimaryButton(
                isEn ? "🔓 VERIFY 6-DIGIT PIN" : "🔓 XÁC NHẬN MÃ PIN 6 SỐ",
                COLOR_NAVY
        );
        LinearLayout.LayoutParams lpUnl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lpUnl.topMargin = dp(12);
        btnUnlockPin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String pin = etUnlockPinField != null ? etUnlockPinField.getText().toString().trim() : "";
                attemptPinUnlock(pin, isEn);
            }
        });
        card.addView(btnUnlockPin, lpUnl);

        Button btnSwitchAcc = createOutlineButton(
                isEn ? "🚪 Sign Out / Switch Staff Account" : "🚪 Đăng xuất / Đổi tài khoản nhân viên"
        );
        LinearLayout.LayoutParams lpOut = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpOut.topMargin = dp(10);
        btnSwitchAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmLogoutDialog(isEn);
            }
        });
        card.addView(btnSwitchAcc, lpOut);

        parent.addView(card);
    }

    private void attemptPinUnlock(String pin, boolean isEn) {
        if (!SecureSessionStore.isValidSixDigitPin(pin)) {
            showBanner(isEn ? "Please enter all 6 digits." : "Vui lòng nhập đủ 6 chữ số Mã PIN.", true);
            return;
        }
        if (SecureSessionStore.verifyQuickPin(this, pin)) {
            navigateToMainWorkspace();
            return;
        }
        if (etUnlockPinField != null) {
            etUnlockPinField.setText("");
        }
        if (!SecureSessionStore.hasActiveSession(this)) {
            currentMode = MODE_LOGIN;
            rebuildScreenUi();
            showBanner(isEn
                    ? "Entered wrong PIN 5 times. Encrypted session wiped — please sign in again."
                    : "Đã nhập sai PIN quá 5 lần. Phiên mã hóa đã tự xóa bảo vệ — vui lòng đăng nhập lại.", true);
        } else {
            int rem = SecureSessionStore.getRemainingPinAttempts(this);
            showBanner(isEn
                    ? "Incorrect 6-digit PIN. Remaining attempts: " + rem
                    : "Mã PIN 6 số không đúng. Số lần thử còn lại: " + rem, true);
        }
    }

    private void triggerBiometricPrompt() {
        cancelActiveBiometricPrompt();
        final boolean isEn = StaffConfig.isEnglish(this);
        activeBiometricSignal = BiometricLockHelper.promptBiometricUnlock(
                this,
                isEn,
                new BiometricLockHelper.AuthCallback() {
                    @Override
                    public void onBiometricSucceeded() {
                        SecureSessionStore.markUnlockedNow(AuthActivity.this);
                        navigateToMainWorkspace();
                    }

                    @Override
                    public void onBiometricStatus(String message) {
                        if (message != null && !message.isEmpty()) {
                            showBanner(message, true);
                        }
                    }

                    @Override
                    public void onBiometricFallbackToPin() {
                        if (etUnlockPinField != null) {
                            etUnlockPinField.requestFocus();
                        }
                    }
                }
        );
    }

    private void cancelActiveBiometricPrompt() {
        if (activeBiometricSignal != null) {
            try {
                activeBiometricSignal.cancel();
            } catch (RuntimeException ignored) {
            }
            activeBiometricSignal = null;
        }
    }

    private void runSilentRevocationCheck() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final RelayApiClient.HeartbeatResult hb =
                        RelayApiClient.checkSessionHeartbeat(AuthActivity.this, sess, isEn);
                if (hb.revoked) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) {
                                return;
                            }
                            cancelActiveBiometricPrompt();
                            SecureSessionStore.clearSessionAndPin(AuthActivity.this);
                            currentMode = MODE_LOGIN;
                            rebuildScreenUi();
                            showBanner(hb.message, true);
                        }
                    });
                }
            }
        });
    }

    private void confirmLogoutDialog(final boolean isEn) {
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "Sign Out & Clear Quick PIN?" : "Đăng xuất & Xóa khóa nhanh?")
                .setMessage(isEn
                        ? "This removes the encrypted session token and 6-digit PIN from this phone."
                        : "Thao tác này sẽ xóa mã phiên làm việc trong AndroidKeyStore và mã PIN 6 số trên điện thoại này.")
                .setPositiveButton(isEn ? "Sign Out" : "Đăng xuất", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SecureSessionStore.clearSessionAndPin(AuthActivity.this);
                        pendingPinSession = null;
                        currentMode = MODE_LOGIN;
                        rebuildScreenUi();
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    private void navigateToMainWorkspace() {
        Intent intent = new Intent(this, MainActivity.class);
        startActivity(intent);
        finish();
    }

    // -------------------------------------------------------------------------
    // Server Endpoint Dialog & Banking-Safe Notice Footer
    // -------------------------------------------------------------------------
    private void buildFooterNoticeBar(LinearLayout parent, final boolean isEn) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER_HORIZONTAL);
        bar.setPadding(dp(8), dp(16), dp(8), dp(8));

        TextView tvSafe = new TextView(this);
        tvSafe.setGravity(Gravity.CENTER);
        tvSafe.setTextColor(COLOR_TEXT_MUTED);
        tvSafe.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSafe.setText(isEn
                ? "🛡️ 0 Accessibility / 0 Overlay permissions — Safe alongside Mobile Banking apps"
                : "🛡️ 0 quyền Trợ năng / 0 Vẽ đè màn hình — Tương thích an toàn với App Ngân hàng");
        bar.addView(tvSafe);

        Button btnLegal = new Button(this);
        btnLegal.setAllCaps(false);
        btnLegal.setText(isEn ? "View Corporate & Security Info" : "Xem Thông tin Pháp nhân & Chuẩn Bảo mật");
        btnLegal.setTextColor(COLOR_TEAL);
        btnLegal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnLegal.setBackgroundColor(Color.TRANSPARENT);
        btnLegal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(AuthActivity.this)
                        .setTitle(LegalInfo.AN_COMPANY_NAME_VI)
                        .setMessage(LegalInfo.buildInternalNoticeText(isEn))
                        .setPositiveButton("OK", null)
                        .show();
            }
        });
        bar.addView(btnLegal);

        parent.addView(bar);
    }

    private void showRelayServerConfigDialog() {
        final boolean isEn = StaffConfig.isEnglish(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(6));

        TextView tvHint = new TextView(this);
        tvHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvHint.setTextColor(COLOR_TEXT_MUTED);
        tvHint.setText(StaffConfig.isUsingCustomRelayEndpoint(this)
                ? (isEn ? "Status: Using custom HTTPS Relay endpoint." : "Trạng thái: Đang dùng URL Máy chủ tùy chỉnh.")
                : (isEn ? "Status: Using pre-embedded XOR An Nguyen WebScript endpoint."
                : "Trạng thái: Đang dùng sẵn cổng WebScript An Nguyên nhúng bảo mật XOR."));
        box.addView(tvHint);

        box.addView(createFieldLabel(isEn ? "Custom Relay HTTPS URL (leave blank for default):"
                : "URL Google Apps Script HTTPS tùy chỉnh (để trống = mặc định An Nguyên):"));
        final EditText etUrl = createStyledInput("https://...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (StaffConfig.isUsingCustomRelayEndpoint(this)) {
            etUrl.setText(StaffConfig.getActiveRelayUrl(this));
        }
        box.addView(etUrl);

        box.addView(createFieldLabel(isEn ? "Custom Relay Secret Token (optional):"
                : "Khóa Relay Secret Token (để trống = dùng khóa mặc định nhúng sẵn):"));
        final EditText etTok = createStyledInput("X-Relay-Token", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(etTok);

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "Relay & OTA Server Configuration" : "Cấu hình Máy chủ Relay & OTA")
                .setView(box)
                .setPositiveButton(isEn ? "Save" : "Lưu cấu hình", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String u = etUrl.getText().toString().trim();
                        String t = etTok.getText().toString().trim();
                        if (!u.isEmpty() && !u.startsWith("https://")) {
                            Toast.makeText(AuthActivity.this,
                                    isEn ? "URL must start with https://" : "URL bắt buộc bắt đầu bằng https://",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        StaffConfig.saveCustomRelayEndpoint(AuthActivity.this, u, t);
                        Toast.makeText(AuthActivity.this,
                                isEn ? "Saved Relay Server settings." : "Đã lưu cấu hình máy chủ Relay.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(isEn ? "Reset Default" : "Khôi phục mặc định", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StaffConfig.resetToEmbeddedRelayEndpoint(AuthActivity.this);
                        Toast.makeText(AuthActivity.this,
                                isEn ? "Restored embedded An Nguyen endpoint." : "Đã khôi phục cổng WebScript An Nguyên mặc định.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    // -------------------------------------------------------------------------
    // Reusable UI Widget Builders
    // -------------------------------------------------------------------------
    private TextView createFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(10), 0, dp(4));
        return tv;
    }

    private EditText createStyledInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setTextColor(COLOR_TEXT_DARK);
        et.setHintTextColor(Color.parseColor("#8FA3AD"));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundedBox(Color.parseColor("#F8FAFB"), 10, Color.parseColor("#C5D5DC"), 1));
        return et;
    }

    private EditText createSixDigitPinInput(String hint) {
        EditText et = createStyledInput(hint,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setGravity(Gravity.CENTER);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        et.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        return et;
    }

    private Button createSelectableChip(String text, boolean active) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        styleSelectableChip(b, active);
        return b;
    }

    private void styleSelectableChip(Button chip, boolean active) {
        if (active) {
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setBackground(roundedBox(COLOR_NAVY, 9, COLOR_GOLD, 2));
        } else {
            chip.setTextColor(COLOR_TEXT_DARK);
            chip.setTypeface(Typeface.DEFAULT);
            chip.setBackground(roundedBox(Color.parseColor("#F4F8FA"), 9, Color.parseColor("#C7D6DD"), 1));
        }
    }

    private Button createMiniDemoFillBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(COLOR_TEAL);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        b.setBackground(roundedBox(Color.parseColor("#E9F5F7"), 8, Color.parseColor("#9FD3DC"), 1));
        return b;
    }

    private Button createPrimaryButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(dp(46));
        b.setMinHeight(dp(46));
        b.setBackground(roundedBox(bgColor, 10, bgColor, 0));
        return b;
    }

    private Button createOutlineButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(COLOR_NAVY);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setBackground(roundedBox(Color.WHITE, 10, Color.parseColor("#B8CBD4"), 1));
        return b;
    }
}
