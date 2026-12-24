package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Tra cuu CSKH & Ky thuat Hien truong (v1.5.0_Official Build 9):
 *   - Tab 1: Requests_Queue (Trang thai yeu cau cap phep & doi may 0d).
 *   - Tab 2: Hop dong Lo (Batch_Contracts) & So Bao hanh Serial TBYT (Equipment_Warranty_Registry).
 *   - Ho tro gui To trinh noi bo xin y kien Giam doc (staff_mobile_escalate) 1 cham.
 */
public class CsTechLookupActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final int TAB_REQUESTS = 0;
    public static final int TAB_WARRANTY_BATCH = 1;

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
    private int currentTab = TAB_REQUESTS;
    private String searchQuery = "";
    private boolean busyInFlight = false;

    private JSONArray requestsArr = new JSONArray();
    private JSONArray batchesArr = new JSONArray();
    private JSONArray warrantiesArr = new JSONArray();

    private Button btnEntityAnm;
    private Button btnEntityNti;
    private Button btnTabReq;
    private Button btnTabWar;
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
        if (getIntent() != null) {
            currentTab = getIntent().getIntExtra(EXTRA_INITIAL_TAB, TAB_REQUESTS);
        }

        buildScaffoldLayout();
        reloadWorkspaceData(true);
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

        // 1. Header
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 14, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "🔍 CS & Field Tech · Queue, Batch & Serial Warranty"
                : "🔍 Tra Cứu CSKH & Kỹ Thuật · Hàng Đợi · Lô · Serial");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, dp(8));
        tvSub.setText("Requests_Queue · Hợp đồng Lô · Sổ Bảo hành Serial TBYT · Trình Giám đốc");
        hdr.addView(tvSub);

        LinearLayout entRow = new LinearLayout(this);
        entRow.setOrientation(LinearLayout.HORIZONTAL);
        btnEntityAnm = createEntityPill("🏥 AN NGUYÊN");
        LinearLayout.LayoutParams lpE1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpE1.rightMargin = dp(6);
        btnEntityAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeEntity = StaffConfig.ENTITY_AN_NGUYEN;
                SecureSessionStore.updateActiveEntity(CsTechLookupActivity.this, activeEntity);
                refreshButtonsUi();
                reloadWorkspaceData(true);
            }
        });
        entRow.addView(btnEntityAnm, lpE1);

        btnEntityNti = createEntityPill("🌐 NAM THANH");
        btnEntityNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeEntity = StaffConfig.ENTITY_NAM_THANH;
                SecureSessionStore.updateActiveEntity(CsTechLookupActivity.this, activeEntity);
                refreshButtonsUi();
                reloadWorkspaceData(true);
            }
        });
        entRow.addView(btnEntityNti, new LinearLayout.LayoutParams(0, dp(36), 1f));
        hdr.addView(entRow);
        root.addView(hdr);

        // 2. Tabs
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTabs = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTabs.topMargin = dp(10);
        tabBar.setLayoutParams(lpTabs);

        btnTabReq = createTabBtn(isEn ? "💻 Requests Queue" : "💻 Hàng Đợi Máy");
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpT1.rightMargin = dp(6);
        btnTabReq.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_REQUESTS;
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabReq, lpT1);

        btnTabWar = createTabBtn(isEn ? "🛡 Serial & Batches" : "🛡 Bảo Hành & Lô");
        btnTabWar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentTab = TAB_WARRANTY_BATCH;
                refreshButtonsUi();
                renderActiveTab();
            }
        });
        tabBar.addView(btnTabWar, new LinearLayout.LayoutParams(0, dp(40), 1f));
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
        styleTabBtn(btnTabReq, currentTab == TAB_REQUESTS);
        styleTabBtn(btnTabWar, currentTab == TAB_WARRANTY_BATCH);
    }

    private void renderActiveTab() {
        contentHost.removeAllViews();

        LinearLayout toolCard = createCard();
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);

        final EditText etQ = createInput("Tìm khách hàng, mã máy, Serial, mã lô...");
        etQ.setText(searchQuery);
        LinearLayout.LayoutParams lpQ = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpQ.rightMargin = dp(6);
        qRow.addView(etQ, lpQ);

        Button btnFind = createActionBtn("🔍 Lọc", COLOR_TEAL, Color.WHITE);
        btnFind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchQuery = etQ.getText().toString().trim();
                renderActiveTab();
            }
        });
        qRow.addView(btnFind, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        toolCard.addView(qRow);

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpQr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpQr.topMargin = dp(8);
        quickRow.setLayoutParams(lpQr);

        Button btnEscalate = createActionBtn("📨 Trình Tờ Trình Giám Đốc", Color.parseColor("#FFFBEB"), COLOR_AMBER);
        LinearLayout.LayoutParams lpE = new LinearLayout.LayoutParams(0, dp(38), 1.15f);
        lpE.rightMargin = dp(6);
        btnEscalate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSubmitEscalationDialog("", "");
            }
        });
        quickRow.addView(btnEscalate, lpE);

        Button btnPhoto = createActionBtn("📸 Chụp BBNT", Color.parseColor("#EFF6FF"), COLOR_NAVY);
        btnPhoto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(CsTechLookupActivity.this, DriveVoucherActivity.class));
            }
        });
        quickRow.addView(btnPhoto, new LinearLayout.LayoutParams(0, dp(38), 0.85f));
        toolCard.addView(quickRow);
        contentHost.addView(toolCard);

        if (currentTab == TAB_REQUESTS) {
            renderRequestsList();
        } else {
            renderWarrantiesAndBatches();
        }
    }

    private void renderRequestsList() {
        String qLow = searchQuery.toLowerCase(Locale.US);
        int shown = 0;
        for (int i = 0; i < requestsArr.length(); i++) {
            final JSONObject it = requestsArr.optJSONObject(i);
            if (it == null) {
                continue;
            }
            String cust = it.optString("customer", "");
            String dev = it.optString("deviceCode", "");
            String reqId = it.optString("reqId", "");
            String st = it.optString("status", "PENDING");
            if (!qLow.isEmpty()) {
                String hay = (cust + " " + dev + " " + reqId + " " + st + " " + it.optString("note")).toLowerCase(Locale.US);
                if (!hay.contains(qLow)) {
                    continue;
                }
            }
            shown++;

            LinearLayout card = createCard();
            TextView tvH = new TextView(this);
            tvH.setTextColor("APPROVED".equalsIgnoreCase(st) ? COLOR_GREEN : COLOR_NAVY);
            tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
            tvH.setTypeface(Typeface.DEFAULT_BOLD);
            tvH.setText(("APPROVED".equalsIgnoreCase(st) ? "🟢 " : "🟡 ") + cust + " · " + it.optString("tier", "PRO1"));
            card.addView(tvH);

            TextView tvB = new TextView(this);
            tvB.setTextColor(COLOR_TEXT_DARK);
            tvB.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvB.setPadding(0, dp(4), 0, dp(6));
            tvB.setText("• Hồ sơ: " + reqId + " (" + st + ")"
                    + (dev.isEmpty() ? "" : ("\n• Mã máy: " + dev))
                    + (it.optString("note", "").isEmpty() ? "" : ("\n• Ghi chú: " + it.optString("note"))));
            card.addView(tvB);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showSubmitEscalationDialog(it.optString("reqId", ""), it.optString("customer", ""));
                }
            });
            contentHost.addView(card);
            if (shown >= 60) {
                break;
            }
        }
        if (shown == 0) {
            contentHost.addView(buildEmptyCard("Chưa có hồ sơ khớp bộ lọc trong Requests_Queue."));
        }
    }

    private void renderWarrantiesAndBatches() {
        String qLow = searchQuery.toLowerCase(Locale.US);
        int shown = 0;

        for (int i = 0; i < warrantiesArr.length(); i++) {
            JSONObject w = warrantiesArr.optJSONObject(i);
            if (w == null) {
                continue;
            }
            String serial = w.optString("serialNumber", w.optString("serialNo", ""));
            String model = w.optString("deviceModel", w.optString("model", ""));
            String cust = w.optString("customerName", "");
            if (!qLow.isEmpty()) {
                String hay = (serial + " " + model + " " + cust + " " + w.optString("warrantyStatus")).toLowerCase(Locale.US);
                if (!hay.contains(qLow)) {
                    continue;
                }
            }
            shown++;
            LinearLayout card = createCard();
            TextView tvH = new TextView(this);
            tvH.setTextColor(COLOR_NAVY);
            tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.1f);
            tvH.setTypeface(Typeface.DEFAULT_BOLD);
            tvH.setText("🛡 S/N: " + (serial.isEmpty() ? "—" : serial) + " · " + model);
            card.addView(tvH);

            TextView tvB = new TextView(this);
            tvB.setTextColor(COLOR_TEXT_DARK);
            tvB.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvB.setPadding(0, dp(4), 0, 0);
            tvB.setText("• Khách hàng: " + cust
                    + "\n• Hạn BH: " + w.optString("warrantyEndDate", "—")
                    + " (" + w.optString("warrantyStatus", "ACTIVE") + ")");
            card.addView(tvB);
            contentHost.addView(card);
            if (shown >= 50) {
                break;
            }
        }

        for (int j = 0; j < batchesArr.length(); j++) {
            JSONObject b = batchesArr.optJSONObject(j);
            if (b == null) {
                continue;
            }
            String code = b.optString("contractCode", "");
            String cust = b.optString("customerName", "");
            if (!qLow.isEmpty()) {
                String hay = (code + " " + cust).toLowerCase(Locale.US);
                if (!hay.contains(qLow)) {
                    continue;
                }
            }
            shown++;
            LinearLayout card = createCard();
            TextView tvH = new TextView(this);
            tvH.setTextColor(COLOR_TEAL);
            tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.1f);
            tvH.setTypeface(Typeface.DEFAULT_BOLD);
            tvH.setText("📦 Hợp Đồng Lô: " + code + " · " + cust);
            card.addView(tvH);

            TextView tvB = new TextView(this);
            tvB.setTextColor(COLOR_TEXT_DARK);
            tvB.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
            tvB.setPadding(0, dp(4), 0, 0);
            tvB.setText("• Đã kích hoạt: " + b.optInt("usedSeats", 0) + " / " + b.optInt("totalSeats", 0)
                    + " máy · Trạng thái: " + b.optString("status", "ACTIVE"));
            card.addView(tvB);
            contentHost.addView(card);
        }

        if (shown == 0) {
            contentHost.addView(buildEmptyCard("Chưa có dữ liệu Bảo hành Serial hoặc Hợp đồng Lô khớp bộ lọc."));
        }
    }

    private void showSubmitEscalationDialog(final String prefillRef, final String prefillCust) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(8));

        final EditText etCust = createInput("Tên Phòng khám / Bệnh viện / Khách hàng");
        etCust.setText(prefillCust);
        final EditText etRef = createInput("Mã hồ sơ / Số Hợp đồng tham chiếu");
        etRef.setText(prefillRef);
        final EditText etNote = createInput("Nội dung đề xuất trình Ban Giám đốc (*)");

        box.addView(etCust);
        box.addView(etRef);
        box.addView(etNote);

        new AlertDialog.Builder(this)
                .setTitle("📨 Trình Tờ Trình Xin Ý Kiến Giám Đốc")
                .setView(box)
                .setPositiveButton("🚀 Gửi Tờ Trình", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String note = etNote.getText().toString().trim();
                        if (note.isEmpty()) {
                            Toast.makeText(CsTechLookupActivity.this, "Vui lòng nhập nội dung đề xuất.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        sendEscalationToServer(etRef.getText().toString().trim(), etCust.getText().toString().trim(), note);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void sendEscalationToServer(final String refId, final String cust, final String note) {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            showBanner("Cần phiên đăng nhập trực tuyến để gửi tờ trình.", true);
            return;
        }
        setBusy(true, "📨 Đang gửi tờ trình lên hộp việc Ban Giám đốc...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
                    req.put("action", "staff_mobile_escalate");
                    req.put("sessionToken", sess.getEffectiveRpcToken());
                    req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(CsTechLookupActivity.this));
                    req.put("companyId", activeEntity);
                    req.put("targetRefId", refId);
                    req.put("customerName", cust);
                    req.put("staffNote", note);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            CsTechLookupActivity.this, req, 25_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "");
                            if (resp != null && resp.optBoolean("ok", false)) {
                                showBanner("✅ Đã gửi tờ trình thành công tới Ban Giám đốc!", false);
                            } else {
                                showBanner("Lỗi gửi tờ trình: " + (resp != null ? resp.optString("error") : ""), true);
                            }
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "");
                            showBanner("Lỗi kết nối: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void reloadWorkspaceData(final boolean showSpinner) {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            return;
        }
        if (showSpinner) {
            setBusy(true, "⏳ Đang tải Hàng đợi yêu cầu, Hợp đồng Lô & Sổ Bảo hành Serial...");
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
                    req.put("action", "staff_fetch_cs_tech_workspace");
                    req.put("sessionToken", sess.getEffectiveRpcToken());
                    req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(CsTechLookupActivity.this));
                    req.put("companyId", activeEntity);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            CsTechLookupActivity.this, req, 30_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (showSpinner) {
                                setBusy(false, "");
                            }
                            if (resp != null && resp.optBoolean("ok", false)) {
                                requestsArr = resp.optJSONArray("requests") != null ? resp.optJSONArray("requests") : new JSONArray();
                                batchesArr = resp.optJSONArray("batches") != null ? resp.optJSONArray("batches") : new JSONArray();
                                warrantiesArr = resp.optJSONArray("warranties") != null ? resp.optJSONArray("warranties") : new JSONArray();
                                tvBanner.setVisibility(View.GONE);
                                renderActiveTab();
                            } else if (showSpinner) {
                                showBanner("Không tải được dữ liệu: " + (resp != null ? resp.optString("error") : ""), true);
                            }
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (showSpinner) {
                                setBusy(false, "");
                                showBanner("Lỗi kết nối: " + ex.getMessage(), true);
                            }
                        }
                    });
                }
            }
        });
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

    private EditText createInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setTextColor(COLOR_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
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
