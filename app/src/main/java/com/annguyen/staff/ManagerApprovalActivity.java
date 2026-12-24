package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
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

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trung Tam Phe Duyet Ban Giam Doc & Quan Tri Nhan Su HR Tu Xa (v1.5.0_Official Build 9).
 * - Giu nguyen cac hang so Intent EXTRA_* tuong thich nguoc voi v1.2.0 - v1.4.0.
 * - Tich hop 3 phan khu dieu hanh:
 *     1) Ky duyet Cap moi License ANM4 / Doi PC bao hanh 0d bang Ma PIN Ky so ANM4 (0 luu tru PIN) & Revoke Key.
 *     2) Quan tri Ho so Nhan su HR 24 cot (Duyet 1 cham PENDING_APPROVAL, VietQR Luong Napas & Tao Link Moi).
 *     3) Phe duyet To trinh Noi bo (Internal_Proposals) & Thu hoi Phien Thiet bi Di dong tu xa.
 */
public class ManagerApprovalActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final String EXTRA_TARGET_TAB = "extra_target_tab";
    public static final String EXTRA_FOCUS_RECORD_ID = "extra_focus_record_id";
    public static final String EXTRA_HIGHLIGHT_ID = "extra_highlight_id";

    public static final int TAB_LICENSE_PIN = 0;
    public static final int TAB_HR_PROFILES = 1;
    public static final int TAB_ESCALATION_DEVICES = 2;
    public static final int TAB_REVOKED_KEYS = 0;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_AMBER      = Color.parseColor("#B45309");

    private static final String[] TIER_CODES = new String[]{"PRO1", "PRO2", "BASIC"};
    private static final String[] EXPIRY_MODES = new String[]{"PERPETUAL", "1Y", "2Y", "3Y", "30D"};
    private static final String[] HR_ROLES = new String[]{"CSKH", "TECHNICIAN", "ACCOUNTANT", "VIEWER", "ADMIN"};
    private static final String[] HR_ENTITIES = new String[]{"AN_NGUYEN", "NAM_THANH", "BOTH"};

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private int currentTab = TAB_LICENSE_PIN;
    private String focusRecordId = "";
    private boolean showApprovedForRevoke = false;
    private boolean busyInFlight = false;

    private JSONObject portalDashJson = null;
    private JSONObject hrDashJson = null;
    private JSONObject wave2DashJson = null;
    private JSONObject mobileDevicesJson = null;

    private Button btnTabLic;
    private Button btnTabHr;
    private Button btnTabOps;
    private ProgressBar progressBar;
    private TextView tvBanner;
    private LinearLayout contentHost;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        if (intent != null) {
            currentTab = intent.getIntExtra(
                    EXTRA_INITIAL_TAB,
                    intent.getIntExtra(EXTRA_TARGET_TAB, TAB_LICENSE_PIN));
            String f1 = intent.getStringExtra(EXTRA_FOCUS_RECORD_ID);
            String f2 = intent.getStringExtra(EXTRA_HIGHLIGHT_ID);
            focusRecordId = (f1 != null && !f1.isEmpty()) ? f1 : (f2 != null ? f2 : "");
        }

        buildScaffoldLayout();
        reloadAllManagerData(true);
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
        super.onDestroy();
    }

    private void buildScaffoldLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(28));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "🛡️ Executive Approval · ANM4 PIN & Staff HR"
                : "🛡️ Phê Duyệt Giám Đốc · Ký Số ANM4 & Nhân Sự HR");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, 0);
        tvSub.setText("0 lưu trữ Mã PIN ANM4 · Duyệt Nhân sự OTP Gmail · VietQR Lương · Khóa máy từ xa");
        hdr.addView(tvSub);
        root.addView(hdr);

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabLic = createTabBtn("🔑 Ký ANM4");
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpT1.rightMargin = dp(5);
        btnTabLic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_LICENSE_PIN;
                refreshTabsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabLic, lpT1);

        btnTabHr = createTabBtn("👥 Nhân Sự HR");
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(40), 1.08f);
        lpT2.rightMargin = dp(5);
        btnTabHr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_HR_PROFILES;
                refreshTabsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabHr, lpT2);

        btnTabOps = createTabBtn("📨 Tờ Trình & Máy");
        btnTabOps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_ESCALATION_DEVICES;
                refreshTabsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabOps, new LinearLayout.LayoutParams(0, dp(40), 1.12f));
        root.addView(tabBar);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpProg.topMargin = dp(8);
        root.addView(progressBar, lpProg);

        tvBanner = new TextView(this);
        tvBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        tvBanner.setPadding(dp(11), dp(8), dp(11), dp(8));
        tvBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpBan = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBan.topMargin = dp(8);
        root.addView(tvBanner, lpBan);

        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpHost = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHost.topMargin = dp(8);
        root.addView(contentHost, lpHost);

        Button btnBack = createActionBtn(
                isEn ? "← Back to Workspace" : "← Quay lại Bàn Làm Việc Chính",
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

        refreshTabsUi();
        renderActiveTab();
    }

    private void refreshTabsUi() {
        int licPend = 0;
        if (portalDashJson != null && portalDashJson.optJSONObject("counts") != null) {
            licPend = portalDashJson.optJSONObject("counts").optInt("pending", 0);
        }
        int hrPend = 0;
        if (hrDashJson != null && hrDashJson.optJSONObject("kpi") != null) {
            hrPend = hrDashJson.optJSONObject("kpi").optInt("pendingApprovalCount", 0);
        }
        btnTabLic.setText("🔑 ANM4 (" + licPend + ")");
        btnTabHr.setText("👥 HR (" + hrPend + ")");

        styleTabBtn(btnTabLic, currentTab == TAB_LICENSE_PIN);
        styleTabBtn(btnTabHr, currentTab == TAB_HR_PROFILES);
        styleTabBtn(btnTabOps, currentTab == TAB_ESCALATION_DEVICES);
    }

    private void renderActiveTab() {
        contentHost.removeAllViews();
        if (currentTab == TAB_LICENSE_PIN) {
            renderLicenseSigningAndRevokeTab();
        } else if (currentTab == TAB_HR_PROFILES) {
            renderHrOnboardingAndPayrollTab();
        } else {
            renderEscalationsAndDeviceLockTab();
        }
    }

    // =========================================================================
    // TAB 1: KY DUYET CAP MOI LICENSE ANM4, DOI PC BAO HANH & REVOKE KEY
    // =========================================================================
    private void renderLicenseSigningAndRevokeTab() {
        LinearLayout modeCard = createCard();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnQueue = createActionBtn(
                "⏳ Hàng Đợi Chờ Ký Duyệt",
                !showApprovedForRevoke ? COLOR_NAVY : Color.parseColor("#EFF6FF"),
                !showApprovedForRevoke ? Color.WHITE : COLOR_NAVY);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(40), 1.1f);
        lp1.rightMargin = dp(6);
        btnQueue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showApprovedForRevoke = false;
                renderActiveTab();
            }
        });
        row.addView(btnQueue, lp1);

        Button btnRevokeView = createActionBtn(
                "🚫 Đã Cấp / Thu Hồi",
                showApprovedForRevoke ? COLOR_RED : Color.parseColor("#FEF2F2"),
                showApprovedForRevoke ? Color.WHITE : COLOR_RED);
        btnRevokeView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showApprovedForRevoke = true;
                renderActiveTab();
            }
        });
        row.addView(btnRevokeView, new LinearLayout.LayoutParams(0, dp(40), 0.9f));
        modeCard.addView(row);
        contentHost.addView(modeCard);

        JSONArray items = portalDashJson != null ? portalDashJson.optJSONArray("items") : null;
        if (items == null || items.length() == 0) {
            contentHost.addView(buildEmptyCard("Chưa có dữ liệu trong sổ Requests_Queue."));
            return;
        }

        int shown = 0;
        for (int i = 0; i < items.length(); i++) {
            final JSONObject it = items.optJSONObject(i);
            if (it == null) {
                continue;
            }
            String st = it.optString("status", "PENDING").toUpperCase(Locale.US);
            boolean isPendingLike = "PENDING".equals(st) || "WAITING_PAYMENT".equals(st);
            if (!showApprovedForRevoke && !isPendingLike) {
                continue;
            }
            if (showApprovedForRevoke && isPendingLike) {
                continue;
            }
            shown++;

            final String reqId = it.optString("reqId", "");
            String reqType = it.optString("reqType", "NEW");
            boolean isReplace = reqType.startsWith("REPLACE_PC") || !it.optString("oldDeviceCode", "").isEmpty();
            boolean isRevoked = st.startsWith("REVOKED");

            LinearLayout card = createCard();
            if (!focusRecordId.isEmpty() && focusRecordId.equalsIgnoreCase(reqId)) {
                card.setBackground(roundedBox(COLOR_CARD, 13, COLOR_AMBER, 2));
            }

            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(isRevoked ? COLOR_RED : (isReplace ? COLOR_AMBER : COLOR_NAVY));
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvHdr.setText((isReplace ? "🔄 [ĐỔI PC 0đ] " : "💻 ")
                    + it.optString("customer", "Khách hàng") + " · Gói " + it.optString("tier", "PRO1"));
            card.addView(tvHdr);

            TextView tvBody = new TextView(this);
            tvBody.setTextColor(COLOR_TEXT_DARK);
            tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvBody.setPadding(0, dp(4), 0, dp(8));
            String devCode = it.optString("deviceCode", "");
            String note = it.optString("note", "");
            tvBody.setText("• Mã hồ sơ: " + reqId + " (" + st + ")"
                    + (devCode.isEmpty() ? "" : ("\n• Mã máy: " + devCode))
                    + (isReplace ? ("\n• Máy cũ thu hồi: " + it.optString("oldDeviceCode", "—")) : "")
                    + (note.isEmpty() ? "" : ("\n• Ghi chú: " + note)));
            card.addView(tvBody);

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);

            if (!showApprovedForRevoke) {
                Button btnSign = createActionBtn(
                        isReplace ? "✍️ Ký PIN Duyệt Đổi PC" : "✍️ Ký PIN Cấp Mã ANM4",
                        COLOR_GREEN, Color.WHITE);
                btnSign.setEnabled(!busyInFlight);
                btnSign.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showZeroStoragePinSigningDialog(it);
                    }
                });
                actRow.addView(btnSign, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            } else if ("APPROVED".equals(st)) {
                final String issuedTok = it.optString("licenseToken", it.optString("issuedToken", ""));
                if (!issuedTok.isEmpty()) {
                    Button btnCopy = createActionBtn("📋 Chép Mã ANM4", Color.parseColor("#EFF6FF"), COLOR_NAVY);
                    LinearLayout.LayoutParams lpC = new LinearLayout.LayoutParams(0, dp(38), 1f);
                    lpC.rightMargin = dp(6);
                    btnCopy.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            copyToClipboard("ANM4_License", issuedTok);
                            Toast.makeText(ManagerApprovalActivity.this, "Đã sao chép mã ANM4!", Toast.LENGTH_SHORT).show();
                        }
                    });
                    actRow.addView(btnCopy, lpC);
                }

                Button btnRevoke = createActionBtn("🚫 Thu Hồi Key", Color.parseColor("#FEF2F2"), COLOR_RED);
                btnRevoke.setEnabled(!busyInFlight);
                btnRevoke.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showRevokeConfirmDialog(it);
                    }
                });
                actRow.addView(btnRevoke, new LinearLayout.LayoutParams(0, dp(38), 1f));
            } else if (isRevoked) {
                Button btnRestore = createActionBtn("♻️ Khôi Phục Key Này", Color.parseColor("#F0FDFA"), COLOR_TEAL);
                btnRestore.setEnabled(!busyInFlight);
                btnRestore.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        triggerRestoreRevokedKey(reqId);
                    }
                });
                actRow.addView(btnRestore, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            }

            card.addView(actRow);
            contentHost.addView(card);
            if (shown >= 50) {
                break;
            }
        }

        if (shown == 0) {
            contentHost.addView(buildEmptyCard(showApprovedForRevoke
                    ? "Chưa có bản quyền nào trong danh sách đã cấp / thu hồi."
                    : "✅ Hàng đợi Requests_Queue sạch — không có yêu cầu cấp phép tồn đọng!"));
        }
    }

    private void showZeroStoragePinSigningDialog(final JSONObject item) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final Spinner spTier = createSpinner(TIER_CODES);
        String curTier = item.optString("tier", "PRO1").toUpperCase(Locale.US);
        for (int i = 0; i < TIER_CODES.length; i++) {
            if (TIER_CODES[i].equals(curTier)) {
                spTier.setSelection(i);
                break;
            }
        }
        final Spinner spExp = createSpinner(new String[]{
                "Vĩnh viễn (PERPETUAL)",
                "01 Năm (1Y)",
                "02 Năm (2Y)",
                "03 Năm (3Y)",
                "30 Ngày (30D)"
        });

        final EditText etCust = createInput("Tên Đơn vị / Phòng khám / Bệnh viện");
        etCust.setText(item.optString("customer", ""));
        final EditText etNote = createInput("Ghi chú (VD: [GIA_HD:7500000] hoặc Đổi PC 0đ)");
        etNote.setText(item.optString("note", ""));

        final boolean defaultReplace = item.optString("reqType", "").startsWith("REPLACE_PC")
                || !item.optString("oldDeviceCode", "").isEmpty();
        final CheckBox chkReplace = new CheckBox(this);
        chkReplace.setChecked(defaultReplace);
        chkReplace.setText("Đổi PC bảo hành 0 đ (Thu hồi mã máy cũ, không tạo doanh thu mới)");

        final EditText etSigningPin = createInput("Nhập Mã PIN Ký số RSA-2048 ANM4 (0 lưu trữ)");
        etSigningPin.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        box.addView(createLabel("1. Gói bản quyền cấp phép:"));
        box.addView(spTier);
        box.addView(createLabel("2. Thời hạn hiệu lực:"));
        box.addView(spExp);
        box.addView(createLabel("3. Tên Đơn vị trên License:"));
        box.addView(etCust);
        box.addView(createLabel("4. Ghi chú hợp đồng / nội bộ:"));
        box.addView(etNote);
        box.addView(chkReplace);
        box.addView(createLabel("🔐 5. Mã PIN Ký Số ANM4 (Giải mã trong RAM máy chủ):"));
        box.addView(etSigningPin);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("✍️ Ký Số RSA-2048 Cấp License ANM4")
                .setView(sv)
                .setPositiveButton("🚀 KÝ & CẤP MÃ NGAY", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String pin = etSigningPin.getText().toString().trim();
                        etSigningPin.setText("");
                        if (pin.length() < 4) {
                            showBanner("Vui lòng nhập Mã PIN Ký số ANM4 hợp lệ.", true);
                            return;
                        }
                        final JSONObject form = new JSONObject();
                        try {
                            form.put("reqId", item.optString("reqId", ""));
                            form.put("winId", item.optString("winId", ""));
                            form.put("mbId", item.optString("mbId", ""));
                            form.put("tier", TIER_CODES[spTier.getSelectedItemPosition()]);
                            form.put("expiryMode", EXPIRY_MODES[spExp.getSelectedItemPosition()]);
                            form.put("customer", etCust.getText().toString().trim());
                            form.put("clinicName", item.optString("clinicName", etCust.getText().toString().trim()));
                            form.put("companyName", item.optString("companyName", ""));
                            form.put("taxId", item.optString("taxId", ""));
                            form.put("address", item.optString("address", ""));
                            form.put("email", item.optString("email", ""));
                            form.put("note", etNote.getText().toString().trim());
                            form.put("isReplacePc", chkReplace.isChecked());
                            form.put("oldDeviceCode", item.optString("oldDeviceCode", ""));
                            form.put("sendEmail", true);
                        } catch (JSONException ignored) {
                        }
                        executePinLicenseIssuance(pin, form);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void executePinLicenseIssuance(final String pin, final JSONObject form) {
        setBusy(true, "🔐 Đang mở khóa RSA-2048 trong RAM & ký phát hành License ANM4...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.approveAndIssueLicenseWithPin(ManagerApprovalActivity.this, pin, form);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            final String tok = out.dataObj.optString("licenseToken", out.dataObj.optString("token", ""));
                            String dev = out.dataObj.optString("deviceCode", "");
                            showBanner("✅ Đã ký cấp mã ANM4 thành công cho thiết bị " + dev + "!", false);
                            reloadAllManagerData(false);

                            if (!tok.isEmpty()) {
                                new AlertDialog.Builder(ManagerApprovalActivity.this)
                                        .setTitle("✅ Đã Phát Hành License ANM4")
                                        .setMessage("Mã thiết bị: " + dev + "\n\n" + tok)
                                        .setPositiveButton("📋 Chép Mã Gửi Zalo", new DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(DialogInterface dialog, int which) {
                                                copyToClipboard("ANM4_Token", tok);
                                                Toast.makeText(ManagerApprovalActivity.this,
                                                        "Đã chép mã kích hoạt ANM4 vào bộ nhớ tạm!", Toast.LENGTH_LONG).show();
                                            }
                                        })
                                        .setNegativeButton("Đóng", null)
                                        .show();
                            }
                        } else {
                            showBanner("Lỗi ký cấp License: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void showRevokeConfirmDialog(final JSONObject item) {
        final EditText etReason = createInput("Lý do thu hồi (VD: Thanh lý / Đổi máy mới)");
        etReason.setText("Thu hồi theo quyết định Quản lý từ App Android");
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));
        box.addView(etReason, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("🚫 Xác Nhận Thu Hồi Bản Quyền")
                .setMessage("Đưa thiết bị " + item.optString("deviceCode", item.optString("reqId"))
                        + " (" + item.optString("customer") + ") vào sổ khóa từ xa Revoked_Keys?")
                .setView(box)
                .setPositiveButton("🚫 Thu Hồi Ngay", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final JSONObject rev = new JSONObject();
                        try {
                            rev.put("reqId", item.optString("reqId", ""));
                            rev.put("oldDeviceCode", item.optString("deviceCode", ""));
                            rev.put("clinicName", item.optString("customer", ""));
                            rev.put("tier", item.optString("tier", "PRO1"));
                            rev.put("reason", etReason.getText().toString().trim());
                        } catch (JSONException ignored) {
                        }
                        setBusy(true, "🚫 Đang ghi lệnh thu hồi vào bảng Revoked_Keys...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome out =
                                        V86RpcBridgeClient.revokeLicenseKey(ManagerApprovalActivity.this, rev);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (out.ok) {
                                            if (out.dataObj != null) {
                                                portalDashJson = out.dataObj;
                                            }
                                            showBanner("✓ Đã thu hồi Key thành công!", false);
                                            renderActiveTab();
                                        } else {
                                            showBanner("Lỗi thu hồi Key: " + out.errorMessage, true);
                                        }
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void triggerRestoreRevokedKey(final String reqId) {
        setBusy(true, "♻️ Đang khôi phục hiệu lực License...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.restoreRevokedLicenseKey(ManagerApprovalActivity.this, reqId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok) {
                            showBanner("✓ Đã khôi phục bản quyền " + reqId, false);
                            reloadAllManagerData(false);
                        } else {
                            showBanner("Lỗi khôi phục: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // TAB 2: QUAN TRI NHAN SU HR 24 COT, DUYET PENDING_APPROVAL & VIETQR LUONG
    // =========================================================================
    private void renderHrOnboardingAndPayrollTab() {
        LinearLayout topCard = createCard();
        if (hrDashJson != null && hrDashJson.optJSONObject("kpi") != null) {
            JSONObject kpi = hrDashJson.optJSONObject("kpi");
            TextView tvKpi = new TextView(this);
            tvKpi.setTextColor(COLOR_NAVY);
            tvKpi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
            tvKpi.setTypeface(Typeface.DEFAULT_BOLD);
            tvKpi.setPadding(0, 0, 0, dp(8));
            tvKpi.setText("👥 Tổng hồ sơ: " + kpi.optInt("totalProfiles", 0)
                    + " · 🟡 Chờ duyệt: " + kpi.optInt("pendingApprovalCount", 0)
                    + " · 🟢 Active: " + kpi.optInt("activeCount", 0)
                    + " · 🔑 Mã mời mở: " + kpi.optInt("activeInvitesCount", 0));
            topCard.addView(tvKpi);
        }

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnInvite = createActionBtn("➕ Tạo Link & Mã Mời NV", COLOR_NAVY, Color.WHITE);
        btnInvite.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(42), 1.15f);
        lp1.rightMargin = dp(6);
        btnInvite.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreateHrInviteDialog();
            }
        });
        btnRow.addView(btnInvite, lp1);

        Button btnSyncMob = createActionBtn("🔄 Đồng Bộ App", COLOR_TEAL, Color.WHITE);
        btnSyncMob.setEnabled(!busyInFlight);
        btnSyncMob.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerSyncHrToMobileAccounts();
            }
        });
        btnRow.addView(btnSyncMob, new LinearLayout.LayoutParams(0, dp(42), 0.85f));
        topCard.addView(btnRow);
        contentHost.addView(topCard);

        JSONArray profiles = hrDashJson != null ? hrDashJson.optJSONArray("profiles") : null;
        if (profiles == null || profiles.length() == 0) {
            contentHost.addView(buildEmptyCard("Chưa có hồ sơ nhân viên trong bảng Staff_HR_Profiles."));
            return;
        }

        for (int i = 0; i < profiles.length(); i++) {
            final JSONObject p = profiles.optJSONObject(i);
            if (p == null) {
                continue;
            }
            final String st = p.optString("accountStatus", "PENDING_APPROVAL");
            boolean isPending = "PENDING_APPROVAL".equalsIgnoreCase(st);
            boolean isActive = "ACTIVE".equalsIgnoreCase(st);

            LinearLayout card = createCard();
            if (isPending) {
                card.setBackground(roundedBox(Color.parseColor("#FFFBEB"), 13, COLOR_AMBER, 2));
            }

            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(isPending ? COLOR_AMBER : (isActive ? COLOR_GREEN : COLOR_RED));
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            String badge = isPending ? "🟡 [CHỜ DUYỆT] " : (isActive ? "🟢 " : "⛔ ");
            tvHdr.setText(badge + p.optString("fullName", "") + " (" + p.optString("staffId", "") + ")");
            card.addView(tvHdr);

            TextView tvInfo = new TextView(this);
            tvInfo.setTextColor(COLOR_TEXT_DARK);
            tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvInfo.setPadding(0, dp(4), 0, dp(8));
            tvInfo.setText("• Gmail (Đã OTP): " + p.optString("personalGmail", "")
                    + " · SĐT: " + p.optString("mobilePhone", "")
                    + "\n• Đơn vị: " + p.optString("legalEntity", "") + " · Quyền: " + p.optString("assignedRoleLabel", p.optString("assignedRole"))
                    + "\n• CCCD: " + p.optString("cccdNumber", "")
                    + "\n• TK Lương: " + p.optString("bankShortName", "") + " — " + p.optString("bankAccountNo", "")
                    + " (" + p.optString("bankAccountHolder", "") + ")");
            card.addView(tvInfo);

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);

            Button btnManage = createActionBtn(
                    isPending ? "✅ Phê Duyệt & Phân Quyền" : "⚙️ Đổi Quyền / Khóa",
                    isPending ? COLOR_GREEN : Color.parseColor("#EFF6FF"),
                    isPending ? Color.WHITE : COLOR_NAVY);
            LinearLayout.LayoutParams lpA1 = new LinearLayout.LayoutParams(0, dp(38), 1.15f);
            lpA1.rightMargin = dp(6);
            btnManage.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showHrApproveOrUpdateDialog(p);
                }
            });
            actRow.addView(btnManage, lpA1);

            Button btnPayrollQr = createActionBtn("💸 Chi Lương VietQR", Color.parseColor("#F0FDFA"), COLOR_TEAL);
            btnPayrollQr.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPayrollVietQrDialog(p);
                }
            });
            actRow.addView(btnPayrollQr, new LinearLayout.LayoutParams(0, dp(38), 1f));

            card.addView(actRow);
            contentHost.addView(card);
        }
    }

    private void showHrApproveOrUpdateDialog(final JSONObject p) {
        final SecureSessionStore.StaffSession me = SecureSessionStore.loadSession(this);
        final boolean iAmRoot = me != null && me.isRootAdmin();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        String[] statusOpts = new String[]{
                "🟢 ACTIVE (Kích hoạt làm việc)",
                "⛔ DISABLED (Tạm khóa & hủy phiên)"
        };
        final Spinner spStatus = createSpinner(statusOpts);
        spStatus.setSelection("DISABLED".equalsIgnoreCase(p.optString("accountStatus")) ? 1 : 0);

        final String[] allowedRoles = iAmRoot
                ? HR_ROLES
                : new String[]{"CSKH", "TECHNICIAN", "ACCOUNTANT", "VIEWER"};
        final Spinner spRole = createSpinner(allowedRoles);
        String curRole = p.optString("assignedRole", "CSKH");
        for (int i = 0; i < allowedRoles.length; i++) {
            if (allowedRoles[i].equalsIgnoreCase(curRole)) {
                spRole.setSelection(i);
                break;
            }
        }

        final Spinner spEnt = createSpinner(HR_ENTITIES);
        String curEnt = p.optString("legalEntity", "AN_NGUYEN");
        for (int i = 0; i < HR_ENTITIES.length; i++) {
            if (HR_ENTITIES[i].equalsIgnoreCase(curEnt)) {
                spEnt.setSelection(i);
                break;
            }
        }

        box.addView(createLabel("1. Trạng thái tài khoản:"));
        box.addView(spStatus);
        box.addView(createLabel("2. Phân quyền RBAC:"));
        box.addView(spRole);
        box.addView(createLabel("3. Phạm vi Pháp nhân:"));
        box.addView(spEnt);

        new AlertDialog.Builder(this)
                .setTitle("👥 Phân Quyền: " + p.optString("fullName"))
                .setView(box)
                .setPositiveButton("💾 Xác Nhận Lưu", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final JSONObject dec = new JSONObject();
                        try {
                            dec.put("staffId", p.optString("staffId", ""));
                            dec.put("personalGmail", p.optString("personalGmail", ""));
                            dec.put("nextStatus", spStatus.getSelectedItemPosition() == 1 ? "DISABLED" : "ACTIVE");
                            dec.put("assignedRole", allowedRoles[spRole.getSelectedItemPosition()]);
                            dec.put("legalEntity", HR_ENTITIES[spEnt.getSelectedItemPosition()]);
                            dec.put("sendNotifyEmail", true);
                        } catch (JSONException ignored) {
                        }

                        setBusy(true, "⏳ Đang cập nhật phân quyền Nhân sự & đồng bộ Staff_Accounts...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome out =
                                        V86RpcBridgeClient.approveOrUpdateStaffHrAccount(ManagerApprovalActivity.this, dec);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (out.ok && out.dataObj != null) {
                                            hrDashJson = out.dataObj;
                                            showBanner("✅ Đã cập nhật hồ sơ & phân quyền nhân sự thành công!", false);
                                            refreshTabsUi();
                                            renderActiveTab();
                                        } else {
                                            showBanner("Lỗi cập nhật nhân sự: " + out.errorMessage, true);
                                        }
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showPayrollVietQrDialog(final JSONObject p) {
        final String bin = p.optString("bankBin", "970416");
        final String accNo = p.optString("bankAccountNo", "");
        final String holder = p.optString("bankAccountHolder", "");
        if (accNo.isEmpty()) {
            showBanner("Nhân viên này chưa khai báo Số tài khoản nhận lương.", true);
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etAmt = createInput("Số tiền Lương / Phụ cấp / Công tác phí (VNĐ)");
        etAmt.setInputType(InputType.TYPE_CLASS_NUMBER);
        final EditText etMemo = createInput("Nội dung chuyển khoản");
        etMemo.setText("THANH TOAN LUONG VA PHU CAP " + p.optString("staffId", ""));

        box.addView(createLabel("Thụ hưởng: " + p.optString("bankShortName") + " — " + accNo + " (" + holder + ")"));
        box.addView(createLabel("1. Số tiền chuyển (VNĐ):"));
        box.addView(etAmt);
        box.addView(createLabel("2. Nội dung chuyển khoản:"));
        box.addView(etMemo);

        new AlertDialog.Builder(this)
                .setTitle("💸 Mở Mã VietQR Chi Lương / Phụ Cấp")
                .setView(box)
                .setPositiveButton("📷 Tạo & Mở Ảnh VietQR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        long amt = 0L;
                        try {
                            amt = Long.parseLong(etAmt.getText().toString().replaceAll("[^0-9]", ""));
                        } catch (NumberFormatException ignored) {
                        }
                        String memo = etMemo.getText().toString().trim();
                        String url = "https://img.vietqr.io/image/" + bin + "-" + Uri.encode(accNo)
                                + "-compact2.png?addInfo=" + Uri.encode(memo)
                                + "&accountName=" + Uri.encode(holder)
                                + (amt > 0L ? ("&amount=" + amt) : "");
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                        } catch (RuntimeException ex) {
                            showBanner("Không mở được ảnh VietQR: " + ex.getMessage(), true);
                        }
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void showCreateHrInviteDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etCccdQr = createInput("Dán chuỗi QR CCCD gắn chip để tự điền (Tùy chọn)");
        final EditText etName = createInput("Họ và tên nhân viên mới");
        final EditText etGmail = createInput("Gmail nhận thư mời (@gmail.com)");
        final EditText etPhone = createInput("Số điện thoại 10 số");
        final Spinner spEnt = createSpinner(HR_ENTITIES);
        final Spinner spRole = createSpinner(new String[]{"CSKH", "TECHNICIAN", "ACCOUNTANT", "VIEWER"});

        Button btnParseCccd = createActionBtn("✨ Tách Chuỗi QR CCCD", Color.parseColor("#F0FDFA"), COLOR_TEAL);
        btnParseCccd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = etCccdQr.getText().toString().trim();
                if (raw.contains("|")) {
                    String[] pts = raw.split("\\|", -1);
                    if (pts.length >= 6 && !pts[2].trim().isEmpty()) {
                        etName.setText(pts[2].trim());
                    }
                }
            }
        });

        box.addView(createLabel("Điền nhanh từ chuỗi QR CCCD (ngăn cách dấu '|'):"));
        box.addView(etCccdQr);
        box.addView(btnParseCccd);
        box.addView(createLabel("1. Họ và tên nhân sự:"));
        box.addView(etName);
        box.addView(createLabel("2. Gmail cá nhân:"));
        box.addView(etGmail);
        box.addView(createLabel("3. Số điện thoại:"));
        box.addView(etPhone);
        box.addView(createLabel("4. Pháp nhân & Quyền kích hoạt sẵn:"));
        box.addView(spEnt);
        box.addView(spRole);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("➕ Tạo Mã Mời Điền Sẵn (ACTIVE Ngay)")
                .setView(sv)
                .setPositiveButton("🔑 Tạo Mã & Link Mời", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final JSONObject form = new JSONObject();
                        try {
                            String rawQr = etCccdQr.getText().toString().trim();
                            if (rawQr.contains("|")) {
                                String[] pts = rawQr.split("\\|", -1);
                                if (pts.length >= 6) {
                                    form.put("cccdNumber", pts[0].trim());
                                    form.put("gender", pts[4].trim());
                                    form.put("permanentAddress", pts[5].trim());
                                }
                            }
                            form.put("fullName", etName.getText().toString().trim());
                            form.put("personalGmail", etGmail.getText().toString().trim());
                            form.put("mobilePhone", etPhone.getText().toString().trim());
                            form.put("legalEntity", HR_ENTITIES[spEnt.getSelectedItemPosition()]);
                            String[] rList = new String[]{"CSKH", "TECHNICIAN", "ACCOUNTANT", "VIEWER"};
                            form.put("assignedRole", rList[spRole.getSelectedItemPosition()]);
                            form.put("sendInviteEmail", true);
                        } catch (JSONException ignored) {
                        }

                        setBusy(true, "⏳ Đang khởi tạo Mã mời & gửi Email hướng dẫn...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome out =
                                        V86RpcBridgeClient.createStaffOnboardingInvite(ManagerApprovalActivity.this, form);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (out.ok && out.dataObj != null) {
                                            String code = out.dataObj.optString("inviteCode", "");
                                            String url = out.dataObj.optString("inviteUrl", "");
                                            final String zaloMsg = "Thư mời hoàn tất Hồ sơ Nhân viên & Kích hoạt Tài khoản An Nguyên / Nam Thanh:\n"
                                                    + "• Mã mời (ACTIVE ngay): " + code + "\n"
                                                    + "• Link đăng ký điền sẵn: " + url;
                                            copyToClipboard("HR_Invite", zaloMsg);
                                            showBanner("✅ Đã tạo Mã mời [" + code + "] & sao chép sẵn tin nhắn gửi Zalo!", false);
                                            reloadAllManagerData(false);
                                        } else {
                                            showBanner("Lỗi tạo Mã mời: " + out.errorMessage, true);
                                        }
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void triggerSyncHrToMobileAccounts() {
        setBusy(true, "🔄 Đang đồng bộ hồ sơ HR sang bảng tài khoản App Di động...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.syncStaffHrToMobileAccounts(ManagerApprovalActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok) {
                            showBanner("✓ Đã đồng bộ 100% tài khoản Nhân sự sang Staff_Accounts!", false);
                        } else {
                            showBanner("Lỗi đồng bộ: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // TAB 3: TO TRINH NOI BO (ESCALATIONS) & KHOA THIET BI DI DONG TU XA
    // =========================================================================
    private void renderEscalationsAndDeviceLockTab() {
        LinearLayout escHdrCard = createCard();
        TextView tvEscTitle = new TextView(this);
        tvEscTitle.setTextColor(COLOR_NAVY);
        tvEscTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tvEscTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvEscTitle.setText("📨 1. Tờ Trình Nội Bộ Xin Ý Kiến Phê Duyệt");
        escHdrCard.addView(tvEscTitle);
        contentHost.addView(escHdrCard);

        JSONArray escs = wave2DashJson != null ? wave2DashJson.optJSONArray("escalations") : null;
        int escShown = 0;
        if (escs != null) {
            for (int i = 0; i < escs.length(); i++) {
                final JSONObject e = escs.optJSONObject(i);
                if (e == null || !"PENDING_MANAGER".equalsIgnoreCase(e.optString("status"))) {
                    continue;
                }
                escShown++;
                LinearLayout card = createCard();
                card.setBackground(roundedBox(Color.parseColor("#FFFBEB"), 12, COLOR_AMBER, 2));

                TextView tvH = new TextView(this);
                tvH.setTextColor(COLOR_AMBER);
                tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.1f);
                tvH.setTypeface(Typeface.DEFAULT_BOLD);
                tvH.setText(("URGENT".equalsIgnoreCase(e.optString("priority")) ? "🔥 [KHẨN] " : "📨 ")
                        + e.optString("escalationId") + " · " + e.optString("customerName", e.optString("companyScope")));
                card.addView(tvH);

                TextView tvB = new TextView(this);
                tvB.setTextColor(COLOR_TEXT_DARK);
                tvB.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
                tvB.setPadding(0, dp(4), 0, dp(8));
                tvB.setText("• Người trình: " + e.optString("submittedBy") + " (" + e.optString("createdAt") + ")"
                        + "\n• Nội dung: " + e.optString("staffNote"));
                card.addView(tvB);

                Button btnResolve = createActionBtn("✅ Phê Duyệt / Chỉ Đạo", COLOR_GREEN, Color.WHITE);
                btnResolve.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showResolveEscalationDialog(e);
                    }
                });
                card.addView(btnResolve, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
                contentHost.addView(card);
            }
        }
        if (escShown == 0) {
            contentHost.addView(buildEmptyCard("✅ Không có tờ trình nội bộ nào đang chờ phê duyệt."));
        }

        LinearLayout devHdrCard = createCard();
        TextView tvDevTitle = new TextView(this);
        tvDevTitle.setTextColor(COLOR_NAVY);
        tvDevTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tvDevTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvDevTitle.setText("📱 2. Phiên Điện Thoại Đang Đăng Nhập (Khóa Từ Xa 1 Chạm)");
        devHdrCard.addView(tvDevTitle);
        contentHost.addView(devHdrCard);

        JSONArray sessions = mobileDevicesJson != null ? mobileDevicesJson.optJSONArray("sessions") : null;
        int devShown = 0;
        if (sessions != null) {
            for (int i = 0; i < sessions.length(); i++) {
                final JSONObject s = sessions.optJSONObject(i);
                if (s == null || !"ACTIVE".equalsIgnoreCase(s.optString("status"))) {
                    continue;
                }
                devShown++;
                LinearLayout card = createCard();
                TextView tvD = new TextView(this);
                tvD.setTextColor(COLOR_NAVY);
                tvD.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
                tvD.setTypeface(Typeface.DEFAULT_BOLD);
                tvD.setText("📱 " + s.optString("account") + " · " + s.optString("deviceModel"));
                card.addView(tvD);

                TextView tvSub = new TextView(this);
                tvSub.setTextColor(COLOR_TEXT_MUTED);
                tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                tvSub.setPadding(0, dp(3), 0, dp(7));
                tvSub.setText("App v" + s.optString("appSemVer") + " (Build " + s.optInt("versionCode")
                        + ") · Hoạt động: " + s.optString("lastSeenAt"));
                card.addView(tvSub);

                Button btnLockDev = createActionBtn("🚫 Thu Hồi Phiên Thiết Bị Này", Color.parseColor("#FEF2F2"), COLOR_RED);
                btnLockDev.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        triggerRevokeMobileDevice(s.optString("sessionId"), false);
                    }
                });
                card.addView(btnLockDev, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
                contentHost.addView(card);
                if (devShown >= 30) {
                    break;
                }
            }
        }
        if (devShown == 0) {
            contentHost.addView(buildEmptyCard("Chưa ghi nhận phiên điện thoại ACTIVE nào trong Staff_Devices_Sessions."));
        }
    }

    private void showResolveEscalationDialog(final JSONObject esc) {
        final EditText etNote = createInput("Ý kiến chỉ đạo của Ban Giám đốc...");
        etNote.setText("Đồng ý phê duyệt theo đề xuất.");
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));
        box.addView(etNote, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("📨 Giải Quyết Tờ Trình " + esc.optString("escalationId"))
                .setView(box)
                .setPositiveButton("✅ Duyệt", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        submitEscalationDecision(esc.optString("escalationId"), "APPROVED_DIRECTED", etNote.getText().toString().trim());
                    }
                })
                .setNeutralButton("⛔ Từ chối", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        submitEscalationDecision(esc.optString("escalationId"), "REJECTED", etNote.getText().toString().trim());
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void submitEscalationDecision(final String escId, final String status, final String note) {
        setBusy(true, "⏳ Đang lưu ý kiến chỉ đạo tờ trình...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject req = new JSONObject();
                try {
                    req.put("escalationId", escId);
                    req.put("nextStatus", status);
                    req.put("decisionNote", note);
                    req.put("autoMarkContractSigned", true);
                } catch (JSONException ignored) {
                }
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.resolveManagerEscalation(ManagerApprovalActivity.this, req, StaffConfig.ENTITY_AN_NGUYEN);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok) {
                            showBanner("✓ Đã xử lý tờ trình " + escId, false);
                            reloadAllManagerData(false);
                        } else {
                            showBanner("Lỗi xử lý tờ trình: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void triggerRevokeMobileDevice(final String sessionId, final boolean revokeAll) {
        setBusy(true, "🚫 Đang thu hồi phiên thiết bị từ xa...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.revokeMobileDeviceSession(ManagerApprovalActivity.this, sessionId, revokeAll);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok && out.dataObj != null) {
                            mobileDevicesJson = out.dataObj.optJSONObject("dashboard");
                            showBanner("✓ Đã thu hồi phiên thiết bị! Điện thoại đó sẽ tự xóa khóa AndroidKeyStore khi mở mạng.", false);
                            renderActiveTab();
                        } else {
                            showBanner("Lỗi thu hồi thiết bị: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void reloadAllManagerData(final boolean showSpinner) {
        if (showSpinner) {
            setBusy(true, "⏳ Đang đồng bộ Hàng đợi ANM4, Hồ sơ Nhân sự HR & Phiên thiết bị...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome pOut =
                        V86RpcBridgeClient.fetchAdminPortalSnapshot(ManagerApprovalActivity.this);
                final V86RpcBridgeClient.RpcOutcome hrOut =
                        V86RpcBridgeClient.listStaffHrProfiles(ManagerApprovalActivity.this, new JSONObject());
                final V86RpcBridgeClient.RpcOutcome w2Out =
                        V86RpcBridgeClient.getWave2CoordinationDashboard(ManagerApprovalActivity.this, StaffConfig.ENTITY_AN_NGUYEN);
                final V86RpcBridgeClient.RpcOutcome devOut =
                        V86RpcBridgeClient.getMobileDevicesDashboard(ManagerApprovalActivity.this);

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showSpinner) {
                            setBusy(false, "");
                        }
                        if (handleSessionError(pOut)) {
                            return;
                        }
                        if (pOut.ok && pOut.dataObj != null) {
                            portalDashJson = pOut.dataObj;
                        }
                        if (hrOut.ok && hrOut.dataObj != null) {
                            hrDashJson = hrOut.dataObj;
                        }
                        if (w2Out.ok && w2Out.dataObj != null) {
                            wave2DashJson = w2Out.dataObj;
                        }
                        if (devOut.ok && devOut.dataObj != null) {
                            mobileDevicesJson = devOut.dataObj;
                        }
                        refreshTabsUi();
                        renderActiveTab();
                    }
                });
            }
        });
    }

    private boolean handleSessionError(V86RpcBridgeClient.RpcOutcome out) {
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
            Toast.makeText(this, "⏰ Phiên 01 giờ đã hết hạn. Vui lòng đăng nhập lại.", Toast.LENGTH_LONG).show();
            SecureSessionStore.clearSessionOnly(this);
            startActivity(new Intent(this, AuthActivity.class));
            finish();
            return true;
        }
        return false;
    }

    private View buildEmptyCard(String msg) {
        LinearLayout card = createCard();
        TextView tv = new TextView(this);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(14), dp(10), dp(14));
        tv.setText(msg);
        card.addView(tv);
        return card;
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private void setBusy(boolean busy, String msg) {
        busyInFlight = busy;
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (msg != null && !msg.isEmpty()) {
            showBanner(msg, false);
        }
    }

    private void showBanner(String msg, boolean isError) {
        tvBanner.setText(msg);
        tvBanner.setTextColor(isError ? COLOR_RED : COLOR_GREEN);
        tvBanner.setBackground(roundedBox(
                isError ? Color.parseColor("#FEF2F2") : Color.parseColor("#ECFDF5"),
                10,
                isError ? Color.parseColor("#FCA5A5") : Color.parseColor("#6EE7B7"),
                1));
        tvBanner.setVisibility(View.VISIBLE);
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 13, Color.parseColor("#CBD5E1"), 1));
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    private Button createTabBtn(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f);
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
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        int stroke = (bg == Color.WHITE) ? Color.parseColor("#CBD5E1") : bg;
        b.setBackground(roundedBox(bg, 10, stroke, 1));
        b.setPadding(dp(9), 0, dp(9), 0);
        return b;
    }

    private TextView createLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(8), 0, dp(3));
        return tv;
    }

    private EditText createInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextColor(COLOR_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
        et.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        return et;
    }

    private Spinner createSpinner(String[] items) {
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
