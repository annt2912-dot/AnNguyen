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
import android.util.Base64;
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

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trung tam Kho Hop Dong 3 Tang, Tron Mau Word Kho A4 Da Dong Hang (.docx chia se Zalo),
 * Ho So Thau e-GP (4 Mat xich) & Lai Gop Thuong Vu Deal P&L (v1.5.0_Official Build 9).
 * - Dong bo toan trinh voi ERP_2B_ContractDossierWordEgp.gs & ERP_3A_OpsWave123_Executive.gs.
 * - Tuan thu phan quyen RBAC: an Tab Lai gop Thuong vu doi voi tai khoan CSKH / TECHNICIAN / VIEWER.
 */
public class WordContractAndDealActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final String EXTRA_INITIAL_COMPANY = "extra_initial_company";

    public static final int TAB_DOSSIERS_EGP = 0;
    public static final int TAB_WORD_A4 = 1;
    public static final int TAB_DEAL_PNL = 2;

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

    private static final String[] TEMPLATE_CODES = new String[]{
            "TPL_HDMB_TBYT",
            "TPL_PHU_LUC_HD",
            "TPL_BBNT_BG",
            "TPL_BBDCCN",
            "TPL_BAO_GIA"
    };

    private static final String[] TEMPLATE_LABELS_VI = new String[]{
            "📄 1. Hợp đồng Mua bán TBYT / Phần mềm (A4)",
            "📎 2. Phụ lục Hợp đồng (Tham chiếu HĐ gốc)",
            "✅ 3. Biên bản Bàn giao & Nghiệm thu (BBNT)",
            "🤝 4. Biên bản Đối chiếu & Xác nhận Công nợ",
            "💼 5. Bảng Báo giá Thiết bị / Phần mềm (A4)"
    };

    private static final String[] VAT_CODES = new String[]{
            "VAT_5", "KCT", "VAT_8", "VAT_10"
    };

    private static final String[] VAT_LABELS_VI = new String[]{
            "Thuế GTGT 5% (Thiết bị Y tế)",
            "Không chịu thuế GTGT — KCT (Phần mềm)",
            "Thuế GTGT 8%",
            "Thuế GTGT 10%"
    };

    private static final class WordLineItem {
        String itemName;
        String modelOrigin;
        String unit;
        int qty;
        long unitPrice;

        WordLineItem(String itemName, String modelOrigin, String unit, int qty, long unitPrice) {
            this.itemName = itemName;
            this.modelOrigin = modelOrigin;
            this.unit = unit;
            this.qty = Math.max(1, qty);
            this.unitPrice = Math.max(0L, unitPrice);
        }

        long lineTotal() {
            return (long) qty * unitPrice;
        }
    }

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final List<WordLineItem> wordItems = new ArrayList<WordLineItem>();

    private String activeCompanyId = StaffConfig.ENTITY_AN_NGUYEN;
    private int currentTab = TAB_DOSSIERS_EGP;
    private boolean showEgpChecklistMode = false;
    private String dossierSearchQuery = "";
    private String dealYearFilter = "ALL";
    private boolean busyInFlight = false;

    private JSONObject dossierDashJson = null;
    private JSONObject egpStatusJson = null;
    private JSONObject dealDashJson = null;

    private int draftTplIdx = 0;
    private int draftVatIdx = 0;
    private String draftDocNo = "";
    private String draftSignDate = "";
    private String draftParentContractNo = "";
    private String draftBuyerName = "";
    private String draftBuyerTax = "";
    private String draftBuyerBudget = "";
    private String draftBuyerAddress = "";
    private String draftBuyerRep = "";
    private String draftBuyerRepTitle = "Giám đốc";
    private String draftBuyerPhone = "";
    private String draftBuyerBank = "";
    private String draftPaidVnd = "0";
    private boolean draftArchiveToVault = true;

    private Button btnEntityAnm;
    private Button btnEntityNti;
    private Button btnTabDossiers;
    private Button btnTabWord;
    private Button btnTabDeals;
    private ProgressBar progressBar;
    private TextView tvBanner;
    private LinearLayout contentHost;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null) {
            activeCompanyId = sess.activeEntity;
        }
        Intent intent = getIntent();
        if (intent != null) {
            String initComp = intent.getStringExtra(EXTRA_INITIAL_COMPANY);
            if (initComp != null && !initComp.trim().isEmpty()) {
                activeCompanyId = StaffConfig.normalizeEntityCode(initComp);
            }
            currentTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_DOSSIERS_EGP);
        }

        draftSignDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (wordItems.isEmpty()) {
            wordItems.add(new WordLineItem(
                    "Phần mềm Bảng Thị Lực Số An Nguyên — Gói Nâng cao 1 (PRO1)",
                    "An Nguyên / Việt Nam",
                    "Bộ",
                    1,
                    7_500_000L
            ));
            draftVatIdx = 1; // KCT mac dinh cho mau dau tien
        }

        buildScaffoldUi();
        loadDossiersAndEgpFromServer(true);
        if (sess != null && sess.canAccountingAndEinvoice()) {
            loadDealsPnlFromServer(false);
        }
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
        final boolean canCreateWord = sess != null && sess.canManageDossiers();
        final boolean canSeeDealPnl = sess != null && sess.canAccountingAndEinvoice();

        if (currentTab == TAB_WORD_A4 && !canCreateWord) {
            currentTab = TAB_DOSSIERS_EGP;
        }
        if (currentTab == TAB_DEAL_PNL && !canSeeDealPnl) {
            currentTab = TAB_DOSSIERS_EGP;
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(28));

        // 1. Header Card
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.8f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "📁 Contract Vault · Word A4 · e-GP & Deal P&L"
                : "📁 Kho Hợp Đồng · Trộn Word A4 · Thầu e-GP & P&L");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, dp(9));
        tvSub.setText("Lưu trữ Drive 3 Tầng · Sinh file .DOCX khổ A4 gửi thẳng Zalo · 4 mắt xích e-GP");
        hdr.addView(tvSub);

        LinearLayout entRow = new LinearLayout(this);
        entRow.setOrientation(LinearLayout.HORIZONTAL);

        btnEntityAnm = createEntityPill("🏥 AN NGUYÊN");
        LinearLayout.LayoutParams lpE1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpE1.rightMargin = dp(6);
        btnEntityAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchEntity(StaffConfig.ENTITY_AN_NGUYEN);
            }
        });
        entRow.addView(btnEntityAnm, lpE1);

        btnEntityNti = createEntityPill("🌐 NAM THANH");
        btnEntityNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchEntity(StaffConfig.ENTITY_NAM_THANH);
            }
        });
        entRow.addView(btnEntityNti, new LinearLayout.LayoutParams(0, dp(36), 1f));
        hdr.addView(entRow);
        root.addView(hdr);

        // 2. Tab Strip
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabDossiers = createTabBtn(isEn ? "📁 Vault & e-GP" : "📁 Kho & e-GP");
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        btnTabDossiers.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_DOSSIERS_EGP;
                refreshHeaderAndTabs();
                renderCurrentTab();
            }
        });
        tabBar.addView(btnTabDossiers, lpT1);

        btnTabWord = createTabBtn(isEn ? "✍️ Word A4" : "✍️ Word A4");
        if (canCreateWord) {
            lpT1.rightMargin = dp(5);
            LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (canSeeDealPnl) {
                lpT2.rightMargin = dp(5);
            }
            btnTabWord.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    currentTab = TAB_WORD_A4;
                    refreshHeaderAndTabs();
                    renderCurrentTab();
                }
            });
            tabBar.addView(btnTabWord, lpT2);
        }

        btnTabDeals = createTabBtn(isEn ? "📈 Deal P&L" : "📈 Lãi Gộp P&L");
        if (canSeeDealPnl) {
            if (!canCreateWord) {
                lpT1.rightMargin = dp(5);
            }
            btnTabDeals.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    currentTab = TAB_DEAL_PNL;
                    refreshHeaderAndTabs();
                    if (dealDashJson == null) {
                        loadDealsPnlFromServer(true);
                    } else {
                        renderCurrentTab();
                    }
                }
            });
            tabBar.addView(btnTabDeals, new LinearLayout.LayoutParams(0, dp(40), 1f));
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

        refreshHeaderAndTabs();
        renderCurrentTab();
    }

    private void switchEntity(String nextCompany) {
        activeCompanyId = StaffConfig.normalizeEntityCode(nextCompany);
        SecureSessionStore.updateActiveEntity(this, activeCompanyId);
        refreshHeaderAndTabs();
        loadDossiersAndEgpFromServer(true);
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null && sess.canAccountingAndEinvoice()) {
            loadDealsPnlFromServer(false);
        }
    }

    private void refreshHeaderAndTabs() {
        boolean isAnm = StaffConfig.ENTITY_AN_NGUYEN.equals(activeCompanyId);
        styleEntityPill(btnEntityAnm, isAnm);
        styleEntityPill(btnEntityNti, !isAnm);

        styleTabBtn(btnTabDossiers, currentTab == TAB_DOSSIERS_EGP);
        styleTabBtn(btnTabWord, currentTab == TAB_WORD_A4);
        styleTabBtn(btnTabDeals, currentTab == TAB_DEAL_PNL);
    }

    private void renderCurrentTab() {
        contentHost.removeAllViews();
        if (currentTab == TAB_DOSSIERS_EGP) {
            renderDossiersAndEgpTab();
        } else if (currentTab == TAB_WORD_A4) {
            renderWordGeneratorTab();
        } else {
            renderDealPnlTab();
        }
    }

    // =========================================================================
    // TAB 1: KHO HOP DONG 3 TANG & BO 4 MAT XICH HO SO THAU e-GP
    // =========================================================================
    private void renderDossiersAndEgpTab() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean hideMoney = sess != null && (sess.isFieldTechnicianOnly() || "VIEWER".equals(sess.portalRole));

        LinearLayout topCard = createCard();
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnAllDocs = createActionBtn(
                "📄 Danh Sách Hồ Sơ",
                !showEgpChecklistMode ? COLOR_NAVY : Color.parseColor("#EFF6FF"),
                !showEgpChecklistMode ? Color.WHITE : COLOR_NAVY);
        LinearLayout.LayoutParams lpM1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpM1.rightMargin = dp(6);
        btnAllDocs.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEgpChecklistMode = false;
                renderCurrentTab();
            }
        });
        modeRow.addView(btnAllDocs, lpM1);

        Button btnEgpMode = createActionBtn(
                "🏛 4 Mắt Xích Thầu e-GP",
                showEgpChecklistMode ? COLOR_PURPLE : Color.parseColor("#F5F3FF"),
                showEgpChecklistMode ? Color.WHITE : COLOR_PURPLE);
        btnEgpMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEgpChecklistMode = true;
                renderCurrentTab();
            }
        });
        modeRow.addView(btnEgpMode, new LinearLayout.LayoutParams(0, dp(40), 1f));
        topCard.addView(modeRow);

        if (!showEgpChecklistMode) {
            LinearLayout searchRow = new LinearLayout(this);
            searchRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpSr = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpSr.topMargin = dp(8);
            searchRow.setLayoutParams(lpSr);

            final EditText etQ = createInput("Tìm Số HĐ, Bệnh viện, MST, Tên tệp...");
            etQ.setText(dossierSearchQuery);
            LinearLayout.LayoutParams lpInp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lpInp.rightMargin = dp(6);
            searchRow.addView(etQ, lpInp);

            Button btnFind = createActionBtn("🔍 Lọc", COLOR_TEAL, Color.WHITE);
            btnFind.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dossierSearchQuery = etQ.getText().toString().trim();
                    renderCurrentTab();
                }
            });
            searchRow.addView(btnFind, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
            topCard.addView(searchRow);
        }
        contentHost.addView(topCard);

        if (showEgpChecklistMode) {
            renderEgpChecklistSubView(hideMoney);
            return;
        }

        if (dossierDashJson == null) {
            return;
        }

        JSONObject stats = dossierDashJson.optJSONObject("stats");
        if (stats != null) {
            LinearLayout stCard = createCard();
            TextView tvSt = new TextView(this);
            tvSt.setTextColor(COLOR_NAVY);
            tvSt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
            tvSt.setTypeface(Typeface.DEFAULT_BOLD);
            tvSt.setText("📊 Kho " + activeCompanyId + ": " + stats.optInt("totalDossiers", 0)
                    + " hồ sơ (📘 Word: " + stats.optInt("docxCount", 0)
                    + " · 📕 PDF: " + stats.optInt("pdfCount", 0)
                    + " · 👥 Đối tác: " + stats.optInt("customerCountWithDocs", 0) + ")");
            stCard.addView(tvSt);
            contentHost.addView(stCard);
        }

        JSONArray arr = dossierDashJson.optJSONArray("dossiers");
        if (arr == null || arr.length() == 0) {
            contentHost.addView(buildEmptyCard("Chưa có hồ sơ lưu trong Contract_Dossiers của pháp nhân này."));
            return;
        }

        String qLow = dossierSearchQuery.toLowerCase(Locale.US);
        int shown = 0;
        for (int i = 0; i < arr.length(); i++) {
            final JSONObject d = arr.optJSONObject(i);
            if (d == null) {
                continue;
            }
            if (!qLow.isEmpty()) {
                String hay = (d.optString("docNumber") + " " + d.optString("docTitle") + " "
                        + d.optString("customerName") + " " + d.optString("customerTaxId") + " "
                        + d.optString("fileName")).toLowerCase(Locale.US);
                if (!hay.contains(qLow)) {
                    continue;
                }
            }
            shown++;

            LinearLayout dCard = createCard();
            TextView tvHdr = new TextView(this);
            tvHdr.setTextColor(COLOR_NAVY);
            tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
            tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
            String extIcon = "DOCX".equalsIgnoreCase(d.optString("fileExt")) ? "📘 " : "📕 ";
            tvHdr.setText(extIcon + d.optString("docTitle", d.optString("fileName", "Hồ sơ")));
            dCard.addView(tvHdr);

            TextView tvMeta = new TextView(this);
            tvMeta.setTextColor(COLOR_TEXT_DARK);
            tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvMeta.setPadding(0, dp(4), 0, dp(8));
            StringBuilder sb = new StringBuilder();
            sb.append("• Phân loại: ").append(d.optString("docCategory", ""))
                    .append(" · Số: ").append(d.optString("docNumber", "—"))
                    .append(" · Năm ").append(d.optString("fiscalYear", ""));
            if (!d.optString("customerName", "").isEmpty()) {
                sb.append("\n• Đối tác: ").append(d.optString("customerName"))
                        .append(d.optString("customerTaxId", "").isEmpty() ? "" : (" [" + d.optString("customerTaxId") + "]"));
            }
            if (!hideMoney && d.optLong("contractValueVnd", 0L) > 0L) {
                sb.append("\n• Giá trị: ").append(formatVnd(d.optLong("contractValueVnd", 0L)))
                        .append(" (").append(d.optString("vatMode", "")).append(")");
            }
            tvMeta.setText(sb.toString());
            dCard.addView(tvMeta);

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);

            Button btnRead = createActionBtn("📖 Đọc chữ", Color.parseColor("#EFF6FF"), COLOR_NAVY);
            LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
            lpB1.rightMargin = dp(5);
            btnRead.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openDossierFullTextDialog(d.optString("dossierId", ""), d.optString("fileName", ""));
                }
            });
            actRow.addView(btnRead, lpB1);

            Button btnShareZalo = createActionBtn("📤 Gửi Zalo", Color.parseColor("#ECFDF5"), COLOR_GREEN);
            LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(0, dp(36), 1.05f);
            lpB2.rightMargin = dp(5);
            btnShareZalo.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    downloadAndShareDossierFile(d.optString("dossierId", ""));
                }
            });
            actRow.addView(btnShareZalo, lpB2);

            final String viewUrl = d.optString("fileViewUrl", "");
            if (!viewUrl.isEmpty()) {
                Button btnDrv = createActionBtn("☁️ Drive", Color.parseColor("#F0FDFA"), COLOR_TEAL);
                btnDrv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openExternalUrl(viewUrl);
                    }
                });
                actRow.addView(btnDrv, new LinearLayout.LayoutParams(0, dp(36), 0.85f));
            }

            dCard.addView(actRow);
            contentHost.addView(dCard);
            if (shown >= 60) {
                break;
            }
        }

        if (shown == 0) {
            contentHost.addView(buildEmptyCard("Không tìm thấy hồ sơ khớp từ khóa."));
        }
    }

    private void renderEgpChecklistSubView(boolean hideMoney) {
        if (egpStatusJson == null) {
            contentHost.addView(buildEmptyCard("Đang tải dữ liệu đối chiếu 4 mắt xích e-GP..."));
            return;
        }

        LinearLayout sumCard = createCard();
        sumCard.setBackground(roundedBox(Color.parseColor("#F5F3FF"), 13, COLOR_PURPLE, 1));
        TextView tvHdr = new TextView(this);
        tvHdr.setTextColor(COLOR_PURPLE);
        tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvHdr.setText("🏛 Năng Lực Hợp Đồng Tương Tự e-GP (" + activeCompanyId + ")");
        sumCard.addView(tvHdr);

        TextView tvBody = new TextView(this);
        tvBody.setTextColor(COLOR_TEXT_DARK);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvBody.setPadding(0, dp(4), 0, dp(8));
        String etax = egpStatusJson.optString("latestEtaxDate", "");
        StringBuilder sb = new StringBuilder();
        sb.append("• Bộ HĐ khép kín đủ chứng từ nộp thầu: ").append(egpStatusJson.optInt("readyEgpCount", 0))
                .append(" bộ\n• Hồ sơ pháp lý năm / KQXN thuế: ").append(egpStatusJson.optInt("legalYearDocsCount", 0))
                .append(etax.isEmpty() ? "" : (" (eTax mới nhất: " + etax + ")"));
        if (!hideMoney && egpStatusJson.optLong("maxCompletedSimContractVnd", 0L) > 0L) {
            sb.append("\n• HĐ tương tự hoàn thành lớn nhất: ")
                    .append(formatVnd(egpStatusJson.optLong("maxCompletedSimContractVnd", 0L)))
                    .append("\n  └ ").append(egpStatusJson.optString("maxCompletedSimContractLabel", ""));
        }
        tvBody.setText(sb.toString());
        sumCard.addView(tvBody);

        LinearLayout exportRow = new LinearLayout(this);
        exportRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnDocx = createActionBtn("📘 Xuất Kê Khai .DOCX", COLOR_PURPLE, Color.WHITE);
        btnDocx.setEnabled(!busyInFlight);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp1.rightMargin = dp(6);
        btnDocx.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportEgpDeclarationOrZip(false);
            }
        });
        exportRow.addView(btnDocx, lp1);

        Button btnZip = createActionBtn("📦 Gói Nộp Thầu .ZIP", COLOR_TEAL, Color.WHITE);
        btnZip.setEnabled(!busyInFlight);
        btnZip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportEgpDeclarationOrZip(true);
            }
        });
        exportRow.addView(btnZip, new LinearLayout.LayoutParams(0, dp(40), 1f));
        sumCard.addView(exportRow);
        contentHost.addView(sumCard);

        JSONArray sets = egpStatusJson.optJSONArray("contractSets");
        if (sets == null || sets.length() == 0) {
            contentHost.addView(buildEmptyCard("Chưa có Hợp đồng bán ra (HD_BAN) trong kho để chấm 4 mắt xích e-GP."));
            return;
        }

        int take = Math.min(sets.length(), 40);
        for (int i = 0; i < take; i++) {
            JSONObject s = sets.optJSONObject(i);
            if (s == null) {
                continue;
            }
            boolean eligible = s.optBoolean("egpEligible", false);
            JSONObject b = s.optJSONObject("checklistBadges");
            boolean cMain = b == null || b.optBoolean("mainContract", true);
            boolean cAdd = b != null && b.optBoolean("addenda", false);
            boolean cBbnt = b != null && b.optBoolean("bbnt", false);
            boolean cInv = b != null && b.optBoolean("invoiceOrBank", false);

            LinearLayout card = createCard();
            if (eligible) {
                card.setBackground(roundedBox(COLOR_CARD, 12, COLOR_GREEN, 2));
            }
            TextView tvC = new TextView(this);
            tvC.setTextColor(eligible ? COLOR_GREEN : COLOR_NAVY);
            tvC.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.1f);
            tvC.setTypeface(Typeface.DEFAULT_BOLD);
            tvC.setText((eligible ? "✅ [ĐỦ NỘP THẦU] " : "⏳ ") + s.optString("contractNo", "")
                    + " · " + s.optString("customerName", ""));
            card.addView(tvC);

            TextView tvChk = new TextView(this);
            tvChk.setTextColor(COLOR_TEXT_DARK);
            tvChk.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvChk.setPadding(0, dp(4), 0, 0);
            tvChk.setText((cMain ? "☑ HĐ gốc  " : "☐ HĐ gốc  ")
                    + (cAdd ? ("☑ Phụ lục(" + s.optInt("addendaCount", 0) + ")  ") : "· 0 Phụ lục  ")
                    + (cBbnt ? "☑ BBNT  " : "☐ Thiếu BBNT  ")
                    + (cInv ? "☑ HĐĐT/NH" : "☐ Chờ HĐĐT/NH")
                    + (!hideMoney && s.optLong("contractValueVnd", 0L) > 0L
                    ? ("\n• Giá trị HĐ: " + formatVnd(s.optLong("contractValueVnd", 0L))) : ""));
            card.addView(tvChk);
            contentHost.addView(card);
        }
    }

    // =========================================================================
    // TAB 2: BO TRON HOP DONG WORD KHO A4 DA DONG HANG (.DOCX CHIA SE ZALO)
    // =========================================================================
    private void renderWordGeneratorTab() {
        LinearLayout formCard = createCard();

        TextView tvHdr = new TextView(this);
        tvHdr.setTextColor(COLOR_NAVY);
        tvHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvHdr.setText("✍️ Soạn Văn Bản Pháp Lý Word Khổ A4 (" + activeCompanyId + ")");
        formCard.addView(tvHdr);

        formCard.addView(createLabel("1. Chọn Mẫu Văn Bản Hành Chính Chuẩn Khổ A4:"));
        final Spinner spTpl = createSpinner(TEMPLATE_LABELS_VI);
        spTpl.setSelection(draftTplIdx);
        formCard.addView(spTpl);

        LinearLayout numDateRow = new LinearLayout(this);
        numDateRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpNd = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpNd.topMargin = dp(6);
        numDateRow.setLayoutParams(lpNd);

        final EditText etDocNo = createInput("Số hiệu (Để trống = tự cấp)");
        etDocNo.setText(draftDocNo);
        LinearLayout.LayoutParams lpN = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f);
        lpN.rightMargin = dp(6);
        numDateRow.addView(etDocNo, lpN);

        final EditText etDate = createInput("Ngày ký YYYY-MM-DD");
        etDate.setText(draftSignDate);
        numDateRow.addView(etDate, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f));
        formCard.addView(numDateRow);

        formCard.addView(createLabel("2. Số Hợp Đồng Gốc Tham Chiếu (Dùng cho Phụ lục / BBNT / ĐCCN):"));
        LinearLayout parentRow = new LinearLayout(this);
        parentRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText etParentNo = createInput("VD: 1512/HĐKT/PNT-AN");
        etParentNo.setText(draftParentContractNo);
        LinearLayout.LayoutParams lpPar = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpPar.rightMargin = dp(6);
        parentRow.addView(etParentNo, lpPar);

        Button btnPickParent = createActionBtn("📂 Chọn HĐ Gốc", Color.parseColor("#EFF6FF"), COLOR_NAVY);
        btnPickParent.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, null, null, null, null, null, null, null, null, null);
                showPickParentContractDialog();
            }
        });
        parentRow.addView(btnPickParent, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        formCard.addView(parentRow);

        LinearLayout buyerHdrRow = new LinearLayout(this);
        buyerHdrRow.setOrientation(LinearLayout.HORIZONTAL);
        buyerHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lblBuyer = createLabel("3. Pháp Nhân Bên Mua / Bệnh Viện / Phòng Khám (*):");
        buyerHdrRow.addView(lblBuyer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnPickCustomer = createActionBtn("👥 Chọn Danh Bạ", Color.parseColor("#F0FDFA"), COLOR_TEAL);
        buyerHdrRow.addView(btnPickCustomer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        formCard.addView(buyerHdrRow);

        final EditText etBuyerName = createInput("Tên đầy đủ Bệnh viện / Công ty / Phòng khám (*)");
        etBuyerName.setText(draftBuyerName);
        formCard.addView(etBuyerName);

        LinearLayout taxRow = new LinearLayout(this);
        taxRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTr.topMargin = dp(6);
        taxRow.setLayoutParams(lpTr);

        final EditText etBuyerTax = createInput("MST / CCCD / ĐVQHNS (Giữ số 0 đầu)");
        etBuyerTax.setText(draftBuyerTax);
        LinearLayout.LayoutParams lpTx = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpTx.rightMargin = dp(6);
        taxRow.addView(etBuyerTax, lpTx);

        Button btnLookupTax = createActionBtn("🔍 Tra MST", COLOR_TEAL, Color.WHITE);
        taxRow.addView(btnLookupTax, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        formCard.addView(taxRow);

        final EditText etBuyerAddr = createInput("Địa chỉ đăng ký trụ sở / lắp đặt");
        etBuyerAddr.setText(draftBuyerAddress);
        LinearLayout.LayoutParams lpAd = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpAd.topMargin = dp(6);
        formCard.addView(etBuyerAddr, lpAd);

        LinearLayout repRow = new LinearLayout(this);
        repRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRr.topMargin = dp(6);
        repRow.setLayoutParams(lpRr);

        final EditText etRep = createInput("Người đại diện");
        etRep.setText(draftBuyerRep);
        LinearLayout.LayoutParams lpR1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f);
        lpR1.rightMargin = dp(6);
        repRow.addView(etRep, lpR1);

        final EditText etRepTitle = createInput("Chức vụ (VD: Giám đốc)");
        etRepTitle.setText(draftBuyerRepTitle);
        repRow.addView(etRepTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f));
        formCard.addView(repRow);

        final EditText etPhone = createInput("Số điện thoại liên hệ Bên Mua");
        etPhone.setText(draftBuyerPhone);
        etPhone.setInputType(InputType.TYPE_CLASS_PHONE);
        LinearLayout.LayoutParams lpPh = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpPh.topMargin = dp(6);
        formCard.addView(etPhone, lpPh);

        formCard.addView(createLabel("4. Chế Độ Thuế GTGT & Số Tiền Đã Thanh Toán (nếu Đối chiếu Công nợ):"));
        final Spinner spVat = createSpinner(VAT_LABELS_VI);
        spVat.setSelection(draftVatIdx);
        formCard.addView(spVat);

        final EditText etPaid = createInput("Số tiền Bên Mua đã thanh toán VNĐ (0 nếu lập HĐ mới)");
        etPaid.setInputType(InputType.TYPE_CLASS_NUMBER);
        etPaid.setText(draftPaidVnd);
        LinearLayout.LayoutParams lpPd = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpPd.topMargin = dp(6);
        formCard.addView(etPaid, lpPd);

        final CheckBox chkArchive = new CheckBox(this);
        chkArchive.setChecked(draftArchiveToVault);
        chkArchive.setTextColor(COLOR_TEXT_DARK);
        chkArchive.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        chkArchive.setText("Đồng thời lưu bản lưu trữ vào Kho Google Drive 3 Tầng & Sổ Hợp đồng");
        formCard.addView(chkArchive);

        btnPickCustomer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                showPickCustomerDirectoryDialog();
            }
        });

        btnLookupTax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                triggerAutoTaxLookup(etBuyerTax.getText().toString().trim());
            }
        });

        contentHost.addView(formCard);

        LinearLayout itemsCard = createCard();
        TextView tvItHdr = new TextView(this);
        tvItHdr.setTextColor(COLOR_NAVY);
        tvItHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.6f);
        tvItHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvItHdr.setText("📦 5. Danh Mục Thiết Bị Y Tế / Phần Mềm (" + wordItems.size() + " dòng)");
        itemsCard.addView(tvItHdr);

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpPr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpPr.topMargin = dp(8);
        lpPr.bottomMargin = dp(6);
        presetRow.setLayoutParams(lpPr);

        Button btnAddRow = createActionBtn("➕ Thêm dòng", COLOR_TEAL, Color.WHITE);
        LinearLayout.LayoutParams lpA1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpA1.rightMargin = dp(5);
        btnAddRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                showAddOrEditLineItemDialog(-1);
            }
        });
        presetRow.addView(btnAddRow, lpA1);

        Button btnPresetPm = createActionBtn("⚡ Mẫu PM (KCT)", Color.parseColor("#EFF6FF"), COLOR_NAVY);
        LinearLayout.LayoutParams lpA2 = new LinearLayout.LayoutParams(0, dp(38), 1.05f);
        lpA2.rightMargin = dp(5);
        btnPresetPm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                wordItems.add(new WordLineItem(
                        "Phần mềm Bảng Thị Lực Số An Nguyên — Gói Nâng cao 2 (PRO2 Full Suite)",
                        "An Nguyên / Việt Nam",
                        "Bộ",
                        1,
                        12_000_000L));
                draftVatIdx = 1; // KCT
                renderCurrentTab();
            }
        });
        presetRow.addView(btnPresetPm, lpA2);

        Button btnPresetTbyt = createActionBtn("⚡ Mẫu TBYT (5%)", Color.parseColor("#F0FDFA"), COLOR_TEAL);
        btnPresetTbyt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                wordItems.add(new WordLineItem(
                        "Sinh hiển vi khám mắt nhãn khoa",
                        "RS-5000 / Xuất xứ chính hãng",
                        "Cái",
                        1,
                        457_142_857L));
                draftVatIdx = 0; // VAT 5%
                renderCurrentTab();
            }
        });
        presetRow.addView(btnPresetTbyt, new LinearLayout.LayoutParams(0, dp(38), 1.05f));
        itemsCard.addView(presetRow);

        long subTotal = 0L;
        for (int i = 0; i < wordItems.size(); i++) {
            final int rowIdx = i;
            final WordLineItem it = wordItems.get(i);
            subTotal += it.lineTotal();

            LinearLayout lineBox = new LinearLayout(this);
            lineBox.setOrientation(LinearLayout.VERTICAL);
            lineBox.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, Color.parseColor("#E2E8F0"), 1));
            lineBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams lpLb = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpLb.topMargin = dp(6);
            lineBox.setLayoutParams(lpLb);

            TextView tvLn = new TextView(this);
            tvLn.setTextColor(COLOR_TEXT_DARK);
            tvLn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
            tvLn.setTypeface(Typeface.DEFAULT_BOLD);
            tvLn.setText((i + 1) + ". " + it.itemName
                    + (it.modelOrigin.isEmpty() ? "" : (" [" + it.modelOrigin + "]")));
            lineBox.addView(tvLn);

            LinearLayout btm = new LinearLayout(this);
            btm.setOrientation(LinearLayout.HORIZONTAL);
            btm.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvPrice = new TextView(this);
            tvPrice.setTextColor(COLOR_TEAL);
            tvPrice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvPrice.setText("SL: " + it.qty + " " + it.unit + " × " + formatVnd(it.unitPrice)
                    + " = " + formatVnd(it.lineTotal()));
            btm.addView(tvPrice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView btnEdit = new TextView(this);
            btnEdit.setText("✏️ Sửa");
            btnEdit.setTextColor(COLOR_NAVY);
            btnEdit.setTypeface(Typeface.DEFAULT_BOLD);
            btnEdit.setPadding(dp(8), dp(4), dp(8), dp(4));
            btnEdit.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                    showAddOrEditLineItemDialog(rowIdx);
                }
            });
            btm.addView(btnEdit);

            TextView btnDel = new TextView(this);
            btnDel.setText("🗑 Xóa");
            btnDel.setTextColor(COLOR_RED);
            btnDel.setTypeface(Typeface.DEFAULT_BOLD);
            btnDel.setPadding(dp(6), dp(4), dp(4), dp(4));
            btnDel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                    wordItems.remove(rowIdx);
                    renderCurrentTab();
                }
            });
            btm.addView(btnDel);

            lineBox.addView(btm);
            itemsCard.addView(lineBox);
        }

        String vatCode = VAT_CODES[Math.max(0, Math.min(VAT_CODES.length - 1, draftVatIdx))];
        int vatRate = "VAT_10".equals(vatCode) ? 10 : ("VAT_8".equals(vatCode) ? 8 : ("VAT_5".equals(vatCode) ? 5 : 0));
        long vatAmt = Math.round(subTotal * vatRate / 100.0);
        long grandTot = subTotal + vatAmt;

        TextView tvTotals = new TextView(this);
        tvTotals.setTextColor(COLOR_NAVY);
        tvTotals.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        tvTotals.setTypeface(Typeface.DEFAULT_BOLD);
        tvTotals.setPadding(0, dp(10), 0, dp(10));
        tvTotals.setText("• Cộng trước thuế: " + formatVnd(subTotal)
                + "\n• Tiền thuế GTGT (" + ("KCT".equals(vatCode) ? "KCT" : (vatRate + "%")) + "): " + formatVnd(vatAmt)
                + "\n• TỔNG THANH TOÁN: " + formatVnd(grandTot));
        itemsCard.addView(tvTotals);

        Button btnGenerate = createActionBtn(
                "🚀 SINH FILE WORD A4 (.DOCX) · LƯU DRIVE & GỬI ZALO",
                COLOR_GREEN, Color.WHITE);
        btnGenerate.setEnabled(!busyInFlight);
        btnGenerate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                captureDraftInputs(spTpl, etDocNo, etDate, etParentNo, etBuyerName, etBuyerTax, etBuyerAddr, etRep, etRepTitle, etPhone, spVat, etPaid, chkArchive);
                executeGenerateAndShareWordA4();
            }
        });
        itemsCard.addView(btnGenerate, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        contentHost.addView(itemsCard);
    }

    private void captureDraftInputs(
            Spinner spTpl,
            EditText etDocNo,
            EditText etDate,
            EditText etParentNo,
            EditText etBuyerName,
            EditText etBuyerTax,
            EditText etBuyerAddr,
            EditText etRep,
            EditText etRepTitle,
            EditText etPhone,
            Spinner spVat,
            EditText etPaid,
            CheckBox chkArchive) {
        if (spTpl != null) draftTplIdx = spTpl.getSelectedItemPosition();
        if (etDocNo != null) draftDocNo = etDocNo.getText().toString().trim();
        if (etDate != null) draftSignDate = etDate.getText().toString().trim();
        if (etParentNo != null) draftParentContractNo = etParentNo.getText().toString().trim();
        if (etBuyerName != null) draftBuyerName = etBuyerName.getText().toString().trim();
        if (etBuyerTax != null) draftBuyerTax = etBuyerTax.getText().toString().trim();
        if (etBuyerAddr != null) draftBuyerAddress = etBuyerAddr.getText().toString().trim();
        if (etRep != null) draftBuyerRep = etRep.getText().toString().trim();
        if (etRepTitle != null) draftBuyerRepTitle = etRepTitle.getText().toString().trim();
        if (etPhone != null) draftBuyerPhone = etPhone.getText().toString().trim();
        if (spVat != null) draftVatIdx = spVat.getSelectedItemPosition();
        if (etPaid != null) draftPaidVnd = etPaid.getText().toString().trim();
        if (chkArchive != null) draftArchiveToVault = chkArchive.isChecked();
    }

    private void showAddOrEditLineItemDialog(final int editIdx) {
        WordLineItem existing = (editIdx >= 0 && editIdx < wordItems.size()) ? wordItems.get(editIdx) : null;

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        final EditText etName = createInput("Tên thiết bị y tế / phần mềm (*)");
        final EditText etModel = createInput("Model / Hãng / Nước sản xuất");
        final EditText etUnit = createInput("Đơn vị tính (Cái / Bộ / Gói)");
        final EditText etQty = createInput("Số lượng");
        etQty.setInputType(InputType.TYPE_CLASS_NUMBER);
        final EditText etPrice = createInput("Đơn giá chưa thuế VNĐ");
        etPrice.setInputType(InputType.TYPE_CLASS_NUMBER);

        if (existing != null) {
            etName.setText(existing.itemName);
            etModel.setText(existing.modelOrigin);
            etUnit.setText(existing.unit);
            etQty.setText(String.valueOf(existing.qty));
            etPrice.setText(String.valueOf(existing.unitPrice));
        } else {
            etUnit.setText("Cái");
            etQty.setText("1");
        }

        box.addView(createLabel("1. Tên hàng hóa / thiết bị (*):"));
        box.addView(etName);
        box.addView(createLabel("2. Model / Ký hiệu / Xuất xứ:"));
        box.addView(etModel);
        box.addView(createLabel("3. Đơn vị tính:"));
        box.addView(etUnit);
        box.addView(createLabel("4. Số lượng:"));
        box.addView(etQty);
        box.addView(createLabel("5. Đơn giá trước thuế (VNĐ):"));
        box.addView(etPrice);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle(existing != null ? "✏️ Sửa Dòng Hàng Hóa" : "➕ Thêm Dòng Hàng Hóa")
                .setView(sv)
                .setPositiveButton("💾 Lưu dòng", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String nm = etName.getText().toString().trim();
                        if (nm.isEmpty()) {
                            Toast.makeText(WordContractAndDealActivity.this,
                                    "Vui lòng nhập Tên hàng hóa.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        int q = 1;
                        long pr = 0L;
                        try {
                            q = Math.max(1, Integer.parseInt(etQty.getText().toString().replaceAll("[^0-9]", "")));
                        } catch (NumberFormatException ignored) {
                        }
                        try {
                            pr = Math.max(0L, Long.parseLong(etPrice.getText().toString().replaceAll("[^0-9]", "")));
                        } catch (NumberFormatException ignored) {
                        }
                        WordLineItem next = new WordLineItem(
                                nm,
                                etModel.getText().toString().trim(),
                                etUnit.getText().toString().trim().isEmpty() ? "Cái" : etUnit.getText().toString().trim(),
                                q,
                                pr
                        );
                        if (editIdx >= 0 && editIdx < wordItems.size()) {
                            wordItems.set(editIdx, next);
                        } else {
                            wordItems.add(next);
                        }
                        renderCurrentTab();
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showPickCustomerDirectoryDialog() {
        JSONArray custs = dossierDashJson != null ? dossierDashJson.optJSONArray("customers") : null;
        if (custs == null || custs.length() == 0) {
            showBanner("Danh bạ Customer_Directory đang trống hoặc chưa tải xong.", true);
            return;
        }
        final int take = Math.min(custs.length(), 80);
        String[] labels = new String[take];
        final JSONObject[] refs = new JSONObject[take];
        for (int i = 0; i < take; i++) {
            JSONObject c = custs.optJSONObject(i);
            refs[i] = c;
            String nm = c != null ? c.optString("legalName", c.optString("shortName", "")) : "";
            String tx = c != null ? c.optString("taxId", "") : "";
            labels[i] = nm + (tx.isEmpty() ? "" : (" [" + tx + "]"));
        }

        new AlertDialog.Builder(this)
                .setTitle("👥 Chọn Đối Tác Từ Customer_Directory")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        JSONObject picked = refs[which];
                        if (picked != null) {
                            draftBuyerName = picked.optString("legalName", picked.optString("shortName", ""));
                            draftBuyerTax = picked.optString("taxId", "");
                            draftBuyerBudget = picked.optString("budgetCode", "");
                            draftBuyerAddress = picked.optString("address", "");
                            draftBuyerRep = picked.optString("repName", "");
                            draftBuyerRepTitle = picked.optString("repTitle", "Giám đốc");
                            draftBuyerPhone = picked.optString("phone", "");
                            draftBuyerBank = picked.optString("bankAccount", "");
                            renderCurrentTab();
                        }
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void showPickParentContractDialog() {
        JSONArray docs = dossierDashJson != null ? dossierDashJson.optJSONArray("dossiers") : null;
        if (docs == null || docs.length() == 0) {
            showBanner("Chưa có Hợp đồng gốc trong kho để tham chiếu.", true);
            return;
        }
        final List<JSONObject> mainHds = new ArrayList<JSONObject>();
        for (int i = 0; i < docs.length(); i++) {
            JSONObject d = docs.optJSONObject(i);
            if (d != null && "HD_BAN".equalsIgnoreCase(d.optString("docCategory"))) {
                mainHds.add(d);
            }
            if (mainHds.size() >= 60) {
                break;
            }
        }
        if (mainHds.isEmpty()) {
            showBanner("Chưa có Hợp đồng bán ra (HD_BAN) trong kho.", true);
            return;
        }
        String[] labels = new String[mainHds.size()];
        for (int i = 0; i < mainHds.size(); i++) {
            JSONObject d = mainHds.get(i);
            labels[i] = d.optString("docNumber", d.optString("dossierId"))
                    + " — " + d.optString("customerName", "");
        }
        new AlertDialog.Builder(this)
                .setTitle("📂 Chọn Hợp Đồng Gốc Tham Chiếu")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        JSONObject d = mainHds.get(which);
                        draftParentContractNo = d.optString("docNumber", "");
                        if (draftBuyerName.isEmpty()) {
                            draftBuyerName = d.optString("customerName", "");
                        }
                        if (draftBuyerTax.isEmpty()) {
                            draftBuyerTax = d.optString("customerTaxId", "");
                        }
                        renderCurrentTab();
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void triggerAutoTaxLookup(final String rawTax) {
        if (busyInFlight || rawTax.isEmpty()) {
            showBanner("Vui lòng nhập Mã số thuế / Mã ĐVQHNS để tra cứu.", true);
            return;
        }
        setBusy(true, "🔍 Đang tra cứu thông tin Pháp nhân theo mã " + rawTax + "...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.lookupTaxIdAuto(WordContractAndDealActivity.this, rawTax, true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null && out.dataObj.optBoolean("found", false)) {
                            JSONObject p = out.dataObj.optJSONObject("partner");
                            if (p != null) {
                                draftBuyerTax = out.dataObj.optString("normalizedCode", rawTax);
                                draftBuyerName = p.optString("legalName", draftBuyerName);
                                draftBuyerAddress = p.optString("address", draftBuyerAddress);
                                draftBuyerBudget = p.optString("budgetCode", draftBuyerBudget);
                                if (!p.optString("repName", "").isEmpty()) {
                                    draftBuyerRep = p.optString("repName");
                                }
                                if (!p.optString("phone", "").isEmpty()) {
                                    draftBuyerPhone = p.optString("phone");
                                }
                                showBanner("✓ Đã điền tự động Pháp nhân từ " + p.optString("sourceLabel", "Danh bạ"), false);
                                renderCurrentTab();
                            }
                        } else {
                            String msg = out.dataObj != null
                                    ? out.dataObj.optString("message", "Chưa có sẵn trong Danh bạ nội bộ — bạn có thể gõ tên mới, hệ thống sẽ tự lưu.")
                                    : out.errorMessage;
                            showBanner(msg, true);
                        }
                    }
                });
            }
        });
    }

    private void executeGenerateAndShareWordA4() {
        if (busyInFlight) {
            return;
        }
        if (draftBuyerName.isEmpty()) {
            showBanner("Vui lòng nhập Tên Pháp nhân Bên Mua / Bệnh viện.", true);
            return;
        }

        final JSONObject payload = new JSONObject();
        try {
            payload.put("companyId", activeCompanyId);
            payload.put("templateCode", TEMPLATE_CODES[Math.max(0, draftTplIdx)]);
            payload.put("docNumber", draftDocNo);
            payload.put("signDate", draftSignDate);
            payload.put("parentContractNo", draftParentContractNo);
            payload.put("customerName", draftBuyerName);
            payload.put("customerTaxId", draftBuyerTax);
            payload.put("customerBudgetCode", draftBuyerBudget);
            payload.put("customerAddress", draftBuyerAddress);
            payload.put("customerRepName", draftBuyerRep);
            payload.put("customerRepTitle", draftBuyerRepTitle);
            payload.put("customerPhone", draftBuyerPhone);
            payload.put("customerBankAccount", draftBuyerBank);
            payload.put("vatMode", VAT_CODES[Math.max(0, draftVatIdx)]);
            long paid = 0L;
            try {
                paid = Long.parseLong(draftPaidVnd.replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
            }
            payload.put("paidAmountVnd", paid);
            payload.put("archiveToVault", draftArchiveToVault);

            JSONArray itemsArr = new JSONArray();
            for (WordLineItem it : wordItems) {
                JSONObject row = new JSONObject();
                row.put("itemName", it.itemName);
                row.put("modelOrigin", it.modelOrigin);
                row.put("unit", it.unit);
                row.put("qty", it.qty);
                row.put("unitPrice", it.unitPrice);
                itemsArr.put(row);
            }
            payload.put("items", itemsArr);
        } catch (JSONException ignored) {
        }

        setBusy(true, "🚀 Đang trộn văn bản Word Khổ A4 (.docx) & lưu Kho Google Drive...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.generateAndArchiveWordContractA4(WordContractAndDealActivity.this, payload);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null && out.dataObj.optBoolean("ok", false)) {
                            JSONObject dash = out.dataObj.optJSONObject("dashboard");
                            if (dash != null) {
                                dossierDashJson = dash;
                            }
                            String fn = out.dataObj.optString("fileName", "HopDong_AnNguyen_A4.docx");
                            String mime = out.dataObj.optString("mimeType",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
                            String b64 = out.dataObj.optString("base64Data", "");
                            String arcId = out.dataObj.optString("archivedDossierId", "");

                            showBanner("✅ Đã tạo " + fn + (arcId.isEmpty() ? "" : (" (Đã lưu Drive: " + arcId + ")")), false);
                            if (!b64.isEmpty()) {
                                try {
                                    byte[] docxBytes = Base64.decode(b64, Base64.DEFAULT);
                                    ApkFileProvider.writeAndShareDocument(
                                            WordContractAndDealActivity.this,
                                            fn,
                                            mime,
                                            docxBytes,
                                            "Gửi Hợp đồng Word A4 qua Zalo / Email"
                                    );
                                } catch (IOException | IllegalArgumentException ex) {
                                    showBanner("Đã lưu Kho Drive nhưng lỗi mở chia sẻ tệp: " + ex.getMessage(), true);
                                }
                            }
                        } else {
                            showBanner("Lỗi sinh văn bản Word A4: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // TAB 3: LAI GOP THUONG VU (DEAL_PROJECTS_PNL)
    // =========================================================================
    private void renderDealPnlTab() {
        LinearLayout topCard = createCard();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnSyncDeals = createActionBtn(
                "🔄 Tự Động Gom Thương Vụ Từ HĐ & Ngân Hàng",
                COLOR_TEAL, Color.WHITE);
        btnSyncDeals.setEnabled(!busyInFlight);
        btnSyncDeals.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerAutoSyncDeals();
            }
        });
        row.addView(btnSyncDeals, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        topCard.addView(row);
        contentHost.addView(topCard);

        if (dealDashJson == null) {
            contentHost.addView(buildEmptyCard("Đang tải dữ liệu Lãi gộp Thương vụ (Deal_Projects_PnL)..."));
            return;
        }

        JSONObject sum = dealDashJson.optJSONObject("summary");
        if (sum != null) {
            LinearLayout sumCard = createCard();
            sumCard.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 13, COLOR_NAVY, 1));

            TextView tvH = new TextView(this);
            tvH.setTextColor(COLOR_NAVY);
            tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.6f);
            tvH.setTypeface(Typeface.DEFAULT_BOLD);
            tvH.setText("📈 Tổng Hợp Lãi Gộp Thương Vụ (" + sum.optInt("activeDealCount", 0) + " dự án)");
            sumCard.addView(tvH);

            TextView tvB = new TextView(this);
            tvB.setTextColor(COLOR_TEXT_DARK);
            tvB.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
            tvB.setLineSpacing(0f, 1.24f);
            tvB.setPadding(0, dp(5), 0, 0);
            tvB.setText("• Tổng giá bán gồm VAT: " + formatVnd(sum.optLong("totalSalesInclVatVnd", 0L))
                    + "\n• Doanh thu thuần chưa VAT: " + formatVnd(sum.optLong("totalSalesNetExclVatVnd", 0L))
                    + "\n• Lãi gộp (Gross Profit): " + formatVnd(sum.optLong("totalGrossProfitVnd", 0L))
                    + " (Biên gộp: " + sum.optDouble("avgGrossMarginPct", 0.0) + "%)"
                    + "\n• Lợi nhuận ròng sau thuế TNDN (ước tính): " + formatVnd(sum.optLong("totalEstNetProfitAfterTaxVnd", 0L))
                    + "\n• Đã thực thu NH: " + formatVnd(sum.optLong("totalCashCollectedVnd", 0L))
                    + "\n• Phải thu KH còn lại: " + formatVnd(sum.optLong("totalReceivableRemainVnd", 0L))
                    + " | Phải trả NCC: " + formatVnd(sum.optLong("totalPayableRemainVnd", 0L)));
            sumCard.addView(tvB);
            contentHost.addView(sumCard);
        }

        JSONArray deals = dealDashJson.optJSONArray("deals");
        if (deals == null || deals.length() == 0) {
            contentHost.addView(buildEmptyCard("Chưa có thương vụ nào trong sổ Deal_Projects_PnL. Hãy bấm nút Tự động gom phía trên."));
            return;
        }

        int take = Math.min(deals.length(), 50);
        for (int i = 0; i < take; i++) {
            JSONObject d = deals.optJSONObject(i);
            if (d == null) {
                continue;
            }
            LinearLayout card = createCard();
            String compIcon = "NAM_THANH".equalsIgnoreCase(d.optString("companyId")) ? "🌐 " : "🏥 ";

            TextView tvTitle = new TextView(this);
            tvTitle.setTextColor(COLOR_NAVY);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setText(compIcon + d.optString("dealCode", "") + " · "
                    + d.optString("dealTitle", d.optString("customerName", "")));
            card.addView(tvTitle);

            TextView tvInfo = new TextView(this);
            tvInfo.setTextColor(COLOR_TEXT_DARK);
            tvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvInfo.setPadding(0, dp(4), 0, 0);
            tvInfo.setText("• Khách hàng: " + d.optString("customerName", "—")
                    + " (" + d.optString("dealStageLabel", "") + ")"
                    + "\n• HĐ Bán: " + formatVnd(d.optLong("salesTotalInclVatVnd", 0L))
                    + " | Giá vốn hiệu dụng: " + formatVnd(d.optLong("effectiveCogsVnd", 0L))
                    + "\n• Lãi gộp: " + formatVnd(d.optLong("grossProfitVnd", 0L))
                    + " (" + d.optDouble("grossMarginPct", 0.0) + "%)"
                    + " · LN sau thuế: " + formatVnd(d.optLong("estNetProfitAfterTaxVnd", 0L))
                    + "\n• Đã thu: " + formatVnd(d.optLong("cashCollectedVnd", 0L))
                    + " · Còn phải thu: " + formatVnd(d.optLong("receivableRemainVnd", 0L)));
            card.addView(tvInfo);
            contentHost.addView(card);
        }
    }

    private void loadDossiersAndEgpFromServer(final boolean showSpinner) {
        if (showSpinner) {
            setBusy(true, "⏳ Đang tải Kho Hợp đồng & Hồ sơ thầu e-GP (" + activeCompanyId + ")...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome dosOut =
                        V86RpcBridgeClient.getContractDossierDashboard(WordContractAndDealActivity.this, activeCompanyId);
                final V86RpcBridgeClient.RpcOutcome egpOut =
                        V86RpcBridgeClient.getEgpSimilarContractsStatus(WordContractAndDealActivity.this, activeCompanyId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showSpinner) {
                            setBusy(false, "");
                        }
                        if (handleSessionError(dosOut)) {
                            return;
                        }
                        if (dosOut.ok && dosOut.dataObj != null) {
                            dossierDashJson = dosOut.dataObj;
                        }
                        if (egpOut.ok && egpOut.dataObj != null) {
                            egpStatusJson = egpOut.dataObj;
                        }
                        tvBanner.setVisibility(View.GONE);
                        renderCurrentTab();
                    }
                });
            }
        });
    }

    private void loadDealsPnlFromServer(final boolean showSpinner) {
        if (showSpinner) {
            setBusy(true, "⏳ Đang tải bảng Lãi gộp Thương vụ (Deal P&L)...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.getDealProjectsPnlDashboard(WordContractAndDealActivity.this, "ALL", dealYearFilter);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (showSpinner) {
                            setBusy(false, "");
                        }
                        if (out.ok && out.dataObj != null) {
                            dealDashJson = out.dataObj;
                            if (currentTab == TAB_DEAL_PNL) {
                                renderCurrentTab();
                            }
                        }
                    }
                });
            }
        });
    }

    private void triggerAutoSyncDeals() {
        if (busyInFlight) {
            return;
        }
        setBusy(true, "🔄 Đang tự động đối chiếu Hợp đồng Bán/Mua & Ngân hàng vào sổ Thương vụ...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.autoSyncDealsFromContractsAndBanks(WordContractAndDealActivity.this, "ALL", dealYearFilter);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (handleSessionError(out)) {
                            return;
                        }
                        if (out.ok && out.dataObj != null) {
                            dealDashJson = out.dataObj.optJSONObject("dashboard") != null
                                    ? out.dataObj.optJSONObject("dashboard") : out.dataObj;
                            showBanner("✅ Đã đồng bộ tự động sổ Lãi gộp Thương vụ!", false);
                            renderCurrentTab();
                        } else {
                            showBanner("Lỗi đồng bộ Thương vụ: " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void openDossierFullTextDialog(final String dossierId, final String title) {
        if (busyInFlight || dossierId.isEmpty()) {
            return;
        }
        setBusy(true, "📖 Đang trích xuất nội dung văn bản...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.getContractDossierDetailAndWordText(WordContractAndDealActivity.this, dossierId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (!out.ok || out.dataObj == null) {
                            showBanner("Không đọc được văn bản: " + out.errorMessage, true);
                            return;
                        }
                        final String fullText = out.dataObj.optString("fullExtractedText", "");
                        new AlertDialog.Builder(WordContractAndDealActivity.this)
                                .setTitle("📖 " + title)
                                .setMessage(fullText.length() > 12000 ? fullText.substring(0, 12000) + "\n..." : fullText)
                                .setPositiveButton("📋 Sao chép chữ", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                        if (cm != null) {
                                            cm.setPrimaryClip(ClipData.newPlainText("WordText", fullText));
                                        }
                                        Toast.makeText(WordContractAndDealActivity.this, "Đã sao chép văn bản.", Toast.LENGTH_SHORT).show();
                                    }
                                })
                                .setNegativeButton("Đóng", null)
                                .show();
                    }
                });
            }
        });
    }

    private void downloadAndShareDossierFile(final String dossierId) {
        if (busyInFlight || dossierId.isEmpty()) {
            return;
        }
        setBusy(true, "📥 Đang tải tệp gốc từ Kho Google Drive để chia sẻ Zalo...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.downloadContractDossierBase64(WordContractAndDealActivity.this, dossierId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (!out.ok || out.dataObj == null) {
                            showBanner("Lỗi tải tệp gốc: " + out.errorMessage, true);
                            return;
                        }
                        try {
                            String fn = out.dataObj.optString("fileName", "HoSo_AnNguyen.docx");
                            String mime = out.dataObj.optString("mimeType", "application/octet-stream");
                            byte[] raw = Base64.decode(out.dataObj.optString("base64Data", ""), Base64.DEFAULT);
                            ApkFileProvider.writeAndShareDocument(
                                    WordContractAndDealActivity.this, fn, mime, raw, "Chia sẻ Hồ sơ qua Zalo / Email");
                        } catch (IOException | IllegalArgumentException ex) {
                            showBanner("Không chia sẻ được tệp: " + ex.getMessage(), true);
                        }
                    }
                });
            }
        });
    }

    private void exportEgpDeclarationOrZip(final boolean asFullZip) {
        if (busyInFlight) {
            return;
        }
        setBusy(true, asFullZip
                ? "📦 Đang gom trọn bộ chứng từ Hợp đồng tương tự & Pháp lý thành tệp .ZIP..."
                : "📘 Đang kết xuất Bảng kê khai Hợp đồng tương tự e-GP khổ A4 (.docx)...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out = asFullZip
                        ? V86RpcBridgeClient.exportEgpBiddingDossierZip(WordContractAndDealActivity.this, activeCompanyId, new JSONArray(), true)
                        : V86RpcBridgeClient.exportEgpSimilarContractsDocxA4(WordContractAndDealActivity.this, activeCompanyId, new JSONArray());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (!out.ok || out.dataObj == null) {
                            showBanner("Thông báo kết xuất e-GP: " + out.errorMessage, true);
                            return;
                        }
                        try {
                            String fn = out.dataObj.optString("fileName", asFullZip ? "HoSoThau_eGP.zip" : "BangKeKhai_eGP.docx");
                            String mime = out.dataObj.optString("mimeType", asFullZip ? "application/zip"
                                    : "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
                            String b64 = out.dataObj.optString("base64Data", out.dataObj.optString("zipBase64", ""));
                            if (!b64.isEmpty()) {
                                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                                ApkFileProvider.writeAndShareDocument(
                                        WordContractAndDealActivity.this, fn, mime, bytes, "Chia sẻ Hồ sơ thầu e-GP");
                            } else if (!out.dataObj.optString("driveFileUrl", "").isEmpty()) {
                                openExternalUrl(out.dataObj.optString("driveFileUrl"));
                            }
                        } catch (IOException | IllegalArgumentException ex) {
                            showBanner("Lỗi mở chia sẻ tệp e-GP: " + ex.getMessage(), true);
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

    private void openExternalUrl(String url) {
        if (url != null && url.startsWith("https://")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (RuntimeException ignored) {
            }
        }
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
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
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
