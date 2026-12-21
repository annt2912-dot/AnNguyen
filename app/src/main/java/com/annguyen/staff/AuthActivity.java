package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.TransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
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
 * Man hinh Xac thuc Phan quyen & Mo khoa Nhanh — Nang cap Giai doan 2 (v1.5.0 Build 7):
 * 1) Che giau ky tu PIN tuc thi (0ms delay): Moi so vua chon duoc bien thanh dau cham tron dac (●) ngay lap tuc
 *    qua InstantDotTransformationMethod + Ban phim so Bao mat Chong Nhin Trom (khong bong bong phong to phim,
 *    khong lo so 1.5 giay nhu PasswordTransformationMethod mac dinh cua Android).
 * 2) Luu Ma PIN 6 so rieng theo tung User: User da tao PIN tren may khi Dang xuat roi Dang nhap lai bang mat khau
 *    se khong phai tao lai PIN nua ma vao thang Ban lam viec; ho tro Doi Ma PIN 6 so khi can.
 * 3) Khoa co dinh cong Relay & OTA mac dinh (0 nut cai dat May chu / OTA tuy chinh).
 */
public final class AuthActivity extends Activity {

    public static final String EXTRA_FORCE_UNLOCK = "force_unlock";
    public static final String EXTRA_REVOKED_REASON = "revoked_reason";
    public static final String EXTRA_CHANGE_PIN = "change_existing_pin";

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
    private boolean isChangingExistingPin = false;
    private String selectedRole = StaffConfig.ROLE_STAFF_TECH_CS;
    private String selectedEntity = LegalInfo.ENTITY_CODE_AN_NGUYEN;
    private SecureSessionStore.StaffSession pendingPinSession = null;

    private CancellationSignal activeBiometricSignal = null;
    private boolean autoPromptedBiometricThisResume = false;

    private LinearLayout rootContent;
    private TextView tvStatusBanner;
    private ProgressBar progressInline;
    private EditText etUnlockPinField;
    private EditText activeKeypadTarget;

    /**
     * Bo bien doi ky tu Bao mat Tuc thi (0ms flash):
     * Khac voi PasswordTransformationMethod mac dinh cua Android (hien so ro 1.5 giay truoc khi an),
     * lop nay bien moi chu so / ky tu thanh dau cham tron dac '●' (\u25CF) ngay tai thoi diem cham phim.
     */
    private static final class InstantDotTransformationMethod implements TransformationMethod {
        static final InstantDotTransformationMethod INSTANCE = new InstantDotTransformationMethod();

        private static final class DotMaskedCharSequence implements CharSequence {
            private final CharSequence source;

            DotMaskedCharSequence(CharSequence source) {
                this.source = source;
            }

            @Override
            public int length() {
                return source != null ? source.length() : 0;
            }

            @Override
            public char charAt(int index) {
                return '\u25CF';
            }

            @Override
            public CharSequence subSequence(int start, int end) {
                if (source == null) {
                    return "";
                }
                return new DotMaskedCharSequence(source.subSequence(start, end));
            }

            @Override
            public String toString() {
                int len = length();
                StringBuilder sb = new StringBuilder(len);
                for (int i = 0; i < len; i++) {
                    sb.append('\u25CF');
                }
                return sb.toString();
            }
        }

        @Override
        public CharSequence getTransformation(CharSequence source, View view) {
            return new DotMaskedCharSequence(source);
        }

        @Override
        public void onFocusChanged(View view, CharSequence sourceText, boolean focused, int direction, Rect previouslyFocusedRect) {
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureStatusBar();
        StaffConfig.purgeLegacyCustomOverrides(this);
        OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(this);

        boolean wantChangePin = getIntent().getBooleanExtra(EXTRA_CHANGE_PIN, false);

        if (SecureSessionStore.hasActiveSession(this)) {
            SecureSessionStore.StaffSession activeSess = SecureSessionStore.loadSession(this);
            if (wantChangePin && activeSess != null && !SecureSessionStore.isUnlockRequired(this)) {
                pendingPinSession = activeSess;
                isChangingExistingPin = SecureSessionStore.hasQuickPinForAccount(this, activeSess.account);
                currentMode = MODE_SETUP_PIN;
            } else if (!SecureSessionStore.hasQuickPin(this)) {
                pendingPinSession = activeSess;
                isChangingExistingPin = false;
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

        // Yeu cau He dieu hanh Android hoi cap quyen co ban (Thong bao, May anh, Anh chung tu) ngay khi mo app
        AppPermissionsHelper.promptBasicPermissionsOnStartupIfNeeded(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentMode == MODE_UNLOCK) {
            runSilentRevocationCheck();
            if (!autoPromptedBiometricThisResume
                    && !AppPermissionsHelper.shouldDeferBiometricForStartupPermissions(this)
                    && SecureSessionStore.isBiometricEnabled(this)
                    && BiometricLockHelper.canUseBiometricUnlock(this)) {
                autoPromptedBiometricThisResume = true;
                triggerBiometricPrompt();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == AppPermissionsHelper.REQ_STARTUP_BASIC_PERMS && !isFinishing()) {
            if (currentMode == MODE_UNLOCK
                    && !autoPromptedBiometricThisResume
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
        activeKeypadTarget = null;

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BG);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(COLOR_BG);

        // 1. Corporate Top Header (Locked Default Server — No OTA Settings button)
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
                ? "v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ") · Per-User Anti-Spy PIN · AES-256 Keystore"
                : "Bản v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ") · PIN Ẩn Tức Thì Theo User · AES-256 Keystore");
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
    // MODE 1: Role-Based Login Screen (Auto-skips PIN setup if User already has PIN)
    // -------------------------------------------------------------------------
    private void buildLoginCard(LinearLayout parent, final boolean isEn) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(18));

        TextView tvCardTitle = new TextView(this);
        tvCardTitle.setText(isEn
                ? "1. Staff Sign-In (Synced with AdminPortal)"
                : "1. Đăng nhập Nhân sự & Điều hành");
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
        tvDevice.setPadding(0, dp(4), 0, dp(10));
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
        card.addView(createFieldLabel(isEn ? "Staff Email or Admin Account:" : "Email công ty hoặc Tài khoản (admin / info@...):"));
        final EditText etAccount = createStyledInput(
                isEn ? "e.g. info@annguyenmed.vn or admin" : "VD: info@annguyenmed.vn hoặc admin",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        );
        String lastAcc = SecureSessionStore.getLastSignedInAccount(this);
        if (!lastAcc.isEmpty()) {
            etAccount.setText(lastAcc);
            etAccount.setSelection(lastAcc.length());
            if ("admin".equalsIgnoreCase(lastAcc) || "info@annguyenmed.vn".equalsIgnoreCase(lastAcc)) {
                chipMgr.performClick();
            }
        }
        card.addView(etAccount);

        final TextView tvSavedPinHint = new TextView(this);
        tvSavedPinHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvSavedPinHint.setTextColor(COLOR_SUCCESS);
        tvSavedPinHint.setPadding(dp(2), dp(4), dp(2), 0);
        updateSavedPinHintLabel(tvSavedPinHint, etAccount.getText().toString(), isEn);
        card.addView(tvSavedPinHint);

        etAccount.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                updateSavedPinHintLabel(tvSavedPinHint, s != null ? s.toString() : "", isEn);
            }
        });

        card.addView(createFieldLabel(isEn ? "Access Password / ADMIN_PORTAL_KEY:" : "Mật khẩu / Khóa truy cập nội bộ:"));
        final EditText etSecret = createStyledInput(
                isEn ? "Enter password" : "Nhập mật khẩu truy cập",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
        );
        card.addView(etSecret);

        final Button btnLogin = createPrimaryButton(
                isEn ? "🔐 SIGN IN & ENCRYPT SESSION" : "🔐 ĐĂNG NHẬP & MÃ HÓA PHIÊN LÀM VIỆC",
                COLOR_TEAL
        );
        LinearLayout.LayoutParams lpLoginBtn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpLoginBtn.topMargin = dp(14);
        btnLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                performStaffLogin(
                        etAccount.getText().toString(),
                        etSecret.getText().toString(),
                        false,
                        btnLogin,
                        isEn
                );
            }
        });
        card.addView(btnLogin, lpLoginBtn);

        parent.addView(card);
    }

    private void updateSavedPinHintLabel(TextView tvHint, String typedAccount, boolean isEn) {
        if (tvHint == null) {
            return;
        }
        if (SecureSessionStore.hasQuickPinForAccount(this, typedAccount)) {
            tvHint.setText(isEn
                    ? "✓ 6-digit Quick PIN already saved for this user — sign in will enter Workspace directly."
                    : "✓ Tài khoản này đã có sẵn Mã PIN 6 số trên máy — đăng nhập xong sẽ vào thẳng Bàn làm việc.");
            tvHint.setVisibility(View.VISIBLE);
        } else {
            tvHint.setVisibility(View.GONE);
        }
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

                        // Neu User nay da tung tao Ma PIN 6 so tren thiet bi -> bo qua man hinh tao PIN, vao thang Ban lam viec!
                        if (SecureSessionStore.hasQuickPinForAccount(AuthActivity.this, res.session.account)) {
                            SecureSessionStore.markUnlockedNow(AuthActivity.this);
                            Toast.makeText(
                                    AuthActivity.this,
                                    isEn ? ("Welcome back, " + res.session.fullName + " (Quick PIN restored).")
                                            : ("Đã đăng nhập & khôi phục Mã PIN 6 số của " + res.session.account + "."),
                                    Toast.LENGTH_SHORT
                            ).show();
                            navigateToMainWorkspace();
                            return;
                        }

                        pendingPinSession = res.session;
                        isChangingExistingPin = false;
                        currentMode = MODE_SETUP_PIN;
                        rebuildScreenUi();
                        showBanner(res.message, false);
                    }
                });
            }
        });
    }

    // -------------------------------------------------------------------------
    // MODE 2: Anti-Shoulder-Surfing 6-Digit PIN Setup / Voluntary PIN Change
    // -------------------------------------------------------------------------
    private void buildSetupPinCard(LinearLayout parent, final boolean isEn) {
        final SecureSessionStore.StaffSession sess = pendingPinSession != null
                ? pendingPinSession
                : SecureSessionStore.loadSession(this);
        final String targetAccount = sess != null ? sess.account : "";

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(15), dp(16), dp(16));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isChangingExistingPin
                ? (isEn ? "🔢 Change Personal 6-Digit Quick PIN" : "🔢 Đổi Mã PIN Mở Nhanh 6 Số Cá Nhân")
                : (isEn ? "2. Set Up 6-Digit Quick PIN (One-Time Per User)"
                : "2. Thiết lập Mã PIN 6 số (Chỉ tạo 1 lần cho tài khoản này)"));
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        String who = sess != null ? (sess.fullName + " · " + sess.account) : "";
        tvDesc.setText(isEn
                ? ("Account: " + who + "\nDigits hide into solid dots (●) immediately upon tap with zero popup preview. Your PIN stays saved even if you sign out later.")
                : ("Tài khoản: " + who + "\nMỗi chữ số chọn xong sẽ ẩn ngay thành dấu chấm tròn (●) không hiện bóng phóng to phím. Mã PIN được lưu riêng cho tài khoản này kể cả khi đăng xuất."));
        tvDesc.setTextColor(COLOR_TEXT_MUTED);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvDesc.setPadding(0, dp(5), 0, dp(8));
        card.addView(tvDesc);

        final EditText etCurrentPin;
        if (isChangingExistingPin) {
            card.addView(createFieldLabel(isEn ? "Current 6-Digit PIN:" : "Nhập Mã PIN 6 số hiện tại:"));
            etCurrentPin = createAntiSpySixDigitPinInput("○○○○○○");
            card.addView(etCurrentPin);
        } else {
            etCurrentPin = null;
        }

        card.addView(createFieldLabel(isChangingExistingPin
                ? (isEn ? "New 6-Digit Quick PIN:" : "Nhập Mã PIN 6 số mới:")
                : (isEn ? "Choose 6-Digit Quick PIN:" : "Chọn Mã PIN mở nhanh (6 chữ số):")));
        final EditText etPin1 = createAntiSpySixDigitPinInput("○○○○○○");
        card.addView(etPin1);

        card.addView(createFieldLabel(isEn ? "Confirm 6-Digit Quick PIN:" : "Xác nhận lại Mã PIN 6 chữ số:"));
        final EditText etPin2 = createAntiSpySixDigitPinInput("○○○○○○");
        card.addView(etPin2);

        final EditText[] pinInputs = isChangingExistingPin
                ? new EditText[]{etCurrentPin, etPin1, etPin2}
                : new EditText[]{etPin1, etPin2};

        View.OnClickListener selectTargetClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v instanceof EditText) {
                    setActivePinTarget((EditText) v, pinInputs);
                }
            }
        };
        for (EditText box : pinInputs) {
            box.setOnClickListener(selectTargetClick);
            box.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus && v instanceof EditText) {
                        setActivePinTarget((EditText) v, pinInputs);
                    }
                }
            });
        }

        // Tu dong chuyen o nhap ke tiep ngay khi chon du 6 so
        if (etCurrentPin != null) {
            etCurrentPin.addTextChangedListener(new SimpleSixDigitAdvanceWatcher(new Runnable() {
                @Override
                public void run() {
                    setActivePinTarget(etPin1, pinInputs);
                }
            }));
        }
        etPin1.addTextChangedListener(new SimpleSixDigitAdvanceWatcher(new Runnable() {
            @Override
            public void run() {
                setActivePinTarget(etPin2, pinInputs);
            }
        }));

        setActivePinTarget(etCurrentPin != null ? etCurrentPin : etPin1, pinInputs);

        // Ban phim so Bao mat Chong Nhin Trom (0ms flash, 0 key popup bubble)
        card.addView(buildSilentAntiPeekKeypad(isEn, null));

        final boolean bioSupported = BiometricLockHelper.canUseBiometricUnlock(this);
        final CheckBox cbBio = new CheckBox(this);
        boolean defaultBio = bioSupported && (!isChangingExistingPin
                || SecureSessionStore.isBiometricEnabledForAccount(this, targetAccount));
        cbBio.setChecked(defaultBio);
        cbBio.setEnabled(bioSupported);
        cbBio.setTextColor(COLOR_TEXT_DARK);
        cbBio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        cbBio.setText(bioSupported
                ? (isEn ? "Enable Fingerprint / Face Unlock for this account"
                : "Bật mở khóa nhanh bằng Vân tay / Khuôn mặt cho tài khoản này")
                : (isEn ? "Biometric not enrolled on phone (using 6-digit PIN)"
                : "Điện thoại chưa cài Vân tay / Khuôn mặt (dùng Mã PIN 6 số)"));
        LinearLayout.LayoutParams lpBio = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBio.topMargin = dp(8);
        lpBio.bottomMargin = dp(10);
        card.addView(cbBio, lpBio);

        Button btnSavePin = createPrimaryButton(
                isChangingExistingPin
                        ? (isEn ? "✅ UPDATE 6-DIGIT PIN" : "✅ CẬP NHẬT MÃ PIN 6 SỐ MỚI")
                        : (isEn ? "✅ SAVE PERSONAL PIN & ENTER WORKSPACE" : "✅ LƯU MÃ PIN CÁ NHÂN & VÀO BÀN LÀM VIỆC"),
                COLOR_NAVY
        );
        btnSavePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isChangingExistingPin && etCurrentPin != null) {
                    String cur = etCurrentPin.getText().toString().trim();
                    if (!SecureSessionStore.isValidSixDigitPin(cur)) {
                        showBanner(isEn ? "Please enter your current 6-digit PIN."
                                : "Vui lòng nhập đủ 6 chữ số Mã PIN hiện tại.", true);
                        setActivePinTarget(etCurrentPin, pinInputs);
                        return;
                    }
                    if (!SecureSessionStore.verifyQuickPinForAccount(AuthActivity.this, targetAccount, cur, false)) {
                        etCurrentPin.setText("");
                        int rem = SecureSessionStore.getRemainingPinAttempts(AuthActivity.this);
                        showBanner(isEn
                                ? ("Current PIN is incorrect (" + rem + " attempts left).")
                                : ("Mã PIN hiện tại không đúng (còn " + rem + " lần thử)."), true);
                        setActivePinTarget(etCurrentPin, pinInputs);
                        return;
                    }
                }

                String p1 = etPin1.getText().toString().trim();
                String p2 = etPin2.getText().toString().trim();
                if (!SecureSessionStore.isValidSixDigitPin(p1)) {
                    showBanner(isEn ? "Quick PIN must be exactly 6 digits (0-9)."
                            : "Mã PIN mở nhanh phải gồm đúng 6 chữ số (0-9).", true);
                    setActivePinTarget(etPin1, pinInputs);
                    return;
                }
                if (!p1.equals(p2)) {
                    etPin2.setText("");
                    showBanner(isEn ? "Confirmation PIN does not match. Please tap 6 digits again."
                            : "Mã PIN xác nhận chưa khớp. Vui lòng chọn lại 6 chữ số ở ô xác nhận.", true);
                    setActivePinTarget(etPin2, pinInputs);
                    return;
                }
                if (!SecureSessionStore.setupQuickPinForAccount(AuthActivity.this, targetAccount, p1)) {
                    showBanner(isEn ? "Could not save PIN hash." : "Lỗi lưu mã băm PIN bảo mật.", true);
                    return;
                }
                SecureSessionStore.setBiometricEnabledForAccount(
                        AuthActivity.this,
                        targetAccount,
                        bioSupported && cbBio.isChecked()
                );
                Toast.makeText(
                        AuthActivity.this,
                        isEn ? "Saved personal 6-digit Quick PIN." : "Đã lưu bảo mật Mã PIN 6 số cho tài khoản " + targetAccount + ".",
                        Toast.LENGTH_SHORT
                ).show();
                navigateToMainWorkspace();
            }
        });
        card.addView(btnSavePin);

        Button btnCancel = createOutlineButton(isChangingExistingPin
                ? (isEn ? "← Cancel & Return to Workspace" : "← Hủy & Quay lại Bàn làm việc")
                : (isEn ? "Sign Out & Choose Another Account" : "Đăng xuất & Chọn tài khoản khác"));
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isChangingExistingPin) {
                    navigateToMainWorkspace();
                    return;
                }
                SecureSessionStore.signOutKeepUserPin(AuthActivity.this);
                pendingPinSession = null;
                currentMode = MODE_LOGIN;
                rebuildScreenUi();
            }
        });
        LinearLayout.LayoutParams lpCancel = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpCancel.topMargin = dp(8);
        card.addView(btnCancel, lpCancel);

        parent.addView(card);
    }

    private static final class SimpleSixDigitAdvanceWatcher implements TextWatcher {
        private final Runnable onReachedSix;

        SimpleSixDigitAdvanceWatcher(Runnable onReachedSix) {
            this.onReachedSix = onReachedSix;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {}

        @Override
        public void afterTextChanged(Editable s) {
            if (s != null && s.length() == 6 && onReachedSix != null) {
                onReachedSix.run();
            }
        }
    }

    private void setActivePinTarget(EditText target, EditText[] allBoxes) {
        activeKeypadTarget = target;
        if (allBoxes == null) {
            return;
        }
        for (EditText box : allBoxes) {
            if (box == null) {
                continue;
            }
            boolean isFocused = (box == target);
            box.setBackground(roundedBox(
                    isFocused ? Color.parseColor("#F0FAFC") : Color.parseColor("#F8FAFB"),
                    10,
                    isFocused ? COLOR_TEAL : Color.parseColor("#C5D5DC"),
                    isFocused ? 2 : 1
            ));
        }
    }

    // -------------------------------------------------------------------------
    // MODE 3: Quick Biometric / Anti-Spy 6-Digit PIN Unlock Screen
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
        card.setPadding(dp(16), dp(15), dp(16), dp(16));

        TextView tvWelcome = new TextView(this);
        tvWelcome.setText(isEn ? "Locked Session — Quick Unlock:" : "Phiên bảo mật đang khóa — Mở nhanh:");
        tvWelcome.setTextColor(COLOR_TEXT_MUTED);
        tvWelcome.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        card.addView(tvWelcome);

        TextView tvName = new TextView(this);
        tvName.setText(sess.fullName + " (" + sess.account + ")");
        tvName.setTextColor(COLOR_NAVY);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setPadding(0, dp(2), 0, dp(6));
        card.addView(tvName);

        TextView tvBadges = new TextView(this);
        String modeTag = sess.offlineDemoMode
                ? (isEn ? " · [TEST MODE]" : " · [KIỂM THỬ]")
                : (isEn ? " · [LIVE SERVER]" : " · [TRỰC TUYẾN]");
        tvBadges.setText("👤 " + StaffConfig.getRoleDisplayName(sess.role, isEn)
                + "\n🏢 " + LegalInfo.buildEntityHeaderBadge(sess.activeEntity) + modeTag);
        tvBadges.setTextColor(COLOR_TEXT_DARK);
        tvBadges.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvBadges.setBackground(roundedBox(Color.parseColor("#EEF5F8"), 10, Color.parseColor("#CBE0E9"), 1));
        tvBadges.setPadding(dp(12), dp(8), dp(12), dp(8));
        card.addView(tvBadges);

        boolean canBio = SecureSessionStore.isBiometricEnabled(this)
                && BiometricLockHelper.canUseBiometricUnlock(this);

        if (canBio) {
            Button btnBio = createPrimaryButton(
                    isEn ? "🫆 UNLOCK WITH FINGERPRINT / FACE" : "🫆 MỞ KHÓA BẰNG VÂN TAY / KHUÔN MẶT",
                    COLOR_TEAL
            );
            LinearLayout.LayoutParams lpBioBtn = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
            lpBioBtn.topMargin = dp(12);
            btnBio.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    triggerBiometricPrompt();
                }
            });
            card.addView(btnBio, lpBioBtn);
        }

        card.addView(createFieldLabel(isEn
                ? "Tap your 6-Digit Personal PIN (instant hidden dots ●):"
                : "Chạm chọn Mã PIN 6 số cá nhân (ẩn tức thì ●):"));

        etUnlockPinField = createAntiSpySixDigitPinInput("○○○○○○");
        etUnlockPinField.setBackground(roundedBox(Color.parseColor("#F0FAFC"), 10, COLOR_TEAL, 2));
        activeKeypadTarget = etUnlockPinField;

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

        card.addView(buildSilentAntiPeekKeypad(isEn, new Runnable() {
            @Override
            public void run() {
                String pin = etUnlockPinField != null ? etUnlockPinField.getText().toString().trim() : "";
                attemptPinUnlock(pin, isEn);
            }
        }));

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpBot = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBot.topMargin = dp(10);
        bottomRow.setLayoutParams(lpBot);

        Button btnSwitchAcc = createOutlineButton(
                isEn ? "🚪 Switch Account" : "🚪 Đăng xuất (Giữ PIN)"
        );
        btnSwitchAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmLogoutPreservingPinDialog(sess.account, isEn);
            }
        });

        Button btnForgotPin = createOutlineButton(
                isEn ? "🔑 Forgot PIN?" : "🔑 Quên Mã PIN?"
        );
        btnForgotPin.setTextColor(COLOR_DANGER);
        btnForgotPin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmResetForgottenPinDialog(sess.account, isEn);
            }
        });

        LinearLayout.LayoutParams lpHalfL = new LinearLayout.LayoutParams(0, dp(40), 1.15f);
        lpHalfL.rightMargin = dp(6);
        LinearLayout.LayoutParams lpHalfR = new LinearLayout.LayoutParams(0, dp(40), 0.85f);
        bottomRow.addView(btnSwitchAcc, lpHalfL);
        bottomRow.addView(btnForgotPin, lpHalfR);
        card.addView(bottomRow);

        parent.addView(card);
    }

    /**
     * Ban phim so Bao mat Chong Nhin Trom (4x3):
     * - Khong dung ban phim he thong nen khong bao gio bat bong bong phong to so vua bam.
     * - Khong hieu ung nhay sang phim (stateListAnimator = null), ngan nguoi ngoi canh nhin theo vung sang.
     * - Ky tu dua vao o PIN bien thanh dau cham tron dac '●' ngay lap tuc (0ms delay).
     */
    private View buildSilentAntiPeekKeypad(final boolean isEn, final Runnable optionalSubmitAction) {
        LinearLayout padWrap = new LinearLayout(this);
        padWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpWrap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpWrap.topMargin = dp(10);
        padWrap.setLayoutParams(lpWrap);

        String[][] rows = new String[][]{
                {"1", "2", "3"},
                {"4", "5", "6"},
                {"7", "8", "9"},
                {"CLR", "0", "DEL"}
        };

        for (int r = 0; r < rows.length; r++) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) {
                lpRow.topMargin = dp(6);
            }
            rowLayout.setLayoutParams(lpRow);

            for (int c = 0; c < 3; c++) {
                final String keyToken = rows[r][c];
                Button keyBtn = new Button(this);
                keyBtn.setAllCaps(false);
                keyBtn.setSoundEffectsEnabled(false);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    keyBtn.setStateListAnimator(null);
                }

                if ("CLR".equals(keyToken)) {
                    keyBtn.setText(isEn ? "Clear" : "Xóa hết");
                    keyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    keyBtn.setTextColor(COLOR_TEXT_MUTED);
                    keyBtn.setTypeface(Typeface.DEFAULT_BOLD);
                    keyBtn.setBackground(roundedBox(Color.parseColor("#EEF3F6"), 10, Color.parseColor("#CFDCE2"), 1));
                } else if ("DEL".equals(keyToken)) {
                    keyBtn.setText("⌫");
                    keyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                    keyBtn.setTextColor(COLOR_NAVY);
                    keyBtn.setTypeface(Typeface.DEFAULT_BOLD);
                    keyBtn.setBackground(roundedBox(Color.parseColor("#EEF3F6"), 10, Color.parseColor("#CFDCE2"), 1));
                } else {
                    keyBtn.setText(keyToken);
                    keyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
                    keyBtn.setTextColor(COLOR_TEXT_DARK);
                    keyBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    keyBtn.setBackground(roundedBox(Color.parseColor("#F7FAFC"), 10, Color.parseColor("#CBD8DF"), 1));
                }

                keyBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        handleSilentPinKeyTap(keyToken, optionalSubmitAction);
                    }
                });

                LinearLayout.LayoutParams lpKey = new LinearLayout.LayoutParams(0, dp(43), 1f);
                if (c < 2) {
                    lpKey.rightMargin = dp(6);
                }
                rowLayout.addView(keyBtn, lpKey);
            }
            padWrap.addView(rowLayout);
        }
        return padWrap;
    }

    private void handleSilentPinKeyTap(String keyToken, Runnable optionalSubmitAction) {
        EditText target = activeKeypadTarget;
        if (target == null) {
            return;
        }
        Editable ed = target.getText();
        if (ed == null) {
            return;
        }
        if ("CLR".equals(keyToken)) {
            target.setText("");
            return;
        }
        if ("DEL".equals(keyToken)) {
            int len = ed.length();
            if (len > 0) {
                ed.delete(len - 1, len);
            }
            return;
        }
        if (ed.length() < 6) {
            ed.append(keyToken);
            if (ed.length() == 6 && optionalSubmitAction != null && target == etUnlockPinField) {
                // TextWatcher on etUnlockPinField already triggers attemptPinUnlock on length == 6
            }
        }
    }

    private void attemptPinUnlock(String pin, boolean isEn) {
        if (!SecureSessionStore.isValidSixDigitPin(pin)) {
            showBanner(isEn ? "Please tap all 6 digits." : "Vui lòng chọn đủ 6 chữ số Mã PIN.", true);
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
                    ? "Entered wrong PIN 5 times. Session & PIN cleared — please sign in with password."
                    : "Đã nhập sai PIN 5 lần. Phiên & PIN đã tự xóa bảo vệ — vui lòng đăng nhập lại bằng mật khẩu.", true);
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
                            activeKeypadTarget = etUnlockPinField;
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

    private void confirmLogoutPreservingPinDialog(final String account, final boolean isEn) {
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "Sign Out / Switch Account?" : "Đăng xuất / Đổi tài khoản?")
                .setMessage(isEn
                        ? ("Closes current session for " + account + ". Your personal 6-digit Quick PIN remains saved so you won't need to create it again next time.")
                        : ("Đóng phiên làm việc hiện tại của " + account + ". Mã PIN 6 số cá nhân vẫn được giữ nguyên trên máy để lần đăng nhập sau vào thẳng Bàn làm việc."))
                .setPositiveButton(isEn ? "Sign Out" : "Đăng xuất", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SecureSessionStore.signOutKeepUserPin(AuthActivity.this);
                        pendingPinSession = null;
                        currentMode = MODE_LOGIN;
                        rebuildScreenUi();
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    private void confirmResetForgottenPinDialog(final String account, final boolean isEn) {
        new AlertDialog.Builder(this)
                .setTitle(isEn ? "Reset Forgotten 6-Digit PIN?" : "Đặt lại Mã PIN 6 số đã quên?")
                .setMessage(isEn
                        ? ("Clears the saved PIN for " + account + " and returns to password login so you can set a new 6-digit PIN.")
                        : ("Xóa Mã PIN 6 số cũ của " + account + " và quay về màn hình đăng nhập mật khẩu để bạn tạo Mã PIN mới."))
                .setPositiveButton(isEn ? "Reset PIN & Sign In" : "Xóa PIN cũ & Đăng nhập lại", new DialogInterface.OnClickListener() {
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
    // Banking-Safe Notice Footer
    // -------------------------------------------------------------------------
    private void buildFooterNoticeBar(LinearLayout parent, final boolean isEn) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER_HORIZONTAL);
        bar.setPadding(dp(8), dp(14), dp(8), dp(8));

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

    // -------------------------------------------------------------------------
    // Reusable UI Widget Builders (Zero-Flash Password & Anti-Spy PIN Inputs)
    // -------------------------------------------------------------------------
    private TextView createFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(9), 0, dp(4));
        return tv;
    }

    private EditText createStyledInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        // QUAN TRONG: Goi setSingleLine(true) TRUOC setInputType de Android khong xoa bo che mat khau!
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        boolean isSecretField = ((inputType & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0)
                || ((inputType & InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0);
        if (isSecretField) {
            et.setTransformationMethod(InstantDotTransformationMethod.INSTANCE);
        }
        et.setTextColor(COLOR_TEXT_DARK);
        et.setHintTextColor(Color.parseColor("#8FA3AD"));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundedBox(Color.parseColor("#F8FAFB"), 10, Color.parseColor("#C5D5DC"), 1));
        return et;
    }

    private EditText createAntiSpySixDigitPinInput(String hint) {
        EditText et = createStyledInput(
                hint,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
        );
        et.setTransformationMethod(InstantDotTransformationMethod.INSTANCE);
        et.setGravity(Gravity.CENTER);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        et.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            et.setLetterSpacing(0.35f);
            et.setShowSoftInputOnFocus(false);
        }
        et.setLongClickable(false);
        et.setTextIsSelectable(false);
        et.setCursorVisible(false);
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

    private Button createPrimaryButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(dp(45));
        b.setMinHeight(dp(45));
        b.setBackground(roundedBox(bgColor, 10, bgColor, 0));
        return b;
    }

    private Button createOutlineButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(COLOR_NAVY);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedBox(Color.WHITE, 10, Color.parseColor("#B8CBD4"), 1));
        return b;
    }
}
