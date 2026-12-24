package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Tu Dang ky Tai khoan & Ho so Nhan su 24 cot xac thuc OTP Gmail (v1.5.0 Build 9).
 * Dong bo 100% voi HR_6A_StaffOnboardingHR.gs (kenh STAFF_HR_ONBOARDING_V86):
 *   1) Nap san tu Ma moi Admin (staff_hr_bootstrap / publicGetStaffInvitePrefillV86).
 *   2) Boc tach 1 cham chuoi QR the CCCD gan chip (7 truong ca nhan + Chu TK IN HOA KHONG DAU)
 *      ho tro ca Ong kinh he thong GmsBarcodeScanning (0 can quyen CAMERA trong Manifest).
 *   3) Tu luu nhap cuc bo (khong mat du lieu khi chuyen sang ung dung Gmail lay ma OTP 6 so).
 *   4) Danh muc 34 Ngan hang Napas + Xem thu ma VietQR STK nhan luong / cong tac phi.
 *   5) Gui & Xac thuc OTP Gmail 6 chu so (dem nguoc 10 phut + gian cach gui lai 60 giay).
 */
public class StaffOnboardingActivity extends Activity {

    public static final String EXTRA_INVITE_CODE = "extra_invite_code";
    public static final String EXTRA_REGISTERED_EMAIL = "extra_registered_email";

    private static final String DRAFT_PREFS = "anm_hr_onboarding_draft_v86";

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_AMBER      = Color.parseColor("#B45309");

    private static final String[] ENTITY_CODES = new String[]{
            "AN_NGUYEN", "NAM_THANH", "BOTH"
    };
    private static final String[] ENTITY_LABELS_VI = new String[]{
            "🏥 AN NGUYÊN (MST: 0317818605)",
            "🌐 NAM THANH (MST: 0318438162)",
            "🤝 Kiêm nhiệm cả 2 Pháp nhân"
    };

    private static final String[] ROLE_CODES = new String[]{
            "CSKH", "TECHNICIAN", "ACCOUNTANT", "VIEWER"
    };
    private static final String[] ROLE_LABELS_VI = new String[]{
            "💼 CSKH & Kinh doanh (Hợp đồng · Bảo hành)",
            "🔧 Kỹ thuật viên Hiện trường (BBNT · Serial)",
            "🧾 Kế toán & Hóa đơn E-Invoice",
            "👁 Tra cứu Nội bộ"
    };

    private static final String[] DEPARTMENTS_VI = new String[]{
            "Kinh doanh & Chăm sóc Khách hàng (CSKH)",
            "Kỹ thuật Thiết bị Y tế & Lắp đặt Hiện trường",
            "Kế toán - Tài chính & Hóa đơn E-Invoice",
            "Hồ sơ Thầu e-GP & Pháp lý Hợp đồng",
            "Hành chính - Nhân sự & Vận hành",
            "Ban Giám đốc / Quản lý Điều hành"
    };

    private static final String[] GENDERS_VI = new String[]{"Nam", "Nữ"};

    // 34 Ngan hang Napas khop chinh xac HR6A_NAPAS_BANKS_V86_
    private static final String[][] NAPAS_BANKS = new String[][]{
            {"970416", "ACB", "ACB — Ngân hàng TMCP Á Châu"},
            {"970422", "MBBank", "MBBank — Ngân hàng TMCP Quân đội"},
            {"970436", "Vietcombank", "Vietcombank — Ngoại thương Việt Nam"},
            {"970415", "VietinBank", "VietinBank — Công thương Việt Nam"},
            {"970418", "BIDV", "BIDV — Đầu tư & Phát triển Việt Nam"},
            {"970407", "Techcombank", "Techcombank — Kỹ thương Việt Nam"},
            {"970405", "Agribank", "Agribank — Nông nghiệp & PTNT"},
            {"970432", "VPBank", "VPBank — Việt Nam Thịnh Vượng"},
            {"970423", "TPBank", "TPBank — Tiên Phong"},
            {"970403", "Sacombank", "Sacombank — Sài Gòn Thương Tín"},
            {"970437", "HDBank", "HDBank — Phát triển TP.HCM"},
            {"970441", "VIB", "VIB — Quốc tế Việt Nam"},
            {"970443", "SHB", "SHB — Sài Gòn - Hà Nội"},
            {"970426", "MSB", "MSB — Hàng Hải Việt Nam"},
            {"970448", "OCB", "OCB — Phương Đông"},
            {"970431", "Eximbank", "Eximbank — Xuất Nhập Khẩu"},
            {"970440", "SeABank", "SeABank — Đông Nam Á"},
            {"970449", "LPBank", "LPBank — Lộc Phát Việt Nam"},
            {"970428", "NamABank", "NamABank — Nam Á"},
            {"970427", "VietABank", "VietABank — Việt Á"},
            {"970409", "BacABank", "BacABank — Bắc Á"},
            {"970412", "PVcomBank", "PVcomBank — Đại Chúng Việt Nam"},
            {"970425", "ABBank", "ABBank — An Bình"},
            {"970433", "VietBank", "VietBank — Việt Nam Thương Tín"},
            {"970454", "BVBank", "BVBank — Bản Việt"},
            {"970452", "KienlongBank", "KienlongBank — Kiên Long"},
            {"970419", "NCB", "NCB — Quốc Dân"},
            {"970400", "Saigonbank", "Saigonbank — Sài Gòn Công Thương"},
            {"970430", "PGBank", "PGBank — Thịnh vượng & Phát triển"},
            {"970438", "BaoVietBank", "BaoVietBank — Bảo Việt"},
            {"970424", "ShinhanBank", "ShinhanBank — Shinhan Việt Nam"},
            {"970457", "Woori", "Woori — Woori Việt Nam"},
            {"970410", "StandardChartered", "Standard Chartered Việt Nam"},
            {"458761", "HSBC", "HSBC Việt Nam"}
    };

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private EditText etInviteCode;
    private EditText etCccdQrRaw;
    private Spinner spEntity;
    private Spinner spDepartment;
    private Spinner spRole;
    private EditText etStartDate;

    private EditText etFullName;
    private EditText etDob;
    private Spinner spGender;
    private EditText etCccdNumber;
    private EditText etCccdIssueDate;
    private EditText etCccdIssuePlace;
    private EditText etPermanentAddr;
    private EditText etCurrentAddr;
    private EditText etTaxOrBhxh;

    private EditText etPersonalGmail;
    private EditText etMobilePhone;
    private EditText etEmergencyContact;
    private EditText etPassword;
    private EditText etPasswordConfirm;

    private Spinner spBank;
    private EditText etBankBranch;
    private EditText etBankAccNo;
    private EditText etBankHolder;

    private ProgressBar progressBar;
    private TextView tvBanner;
    private Button btnRequestOtp;

    private LinearLayout otpCard;
    private TextView tvOtpHint;
    private EditText etOtp6;
    private Button btnVerifyOtp;
    private Button btnResendOtp;

    private boolean requestInFlight = false;
    private long otpExpiresAtMs = 0L;
    private long resendAvailableAtMs = 0L;
    private String otpTargetEmail = "";

    private final Runnable otpCountdownRunnable = new Runnable() {
        @Override
        public void run() {
            updateOtpTimersUi();
            if (otpCard != null && otpCard.getVisibility() == View.VISIBLE) {
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildLayout();
        restoreLocalDraft();

        String incomingInvite = extractInviteFromIntent(getIntent());
        if (!incomingInvite.isEmpty()) {
            etInviteCode.setText(incomingInvite);
            loadInvitePrefillFromServer(incomingInvite);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveLocalDraft();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private String extractInviteFromIntent(Intent intent) {
        if (intent == null) {
            return "";
        }
        String extra = intent.getStringExtra(EXTRA_INVITE_CODE);
        if (extra != null && !extra.trim().isEmpty()) {
            return extra.trim().toUpperCase(Locale.US);
        }
        Uri uri = intent.getData();
        if (uri != null) {
            String inv = uri.getQueryParameter("invite");
            if (inv != null && !inv.trim().isEmpty()) {
                return inv.trim().toUpperCase(Locale.US);
            }
        }
        return "";
    }

    private void buildLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(30));

        // Header
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(16), dp(15), dp(16), dp(15));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "📝 Staff Account & HR Dossier Registration"
                : "📝 Đăng Ký Tài Khoản & Hồ Sơ Nhân Viên (OTP Gmail)");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        tvSub.setPadding(0, dp(4), 0, 0);
        tvSub.setText("AN NGUYÊN (0317818605) & NAM THANH (0318438162) · Hồ sơ 24 cột + Google Drive");
        hdr.addView(tvSub);
        root.addView(hdr);

        // Card 1: Smart Pre-fill (Invite Code + CCCD QR)
        LinearLayout prefillCard = createSectionCard("⚡ 1. Điền Sẵn Thông Minh (Mã Mời Admin / QR Thẻ CCCD)");

        prefillCard.addView(createFieldLabel("Mã mời từ Quản trị viên (Tùy chọn — có Mã mời sẽ kích hoạt ACTIVE ngay):"));
        LinearLayout invRow = new LinearLayout(this);
        invRow.setOrientation(LinearLayout.HORIZONTAL);
        etInviteCode = createInput("VD: ANM-INV-2612-8K4P", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        LinearLayout.LayoutParams lpInvInp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpInvInp.rightMargin = dp(8);
        invRow.addView(etInviteCode, lpInvInp);

        Button btnLoadInv = createButton("⚡ Nạp Mã", COLOR_TEAL, Color.WHITE);
        btnLoadInv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadInvitePrefillFromServer(etInviteCode.getText().toString().trim());
            }
        });
        invRow.addView(btnLoadInv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        prefillCard.addView(invRow);

        prefillCard.addView(createFieldLabel("Điền sẵn 1 chạm từ QR Thẻ CCCD gắn chip (Quét hoặc dán chuỗi ngăn cách dấu '|'):"));
        etCccdQrRaw = createInput("079...|...|Họ và tên|ddMMyyyy|Nam|Địa chỉ|ddMMyyyy", InputType.TYPE_CLASS_TEXT);
        prefillCard.addView(etCccdQrRaw);

        LinearLayout cccdBtnRow = new LinearLayout(this);
        cccdBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpCccdRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCccdRow.topMargin = dp(8);
        cccdBtnRow.setLayoutParams(lpCccdRow);

        Button btnScanCccd = createButton("📷 Quét QR CCCD", COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lpB1.rightMargin = dp(6);
        btnScanCccd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchSystemCccdScanner();
            }
        });
        cccdBtnRow.addView(btnScanCccd, lpB1);

        Button btnParseCccd = createButton("✨ Tách Chuỗi CCCD", Color.parseColor("#F0FDFA"), COLOR_TEAL);
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        btnParseCccd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = etCccdQrRaw.getText().toString().trim();
                if (raw.isEmpty()) {
                    raw = readClipboardText();
                    etCccdQrRaw.setText(raw);
                }
                parseAndApplyCccdQrString(raw);
            }
        });
        cccdBtnRow.addView(btnParseCccd, lpB2);
        prefillCard.addView(cccdBtnRow);

        root.addView(prefillCard);

        // Card 2: Entity & Department
        LinearLayout orgCard = createSectionCard("🏢 2. Pháp Nhân & Bộ Phận Công Tác");
        orgCard.addView(createFieldLabel("Pháp nhân trực thuộc (*):"));
        spEntity = createSpinner(ENTITY_LABELS_VI);
        orgCard.addView(spEntity);

        orgCard.addView(createFieldLabel("Bộ phận chuyên môn (*):"));
        spDepartment = createSpinner(DEPARTMENTS_VI);
        orgCard.addView(spDepartment);

        orgCard.addView(createFieldLabel("Nhóm quyền đề xuất trên Cổng & App (*):"));
        spRole = createSpinner(ROLE_LABELS_VI);
        orgCard.addView(spRole);

        orgCard.addView(createFieldLabel("Ngày bắt đầu nhận việc (YYYY-MM-DD):"));
        etStartDate = createInput("2026-12-24", InputType.TYPE_CLASS_DATETIME);
        etStartDate.setText(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        orgCard.addView(etStartDate);
        root.addView(orgCard);

        // Card 3: Personal & CCCD Identity
        LinearLayout idCard = createSectionCard("🪪 3. Thông Tin Cá Nhân & Thẻ CCCD (Giữ Số 0 Đầu)");
        idCard.addView(createFieldLabel("Họ và tên đầy đủ có dấu theo CCCD (*):"));
        etFullName = createInput("VD: Nguyễn Văn An", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        etFullName.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (etBankHolder != null && etBankHolder.getText().toString().trim().isEmpty() && s != null) {
                    // Goi y tu dong khi o Chu TK dang trong
                }
            }
        });
        etFullName.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (!hasFocus && etBankHolder != null && etBankHolder.getText().toString().trim().isEmpty()) {
                    etBankHolder.setText(toUpperAsciiHolder(etFullName.getText().toString()));
                }
            }
        });
        idCard.addView(etFullName);

        idCard.addView(createFieldLabel("Ngày sinh (YYYY-MM-DD) & Giới tính (*):"));
        LinearLayout dobRow = new LinearLayout(this);
        dobRow.setOrientation(LinearLayout.HORIZONTAL);
        etDob = createInput("VD: 1996-08-15", InputType.TYPE_CLASS_DATETIME);
        LinearLayout.LayoutParams lpDob = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f);
        lpDob.rightMargin = dp(8);
        dobRow.addView(etDob, lpDob);
        spGender = createSpinner(GENDERS_VI);
        dobRow.addView(spGender, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f));
        idCard.addView(dobRow);

        idCard.addView(createFieldLabel("Số thẻ CCCD đúng 12 chữ số (*):"));
        etCccdNumber = createInput("VD: 079096001234", InputType.TYPE_CLASS_NUMBER);
        etCccdNumber.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        idCard.addView(etCccdNumber);

        idCard.addView(createFieldLabel("Ngày cấp CCCD (YYYY-MM-DD) (*):"));
        etCccdIssueDate = createInput("VD: 2022-05-20", InputType.TYPE_CLASS_DATETIME);
        idCard.addView(etCccdIssueDate);

        idCard.addView(createFieldLabel("Nơi cấp CCCD:"));
        etCccdIssuePlace = createInput("Cục Cảnh sát QLHC về TTXH", InputType.TYPE_CLASS_TEXT);
        etCccdIssuePlace.setText("Cục Cảnh sát QLHC về TTXH");
        idCard.addView(etCccdIssuePlace);

        idCard.addView(createFieldLabel("Địa chỉ thường trú trên CCCD (*):"));
        etPermanentAddr = createInput("Số nhà, đường, phường/xã, tỉnh/thành phố...", InputType.TYPE_CLASS_TEXT);
        idCard.addView(etPermanentAddr);

        LinearLayout addrHdrRow = new LinearLayout(this);
        addrHdrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lblCurAddr = createFieldLabel("Địa chỉ liên hệ hiện tại (*):");
        LinearLayout.LayoutParams lpCurLbl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addrHdrRow.addView(lblCurAddr, lpCurLbl);
        TextView btnCopyAddr = new TextView(this);
        btnCopyAddr.setText("📋 Giống thường trú");
        btnCopyAddr.setTextColor(COLOR_TEAL);
        btnCopyAddr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnCopyAddr.setTypeface(Typeface.DEFAULT_BOLD);
        btnCopyAddr.setPadding(dp(6), dp(6), dp(4), dp(2));
        btnCopyAddr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etCurrentAddr.setText(etPermanentAddr.getText().toString().trim());
            }
        });
        addrHdrRow.addView(btnCopyAddr);
        idCard.addView(addrHdrRow);

        etCurrentAddr = createInput("Chỗ ở hiện tại tại TP.HCM...", InputType.TYPE_CLASS_TEXT);
        idCard.addView(etCurrentAddr);

        idCard.addView(createFieldLabel("Mã số thuế TNCN / Số sổ BHXH (Tùy chọn):"));
        etTaxOrBhxh = createInput("Để trống nếu chưa có...", InputType.TYPE_CLASS_TEXT);
        idCard.addView(etTaxOrBhxh);
        root.addView(idCard);

        // Card 4: Gmail Login, Phone & Password
        LinearLayout loginCard = createSectionCard("🔐 4. Tài Khoản Gmail Nhận OTP & Mật Khẩu Đăng Nhập");
        loginCard.addView(createFieldLabel("Địa chỉ Gmail cá nhân nhận mã OTP 6 số (*):"));
        etPersonalGmail = createInput("ten.nhanvien@gmail.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        loginCard.addView(etPersonalGmail);

        loginCard.addView(createFieldLabel("Số điện thoại di động 10 số (*):"));
        etMobilePhone = createInput("0909123456", InputType.TYPE_CLASS_PHONE);
        loginCard.addView(etMobilePhone);

        loginCard.addView(createFieldLabel("Người thân liên hệ khẩn cấp (Họ tên & SĐT — Tùy chọn):"));
        etEmergencyContact = createInput("VD: Nguyễn Thị B (Vợ/Mẹ) - 0908...", InputType.TYPE_CLASS_TEXT);
        loginCard.addView(etEmergencyContact);

        loginCard.addView(createFieldLabel("Mật khẩu đăng nhập Cổng & App (Tối thiểu 8 ký tự gồm chữ + số) (*):"));
        etPassword = createInput("Nhập mật khẩu tối thiểu 8 ký tự...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        loginCard.addView(etPassword);

        loginCard.addView(createFieldLabel("Nhập lại mật khẩu xác nhận (*):"));
        etPasswordConfirm = createInput("Nhập lại đúng mật khẩu trên...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        loginCard.addView(etPasswordConfirm);
        root.addView(loginCard);

        // Card 5: Napas Bank & VietQR Payroll
        LinearLayout bankCard = createSectionCard("🏦 5. Tài Khoản Ngân Hàng Nhận Lương & Công Tác Phí (VietQR)");
        bankCard.addView(createFieldLabel("Ngân hàng thụ hưởng chuẩn Napas (*):"));
        String[] bankDisplayList = new String[NAPAS_BANKS.length];
        for (int i = 0; i < NAPAS_BANKS.length; i++) {
            bankDisplayList[i] = NAPAS_BANKS[i][2] + " (" + NAPAS_BANKS[i][0] + ")";
        }
        spBank = createSpinner(bankDisplayList);
        bankCard.addView(spBank);

        bankCard.addView(createFieldLabel("Chi nhánh / Phòng giao dịch:"));
        etBankBranch = createInput("Chi nhánh TP. Hồ Chí Minh", InputType.TYPE_CLASS_TEXT);
        etBankBranch.setText("Chi nhánh TP. Hồ Chí Minh");
        bankCard.addView(etBankBranch);

        bankCard.addView(createFieldLabel("Số tài khoản ngân hàng chính chủ (*):"));
        etBankAccNo = createInput("Nhập chính xác STK nhận lương...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        bankCard.addView(etBankAccNo);

        bankCard.addView(createFieldLabel("Tên chủ tài khoản IN HOA KHÔNG DẤU (*):"));
        etBankHolder = createInput("VD: NGUYEN VAN AN", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        bankCard.addView(etBankHolder);

        Button btnPreviewQr = createButton("🔍 Kiểm Tra Thử Ảnh Mã VietQR Số Tài Khoản Này",
                Color.parseColor("#EFF6FF"), COLOR_NAVY);
        LinearLayout.LayoutParams lpQrBtn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpQrBtn.topMargin = dp(10);
        btnPreviewQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openVietQrPreviewInBrowser();
            }
        });
        bankCard.addView(btnPreviewQr, lpQrBtn);
        root.addView(bankCard);

        // Status Banner + Request OTP Button
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar);

        tvBanner = new TextView(this);
        tvBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        tvBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpBan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBan.topMargin = dp(8);
        lpBan.bottomMargin = dp(8);
        tvBanner.setLayoutParams(lpBan);
        root.addView(tvBanner);

        btnRequestOtp = createButton("📧 KIỂM TRA HỒ SƠ & GỬI MÃ OTP VỀ GMAIL", COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpReqBtn = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lpReqBtn.topMargin = dp(6);
        btnRequestOtp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submitRequestGmailOtp();
            }
        });
        root.addView(btnRequestOtp, lpReqBtn);

        // Card 6: 6-Digit OTP Verification Box (Revealed once OTP is sent)
        otpCard = new LinearLayout(this);
        otpCard.setOrientation(LinearLayout.VERTICAL);
        otpCard.setBackground(roundedBox(Color.parseColor("#ECFDF5"), 14, COLOR_GREEN, 2));
        otpCard.setPadding(dp(15), dp(14), dp(15), dp(15));
        otpCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpOtp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpOtp.topMargin = dp(12);
        otpCard.setLayoutParams(lpOtp);

        TextView tvOtpTitle = new TextView(this);
        tvOtpTitle.setTextColor(COLOR_GREEN);
        tvOtpTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvOtpTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvOtpTitle.setText("🔑 Nhập Mã Xác Thực OTP Gmail (06 Chữ Số)");
        otpCard.addView(tvOtpTitle);

        tvOtpHint = new TextView(this);
        tvOtpHint.setTextColor(COLOR_TEXT_DARK);
        tvOtpHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tvOtpHint.setPadding(0, dp(5), 0, dp(9));
        otpCard.addView(tvOtpHint);

        etOtp6 = new EditText(this);
        etOtp6.setHint("• • • • • •");
        etOtp6.setTextColor(COLOR_NAVY);
        etOtp6.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        etOtp6.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        etOtp6.setGravity(Gravity.CENTER);
        etOtp6.setInputType(InputType.TYPE_CLASS_NUMBER);
        etOtp6.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        etOtp6.setBackground(roundedBox(Color.WHITE, 10, COLOR_GREEN, 1));
        etOtp6.setPadding(dp(12), dp(10), dp(12), dp(10));
        otpCard.addView(etOtp6);

        btnVerifyOtp = createButton("✅ XÁC THỰC OTP & TẠO HỒ SƠ NHÂN VIÊN", COLOR_GREEN, Color.WHITE);
        LinearLayout.LayoutParams lpVer = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lpVer.topMargin = dp(10);
        btnVerifyOtp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submitVerifyOtpCode();
            }
        });
        otpCard.addView(btnVerifyOtp, lpVer);

        btnResendOtp = createButton("🔄 Gửi lại mã OTP", Color.WHITE, COLOR_NAVY);
        LinearLayout.LayoutParams lpResend = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpResend.topMargin = dp(8);
        btnResendOtp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submitRequestGmailOtp();
            }
        });
        otpCard.addView(btnResendOtp, lpResend);

        root.addView(otpCard);

        // Back button
        Button btnBack = createButton("← Quay lại Màn Hình Đăng Nhập", Color.WHITE, COLOR_TEXT_MUTED);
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
    }

    private void launchSystemCccdScanner() {
        try {
            Class<?> scanningCls = Class.forName("com.google.mlkit.vision.codescanner.GmsBarcodeScanning");
            Method getClientMethod = scanningCls.getMethod("getClient", Context.class);
            Object scannerClient = getClientMethod.invoke(null, this);
            Object taskObj = scannerClient.getClass().getMethod("startScan").invoke(scannerClient);

            Class<?> successListenerCls = Class.forName("com.google.android.gms.tasks.OnSuccessListener");
            Object successProxy = Proxy.newProxyInstance(
                    successListenerCls.getClassLoader(),
                    new Class<?>[]{successListenerCls},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                            if ("onSuccess".equals(method.getName()) && args != null && args.length > 0 && args[0] != null) {
                                Object barcodeObj = args[0];
                                final String rawVal = (String) barcodeObj.getClass().getMethod("getRawValue").invoke(barcodeObj);
                                if (rawVal != null && !rawVal.trim().isEmpty()) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            etCccdQrRaw.setText(rawVal.trim());
                                            parseAndApplyCccdQrString(rawVal.trim());
                                        }
                                    });
                                }
                            }
                            return null;
                        }
                    });
            taskObj.getClass().getMethod("addOnSuccessListener", successListenerCls).invoke(taskObj, successProxy);
        } catch (Throwable ex) {
            showBanner("Thiết bị chưa sẵn sàng ống kính GMS — bạn có thể quét QR CCCD bằng Zalo/Camera rồi bấm [✨ Tách Chuỗi CCCD] để dán tự động.", false);
        }
    }

    /**
     * Boc tach chuoi QR CCCD gan chip chuan Bo Cong An:
     * Dinh dang: SoCCCD12So | SoCMNDCu | HoVaTen | ddMMyyyy(NgaySinh) | GioiTinh | DiaChiThuongTru | ddMMyyyy(NgayCap)
     */
    private void parseAndApplyCccdQrString(String rawQr) {
        if (rawQr == null || !rawQr.contains("|")) {
            showBanner("Chuỗi QR CCCD cần chứa dấu ngăn cách '|' (VD: 079...|...|Họ Tên|ddMMyyyy|Nam|Địa chỉ|ddMMyyyy).", true);
            return;
        }
        String[] parts = rawQr.split("\\|", -1);
        if (parts.length < 6) {
            showBanner("Chuỗi QR CCCD chưa đủ 6 trường chuẩn.", true);
            return;
        }
        String cccd = parts[0].trim().replaceAll("\\s+", "");
        String name = parts[2].trim();
        String dobIso = convertDdMmYyyyToIso(parts[3].trim());
        String gender = parts[4].trim();
        String addr = parts[5].trim();
        String issueIso = parts.length >= 7 ? convertDdMmYyyyToIso(parts[6].trim()) : "";

        if (cccd.matches("\\d{12}")) {
            etCccdNumber.setText(cccd);
        }
        if (!name.isEmpty()) {
            etFullName.setText(name);
            etBankHolder.setText(toUpperAsciiHolder(name));
        }
        if (!dobIso.isEmpty()) {
            etDob.setText(dobIso);
        }
        if ("Nữ".equalsIgnoreCase(gender) || "Nu".equalsIgnoreCase(gender) || "Female".equalsIgnoreCase(gender)) {
            spGender.setSelection(1);
        } else {
            spGender.setSelection(0);
        }
        if (!addr.isEmpty()) {
            etPermanentAddr.setText(addr);
            if (etCurrentAddr.getText().toString().trim().isEmpty()) {
                etCurrentAddr.setText(addr);
            }
        }
        if (!issueIso.isEmpty()) {
            etCccdIssueDate.setText(issueIso);
        }
        saveLocalDraft();
        showBanner("✓ Đã tách tự động thông tin Thẻ CCCD & chuyển Tên chủ tài khoản sang IN HOA KHÔNG DẤU!", false);
    }

    private static String convertDdMmYyyyToIso(String dmy) {
        String digits = dmy == null ? "" : dmy.replaceAll("[^0-9]", "");
        if (digits.length() == 8) {
            String dd = digits.substring(0, 2);
            String mm = digits.substring(2, 4);
            String yyyy = digits.substring(4, 8);
            return yyyy + "-" + mm + "-" + dd;
        }
        if (dmy != null && dmy.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return dmy;
        }
        return "";
    }

    public static String toUpperAsciiHolder(String input) {
        if (input == null) {
            return "";
        }
        String nfd = Normalizer.normalize(input, Normalizer.Form.NFD);
        String noMarks = nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D');
        return noMarks.toUpperCase(Locale.US)
                .replaceAll("[^A-Z0-9 ]+", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
    }

    private void loadInvitePrefillFromServer(final String inviteCodeRaw) {
        final String code = inviteCodeRaw == null ? "" : inviteCodeRaw.trim().toUpperCase(Locale.US);
        if (code.isEmpty()) {
            showBanner("Vui lòng nhập Mã mời do Quản trị viên cấp (hoặc bỏ trống nếu tự đăng ký mới).", true);
            return;
        }
        if (requestInFlight) {
            return;
        }
        requestInFlight = true;
        progressBar.setVisibility(View.VISIBLE);
        showBanner("⏳ Đang kiểm tra & nạp thông tin điền sẵn từ Mã mời " + code + "...", false);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_HR_ONBOARDING_V86);
                    req.put("action", "staff_hr_bootstrap");
                    req.put("inviteCode", code);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            StaffOnboardingActivity.this, req, 25_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            progressBar.setVisibility(View.GONE);
                            applyInviteBootstrapResponse(resp, code);
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            progressBar.setVisibility(View.GONE);
                            showBanner("Lỗi tải Mã mời: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void applyInviteBootstrapResponse(JSONObject resp, String code) {
        if (resp == null || !resp.optBoolean("ok", false)) {
            showBanner(resp != null ? resp.optString("error", "Không kiểm tra được Mã mời.") : "Máy chủ không phản hồi.", true);
            return;
        }
        JSONObject invRes = resp.optJSONObject("inviteResult");
        if (invRes == null || !invRes.optBoolean("ok", false)) {
            String msg = invRes != null ? invRes.optString("message", "Mã mời không hợp lệ.") : "Không tìm thấy Mã mời " + code;
            showBanner(msg, true);
            return;
        }
        JSONObject inv = invRes.optJSONObject("invite");
        if (inv == null) {
            return;
        }

        String ent = inv.optString("legalEntity", "AN_NGUYEN");
        for (int i = 0; i < ENTITY_CODES.length; i++) {
            if (ENTITY_CODES[i].equalsIgnoreCase(ent)) {
                spEntity.setSelection(i);
                break;
            }
        }
        String dept = inv.optString("department", "");
        for (int i = 0; i < DEPARTMENTS_VI.length; i++) {
            if (DEPARTMENTS_VI[i].equalsIgnoreCase(dept)) {
                spDepartment.setSelection(i);
                break;
            }
        }
        String role = inv.optString("assignedRole", "");
        for (int i = 0; i < ROLE_CODES.length; i++) {
            if (ROLE_CODES[i].equalsIgnoreCase(role)) {
                spRole.setSelection(i);
                break;
            }
        }

        setIfNonEmpty(etFullName, inv.optString("fullName", ""));
        setIfNonEmpty(etPersonalGmail, inv.optString("personalGmail", ""));
        setIfNonEmpty(etMobilePhone, inv.optString("mobilePhone", ""));
        setIfNonEmpty(etCccdNumber, inv.optString("cccdNumber", ""));
        setIfNonEmpty(etDob, inv.optString("dateOfBirth", ""));
        setIfNonEmpty(etPermanentAddr, inv.optString("permanentAddress", ""));
        if (etCurrentAddr.getText().toString().trim().isEmpty()) {
            setIfNonEmpty(etCurrentAddr, inv.optString("permanentAddress", ""));
        }
        setIfNonEmpty(etBankHolder, inv.optString("bankAccountHolder", toUpperAsciiHolder(inv.optString("fullName", ""))));

        showBanner("✓ Đã điền sẵn thông tin từ Mã mời [" + code + "] — Quyền: "
                + inv.optString("assignedRoleLabel", role) + ". Hãy bổ sung STK Ngân hàng & Mật khẩu để nhận OTP!", false);
    }

    private void openVietQrPreviewInBrowser() {
        int idx = Math.max(0, spBank.getSelectedItemPosition());
        String bin = NAPAS_BANKS[idx][0];
        String accNo = etBankAccNo.getText().toString().trim().replaceAll("\\s+", "");
        String holder = toUpperAsciiHolder(etBankHolder.getText().toString().trim());
        if (accNo.length() < 6) {
            showBanner("Vui lòng nhập Số tài khoản ngân hàng (tối thiểu 6 ký tự) trước khi xem thử mã VietQR.", true);
            etBankAccNo.requestFocus();
            return;
        }
        if (holder.isEmpty()) {
            holder = toUpperAsciiHolder(etFullName.getText().toString().trim());
            etBankHolder.setText(holder);
        }
        String qrUrl = "https://img.vietqr.io/image/" + bin + "-" + Uri.encode(accNo)
                + "-compact2.png?addInfo=" + Uri.encode("KIEM TRA TK LUONG NHAN VIEN")
                + "&accountName=" + Uri.encode(holder);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(qrUrl)));
        } catch (RuntimeException ex) {
            showBanner("Không mở được trình duyệt xem ảnh VietQR: " + ex.getMessage(), true);
        }
    }

    private void submitRequestGmailOtp() {
        if (requestInFlight) {
            return;
        }
        if (resendAvailableAtMs > System.currentTimeMillis()) {
            long waitSec = (resendAvailableAtMs - System.currentTimeMillis() + 999L) / 1000L;
            showBanner("Vui lòng chờ " + waitSec + " giây trước khi yêu cầu gửi lại mã OTP.", true);
            return;
        }

        String fullName = etFullName.getText().toString().trim();
        String dob = etDob.getText().toString().trim();
        String cccd = etCccdNumber.getText().toString().trim();
        String cccdDate = etCccdIssueDate.getText().toString().trim();
        String permAddr = etPermanentAddr.getText().toString().trim();
        String currAddr = etCurrentAddr.getText().toString().trim();
        if (currAddr.isEmpty()) {
            currAddr = permAddr;
            etCurrentAddr.setText(currAddr);
        }
        String gmail = etPersonalGmail.getText().toString().trim().toLowerCase(Locale.US);
        String phone = etMobilePhone.getText().toString().trim();
        String pwd = etPassword.getText().toString();
        String pwd2 = etPasswordConfirm.getText().toString();
        String bankAcc = etBankAccNo.getText().toString().trim().replaceAll("\\s+", "").toUpperCase(Locale.US);
        String holder = toUpperAsciiHolder(etBankHolder.getText().toString().trim());
        if (holder.isEmpty() && !fullName.isEmpty()) {
            holder = toUpperAsciiHolder(fullName);
            etBankHolder.setText(holder);
        }

        if (fullName.length() < 4 || !fullName.contains(" ")) {
            showBanner("Vui lòng nhập đầy đủ Họ và tên có dấu theo thẻ CCCD.", true);
            etFullName.requestFocus();
            return;
        }
        if (!dob.matches("(19|20)\\d{2}-\\d{2}-\\d{2}")) {
            showBanner("Ngày sinh cần nhập đúng định dạng YYYY-MM-DD (VD: 1996-08-15).", true);
            etDob.requestFocus();
            return;
        }
        if (!cccd.matches("\\d{12}")) {
            showBanner("Số thẻ CCCD bắt buộc gồm đúng 12 chữ số (giữ nguyên số 0 đầu).", true);
            etCccdNumber.requestFocus();
            return;
        }
        if (!cccdDate.matches("20\\d{2}-\\d{2}-\\d{2}")) {
            showBanner("Ngày cấp CCCD cần nhập đúng định dạng YYYY-MM-DD (VD: 2022-05-20).", true);
            etCccdIssueDate.requestFocus();
            return;
        }
        if (permAddr.length() < 8) {
            showBanner("Vui lòng nhập đầy đủ Địa chỉ thường trú trên thẻ CCCD.", true);
            etPermanentAddr.requestFocus();
            return;
        }
        if (!gmail.endsWith("@gmail.com") && !gmail.endsWith("@annguyenmed.vn")) {
            showBanner("Vui lòng sử dụng Gmail cá nhân (@gmail.com) để nhận mã xác thực OTP.", true);
            etPersonalGmail.requestFocus();
            return;
        }
        if (pwd.length() < 8) {
            showBanner("Mật khẩu đăng nhập cần tối thiểu 08 ký tự gồm cả chữ và số.", true);
            etPassword.requestFocus();
            return;
        }
        if (!pwd.equals(pwd2)) {
            showBanner("Mật khẩu nhập lại không khớp.", true);
            etPasswordConfirm.requestFocus();
            return;
        }
        if (bankAcc.length() < 6) {
            showBanner("Vui lòng nhập Số tài khoản ngân hàng nhận lương hợp lệ.", true);
            etBankAccNo.requestFocus();
            return;
        }

        saveLocalDraft();

        int bankIdx = Math.max(0, spBank.getSelectedItemPosition());
        final JSONObject form = new JSONObject();
        try {
            form.put("inviteCode", etInviteCode.getText().toString().trim().toUpperCase(Locale.US));
            form.put("legalEntity", ENTITY_CODES[Math.max(0, spEntity.getSelectedItemPosition())]);
            form.put("department", DEPARTMENTS_VI[Math.max(0, spDepartment.getSelectedItemPosition())]);
            form.put("assignedRole", ROLE_CODES[Math.max(0, spRole.getSelectedItemPosition())]);
            form.put("startDate", etStartDate.getText().toString().trim());
            form.put("fullName", fullName);
            form.put("dateOfBirth", dob);
            form.put("gender", GENDERS_VI[Math.max(0, spGender.getSelectedItemPosition())]);
            form.put("cccdNumber", cccd);
            form.put("cccdIssueDate", cccdDate);
            form.put("cccdIssuePlace", etCccdIssuePlace.getText().toString().trim());
            form.put("permanentAddress", permAddr);
            form.put("currentAddress", currAddr);
            form.put("personalTaxOrBhxh", etTaxOrBhxh.getText().toString().trim());
            form.put("personalGmail", gmail);
            form.put("mobilePhone", phone);
            form.put("emergencyContact", etEmergencyContact.getText().toString().trim());
            form.put("password", pwd);
            form.put("bankBin", NAPAS_BANKS[bankIdx][0]);
            form.put("bankShortName", NAPAS_BANKS[bankIdx][1]);
            form.put("bankBranch", etBankBranch.getText().toString().trim());
            form.put("bankAccountNo", bankAcc);
            form.put("bankAccountHolder", holder);
        } catch (JSONException ignored) {
        }

        requestInFlight = true;
        btnRequestOtp.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        showBanner("⏳ Đang kiểm tra hồ sơ & gửi mã OTP 6 số về hộp thư " + gmail + "...", false);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_HR_ONBOARDING_V86);
                    req.put("action", "staff_hr_request_otp");
                    req.put("formPayload", form);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            StaffOnboardingActivity.this, req, 30_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnRequestOtp.setEnabled(true);
                            progressBar.setVisibility(View.GONE);
                            handleOtpRequestedResponse(resp);
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnRequestOtp.setEnabled(true);
                            progressBar.setVisibility(View.GONE);
                            showBanner("Lỗi gửi OTP: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void handleOtpRequestedResponse(JSONObject resp) {
        if (resp == null || !resp.optBoolean("ok", false)) {
            String err = resp != null
                    ? resp.optString("error", resp.optString("message", "Chưa gửi được mã OTP."))
                    : "Máy chủ không phản hồi.";
            showBanner(err, true);
            return;
        }
        otpTargetEmail = resp.optString("email", etPersonalGmail.getText().toString().trim().toLowerCase(Locale.US));
        int ttlSec = resp.optInt("ttlSeconds", 600);
        int cdSec = resp.optInt("resendCooldownSeconds", 60);
        otpExpiresAtMs = System.currentTimeMillis() + (ttlSec * 1000L);
        resendAvailableAtMs = System.currentTimeMillis() + (cdSec * 1000L);

        otpCard.setVisibility(View.VISIBLE);
        etOtp6.requestFocus();
        showBanner("✓ " + resp.optString("message", "Đã gửi mã OTP 6 số tới Gmail của bạn!"), false);

        uiHandler.removeCallbacks(otpCountdownRunnable);
        uiHandler.post(otpCountdownRunnable);
    }

    private void updateOtpTimersUi() {
        long now = System.currentTimeMillis();
        long remExpSec = Math.max(0L, (otpExpiresAtMs - now) / 1000L);
        long mm = remExpSec / 60L;
        long ss = remExpSec % 60L;
        String clock = String.format(Locale.US, "%02d:%02d", mm, ss);
        tvOtpHint.setText("Mã OTP đã gửi tới: " + otpTargetEmail + " · Hiệu lực còn: " + clock
                + "\n(Bạn có thể mở ứng dụng Gmail lấy 6 chữ số rồi quay lại đây — dữ liệu đã nhập được giữ nguyên)");

        long remCdSec = Math.max(0L, (resendAvailableAtMs - now + 999L) / 1000L);
        if (remCdSec > 0L) {
            btnResendOtp.setEnabled(false);
            btnResendOtp.setText("🔄 Gửi lại mã OTP (" + remCdSec + "s)");
        } else {
            btnResendOtp.setEnabled(!requestInFlight);
            btnResendOtp.setText("🔄 Gửi lại mã OTP mới");
        }
    }

    private void submitVerifyOtpCode() {
        if (requestInFlight) {
            return;
        }
        final String otp = etOtp6.getText().toString().trim().replaceAll("[^0-9]", "");
        final String email = otpTargetEmail.isEmpty()
                ? etPersonalGmail.getText().toString().trim().toLowerCase(Locale.US)
                : otpTargetEmail;

        if (otp.length() != 6) {
            showBanner("Vui lòng nhập đủ 06 chữ số Mã xác thực OTP từ hộp thư Gmail.", true);
            etOtp6.requestFocus();
            return;
        }

        requestInFlight = true;
        btnVerifyOtp.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        showBanner("⏳ Đang xác thực OTP, khởi tạo Mã nhân viên & lưu Tờ khai Hồ sơ lên Google Drive...", false);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_HR_ONBOARDING_V86);
                    req.put("action", "staff_hr_verify_otp");
                    req.put("email", email);
                    req.put("otpCode", otp);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            StaffOnboardingActivity.this, req, 35_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnVerifyOtp.setEnabled(true);
                            progressBar.setVisibility(View.GONE);
                            handleOtpVerifiedResponse(resp, email);
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            requestInFlight = false;
                            btnVerifyOtp.setEnabled(true);
                            progressBar.setVisibility(View.GONE);
                            showBanner("Lỗi xác thực OTP: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void handleOtpVerifiedResponse(JSONObject resp, final String registeredEmail) {
        if (resp == null || !resp.optBoolean("ok", false)) {
            String err = resp != null
                    ? resp.optString("error", resp.optString("message", "Mã OTP không chính xác."))
                    : "Máy chủ không phản hồi.";
            showBanner(err, true);
            return;
        }

        uiHandler.removeCallbacks(otpCountdownRunnable);
        clearLocalDraft();

        String staffId = resp.optString("staffId", "");
        String status = resp.optString("accountStatus", "PENDING_APPROVAL");
        String roleLbl = resp.optString("assignedRoleLabel", resp.optString("assignedRole", ""));
        String msg = resp.optString("message", "Đã tạo Hồ sơ Nhân viên thành công!");
        boolean isActiveNow = "ACTIVE".equalsIgnoreCase(status);

        new AlertDialog.Builder(this)
                .setTitle(isActiveNow ? "✅ Tài Khoản Đã Kích Hoạt ACTIVE" : "✅ Đã Tạo Hồ Sơ Nhân Viên (" + staffId + ")")
                .setMessage(msg
                        + "\n\n• Mã nhân viên: " + staffId
                        + "\n• Tài khoản Gmail: " + registeredEmail
                        + "\n• Vai trò: " + roleLbl
                        + "\n• Trạng thái: " + (isActiveNow ? "🟢 ACTIVE (Đăng nhập ngay)" : "🟡 CHỜ QUẢN TRỊ VIÊN DUYỆT"))
                .setCancelable(false)
                .setPositiveButton("Về Màn Hình Đăng Nhập", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Intent resultData = new Intent();
                        resultData.putExtra(EXTRA_REGISTERED_EMAIL, registeredEmail);
                        setResult(RESULT_OK, resultData);
                        finish();
                    }
                })
                .show();
    }

    private void saveLocalDraft() {
        SharedPreferences sp = getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE);
        sp.edit()
                .putString("invite", etInviteCode.getText().toString().trim())
                .putInt("entityIdx", spEntity.getSelectedItemPosition())
                .putInt("deptIdx", spDepartment.getSelectedItemPosition())
                .putInt("roleIdx", spRole.getSelectedItemPosition())
                .putString("fullName", etFullName.getText().toString().trim())
                .putString("dob", etDob.getText().toString().trim())
                .putInt("genderIdx", spGender.getSelectedItemPosition())
                .putString("cccd", etCccdNumber.getText().toString().trim())
                .putString("cccdDate", etCccdIssueDate.getText().toString().trim())
                .putString("cccdPlace", etCccdIssuePlace.getText().toString().trim())
                .putString("permAddr", etPermanentAddr.getText().toString().trim())
                .putString("currAddr", etCurrentAddr.getText().toString().trim())
                .putString("taxBhxh", etTaxOrBhxh.getText().toString().trim())
                .putString("gmail", etPersonalGmail.getText().toString().trim())
                .putString("phone", etMobilePhone.getText().toString().trim())
                .putString("emergency", etEmergencyContact.getText().toString().trim())
                .putInt("bankIdx", spBank.getSelectedItemPosition())
                .putString("bankBranch", etBankBranch.getText().toString().trim())
                .putString("bankAcc", etBankAccNo.getText().toString().trim())
                .putString("bankHolder", etBankHolder.getText().toString().trim())
                .apply();
    }

    private void restoreLocalDraft() {
        SharedPreferences sp = getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE);
        setIfNonEmpty(etInviteCode, sp.getString("invite", ""));
        spEntity.setSelection(Math.max(0, Math.min(ENTITY_CODES.length - 1, sp.getInt("entityIdx", 0))));
        spDepartment.setSelection(Math.max(0, Math.min(DEPARTMENTS_VI.length - 1, sp.getInt("deptIdx", 0))));
        spRole.setSelection(Math.max(0, Math.min(ROLE_CODES.length - 1, sp.getInt("roleIdx", 0))));
        setIfNonEmpty(etFullName, sp.getString("fullName", ""));
        setIfNonEmpty(etDob, sp.getString("dob", ""));
        spGender.setSelection(Math.max(0, Math.min(GENDERS_VI.length - 1, sp.getInt("genderIdx", 0))));
        setIfNonEmpty(etCccdNumber, sp.getString("cccd", ""));
        setIfNonEmpty(etCccdIssueDate, sp.getString("cccdDate", ""));
        setIfNonEmpty(etCccdIssuePlace, sp.getString("cccdPlace", ""));
        setIfNonEmpty(etPermanentAddr, sp.getString("permAddr", ""));
        setIfNonEmpty(etCurrentAddr, sp.getString("currAddr", ""));
        setIfNonEmpty(etTaxOrBhxh, sp.getString("taxBhxh", ""));
        setIfNonEmpty(etPersonalGmail, sp.getString("gmail", ""));
        setIfNonEmpty(etMobilePhone, sp.getString("phone", ""));
        setIfNonEmpty(etEmergencyContact, sp.getString("emergency", ""));
        spBank.setSelection(Math.max(0, Math.min(NAPAS_BANKS.length - 1, sp.getInt("bankIdx", 0))));
        setIfNonEmpty(etBankBranch, sp.getString("bankBranch", ""));
        setIfNonEmpty(etBankAccNo, sp.getString("bankAcc", ""));
        setIfNonEmpty(etBankHolder, sp.getString("bankHolder", ""));
    }

    private void clearLocalDraft() {
        getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE).edit().clear().apply();
    }

    private String readClipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                return clip.getItemAt(0).getText().toString().trim();
            }
        }
        return "";
    }

    private static void setIfNonEmpty(EditText et, String val) {
        if (et != null && val != null && !val.trim().isEmpty()) {
            et.setText(val.trim());
        }
    }

    private LinearLayout createSectionCard(String titleText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#CBD5E1"), 1));
        card.setPadding(dp(15), dp(13), dp(15), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(11);
        card.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(titleText);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(4));
        card.addView(tv);
        return card;
    }

    private TextView createFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(8), 0, dp(4));
        return tv;
    }

    private EditText createInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextColor(COLOR_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        et.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        et.setPadding(dp(11), dp(9), dp(11), dp(9));
        return et;
    }

    private Spinner createSpinner(String[] items) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(adapter);
        sp.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        sp.setPadding(dp(8), dp(6), dp(8), dp(6));
        return sp;
    }

    private Button createButton(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        int stroke = (bg == Color.WHITE) ? Color.parseColor("#CBD5E1") : bg;
        b.setBackground(roundedBox(bg, 10, stroke, 1));
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    private void showBanner(String msg, boolean isErr) {
        tvBanner.setText(msg);
        tvBanner.setTextColor(isErr ? COLOR_RED : COLOR_GREEN);
        tvBanner.setBackground(roundedBox(
                isErr ? Color.parseColor("#FEF2F2") : Color.parseColor("#ECFDF5"),
                10,
                isErr ? Color.parseColor("#FCA5A5") : Color.parseColor("#6EE7B7"),
                1));
        tvBanner.setVisibility(View.VISIBLE);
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
