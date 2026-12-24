package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trung tam So Doanh Thu Hoa Don Ban Hang E-Invoice (2023-2026), Nap Bao_Cao_Ban_Hang_*.xlsx,
 * Direct Sync 2 Phap nhan tu einvoice.com.vn & Doi soat Lien thong ERP (v1.5.0 Build 9).
 * - Dong bo toan trinh voi EINV_5A_SalesReader_DirectSync.gs qua V86RpcBridgeClient.
 * - Giu nguyen chuan Banking-Safe RASP Clean (0 xin quyen Bo nho hay quyen nhay cam).
 */
public class EinvoiceSalesMobileActivity extends Activity {

    public static final String EXTRA_INITIAL_COMPANY = "extra_initial_company";
    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";

    public static final int TAB_ANALYTICS = 0;
    public static final int TAB_IMPORT_XLSX = 1;
    public static final int TAB_DIRECT_SYNC = 2;

    private static final int REQ_PICK_EINVOICE_XLSX = 9041;
    private static final long MAX_XLSX_BYTES = 14L * 1024L * 1024L;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_AMBER      = Color.parseColor("#B45309");
    private static final int COLOR_PURPLE     = Color.parseColor("#5B21B6");

    private static final String[] YEAR_FILTERS = new String[]{
            "ALL", "2026", "2025", "2024", "2023"
    };
    private static final String[] VAT_FILTERS = new String[]{
            "ALL", "KCT", "VAT_5", "VAT_8", "VAT_10", "VAT_0", "MIXED"
    };

    private static final class StagedXlsxReport {
        final String fileName;
        final String base64Data;
        String detectedCompanyId = "AN_NGUYEN";
        String periodText = "";
        int lineCount = 0;
        int invoiceCount = 0;
        long preTaxVnd = 0L;
        long vatVnd = 0L;
        long totalInclVatVnd = 0L;
        boolean footerFound = false;
        long totalDiffVnd = 0L;
        int newCount = 0;
        int changedCount = 0;
        int unchangedCount = 0;
        String changedSamplesText = "";
        boolean previewReady = false;
        boolean importedOk = false;
        String statusNote = "";

        StagedXlsxReport(String fileName, String base64Data) {
            this.fileName = fileName;
            this.base64Data = base64Data;
        }
    }

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final List<StagedXlsxReport> stagedXlsxList = new ArrayList<StagedXlsxReport>();

    private String companyScope = "ALL"; // AN_NGUYEN | NAM_THANH | ALL
    private boolean excludeInterCompany = true;
    private String selectedYear = "ALL";
    private String selectedVatMode = "ALL";
    private String searchQuery = "";
    private int currentTab = TAB_ANALYTICS;
    private boolean busyInFlight = false;

    private JSONObject lastAnalyticsJson = null;

    private Button btnScopeAnm;
    private Button btnScopeNti;
    private Button btnScopeDual;
    private Button btnTabAnalytics;
    private Button btnTabXlsx;
    private Button btnTabDirect;
    private ProgressBar progressBar;
    private TextView tvBanner;
    private LinearLayout contentHost;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        if (intent != null) {
            String initComp = intent.getStringExtra(EXTRA_INITIAL_COMPANY);
            if (initComp != null && !initComp.trim().isEmpty()) {
                String c = initComp.trim().toUpperCase(Locale.US);
                if ("AN_NGUYEN".equals(c) || "NAM_THANH".equals(c) || "ALL".equals(c)) {
                    companyScope = c;
                }
            }
            currentTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_ANALYTICS);
        }

        buildScaffoldUi();
        fetchAnalyticsFromServer(true);
        handleIncomingSharedXlsxIfAny(intent);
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

    private void buildScaffoldUi() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean canManageAccounting = sess != null && sess.canAccountingAndEinvoice();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(28));

        // 1. Header Card + 3-Scope Switcher
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.8f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "🧾 E-Invoice Sales Ledger & Direct Sync (2023–2026)"
                : "🧾 Sổ Doanh Thu E-Invoice (2023–2026) & Direct Sync");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, dp(9));
        tvSub.setText("AN NGUYÊN (0317818605) · NAM THANH (0318438162) · Loại trừ nội bộ & Đối chiếu BCTC");
        hdr.addView(tvSub);

        LinearLayout scopeRow = new LinearLayout(this);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);

        btnScopeAnm = createScopePill("🏥 An Nguyên");
        LinearLayout.LayoutParams lpS1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpS1.rightMargin = dp(5);
        btnScopeAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                companyScope = "AN_NGUYEN";
                excludeInterCompany = false;
                refreshPillsAndTabs();
                fetchAnalyticsFromServer(true);
            }
        });
        scopeRow.addView(btnScopeAnm, lpS1);

        btnScopeNti = createScopePill("🌐 Nam Thanh");
        LinearLayout.LayoutParams lpS2 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpS2.rightMargin = dp(5);
        btnScopeNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                companyScope = "NAM_THANH";
                excludeInterCompany = false;
                refreshPillsAndTabs();
                fetchAnalyticsFromServer(true);
            }
        });
        scopeRow.addView(btnScopeNti, lpS2);

        btnScopeDual = createScopePill("🤝 Hợp Nhất");
        LinearLayout.LayoutParams lpS3 = new LinearLayout.LayoutParams(0, dp(36), 1.08f);
        btnScopeDual.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                companyScope = "ALL";
                excludeInterCompany = true;
                refreshPillsAndTabs();
                fetchAnalyticsFromServer(true);
            }
        });
        scopeRow.addView(btnScopeDual, lpS3);
        hdr.addView(scopeRow);
        root.addView(hdr);

        // 2. Sub-Tab Strip
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabAnalytics = createTabBtn(isEn ? "📊 Revenue" : "📊 Sổ & BCTC");
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        btnTabAnalytics.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_ANALYTICS;
                refreshPillsAndTabs();
                renderCurrentTab();
            }
        });
        tabBar.addView(btnTabAnalytics, lpT1);

        btnTabXlsx = createTabBtn(isEn ? "📗 .XLSX Diff" : "📗 Nạp .XLSX");
        btnTabDirect = createTabBtn(isEn ? "⚡ Direct Sync" : "⚡ Đồng Bộ");

        if (canManageAccounting) {
            lpT1.rightMargin = dp(5);
            LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lpT2.rightMargin = dp(5);
            btnTabXlsx.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    currentTab = TAB_IMPORT_XLSX;
                    refreshPillsAndTabs();
                    renderCurrentTab();
                }
            });
            tabBar.addView(btnTabXlsx, lpT2);

            LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, dp(40), 1f);
            btnTabDirect.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    currentTab = TAB_DIRECT_SYNC;
                    refreshPillsAndTabs();
                    renderCurrentTab();
                }
            });
            tabBar.addView(btnTabDirect, lpT3);
        }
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
                isEn ? "← Back" : "← Quay lại Bàn Kế Toán",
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

        refreshPillsAndTabs();
        renderCurrentTab();
    }

    private void refreshPillsAndTabs() {
        styleScopePill(btnScopeAnm, "AN_NGUYEN".equals(companyScope));
        styleScopePill(btnScopeNti, "NAM_THANH".equals(companyScope));
        styleScopePill(btnScopeDual, "ALL".equals(companyScope));

        styleTabBtn(btnTabAnalytics, currentTab == TAB_ANALYTICS);
        styleTabBtn(btnTabXlsx, currentTab == TAB_IMPORT_XLSX);
        styleTabBtn(btnTabDirect, currentTab == TAB_DIRECT_SYNC);
    }

    private void renderCurrentTab() {
        contentHost.removeAllViews();
        if (currentTab == TAB_ANALYTICS) {
            renderAnalyticsTab();
        } else if (currentTab == TAB_IMPORT_XLSX) {
            renderImportXlsxTab();
        } else {
            renderDirectSyncAndReconcileTab();
        }
    }

    // =========================================================================
    // TAB 1: PHAN TICH DOANH THU 2023-2026, DOI CHIEU BCTC & TRA CUU HOA DON
    // =========================================================================
    private void renderAnalyticsTab() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout filterCard = createCard();

        CheckBox chkExcludeInter = new CheckBox(this);
        chkExcludeInter.setChecked(excludeInterCompany);
        chkExcludeInter.setTextColor(COLOR_NAVY);
        chkExcludeInter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        chkExcludeInter.setTypeface(Typeface.DEFAULT_BOLD);
        chkExcludeInter.setText(isEn
                ? "Exclude inter-company invoices (0317818605 ⇄ 0318438162)"
                : "Loại trừ doanh thu xuất chéo nội bộ (0317818605 ⇄ 0318438162)");
        chkExcludeInter.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                excludeInterCompany = isChecked;
                fetchAnalyticsFromServer(true);
            }
        });
        filterCard.addView(chkExcludeInter);

        LinearLayout spRow = new LinearLayout(this);
        spRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpSpRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSpRow.topMargin = dp(6);
        spRow.setLayoutParams(lpSpRow);

        String[] yrLabels = new String[]{"Năm: Tất cả", "Năm 2026", "Năm 2025", "Năm 2024", "Năm 2023"};
        final Spinner spYear = createSpinner(yrLabels);
        for (int i = 0; i < YEAR_FILTERS.length; i++) {
            if (YEAR_FILTERS[i].equals(selectedYear)) {
                spYear.setSelection(i);
                break;
            }
        }
        LinearLayout.LayoutParams lpYr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpYr.rightMargin = dp(6);
        spRow.addView(spYear, lpYr);

        String[] vatLabels = new String[]{"Thuế: Tất cả", "KCT (0 chịu thuế)", "GTGT 5%", "GTGT 8%", "GTGT 10%", "GTGT 0%", "Nhiều mức"};
        final Spinner spVat = createSpinner(vatLabels);
        for (int i = 0; i < VAT_FILTERS.length; i++) {
            if (VAT_FILTERS[i].equals(selectedVatMode)) {
                spVat.setSelection(i);
                break;
            }
        }
        spRow.addView(spVat, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        filterCard.addView(spRow);

        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpQRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpQRow.topMargin = dp(7);
        qRow.setLayoutParams(lpQRow);

        final EditText etQ = createInput("Số HĐ, Ký hiệu, MST/CCCD, Khách hàng, Số HĐKT...");
        etQ.setText(searchQuery);
        LinearLayout.LayoutParams lpQ = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpQ.rightMargin = dp(6);
        qRow.addView(etQ, lpQ);

        Button btnApply = createActionBtn("🔍 Lọc", COLOR_TEAL, Color.WHITE);
        btnApply.setEnabled(!busyInFlight);
        btnApply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedYear = YEAR_FILTERS[Math.max(0, spYear.getSelectedItemPosition())];
                selectedVatMode = VAT_FILTERS[Math.max(0, spVat.getSelectedItemPosition())];
                searchQuery = etQ.getText().toString().trim();
                fetchAnalyticsFromServer(true);
            }
        });
        qRow.addView(btnApply, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        filterCard.addView(qRow);
        contentHost.addView(filterCard);

        if (lastAnalyticsJson == null) {
            return;
        }

        boolean canSeeFullRev = lastAnalyticsJson.optBoolean("canSeeFullRevenue", false);
        JSONObject kpi = lastAnalyticsJson.optJSONObject("kpi");
        if (kpi != null) {
            LinearLayout kpiCard = createCard();
            kpiCard.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 13, COLOR_TEAL, 1));

            TextView tvKpiHdr = new TextView(this);
            tvKpiHdr.setTextColor(COLOR_NAVY);
            tvKpiHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvKpiHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvKpiHdr.setText("📈 Tổng Hợp Sổ Hóa Đơn Hiệu Lực (" + companyScope + ")");
            kpiCard.addView(tvKpiHdr);

            StringBuilder sbKpi = new StringBuilder();
            sbKpi.append("• HĐ hiệu lực: ").append(kpi.optInt("validInvoicesCount", 0))
                    .append(" HĐ · Xóa bỏ/Thay thế: ").append(kpi.optInt("voidOrReplacedCount", 0))
                    .append(" · Đã khớp NH: ").append(kpi.optInt("paidBankCount", 0));

            if (canSeeFullRev) {
                sbKpi.append("\n• Doanh thu thuần (Trước thuế): ").append(formatVnd(kpi.optLong("netExclVatVnd", 0L)));
                sbKpi.append("\n  └ Trong đó diện KCT: ").append(formatVnd(kpi.optLong("kctNetVnd", 0L)));
                sbKpi.append("\n• Tiền thuế GTGT đầu ra: ").append(formatVnd(kpi.optLong("vatAmountVnd", 0L)));
                sbKpi.append("\n• Tổng thanh toán trên HĐ: ").append(formatVnd(kpi.optLong("totalInclVatVnd", 0L)));
                int interCnt = kpi.optInt("interCompanyCount", 0);
                if (interCnt > 0) {
                    sbKpi.append("\n• Giao dịch nội bộ 2 Cty: ").append(interCnt)
                            .append(" HĐ (").append(formatVnd(kpi.optLong("interCompanyTotalVnd", 0L)))
                            .append(excludeInterCompany ? " — Đã loại trừ)" : " — Đang gộp)");
                }
            } else {
                sbKpi.append("\n• Chế độ phân quyền RBAC: Tài khoản tra cứu trạng thái phát hành hóa đơn (ẩn tổng doanh thu tài chính).");
            }

            TextView tvKpiBody = new TextView(this);
            tvKpiBody.setTextColor(COLOR_TEXT_DARK);
            tvKpiBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f);
            tvKpiBody.setLineSpacing(0f, 1.25f);
            tvKpiBody.setPadding(0, dp(5), 0, dp(6));
            tvKpiBody.setText(sbKpi.toString());
            kpiCard.addView(tvKpiBody);

            if (canSeeFullRev) {
                Button btnCsv = createActionBtn(
                        "📥 Xuất & Chia Sẻ Báo Cáo CSV (UTF-8 BOM Giữ Số 0 Đầu)",
                        Color.parseColor("#EFF6FF"), COLOR_NAVY);
                btnCsv.setEnabled(!busyInFlight);
                btnCsv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        exportAndShareSalesCsv();
                    }
                });
                kpiCard.addView(btnCsv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            }
            contentHost.addView(kpiCard);
        }

        JSONArray yearlyArr = lastAnalyticsJson.optJSONArray("yearlyBreakdown");
        if (canSeeFullRev && yearlyArr != null && yearlyArr.length() > 0) {
            LinearLayout yrCard = createCard();
            TextView tvYrHdr = new TextView(this);
            tvYrHdr.setTextColor(COLOR_NAVY);
            tvYrHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
            tvYrHdr.setTypeface(Typeface.DEFAULT_BOLD);
            tvYrHdr.setText("📊 Phân Tích Theo Năm & Đối Chiếu BCTC (PL_NET_REV)");
            yrCard.addView(tvYrHdr);

            for (int i = yearlyArr.length() - 1; i >= 0; i--) {
                JSONObject yObj = yearlyArr.optJSONObject(i);
                if (yObj == null) {
                    continue;
                }
                String yr = yObj.optString("year", "");
                int cnt = yObj.optInt("invoiceCount", 0);
                long netVnd = yObj.optLong("netExclVatVnd", 0L);
                long vatVnd = yObj.optLong("vatVnd", 0L);
                long bctcRev = yObj.optLong("bctcNetRevVnd", 0L);
                long bctcDiff = yObj.optLong("bctcDiffVnd", 0L);

                TextView tvRow = new TextView(this);
                tvRow.setTextColor(COLOR_TEXT_DARK);
                tvRow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
                tvRow.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 8, Color.parseColor("#E2E8F0"), 1));
                tvRow.setPadding(dp(10), dp(7), dp(10), dp(7));
                LinearLayout.LayoutParams lpYrItem = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lpYrItem.topMargin = dp(6);

                StringBuilder sbY = new StringBuilder();
                sbY.append("📅 Năm ").append(yr).append(" (").append(cnt).append(" HĐ)")
                        .append(" · DT Thuần: ").append(formatVnd(netVnd))
                        .append(" · VAT: ").append(formatVnd(vatVnd));
                if ("ALL".equals(companyScope)) {
                    sbY.append("\n   ├ An Nguyên: ").append(formatVnd(yObj.optLong("anNguyenNetVnd", 0L)))
                            .append(" | Nam Thanh: ").append(formatVnd(yObj.optLong("namThanhNetVnd", 0L)));
                }
                if (bctcRev > 0L) {
                    sbY.append("\n   └ Đối chiếu BCTC: ").append(formatVnd(bctcRev))
                            .append(Math.abs(bctcDiff) <= 1000L
                                    ? " (✓ Khớp BCTC)"
                                    : (" (Δ Chênh lệch: " + formatVnd(bctcDiff) + ")"));
                }
                tvRow.setText(sbY.toString());
                yrCard.addView(tvRow, lpYrItem);
            }
            contentHost.addView(yrCard);
        }

        JSONArray invArr = lastAnalyticsJson.optJSONArray("invoices");
        if (invArr == null || invArr.length() == 0) {
            LinearLayout empty = createCard();
            TextView tv = new TextView(this);
            tv.setTextColor(COLOR_TEXT_MUTED);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(14), dp(8), dp(14));
            tv.setText("Chưa có hóa đơn khớp điều kiện lọc. Bạn có thể nạp tệp Bao_Cao_Ban_Hang_*.xlsx ở Tab 2 hoặc kéo trực tiếp ở Tab 3.");
            empty.addView(tv);
            contentHost.addView(empty);
            return;
        }

        int maxRender = Math.min(invArr.length(), 80);
        for (int i = 0; i < maxRender; i++) {
            final JSONObject iv = invArr.optJSONObject(i);
            if (iv == null) {
                continue;
            }
            contentHost.addView(buildInvoiceRowCard(iv, canSeeFullRev));
        }
    }

    private View buildInvoiceRowCard(final JSONObject iv, final boolean canSeeFullRev) {
        boolean isVoid = "VOID_OR_REPLACED".equalsIgnoreCase(iv.optString("validityFlag"));
        boolean isPaid = "PAID_BANK".equalsIgnoreCase(iv.optString("paymentStatus"));
        boolean isInter = iv.optBoolean("isInterCompany", false);
        String comp = iv.optString("companyId", "AN_NGUYEN");

        LinearLayout card = createCard();
        if (isVoid) {
            card.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 12, Color.parseColor("#CBD5E1"), 1));
        }

        TextView tvTop = new TextView(this);
        tvTop.setTextColor(isVoid ? COLOR_TEXT_MUTED : COLOR_NAVY);
        tvTop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
        tvTop.setTypeface(Typeface.DEFAULT_BOLD);
        String prefix = ("NAM_THANH".equals(comp) ? "🌐 " : "🏥 ")
                + iv.optString("series", "") + " #" + iv.optString("invoiceNo", "")
                + " · " + iv.optString("invoiceDate", "");
        tvTop.setText(prefix);
        card.addView(tvTop);

        TextView tvBuyer = new TextView(this);
        tvBuyer.setTextColor(COLOR_TEXT_DARK);
        tvBuyer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvBuyer.setPadding(0, dp(4), 0, 0);
        String tax = iv.optString("buyerTaxId", "");
        String unit = iv.optString("buyerUnitName", "Khách lẻ");
        String cRef = iv.optString("contractRef", "");

        StringBuilder sb = new StringBuilder();
        sb.append(unit);
        if (!tax.isEmpty()) {
            sb.append(" [MST/CCCD: ").append(tax).append("]");
        }
        sb.append("\n• Trạng thái: ").append(iv.optString("statusVn", ""))
                .append(" · Thuế: ").append(iv.optString("vatModeSummary", "KCT"));
        if (isInter) {
            sb.append(" · ⇄ Nội bộ 2 Cty");
        }
        if (canSeeFullRev && !isVoid) {
            sb.append("\n• Trước thuế: ").append(formatVnd(iv.optLong("netExclVatVnd", 0L)))
                    .append(" | Tổng TT: ").append(formatVnd(iv.optLong("totalInclVatVnd", 0L)))
                    .append(isPaid ? " · 🟢 Đã khớp NH" : " · ⏳ Chờ đối soát");
        }
        if (!cRef.isEmpty()) {
            sb.append("\n• Tham chiếu HĐ: ").append(cRef);
        }
        tvBuyer.setText(sb.toString());
        card.addView(tvBuyer);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showInvoiceDetailDialog(iv, canSeeFullRev);
            }
        });
        return card;
    }

    private void showInvoiceDetailDialog(final JSONObject iv, boolean canSeeFullRev) {
        String series = iv.optString("series", "");
        String invNo = iv.optString("invoiceNo", "");
        String buyer = iv.optString("buyerUnitName", "");
        String tax = iv.optString("buyerTaxId", "");
        String rawMeta = iv.optString("itemsJsonAndMeta", "");

        StringBuilder detail = new StringBuilder();
        detail.append("• Pháp nhân xuất: ").append(iv.optString("companyId", ""))
                .append("\n• Ký hiệu & Số HĐ: ").append(series).append(" #").append(invNo)
                .append("\n• Ngày lập: ").append(iv.optString("invoiceDate", ""))
                .append("\n• Trạng thái: ").append(iv.optString("statusVn", ""))
                .append("\n• Đơn vị mua: ").append(buyer)
                .append("\n• MST / CCCD: ").append(tax.isEmpty() ? "—" : tax);

        if (canSeeFullRev) {
            detail.append("\n• Tiền trước thuế: ").append(formatVnd(iv.optLong("netExclVatVnd", 0L)))
                    .append("\n• Tiền thuế GTGT (").append(iv.optString("vatModeSummary", "")).append("): ")
                    .append(formatVnd(iv.optLong("vatAmountVnd", 0L)))
                    .append("\n• Tổng thanh toán: ").append(formatVnd(iv.optLong("totalInclVatVnd", 0L)));
        }

        if (!rawMeta.isEmpty()) {
            try {
                JSONObject meta = new JSONObject(rawMeta);
                String note = meta.optString("note", "");
                if (!note.isEmpty()) {
                    detail.append("\n• Ghi chú HĐ: ").append(note);
                }
                JSONArray items = meta.optJSONArray("items");
                if (items != null && items.length() > 0) {
                    detail.append("\n\n--- CHI TIẾT MẶT HÀNG (").append(items.length()).append(" dòng) ---");
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) {
                            continue;
                        }
                        detail.append("\n").append(i + 1).append(". ").append(it.optString("n", ""))
                                .append("\n   SL: ").append(it.optDouble("q", 1))
                                .append(" ").append(it.optString("u", ""))
                                .append(" × ").append(formatVnd(it.optLong("p", 0L)))
                                .append(" = ").append(formatVnd(it.optLong("t", 0L)))
                                .append(" (").append(it.optString("v", "KCT")).append(")");
                    }
                }
            } catch (JSONException ignored) {
            }
        }

        final String copyText = detail.toString();
        new AlertDialog.Builder(this)
                .setTitle("🧾 Hóa Đơn " + series + " #" + invNo)
                .setMessage(copyText)
                .setPositiveButton("📋 Chép Gửi Zalo", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        copyToClipboard("Einvoice_" + invNo, copyText);
                        Toast.makeText(EinvoiceSalesMobileActivity.this,
                                "Đã sao chép chi tiết hóa đơn vào bộ nhớ tạm.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    // =========================================================================
    // TAB 2: NAP TEP BAO_CAO_BAN_HANG_*.XLSX & BANG DOI SOAT VI SAI TRUOC KHI LUU
    // =========================================================================
    private void renderImportXlsxTab() {
        LinearLayout card = createCard();
        TextView tvDesc = new TextView(this);
        tvDesc.setTextColor(COLOR_TEXT_DARK);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvDesc.setText("Chọn 1 hoặc nhiều tệp Bao_Cao_Ban_Hang_*.xlsx xuất từ E-Invoice Thái Sơn (hoặc Chia sẻ trực tiếp từ Zalo). Hệ thống tự nhận diện pháp nhân tại ô B2, kiểm tra khớp dòng Tổng cộng lệch 0 đ và hiện Bảng Đối Soát Vi Sai trước khi Upsert.");
        card.addView(tvDesc);

        Button btnPick = createActionBtn("📂 Chọn Tệp Bao_Cao_Ban_Hang_*.xlsx", COLOR_NAVY, Color.WHITE);
        btnPick.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lpPick = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lpPick.topMargin = dp(10);
        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openXlsxDocumentPicker();
            }
        });
        card.addView(btnPick, lpPick);
        contentHost.addView(card);

        if (stagedXlsxList.isEmpty()) {
            return;
        }

        int readyToImport = 0;
        for (StagedXlsxReport r : stagedXlsxList) {
            if (r.previewReady && !r.importedOk) {
                readyToImport++;
            }
        }

        if (readyToImport > 0) {
            Button btnImportAll = createActionBtn(
                    "🚀 Xác Nhận Lưu Upsert Vào Sales_Invoices_Master (" + readyToImport + " tệp)",
                    COLOR_GREEN, Color.WHITE);
            btnImportAll.setEnabled(!busyInFlight);
            LinearLayout.LayoutParams lpImp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            lpImp.topMargin = dp(8);
            btnImportAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    executeImportAllStagedXlsx();
                }
            });
            contentHost.addView(btnImportAll, lpImp);
        }

        for (StagedXlsxReport rep : stagedXlsxList) {
            LinearLayout rCard = createCard();
            rCard.setBackground(roundedBox(
                    COLOR_CARD, 12,
                    rep.importedOk ? COLOR_GREEN : COLOR_TEAL,
                    rep.importedOk ? 2 : 1));

            TextView tvFn = new TextView(this);
            tvFn.setTextColor(COLOR_NAVY);
            tvFn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
            tvFn.setTypeface(Typeface.DEFAULT_BOLD);
            tvFn.setText("📗 " + rep.fileName);
            rCard.addView(tvFn);

            TextView tvInfo = new TextView(this);
            tvInfo.setTextColor(COLOR_TEXT_DARK);
            tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            tvInfo.setPadding(0, dp(5), 0, 0);

            if (rep.previewReady) {
                String diffCheck = rep.footerFound
                        ? (rep.totalDiffVnd == 0L ? "✓ Khớp dòng Tổng cộng (Lệch 0 đ)" : ("⚠ Lệch Tổng cộng: " + formatVnd(rep.totalDiffVnd)))
                        : "• Đã cộng tổng trực tiếp từ dòng mặt hàng";
                StringBuilder sb = new StringBuilder();
                sb.append("• Pháp nhân nhận diện: ").append(rep.detectedCompanyId)
                        .append(rep.periodText.isEmpty() ? "" : (" · " + rep.periodText))
                        .append("\n• Quy mô: ").append(rep.lineCount).append(" dòng hàng ➔ ").append(rep.invoiceCount).append(" hóa đơn")
                        .append("\n• Trước thuế: ").append(formatVnd(rep.preTaxVnd))
                        .append(" | VAT: ").append(formatVnd(rep.vatVnd))
                        .append("\n• Tổng thanh toán: ").append(formatVnd(rep.totalInclVatVnd))
                        .append("\n• Kiểm chứng: ").append(diffCheck)
                        .append("\n• Đối soát Vi sai: +").append(rep.newCount).append(" HĐ mới · ~")
                        .append(rep.changedCount).append(" đổi TT/điều chỉnh · =")
                        .append(rep.unchangedCount).append(" giữ nguyên");
                if (!rep.changedSamplesText.isEmpty()) {
                    sb.append("\n  └ Mẫu thay đổi: ").append(rep.changedSamplesText);
                }
                if (!rep.statusNote.isEmpty()) {
                    sb.append("\n").append(rep.statusNote);
                }
                tvInfo.setText(sb.toString());
            } else {
                tvInfo.setText(rep.statusNote.isEmpty() ? "⏳ Đang phân tích vi sai..." : rep.statusNote);
            }
            rCard.addView(tvInfo);
            contentHost.addView(rCard);
        }
    }

    // =========================================================================
    // TAB 3: DIRECT SYNC TU EINVOICE.COM.VN & DOI SOAT LIEN THONG 5 PHAN HE ERP
    // =========================================================================
    private void renderDirectSyncAndReconcileTab() {
        LinearLayout syncCard = createCard();
        TextView tvHdr = new TextView(this);
        tvHdr.setTextColor(COLOR_NAVY);
        tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvHdr.setText("⚡ 1. Kéo Hóa Đơn Trực Tiếp Từ einvoice.com.vn (Cloud 24/7)");
        syncCard.addView(tvHdr);

        final Spinner spTarget = createSpinner(new String[]{
                "🤝 Cả 2 Pháp nhân (An Nguyên + Nam Thanh)",
                "🏥 Chỉ AN NGUYÊN (MST: 0317818605)",
                "🌐 Chỉ NAM THANH (MST: 0318438162)"
        });
        LinearLayout.LayoutParams lpSp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSp.topMargin = dp(8);
        syncCard.addView(spTarget, lpSp);

        SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar cal = Calendar.getInstance();
        String todayIso = isoFmt.format(cal.getTime());
        cal.add(Calendar.DAY_OF_MONTH, -30);
        String thirtyDaysAgoIso = isoFmt.format(cal.getTime());

        LinearLayout dtRow = new LinearLayout(this);
        dtRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpDt = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpDt.topMargin = dp(8);
        dtRow.setLayoutParams(lpDt);

        final EditText etFrom = createInput("Từ ngày YYYY-MM-DD");
        etFrom.setText(thirtyDaysAgoIso);
        LinearLayout.LayoutParams lpF = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpF.rightMargin = dp(6);
        dtRow.addView(etFrom, lpF);

        final EditText etTo = createInput("Đến ngày YYYY-MM-DD");
        etTo.setText(todayIso);
        dtRow.addView(etTo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        syncCard.addView(dtRow);

        Button btnRunPull = createActionBtn(
                "⚡ KÉO HÓA ĐƠN MỚI TỪ EINVOICE.COM.VN NGAY",
                COLOR_TEAL, Color.WHITE);
        btnRunPull.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lpPull = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lpPull.topMargin = dp(10);
        btnRunPull.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int idx = spTarget.getSelectedItemPosition();
                String targetComp = idx == 1 ? "AN_NGUYEN" : (idx == 2 ? "NAM_THANH" : "ALL");
                triggerDirectEinvoicePull(
                        targetComp,
                        etFrom.getText().toString().trim(),
                        etTo.getText().toString().trim());
            }
        });
        syncCard.addView(btnRunPull, lpPull);

        Button btnCfg = createActionBtn(
                "🔐 Cấu Hình Tài Khoản E-Invoice 2 Công Ty (ANMEINV1)",
                Color.parseColor("#F5F3FF"), COLOR_PURPLE);
        btnCfg.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lpCfg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lpCfg.topMargin = dp(8);
        btnCfg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDualDirectConfigDialog();
            }
        });
        syncCard.addView(btnCfg, lpCfg);
        contentHost.addView(syncCard);

        LinearLayout recCard = createCard();
        TextView tvRecHdr = new TextView(this);
        tvRecHdr.setTextColor(COLOR_NAVY);
        tvRecHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvRecHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvRecHdr.setText("🔗 2. Đối Soát Liên Thông Danh Bạ · Ngân Hàng · Thương Vụ");
        recCard.addView(tvRecHdr);

        TextView tvRecSub = new TextView(this);
        tvRecSub.setTextColor(COLOR_TEXT_MUTED);
        tvRecSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvRecSub.setPadding(0, dp(4), 0, dp(10));
        tvRecSub.setText("Tự động cập nhật người mua vào Customer_Directory, khớp báo Có ACB 359061018 & MB 363155969 để đánh dấu PAID_BANK, và gắn Số Hợp đồng vào Deal_Projects_PnL.");
        recCard.addView(tvRecSub);

        Button btnReconcile = createActionBtn(
                "🔗 CHẠY ĐỐI SOÁT LIÊN THÔNG ERP (" + companyScope + ")",
                COLOR_GREEN, Color.WHITE);
        btnReconcile.setEnabled(!busyInFlight);
        btnReconcile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerReconcileWithErp();
            }
        });
        recCard.addView(btnReconcile, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        contentHost.addView(recCard);

        if (lastAnalyticsJson != null) {
            JSONArray logs = lastAnalyticsJson.optJSONArray("syncLogs");
            if (logs != null && logs.length() > 0) {
                LinearLayout logCard = createCard();
                TextView tvLogHdr = new TextView(this);
                tvLogHdr.setTextColor(COLOR_NAVY);
                tvLogHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
                tvLogHdr.setTypeface(Typeface.DEFAULT_BOLD);
                tvLogHdr.setText("📜 Nhật Ký Đồng Bộ Sổ E-Invoice Gần Nhất");
                logCard.addView(tvLogHdr);

                int take = Math.min(logs.length(), 10);
                for (int i = 0; i < take; i++) {
                    JSONObject lg = logs.optJSONObject(i);
                    if (lg == null) {
                        continue;
                    }
                    TextView tvLg = new TextView(this);
                    tvLg.setTextColor(COLOR_TEXT_DARK);
                    tvLg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
                    tvLg.setPadding(0, dp(5), 0, 0);
                    tvLg.setText("• [" + lg.optString("timestamp", "") + "] "
                            + lg.optString("companyId", "") + " (" + lg.optString("sourceMode", "") + "): +"
                            + lg.optInt("addedCount", 0) + " mới, ~" + lg.optInt("updatedCount", 0)
                            + " cập nhật · " + formatVnd(lg.optLong("totalInclVatVnd", 0L)));
                    logCard.addView(tvLg);
                }
                contentHost.addView(logCard);
            }
        }
    }

    // =========================================================================
    // CAC LUONG GOI RPC MAY CHU WEBSCRIPT v8.6 / v8.6.5
    // =========================================================================
    private void fetchAnalyticsFromServer(final boolean showSpinner) {
        if (busyInFlight) {
            return;
        }
        if (showSpinner) {
            setBusy(true, "⏳ Đang tải Sổ Doanh thu E-Invoice (2023–2026)...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject flt = buildCurrentAnalyticsFilterJson();
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.getEinvoiceSalesAnalytics(EinvoiceSalesMobileActivity.this, flt);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showSpinner) {
                            setBusy(false, "");
                        }
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            lastAnalyticsJson = out.dataObj;
                            tvBanner.setVisibility(View.GONE);
                            renderCurrentTab();
                        } else {
                            showBanner("Lỗi tải phân tích E-Invoice: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private JSONObject buildCurrentAnalyticsFilterJson() {
        JSONObject flt = new JSONObject();
        try {
            flt.put("companyId", companyScope);
            flt.put("excludeInterCompany", excludeInterCompany);
            flt.put("fiscalYear", selectedYear);
            flt.put("vatMode", selectedVatMode);
            flt.put("search", searchQuery);
        } catch (JSONException ignored) {
        }
        return flt;
    }

    private void exportAndShareSalesCsv() {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "⏳ Đang kết xuất CSV UTF-8 BOM bảo toàn số 0 đầu...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out = V86RpcBridgeClient.exportEinvoiceSalesCsv(
                        EinvoiceSalesMobileActivity.this, buildCurrentAnalyticsFilterJson());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            String fn = out.dataObj.optString("fileName", "SoDoanhThu_EInvoice.csv");
                            String csv = out.dataObj.optString("csvContent", "");
                            try {
                                ApkFileProvider.writeAndShareDocument(
                                        EinvoiceSalesMobileActivity.this,
                                        fn,
                                        "text/csv",
                                        csv.getBytes(StandardCharsets.UTF_8),
                                        "Chia sẻ Báo cáo CSV: " + fn
                                );
                            } catch (IOException ex) {
                                Intent send = new Intent(Intent.ACTION_SEND);
                                send.setType("text/csv");
                                send.putExtra(Intent.EXTRA_SUBJECT, fn);
                                send.putExtra(Intent.EXTRA_TEXT, csv);
                                startActivity(Intent.createChooser(send, "Chia sẻ Báo cáo CSV: " + fn));
                            }
                        } else {
                            showBanner("Lỗi xuất CSV: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void openXlsxDocumentPicker() {
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(pick, REQ_PICK_EINVOICE_XLSX);
        } catch (RuntimeException ex) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("*/*");
            startActivityForResult(fallback, REQ_PICK_EINVOICE_XLSX);
        }
    }

    private void handleIncomingSharedXlsxIfAny(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (stream != null) {
            List<Uri> single = new ArrayList<Uri>();
            single.add(stream);
            currentTab = TAB_IMPORT_XLSX;
            refreshPillsAndTabs();
            previewPickedXlsxUris(single);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_EINVOICE_XLSX && resultCode == RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<Uri>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    if (clip.getItemAt(i).getUri() != null) {
                        uris.add(clip.getItemAt(i).getUri());
                    }
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (!uris.isEmpty()) {
                previewPickedXlsxUris(uris);
            }
        }
    }

    private void previewPickedXlsxUris(final List<Uri> uris) {
        setBusy(true, "⏳ Đang bóc tách & kiểm tra đối soát vi sai (" + uris.size() + " tệp .xlsx)...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                stagedXlsxList.clear();
                String fallbackComp = "ALL".equals(companyScope) ? "AN_NGUYEN" : companyScope;
                for (Uri u : uris) {
                    try {
                        String fn = queryFileName(u);
                        byte[] bytes = readUriBytes(u);
                        String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                        StagedXlsxReport rep = new StagedXlsxReport(fn, b64);

                        V86RpcBridgeClient.RpcOutcome prev = V86RpcBridgeClient.previewEinvoiceSalesXlsx(
                                EinvoiceSalesMobileActivity.this, fallbackComp, fn, b64);
                        if (prev.ok && prev.dataObj != null) {
                            JSONObject d = prev.dataObj;
                            rep.previewReady = true;
                            rep.detectedCompanyId = d.optString("companyId", fallbackComp);
                            rep.periodText = d.optString("periodText", "");
                            rep.lineCount = d.optInt("lineCount", 0);
                            rep.invoiceCount = d.optInt("invoiceCount", 0);
                            JSONObject tot = d.optJSONObject("totals");
                            if (tot != null) {
                                rep.preTaxVnd = tot.optLong("preTaxVnd", 0L);
                                rep.vatVnd = tot.optLong("vatVnd", 0L);
                                rep.totalInclVatVnd = tot.optLong("totalInclVatVnd", 0L);
                                rep.footerFound = tot.optBoolean("footerFound", false);
                                rep.totalDiffVnd = tot.optLong("totalDiffVnd", 0L);
                            }
                            JSONObject df = d.optJSONObject("diff");
                            if (df != null) {
                                rep.newCount = df.optInt("newCount", 0);
                                rep.changedCount = df.optInt("statusOrValueChangedCount", 0);
                                rep.unchangedCount = df.optInt("unchangedCount", 0);
                                JSONArray samples = df.optJSONArray("changedSamples");
                                if (samples != null && samples.length() > 0) {
                                    rep.changedSamplesText = samples.optString(0, "");
                                }
                            }
                        } else {
                            rep.statusNote = "❌ Lỗi đọc tệp: " + prev.errorMessage;
                        }
                        stagedXlsxList.add(rep);
                    } catch (IOException ex) {
                        StagedXlsxReport errRep = new StagedXlsxReport("Bao_Cao_Loi.xlsx", "");
                        errRep.statusNote = "❌ " + ex.getMessage();
                        stagedXlsxList.add(errRep);
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        showBanner("✓ Đã kiểm tra vi sai xong! Hãy rà soát kết quả và bấm Lưu Upsert.", false);
                        renderCurrentTab();
                    }
                });
            }
        });
    }

    private void executeImportAllStagedXlsx() {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "🚀 Đang Upsert dữ liệu vào sổ Sales_Invoices_Master...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                int totalAdded = 0;
                int totalUpdated = 0;
                for (StagedXlsxReport rep : stagedXlsxList) {
                    if (!rep.previewReady || rep.importedOk) {
                        continue;
                    }
                    V86RpcBridgeClient.RpcOutcome out = V86RpcBridgeClient.importEinvoiceSalesXlsx(
                            EinvoiceSalesMobileActivity.this,
                            rep.detectedCompanyId,
                            rep.fileName,
                            rep.base64Data
                    );
                    if (out.ok && out.dataObj != null) {
                        rep.importedOk = true;
                        int add = out.dataObj.optInt("addedCount", rep.newCount);
                        int upd = out.dataObj.optInt("updatedCount", rep.changedCount);
                        totalAdded += add;
                        totalUpdated += upd;
                        rep.statusNote = "✅ Đã lưu sổ Master (+" + add + " mới, ~" + upd + " cập nhật)";
                    } else {
                        rep.statusNote = "❌ Lỗi lưu: " + out.errorMessage;
                    }
                }
                final int fAdd = totalAdded;
                final int fUpd = totalUpdated;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        showBanner("✅ Đã đồng bộ hoàn tất vào Sales_Invoices_Master (+" + fAdd + " HĐ mới, ~" + fUpd + " cập nhật)!", false);
                        renderCurrentTab();
                        fetchAnalyticsFromServer(false);
                    }
                });
            }
        });
    }

    private void triggerDirectEinvoicePull(
            final String targetCompany,
            final String fromDateIso,
            final String toDateIso) {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "⚡ Đang đăng nhập einvoice.com.vn & kéo hóa đơn (" + targetCompany + ")...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out = V86RpcBridgeClient.runDirectEinvoiceSync(
                        EinvoiceSalesMobileActivity.this, targetCompany, fromDateIso, toDateIso);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            JSONObject an = out.dataObj.optJSONObject("analytics");
                            if (an != null) {
                                lastAnalyticsJson = an;
                            }
                            JSONArray resArr = out.dataObj.optJSONArray("results");
                            StringBuilder msg = new StringBuilder("✅ Kết quả Direct Sync:");
                            if (resArr != null) {
                                for (int i = 0; i < resArr.length(); i++) {
                                    JSONObject r = resArr.optJSONObject(i);
                                    if (r != null) {
                                        msg.append("\n• ").append(r.optString("companyId", ""))
                                                .append(": ").append(r.optString("message",
                                                r.optBoolean("ok") ? ("+" + r.optInt("addedCount", 0) + " HĐ mới") : r.optString("error", "")));
                                    }
                                }
                            }
                            showBanner(msg.toString(), false);
                            renderCurrentTab();
                        } else {
                            showBanner("Thông báo Direct Sync: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void openDualDirectConfigDialog() {
        setBusy(true, "⏳ Đang tải cấu hình tài khoản E-Invoice 2 pháp nhân...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.getDualEinvoiceDirectConfig(EinvoiceSalesMobileActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (!out.ok || out.dataObj == null) {
                            showBanner("Không tải được cấu hình: " + out.errorMessage, true);
                            return;
                        }
                        showDualDirectConfigModal(out.dataObj);
                    }
                });
            }
        });
    }

    private void showDualDirectConfigModal(JSONObject cfg) {
        JSONObject anm = cfg.optJSONObject("AN_NGUYEN");
        JSONObject nti = cfg.optJSONObject("NAM_THANH");

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etAnmUser = createInput("Tên đăng nhập An Nguyên (0317818605)");
        etAnmUser.setText(anm != null ? anm.optString("userId", "") : "");
        final EditText etAnmPwd = createInput(anm != null && anm.optBoolean("hasPassword")
                ? "Đã lưu mã hóa ANMEINV1 (Để trống nếu giữ nguyên)" : "Mật khẩu einvoice.com.vn An Nguyên");
        etAnmPwd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        box.addView(createLabel("🏥 1. Tài khoản E-Invoice AN NGUYÊN (0317818605):"));
        box.addView(etAnmUser);
        box.addView(etAnmPwd);

        final EditText etNtiUser = createInput("Tên đăng nhập Nam Thanh (0318438162)");
        etNtiUser.setText(nti != null ? nti.optString("userId", "") : "");
        final EditText etNtiPwd = createInput(nti != null && nti.optBoolean("hasPassword")
                ? "Đã lưu mã hóa ANMEINV1 (Để trống nếu giữ nguyên)" : "Mật khẩu einvoice.com.vn Nam Thanh");
        etNtiPwd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        box.addView(createLabel("🌐 2. Tài khoản E-Invoice NAM THANH (0318438162):"));
        box.addView(etNtiUser);
        box.addView(etNtiPwd);

        final CheckBox chkDaily = new CheckBox(this);
        chkDaily.setChecked(cfg.optBoolean("dailyAutoSyncEnabled", false));
        chkDaily.setText("Bật Trigger tự động đồng bộ hằng ngày trên Cloud");
        box.addView(chkDaily);

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("🔐 Cấu Hình Direct Sync E-Invoice")
                .setView(sv)
                .setPositiveButton("💾 Lưu Mã Hóa", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final JSONObject saveObj = new JSONObject();
                        try {
                            JSONObject aObj = new JSONObject();
                            aObj.put("userId", etAnmUser.getText().toString().trim());
                            String ap = etAnmPwd.getText().toString().trim();
                            if (!ap.isEmpty()) {
                                aObj.put("password", ap);
                            }
                            JSONObject nObj = new JSONObject();
                            nObj.put("userId", etNtiUser.getText().toString().trim());
                            String np = etNtiPwd.getText().toString().trim();
                            if (!np.isEmpty()) {
                                nObj.put("password", np);
                            }
                            saveObj.put("AN_NGUYEN", aObj);
                            saveObj.put("NAM_THANH", nObj);
                            saveObj.put("dailyAutoSyncEnabled", chkDaily.isChecked());
                        } catch (JSONException ignored) {
                        }

                        setBusy(true, "⏳ Đang lưu cấu hình mã hóa ANMEINV1...");
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final V86RpcBridgeClient.RpcOutcome res =
                                        V86RpcBridgeClient.saveDualEinvoiceDirectConfig(EinvoiceSalesMobileActivity.this, saveObj);
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        setBusy(false, "");
                                        if (res.ok) {
                                            showBanner("✓ Đã lưu cấu hình Direct Sync E-Invoice cho 2 pháp nhân!", false);
                                        } else {
                                            showBanner("Lỗi lưu cấu hình: " + res.errorMessage, true);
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

    private void triggerReconcileWithErp() {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "🔗 Đang đối soát Sổ E-Invoice với Danh bạ, Ngân hàng ACB/MB & Thương vụ...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.reconcileEinvoiceWithErp(EinvoiceSalesMobileActivity.this, companyScope);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            JSONObject an = out.dataObj.optJSONObject("analytics");
                            if (an != null) {
                                lastAnalyticsJson = an;
                            }
                            int cSync = out.dataObj.optInt("custSynced", 0);
                            int bMatch = out.dataObj.optInt("bankMatched", 0);
                            int dLink = out.dataObj.optInt("dealLinked", 0);
                            showBanner("✅ Đối soát hoàn tất: Đồng bộ " + cSync + " khách hàng · Khớp gạch nợ NH "
                                    + bMatch + " hóa đơn · Gắn " + dLink + " thương vụ P&L!", false);
                            renderCurrentTab();
                        } else {
                            showBanner("Lỗi đối soát ERP: " + out.errorMessage, true);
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

    private String queryFileName(Uri uri) {
        String name = "";
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(uri, null, null, null, null);
                if (c != null && c.moveToFirst()) {
                    int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        name = c.getString(idx);
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (c != null) {
                    c.close();
                }
            }
        }
        return (name == null || name.trim().isEmpty()) ? "Bao_Cao_Ban_Hang.xlsx" : name.trim();
    }

    private byte[] readUriBytes(Uri uri) throws IOException {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) {
            throw new IOException("Không mở được tệp Excel đã chọn.");
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
                if (bos.size() > MAX_XLSX_BYTES) {
                    throw new IOException("Tệp Excel vượt quá giới hạn 14 MB.");
                }
            }
            return bos.toByteArray();
        } finally {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }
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

    private Button createScopePill(String label) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        return b;
    }

    private void styleScopePill(Button b, boolean active) {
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
