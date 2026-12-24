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
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ban Lam Viec Ke Toan & Kiem Soat Dong Tien 24/7 tren Dien Thoai (v1.5.0_Official Build 9).
 * - Giu nguyen toan bo hang so Intent EXTRA_* tuong thich nguoc voi MainActivity & To-Do Inbox.
 * - Tich hop loi tat 1 cham mo Trung tam So Doanh Thu E-Invoice 2023-2026 (EinvoiceSalesMobileActivity).
 * - Gom 3 phan khu van hanh thuc chien:
 *     1) Bien dong Bao Co ACB 359061018 (An Nguyen) & MB 363155969 (Nam Thanh) + Quet Gmail tuc thi.
 *     2) Cong no Phai thu NamThanh_Receivables + Tao ma VietQR Napas MB 363155969 gui Zalo 1 cham.
 *     3) So Hoa don Nhap KCT 50 cot (Einvoice_Drafts) + Day nhap thang len Web einvoice.com.vn.
 */
public class AccountingDeskActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final String EXTRA_TARGET_TAB = "extra_target_tab";
    public static final String EXTRA_FOCUS_RECORD_ID = "extra_focus_record_id";
    public static final String EXTRA_HIGHLIGHT_ID = "extra_highlight_id";

    public static final int TAB_BANK_TX = 0;
    public static final int TAB_RECEIVABLES_MB = 1;
    public static final int TAB_EINVOICE_DRAFTS = 2;
    public static final int TAB_TAX_LEDGER = 2;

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

    private String activeEntity = StaffConfig.ENTITY_AN_NGUYEN;
    private int currentTab = TAB_BANK_TX;
    private String focusRecordId = "";
    private boolean onlyUnmatchedBank = false;
    private boolean busyInFlight = false;

    private JSONObject acbBankPortalJson = null;
    private JSONObject einvoicePortalJson = null;
    private JSONObject mbPortalJson = null;

    private Button btnEntityAnm;
    private Button btnEntityNti;
    private Button btnTabBank;
    private Button btnTabReceivables;
    private Button btnTabDrafts;
    private ProgressBar progressBar;
    private TextView tvBanner;
    private LinearLayout contentHost;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null) {
            activeEntity = sess.activeEntity;
        }
        Intent intent = getIntent();
        if (intent != null) {
            currentTab = intent.getIntExtra(
                    EXTRA_INITIAL_TAB,
                    intent.getIntExtra(EXTRA_TARGET_TAB, TAB_BANK_TX));
            String f1 = intent.getStringExtra(EXTRA_FOCUS_RECORD_ID);
            String f2 = intent.getStringExtra(EXTRA_HIGHLIGHT_ID);
            focusRecordId = (f1 != null && !f1.isEmpty()) ? f1 : (f2 != null ? f2 : "");
        }

        buildScaffoldLayout();
        reloadAccountingData(true);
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
                ? "🏦 Accounting Desk · ACB/MB & E-Invoice"
                : "🏦 Bàn Kế Toán · Ngân Hàng ACB/MB & Hóa Đơn");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, dp(8));
        tvSub.setText("ACB 359061018 (An Nguyên) · MB 363155969 (Nam Thanh) · Nháp KCT 50 cột");
        hdr.addView(tvSub);

        LinearLayout entRow = new LinearLayout(this);
        entRow.setOrientation(LinearLayout.HORIZONTAL);

        btnEntityAnm = createEntityPill("🏥 AN NGUYÊN (ACB)");
        LinearLayout.LayoutParams lpE1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpE1.rightMargin = dp(6);
        btnEntityAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeEntity = StaffConfig.ENTITY_AN_NGUYEN;
                SecureSessionStore.updateActiveEntity(AccountingDeskActivity.this, activeEntity);
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        entRow.addView(btnEntityAnm, lpE1);

        btnEntityNti = createEntityPill("🌐 NAM THANH (MB)");
        btnEntityNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeEntity = StaffConfig.ENTITY_NAM_THANH;
                SecureSessionStore.updateActiveEntity(AccountingDeskActivity.this, activeEntity);
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        entRow.addView(btnEntityNti, new LinearLayout.LayoutParams(0, dp(36), 1f));
        hdr.addView(entRow);

        Button btnOpenSalesCenter = createActionBtn(
                isEn ? "🧾 Open E-Invoice Sales Ledger 2023–2026 & Direct Sync ➔"
                        : "🧾 Mở Sổ Doanh Thu E-Invoice 2023–2026 & Direct Sync ➔",
                Color.parseColor("#ECFDF5"), COLOR_GREEN);
        LinearLayout.LayoutParams lpSales = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpSales.topMargin = dp(10);
        btnOpenSalesCenter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(AccountingDeskActivity.this, EinvoiceSalesMobileActivity.class);
                i.putExtra(EinvoiceSalesMobileActivity.EXTRA_INITIAL_COMPANY, activeEntity);
                startActivity(i);
            }
        });
        hdr.addView(btnOpenSalesCenter, lpSales);
        root.addView(hdr);

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabBank = createTabBtn(isEn ? "🏦 Bank Tx" : "🏦 Báo Có NH");
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpT1.rightMargin = dp(5);
        btnTabBank.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_BANK_TX;
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabBank, lpT1);

        btnTabReceivables = createTabBtn(isEn ? "💳 MB VietQR" : "💳 Công Nợ MB");
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpT2.rightMargin = dp(5);
        btnTabReceivables.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_RECEIVABLES_MB;
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabReceivables, lpT2);

        btnTabDrafts = createTabBtn(isEn ? "🧾 KCT Drafts" : "🧾 Nháp KCT");
        btnTabDrafts.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_EINVOICE_DRAFTS;
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabDrafts, new LinearLayout.LayoutParams(0, dp(40), 1f));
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

        refreshButtonsUi();
        renderActiveTab();
    }

    private void refreshButtonsUi() {
        boolean isAnm = StaffConfig.ENTITY_AN_NGUYEN.equals(activeEntity);
        styleEntityPill(btnEntityAnm, isAnm);
        styleEntityPill(btnEntityNti, !isAnm);

        styleTabBtn(btnTabBank, currentTab == TAB_BANK_TX);
        styleTabBtn(btnTabReceivables, currentTab == TAB_RECEIVABLES_MB);
        styleTabBtn(btnTabDrafts, currentTab == TAB_EINVOICE_DRAFTS);
    }

    private void renderActiveTab() {
        contentHost.removeAllViews();
        if (currentTab == TAB_BANK_TX) {
            renderBankTransactionsTab();
        } else if (currentTab == TAB_RECEIVABLES_MB) {
            renderMbReceivablesTab();
        } else {
            renderEinvoiceDraftsKctTab();
        }
    }

    private void renderBankTransactionsTab() {
        boolean isNti = StaffConfig.ENTITY_NAM_THANH.equals(activeEntity);

        LinearLayout toolCard = createCard();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnPoll = createActionBtn(
                isNti ? "🔄 Quét Gmail MB 363155969" : "🔄 Quét Gmail ACB 359061018",
                COLOR_TEAL, Color.WHITE);
        btnPoll.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lpP = new LinearLayout.LayoutParams(0, dp(42), 1.15f);
        lpP.rightMargin = dp(6);
        btnPoll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerManualBankGmailPoll();
            }
        });
        row.addView(btnPoll, lpP);

        Button btnFilter = createActionBtn(
                onlyUnmatchedBank ? "⚠ Đang lọc: Cần xử lý" : "📋 Hiện: Tất cả GD",
                onlyUnmatchedBank ? Color.parseColor("#FFFBEB") : Color.parseColor("#EFF6FF"),
                onlyUnmatchedBank ? COLOR_AMBER : COLOR_NAVY);
        btnFilter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onlyUnmatchedBank = !onlyUnmatchedBank;
                renderActiveTab();
            }
        });
        row.addView(btnFilter, new LinearLayout.LayoutParams(0, dp(42), 0.95f));
        toolCard.addView(row);
        contentHost.addView(toolCard);

        JSONArray txArr = null;
        if (isNti && mbPortalJson != null) {
            txArr = mbPortalJson.optJSONArray("transactions");
        } else if (acbBankPortalJson != null) {
            txArr = acbBankPortalJson.optJSONArray("transactions");
        }

        if (txArr == null || txArr.length() == 0) {
            contentHost.addView(buildEmptyStateCard("Chưa có biến động báo Có ngân hàng nào trong sổ Bank_Transactions."));
            return;
        }

        int shown = 0;
        for (int i = 0; i < txArr.length(); i++) {
            final JSONObject tx = txArr.optJSONObject(i);
            if (tx == null) {
                continue;
            }
            String st = tx.optString("status", "").toUpperCase(Locale.US);
            boolean needsAttention = "UNMATCHED".equals(st) || "PARTIAL_AMOUNT".equals(st) || "MATCHED_WAIT_PIN".equals(st);
            if (onlyUnmatchedBank && !needsAttention) {
                continue;
            }
            shown++;

            String txId = tx.optString("txLogId", "");
            boolean isFocused = !focusRecordId.isEmpty() && focusRecordId.equalsIgnoreCase(txId);

            LinearLayout card = createCard();
            if (isFocused || needsAttention) {
                card.setBackground(roundedBox(COLOR_CARD, 12, needsAttention ? COLOR_AMBER : COLOR_TEAL, 2));
            }

            TextView tvAmt = new TextView(this);
            tvAmt.setTextColor(needsAttention ? COLOR_AMBER : COLOR_GREEN);
            tvAmt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvAmt.setTypeface(Typeface.DEFAULT_BOLD);
            tvAmt.setText("+" + formatVnd(tx.optLong("amountVnd", 0L))
                    + " · " + tx.optString("bankName", isNti ? "MB" : "ACB")
                    + " " + tx.optString("accountNo", ""));
            card.addView(tvAmt);

            TextView tvBody = new TextView(this);
            tvBody.setTextColor(COLOR_TEXT_DARK);
            tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvBody.setPadding(0, dp(4), 0, 0);
            String dev = tx.optString("matchedDevice", "");
            String req = tx.optString("matchedReqId", "");
            tvBody.setText("• Thời điểm: " + tx.optString("receivedAt", "") + " (" + st + ")"
                    + "\n• Nội dung CK: " + tx.optString("content", "")
                    + (dev.isEmpty() && req.isEmpty() ? "" : ("\n• Khớp mã: " + req + " · " + dev)));
            card.addView(tvBody);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final String detail = "Mã GD: " + tx.optString("txLogId")
                            + "\nNgân hàng: " + tx.optString("bankName") + " - STK " + tx.optString("accountNo")
                            + "\nSố tiền báo Có: +" + formatVnd(tx.optLong("amountVnd", 0L))
                            + "\nTrạng thái đối soát: " + tx.optString("status")
                            + "\nNội dung CK gốc:\n" + tx.optString("content")
                            + "\nGhi chú: " + tx.optString("note");
                    new AlertDialog.Builder(AccountingDeskActivity.this)
                            .setTitle("🏦 Chi Tiết Báo Có Ngân Hàng")
                            .setMessage(detail)
                            .setPositiveButton("📋 Sao chép", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    copyToClipboard("BankTx", detail);
                                    Toast.makeText(AccountingDeskActivity.this, "Đã chép thông tin giao dịch.", Toast.LENGTH_SHORT).show();
                                }
                            })
                            .setNegativeButton("Đóng", null)
                            .show();
                }
            });

            contentHost.addView(card);
            if (shown >= 60) {
                break;
            }
        }

        if (shown == 0) {
            contentHost.addView(buildEmptyStateCard("✅ Không có giao dịch báo Có nào bị treo / sai cú pháp!"));
        }
    }

    private void renderMbReceivablesTab() {
        LinearLayout topCard = createCard();
        Button btnCreate = createActionBtn(
                "➕ Tạo Khoản Phải Thu & Sinh Mã VietQR MB 363155969",
                COLOR_NAVY, Color.WHITE);
        btnCreate.setEnabled(!busyInFlight);
        btnCreate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreateMbReceivableDialog();
            }
        });
        topCard.addView(btnCreate, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        contentHost.addView(topCard);

        JSONArray recArr = mbPortalJson != null ? mbPortalJson.optJSONArray("receivables") : null;
        if (recArr == null || recArr.length() == 0) {
            contentHost.addView(buildEmptyStateCard("Chưa có khoản phải thu nào trong sổ NamThanh_Receivables."));
            return;
        }

        int take = Math.min(recArr.length(), 60);
        for (int i = 0; i < take; i++) {
            final JSONObject r = recArr.optJSONObject(i);
            if (r == null) {
                continue;
            }
            final String recId = r.optString("receivableId", "");
            final String status = r.optString("status", "WAITING_MB");
            boolean isPaid = "PAID".equalsIgnoreCase(status);
            long expVnd = r.optLong("expectedVnd", 0L);
            long paidVnd = r.optLong("paidVnd", 0L);
            final String qrUrl = r.optString("vietQrImageUrl", "");
            final String memoKey = r.optString("memoKey", "");

            LinearLayout card = createCard();
            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(isPaid ? COLOR_GREEN : COLOR_NAVY);
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvHdr.setText((isPaid ? "🟢 " : "🟡 ") + r.optString("customerName", "")
                    + " (" + status + ")");
            card.addView(tvHdr);

            TextView tvBody = new TextView(this);
            tvBody.setTextColor(COLOR_TEXT_DARK);
            tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvBody.setPadding(0, dp(4), 0, dp(8));
            tvBody.setText("• Mã phiếu: " + recId + " · Nội dung VietQR: " + memoKey
                    + "\n• Phải thu: " + formatVnd(expVnd) + " · Đã nhận MB: " + formatVnd(paidVnd)
                    + (r.optString("invoiceRef", "").isEmpty() ? "" : ("\n• Tham chiếu HĐ: " + r.optString("invoiceRef"))));
            card.addView(tvBody);

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);

            if (!qrUrl.isEmpty()) {
                Button btnQr = createActionBtn("📷 Mở VietQR", Color.parseColor("#F0FDFA"), COLOR_TEAL);
                LinearLayout.LayoutParams lpQ = new LinearLayout.LayoutParams(0, dp(36), 1f);
                lpQ.rightMargin = dp(6);
                btnQr.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(qrUrl)));
                        } catch (RuntimeException ignored) {
                        }
                    }
                });
                actRow.addView(btnQr, lpQ);
            }

            Button btnCopyZalo = createActionBtn("📋 Chép Zalo", Color.parseColor("#EFF6FF"), COLOR_NAVY);
            LinearLayout.LayoutParams lpC = new LinearLayout.LayoutParams(0, dp(36), 1f);
            btnCopyZalo.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String msg = "Kính gửi Quý Đối tác " + r.optString("customerName")
                            + ",\nThông tin thanh toán CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH (MST: 0318438162):"
                            + "\n• Ngân hàng: MB Bank — STK: 363155969"
                            + "\n• Số tiền: " + formatVnd(Math.max(0L, r.optLong("expectedVnd") - r.optLong("paidVnd")))
                            + "\n• Nội dung CK tự động gạch nợ: " + memoKey
                            + (qrUrl.isEmpty() ? "" : ("\n• Link mã VietQR: " + qrUrl));
                    copyToClipboard("VietQR_MB", msg);
                    Toast.makeText(AccountingDeskActivity.this, "Đã sao chép hướng dẫn thanh toán VietQR MB!", Toast.LENGTH_SHORT).show();
                }
            });
            actRow.addView(btnCopyZalo, lpC);

            if (!isPaid) {
                lpC.rightMargin = dp(6);
                Button btnMarkPaid = createActionBtn("✅ Đã thu", COLOR_GREEN, Color.WHITE);
                btnMarkPaid.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        updateMbReceivableStatus(recId, "PAID");
                    }
                });
                actRow.addView(btnMarkPaid, new LinearLayout.LayoutParams(0, dp(36), 0.8f));
            }

            card.addView(actRow);
            contentHost.addView(card);
        }
    }

    private void showCreateMbReceivableDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etCust = createInput("Tên Bệnh viện / Phòng khám / Công ty (*)");
        final EditText etTax = createInput("Mã số thuế / CCCD (Giữ số 0 đầu)");
        final EditText etInv = createInput("Số Hợp đồng / Số Hóa đơn tham chiếu");
        final EditText etAmt = createInput("Số tiền cần thu VNĐ (*)");
        etAmt.setInputType(InputType.TYPE_CLASS_NUMBER);
        final EditText etDesc = createInput("Nội dung thiết bị / vật tư nhãn khoa...");

        box.addView(createLabel("1. Tên Khách hàng (*):"));
        box.addView(etCust);
        box.addView(createLabel("2. Mã số thuế / CCCD:"));
        box.addView(etTax);
        box.addView(createLabel("3. Số Hợp đồng / Hóa đơn:"));
        box.addView(etInv);
        box.addView(createLabel("4. Số tiền phải thu (VNĐ) (*):"));
        box.addView(etAmt);
        box.addView(createLabel("5. Diễn giải hàng hóa:"));
        box.addView(etDesc);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("💳 Tạo Khoản Phải Thu VietQR MB")
                .setView(sv)
                .setPositiveButton("✅ Tạo & Sinh VietQR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String cust = etCust.getText().toString().trim();
                        long amt = 0L;
                        try {
                            amt = Long.parseLong(etAmt.getText().toString().replaceAll("[^0-9]", ""));
                        } catch (NumberFormatException ignored) {
                        }
                        if (cust.isEmpty() || amt <= 0L) {
                            showBanner("Vui lòng nhập Tên khách hàng và Số tiền > 0 VNĐ.", true);
                            return;
                        }
                        final JSONObject ord = new JSONObject();
                        try {
                            ord.put("customerName", cust);
                            ord.put("customerTaxId", etTax.getText().toString().trim());
                            ord.put("invoiceRef", etInv.getText().toString().trim());
                            ord.put("expectedVnd", amt);
                            ord.put("itemDesc", etDesc.getText().toString().trim());
                        } catch (JSONException ignored) {
                        }

                        setBusy(true, "⏳ Đang khởi tạo phiếu phải thu & mã VietQR MB 363155969...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome out =
                                        V86RpcBridgeClient.createNamThanhReceivableOrder(AccountingDeskActivity.this, ord);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (out.ok) {
                                            showBanner("✓ Đã tạo khoản phải thu & mã VietQR MB thành công!", false);
                                            reloadAccountingData(false);
                                        } else {
                                            showBanner("Lỗi tạo khoản phải thu: " + out.errorMessage, true);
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

    private void updateMbReceivableStatus(final String recId, final String nextStatus) {
        setBusy(true, "⏳ Đang cập nhật trạng thái công nợ...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.setNamThanhReceivableStatus(AccountingDeskActivity.this, recId, nextStatus);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok) {
                            showBanner("✓ Đã cập nhật khoản phải thu " + recId + " sang " + nextStatus, false);
                            reloadAccountingData(false);
                        } else {
                            showBanner("Lỗi cập nhật: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void renderEinvoiceDraftsKctTab() {
        LinearLayout topCard = createCard();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnPushAll = createActionBtn("☁️ Đẩy Nháp Chờ Lên Web", COLOR_GREEN, Color.WHITE);
        btnPushAll.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(42), 1.15f);
        lp1.rightMargin = dp(6);
        btnPushAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerPushEinvoiceDraft("");
            }
        });
        row.addView(btnPushAll, lp1);

        Button btnNewDraft = createActionBtn("➕ Lập Nháp KCT", COLOR_NAVY, Color.WHITE);
        btnNewDraft.setEnabled(!busyInFlight);
        btnNewDraft.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreateKctDraftDialog();
            }
        });
        row.addView(btnNewDraft, new LinearLayout.LayoutParams(0, dp(42), 0.85f));
        topCard.addView(row);
        contentHost.addView(topCard);

        JSONArray drafts = einvoicePortalJson != null ? einvoicePortalJson.optJSONArray("drafts") : null;
        if (drafts == null || drafts.length() == 0) {
            contentHost.addView(buildEmptyStateCard("Chưa có Hóa đơn nháp KCT nào trong bảng Einvoice_Drafts."));
            return;
        }

        int take = Math.min(drafts.length(), 60);
        for (int i = 0; i < take; i++) {
            final JSONObject d = drafts.optJSONObject(i);
            if (d == null) {
                continue;
            }
            final String draftId = d.optString("draftId", "");
            String st = d.optString("status", "");
            boolean pushed = "WEB_DRAFT_SAVED".equalsIgnoreCase(st)
                    || "PUSHED_EINVOICE".equalsIgnoreCase(st)
                    || "EXPORTED_DONE".equalsIgnoreCase(st);

            LinearLayout card = createCard();
            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(pushed ? COLOR_GREEN : COLOR_NAVY);
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvHdr.setText((pushed ? "🟢 " : "🟡 ") + d.optString("buyerUnitName", "Khách hàng")
                    + " · " + formatVnd(d.optLong("amountVnd", 0L)));
            card.addView(tvHdr);

            TextView tvBody = new TextView(this);
            tvBody.setTextColor(COLOR_TEXT_DARK);
            tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvBody.setPadding(0, dp(4), 0, dp(8));
            tvBody.setText("• Mã nháp: " + draftId + " (" + st + ") · Ký hiệu: " + d.optString("series", "")
                    + "\n• MST: " + d.optString("buyerTaxId", "—")
                    + "\n• Hàng hóa (KCT): " + d.optString("itemName", ""));
            card.addView(tvBody);

            if (!pushed) {
                Button btnPushOne = createActionBtn(
                        "☁️ Đẩy Bản Nháp Này Lên einvoice.com.vn",
                        Color.parseColor("#ECFDF5"), COLOR_GREEN);
                btnPushOne.setEnabled(!busyInFlight);
                btnPushOne.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        triggerPushEinvoiceDraft(draftId);
                    }
                });
                card.addView(btnPushOne, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            }
            contentHost.addView(card);
        }
    }

    private void showCreateKctDraftDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etBuyer = createInput("Tên Phòng khám / Bệnh viện / Công ty (*)");
        final EditText etTax = createInput("Mã số thuế / CCCD (Giữ số 0 đầu)");
        final EditText etAddr = createInput("Địa chỉ đăng ký thuế (*)");
        final EditText etEmail = createInput("Email nhận hóa đơn điện tử");
        final EditText etItem = createInput("Tên phần mềm / mặt hàng diện KCT (*)");
        etItem.setText("Bản quyền phần mềm Bảng Thị Lực Số An Nguyên — Gói Nâng cao 1 (PRO1)");
        final EditText etAmt = createInput("Tổng tiền thanh toán VNĐ (KCT) (*)");
        etAmt.setInputType(InputType.TYPE_CLASS_NUMBER);

        box.addView(createLabel("1. Đơn vị mua hàng (*):"));
        box.addView(etBuyer);
        box.addView(createLabel("2. Mã số thuế / CCCD:"));
        box.addView(etTax);
        box.addView(createLabel("3. Địa chỉ (*):"));
        box.addView(etAddr);
        box.addView(createLabel("4. Email nhận hóa đơn:"));
        box.addView(etEmail);
        box.addView(createLabel("5. Tên hàng hóa diện Không chịu thuế (KCT) (*):"));
        box.addView(etItem);
        box.addView(createLabel("6. Thành tiền VNĐ (*):"));
        box.addView(etAmt);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("🧾 Lập Hóa Đơn Nháp KCT Mới")
                .setView(sv)
                .setPositiveButton("💾 Tạo Bản Nháp", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String buyer = etBuyer.getText().toString().trim();
                        long amt = 0L;
                        try {
                            amt = Long.parseLong(etAmt.getText().toString().replaceAll("[^0-9]", ""));
                        } catch (NumberFormatException ignored) {
                        }
                        if (buyer.isEmpty() || amt <= 0L) {
                            showBanner("Vui lòng nhập Đơn vị mua và Thành tiền > 0 VNĐ.", true);
                            return;
                        }
                        final JSONObject req = new JSONObject();
                        try {
                            req.put("companyName", buyer);
                            req.put("customer", buyer);
                            req.put("taxId", etTax.getText().toString().trim());
                            req.put("address", etAddr.getText().toString().trim());
                            req.put("email", etEmail.getText().toString().trim());
                            req.put("itemName", etItem.getText().toString().trim());
                            req.put("amountVnd", amt);
                        } catch (JSONException ignored) {
                        }

                        setBusy(true, "⏳ Đang ghi bản nháp KCT 50 cột...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome out =
                                        V86RpcBridgeClient.createEinvoiceDraftFromRecord(AccountingDeskActivity.this, req);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (out.ok) {
                                            showBanner("✓ Đã tạo bản nháp hóa đơn KCT thành công!", false);
                                            reloadAccountingData(false);
                                        } else {
                                            showBanner("Lỗi tạo nháp KCT: " + out.errorMessage, true);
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

    private void triggerPushEinvoiceDraft(final String singleDraftIdOpt) {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "☁️ Đang đăng nhập & đẩy Hóa đơn nháp KCT lên web einvoice.com.vn...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.pushPendingDraftsToEinvoiceWeb(AccountingDeskActivity.this, singleDraftIdOpt);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            String msg = out.dataObj.optString("message",
                                    "Đã đẩy nháp KCT lên danh sách chờ ký trên einvoice.com.vn!");
                            showBanner("✅ " + msg, false);
                            reloadAccountingData(false);
                        } else {
                            showBanner("Thông báo đẩy nháp E-Invoice: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void reloadAccountingData(final boolean showSpinner) {
        if (busyInFlight) {
            return;
        }
        if (showSpinner) {
            setBusy(true, "⏳ Đang đồng bộ sổ Ngân hàng ACB/MB & Hóa đơn nháp KCT...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome dashOut =
                        V86RpcBridgeClient.fetchAdminPortalSnapshot(AccountingDeskActivity.this);
                final V86RpcBridgeClient.RpcOutcome mbOut =
                        V86RpcBridgeClient.getNamThanhMbPortalStatus(AccountingDeskActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showSpinner) {
                            setBusy(false, "");
                        }
                        if (handleSessionError(dashOut)) {
                            return;
                        }
                        if (dashOut.ok && dashOut.dataObj != null) {
                            acbBankPortalJson = dashOut.dataObj.optJSONObject("bankPortal");
                            einvoicePortalJson = dashOut.dataObj.optJSONObject("einvoicePortal");
                        }
                        if (mbOut.ok && mbOut.dataObj != null) {
                            mbPortalJson = mbOut.dataObj;
                        }
                        renderActiveTab();
                    }
                });
            }
        });
    }

    private void triggerManualBankGmailPoll() {
        if (busyInFlight) {
            return;
        }
        final boolean isNti = StaffConfig.ENTITY_NAM_THANH.equals(activeEntity);
        setBusy(true, isNti
                ? "🔄 Đang quét hộp thư Gmail đối soát báo Có MB 363155969..."
                : "🔄 Đang quét hộp thư Gmail Kế toán đọc báo Có ACB 359061018...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out = isNti
                        ? V86RpcBridgeClient.pollNamThanhMbNow(AccountingDeskActivity.this)
                        : V86RpcBridgeClient.pollAcbGmailNow(AccountingDeskActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok) {
                            showBanner("✓ Đã quét hộp thư Gmail & cập nhật sổ giao dịch ngân hàng mới nhất!", false);
                            reloadAccountingData(false);
                        } else {
                            showBanner("Lỗi quét Gmail ngân hàng: " + out.errorMessage, true);
                        }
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

    private View buildEmptyStateCard(String message) {
        LinearLayout card = createCard();
        TextView tv = new TextView(this);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(14), dp(10), dp(14));
        tv.setText(message);
        card.addView(tv);
        return card;
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static String formatVnd(long amount) {
        return String.format(Locale.US, "%,d", amount).replace(',', '.') + " đ";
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

    private Button createEntityPill(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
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

    private Button createTabBtn(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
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
        b.setPadding(dp(10), 0, dp(10), 0);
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
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
        et.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        return et;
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
