package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Duyet Mail Cong Ty (@annguyenmed.vn) & Trinh/Duyet Ho So BGD Tren Dien Thoai
 * (Phan 5.1 / Giai doan 5 - v2.0.0 Build 10 - Dong bo WebScript v9.6):
 * - Mo doc nhanh toan bo email trong 15 ngay gan nhat tu DB tam ma hoa StaffLocalVaultDbV96
 *   (mac dinh tai san 15 ngay, ho tro chinh cua so tai san 7 / 15 / 21 / 30 ngay).
 * - Chuyen doi 1 cham giua Hop thu Ca nhan & Hop thu Dung chung N-N (info@, order@, invoice@...).
 * - Tim kiem tuc thi tren bo nho cuc bo + 5 Tab (Hop thu den, Chua doc, Gan sao, Da gui, Trinh & Duyet BGD).
 * - Ban Giam doc / Admin co nut Phe duyet / Tu choi ho so Email 1 cham ngay tren Tab BGD.
 * - Phoi hop truc tiep voi CompanyMailDialogsV96 (Phan 5.2) de mo Trinh doc HTML an toan,
 *   xem dinh kem luu tam 30 ngay, day dinh kem sang 1 Kenh ERP va Soan/Tra loi/Chuyen tiep.
 */
public final class CompanyMailMobileActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_mail_initial_tab";
    public static final String EXTRA_INITIAL_MAILBOX = "extra_mail_initial_box";
    public static final String EXTRA_INITIAL_QUERY = "extra_mail_initial_query";

    public static final int TAB_INBOX = 0;
    public static final int TAB_UNREAD = 1;
    public static final int TAB_STARRED = 2;
    public static final int TAB_SENT = 3;
    public static final int TAB_BGD_APPROVALS = 4;

    static final int REQ_PICK_COMPOSE_ATTACHMENT = 5901;

    static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    static final int COLOR_TEAL = Color.parseColor("#007C92");
    static final int COLOR_GOLD = Color.parseColor("#E6B828");
    static final int COLOR_BG = Color.parseColor("#F2F6F8");
    static final int COLOR_CARD = Color.WHITE;
    static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    static final int COLOR_DANGER = Color.parseColor("#B42318");
    static final int COLOR_WARN = Color.parseColor("#B54708");
    static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    private final ExecutorService mailExecutor = Executors.newSingleThreadExecutor();

    private int activeTab = TAB_INBOX;
    private String selectedMailbox = "ALL";
    private String currentSearchQuery = "";
    private volatile boolean syncInFlight = false;

    private List<StaffLocalVaultDbV96.AssignedMailboxItem> assignedMailboxes =
            new ArrayList<StaffLocalVaultDbV96.AssignedMailboxItem>();

    private TextView tvHeaderSub;
    private Button btnPrefetchWindowChip;
    private ProgressBar progressTop;
    private TextView tvStatusBanner;
    private LinearLayout mailboxChipRow;
    private EditText etSearchMail;
    private final Button[] tabButtons = new Button[5];
    private TextView tvSummaryLine;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(COLOR_NAVY);
        }

        Intent intent = getIntent();
        if (intent != null) {
            int initTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_INBOX);
            if (initTab >= TAB_INBOX && initTab <= TAB_BGD_APPROVALS) {
                activeTab = initTab;
            }
            String initBox = intent.getStringExtra(EXTRA_INITIAL_MAILBOX);
            if (initBox != null && !initBox.trim().isEmpty()) {
                selectedMailbox = initBox.trim().toLowerCase(Locale.US);
            }
            String initQ = intent.getStringExtra(EXTRA_INITIAL_QUERY);
            if (initQ != null) {
                currentSearchQuery = initQ.trim();
            }
        }

        buildPersistentMailScaffold();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(false, null);
            return;
        }
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }

        // 1. Hien thi ngay tu DB tam SQLite 15 ngay khi mo man hinh
        reloadLocalMailAndRenderInstantly(sess);

        // 2. Dong bo ngam cua so 15 ngay phia sau ma khong chan thao tac doc thu
        if (!syncInFlight) {
            triggerMailPrefetch15d(false, false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        SecureSessionStore.markAppBackgroundedNow(this);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && ev.getAction() == MotionEvent.ACTION_DOWN) {
            RelayApiClient.touchSlidingSessionIfNeededAsync(this);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDestroy() {
        mailExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_COMPOSE_ATTACHMENT && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                CompanyMailDialogsV96.handlePickedComposeAttachment(this, mailExecutor, uri);
            }
        }
    }

    void redirectToAuth(boolean clearAll, String message) {
        if (clearAll) {
            SecureSessionStore.clearSessionAndPin(this);
        }
        Intent i = new Intent(this, AuthActivity.class);
        if (message != null && !message.isEmpty()) {
            i.putExtra("auth_notice", message);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    ExecutorService getMailExecutor() {
        return mailExecutor;
    }

    String getSelectedMailbox() {
        return selectedMailbox;
    }

    List<StaffLocalVaultDbV96.AssignedMailboxItem> getAssignedMailboxes() {
        return assignedMailboxes;
    }

    // =========================================================================
    // 1. Khung Giao Dien Co Dinh & Thanh Chuyen Hop Thu / Bo Loc
    // =========================================================================

    private void buildPersistentMailScaffold() {
        final boolean isEn = StaffConfig.isEnglish(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(COLOR_NAVY);
        header.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnBack = new Button(this);
        btnBack.setAllCaps(false);
        btnBack.setText(isEn ? "← Back" : "← Về bàn chính");
        btnBack.setTextColor(Color.WHITE);
        btnBack.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        btnBack.setTypeface(Typeface.DEFAULT_BOLD);
        btnBack.setPadding(dp(10), dp(2), dp(10), dp(2));
        btnBack.setBackground(roundedBox(Color.parseColor("#186182"), 8, Color.parseColor("#3B84A5"), 1));
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topRow.addView(btnBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(isEn ? "  ✉️ Company Mail (@annguyenmed.vn)" : "  ✉️ Mail Công ty (@annguyenmed.vn)");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnPrefetchWindowChip = new Button(this);
        btnPrefetchWindowChip.setAllCaps(false);
        btnPrefetchWindowChip.setTextColor(COLOR_NAVY);
        btnPrefetchWindowChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnPrefetchWindowChip.setTypeface(Typeface.DEFAULT_BOLD);
        btnPrefetchWindowChip.setPadding(dp(9), dp(2), dp(9), dp(2));
        btnPrefetchWindowChip.setBackground(roundedBox(COLOR_GOLD, 8, COLOR_GOLD, 0));
        updatePrefetchChipText();
        btnPrefetchWindowChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPrefetchWindowConfigDialog();
            }
        });
        topRow.addView(btnPrefetchWindowChip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        header.addView(topRow);

        tvHeaderSub = new TextView(this);
        tvHeaderSub.setTextColor(Color.parseColor("#CBE4EE"));
        tvHeaderSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvHeaderSub.setPadding(0, dp(6), 0, dp(6));
        header.addView(tvHeaderSub);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnCompose = new Button(this);
        btnCompose.setAllCaps(false);
        btnCompose.setText(isEn ? "✍️ Compose Email" : "✍️ Soạn thư mới");
        btnCompose.setTextColor(Color.WHITE);
        btnCompose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        btnCompose.setTypeface(Typeface.DEFAULT_BOLD);
        btnCompose.setBackground(roundedBox(COLOR_SUCCESS, 9, Color.parseColor("#6CE9A6"), 1));
        btnCompose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CompanyMailDialogsV96.openComposeOrReplyDialog(CompanyMailMobileActivity.this, "NEW", null);
            }
        });

        Button btnSyncPop3 = new Button(this);
        btnSyncPop3.setAllCaps(false);
        btnSyncPop3.setText(isEn ? "🔄 Pull POP3 & Preload" : "🔄 Kéo thư mới & Tải sẵn");
        btnSyncPop3.setTextColor(Color.WHITE);
        btnSyncPop3.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        btnSyncPop3.setTypeface(Typeface.DEFAULT_BOLD);
        btnSyncPop3.setBackground(roundedBox(COLOR_TEAL, 9, Color.parseColor("#7CD4E3"), 1));
        btnSyncPop3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerMailPrefetch15d(true, true);
            }
        });

        LinearLayout.LayoutParams lpA1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lpA1.rightMargin = dp(6);
        LinearLayout.LayoutParams lpA2 = new LinearLayout.LayoutParams(0, dp(38), 1.15f);
        actionRow.addView(btnCompose, lpA1);
        actionRow.addView(btnSyncPop3, lpA2);
        header.addView(actionRow);
        root.addView(header);

        progressTop = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressTop.setIndeterminate(true);
        progressTop.setVisibility(View.GONE);
        root.addView(progressTop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        tvStatusBanner = new TextView(this);
        tvStatusBanner.setVisibility(View.GONE);
        tvStatusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvStatusBanner.setPadding(dp(14), dp(7), dp(14), dp(7));
        root.addView(tvStatusBanner);

        HorizontalScrollView hsvBox = new HorizontalScrollView(this);
        hsvBox.setHorizontalScrollBarEnabled(false);
        hsvBox.setBackgroundColor(Color.WHITE);
        hsvBox.setPadding(dp(10), dp(8), dp(10), dp(6));
        mailboxChipRow = new LinearLayout(this);
        mailboxChipRow.setOrientation(LinearLayout.HORIZONTAL);
        hsvBox.addView(mailboxChipRow);
        root.addView(hsvBox);

        LinearLayout filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.VERTICAL);
        filterBar.setBackgroundColor(Color.WHITE);
        filterBar.setPadding(dp(12), dp(4), dp(12), dp(8));

        etSearchMail = new EditText(this);
        etSearchMail.setSingleLine(true);
        etSearchMail.setHint(isEn
                ? "🔍 Instant search in cached 15-day mail (subject, sender, content)..."
                : "🔍 Tìm tức thì trong thư tải sẵn (tiêu đề, người gửi, trích đoạn)...");
        etSearchMail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        etSearchMail.setTextColor(COLOR_TEXT_DARK);
        etSearchMail.setPadding(dp(11), dp(7), dp(11), dp(7));
        etSearchMail.setBackground(roundedBox(Color.parseColor("#F5F8FA"), 9, Color.parseColor("#CBD8E0"), 1));
        if (!currentSearchQuery.isEmpty()) {
            etSearchMail.setText(currentSearchQuery);
        }
        etSearchMail.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentSearchQuery = s != null ? s.toString().trim() : "";
                SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(CompanyMailMobileActivity.this);
                if (sess != null) renderActiveTabContent(sess);
            }
        });
        filterBar.addView(etSearchMail, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(39)));

        HorizontalScrollView hsvTabs = new HorizontalScrollView(this);
        hsvTabs.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, dp(8), 0, 0);

        String[] labels = isEn
                ? new String[]{"📥 Inbox", "🔴 Unread", "⭐ Starred", "📤 Sent", "🏛️ BGD Approvals"}
                : new String[]{"📥 Hộp thư đến", "🔴 Chưa đọc", "⭐ Gắn sao", "📤 Đã gửi", "🏛️ Trình & Duyệt BGĐ"};

        for (int i = 0; i < 5; i++) {
            final int tabIdx = i;
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(labels[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            b.setPadding(dp(11), dp(4), dp(11), dp(4));
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = tabIdx;
                    refreshTabStyles();
                    SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(CompanyMailMobileActivity.this);
                    if (sess != null) renderActiveTabContent(sess);
                }
            });
            LinearLayout.LayoutParams lpT = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            lpT.rightMargin = dp(6);
            tabButtons[i] = b;
            tabRow.addView(b, lpT);
        }
        hsvTabs.addView(tabRow);
        filterBar.addView(hsvTabs);
        root.addView(filterBar);

        tvSummaryLine = new TextView(this);
        tvSummaryLine.setTextColor(COLOR_TEXT_MUTED);
        tvSummaryLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvSummaryLine.setPadding(dp(14), dp(6), dp(14), dp(4));
        root.addView(tvSummaryLine);

        ScrollView sv = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(12), dp(4), dp(12), dp(28));
        sv.addView(listContainer);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshTabStyles();
    }

    private void updatePrefetchChipText() {
        if (btnPrefetchWindowChip == null) return;
        boolean isEn = StaffConfig.isEnglish(this);
        int days = StaffConfig.getConfiguredMailPrefetchDays(this);
        btnPrefetchWindowChip.setText(isEn ? ("⚡ Offline " + days + "d") : ("⚡ Lưu sẵn " + days + " ngày"));
    }

    private void showPrefetchWindowConfigDialog() {
        final boolean isEn = StaffConfig.isEnglish(this);
        final int[] options = new int[]{7, 15, 21, 30};
        int cur = StaffConfig.getConfiguredMailPrefetchDays(this);
        int checked = 1;
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) {
            if (options[i] == cur) checked = i;
            labels[i] = isEn
                    ? (options[i] + " days" + (options[i] == 15 ? " (Recommended default)" : ""))
                    : ("Tải sẵn toàn bộ " + options[i] + " ngày" + (options[i] == 15 ? " (Mặc định khuyên dùng)" : ""));
        }

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "⚡ Preload Company Mail Window" : "⚡ Cài đặt Cửa sổ Tải sẵn Mail Công ty")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StaffConfig.setConfiguredMailPrefetchDays(CompanyMailMobileActivity.this, options[which]);
                        updatePrefetchChipText();
                        dialog.dismiss();
                        triggerMailPrefetch15d(false, true);
                    }
                })
                .setNegativeButton(isEn ? "Close" : "Đóng", null)
                .show();
    }

    private void refreshTabStyles() {
        for (int i = 0; i < tabButtons.length; i++) {
            Button b = tabButtons[i];
            if (b == null) continue;
            boolean sel = (i == activeTab);
            b.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setTextColor(sel ? Color.WHITE : COLOR_NAVY);
            b.setBackground(roundedBox(
                    sel ? COLOR_NAVY : Color.parseColor("#EEF4F7"),
                    8,
                    sel ? COLOR_GOLD : Color.parseColor("#CFDCE2"),
                    1
            ));
        }
    }

    // =========================================================================
    // 2. Doc Nhanh Tu SQLite 15 Ngay & Dong Bo Ngam POP3 Drive
    // =========================================================================

    void reloadLocalMailAndRenderInstantly(final SecureSessionStore.StaffSession sess) {
        final boolean isEn = StaffConfig.isEnglish(this);
        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(this);
        assignedMailboxes = vault.loadAssignedMailboxes(sess.account);

        if (!"ALL".equalsIgnoreCase(selectedMailbox)) {
            boolean found = false;
            for (StaffLocalVaultDbV96.AssignedMailboxItem mb : assignedMailboxes) {
                if (mb.mailboxEmail.equalsIgnoreCase(selectedMailbox)) {
                    found = true;
                    break;
                }
            }
            if (!found) selectedMailbox = "ALL";
        }

        int unreadCnt = vault.getUnreadCachedMailCount15d(this, sess.account);
        int cachedBodies = vault.getTotalCachedMailBodiesCount15d(this, sess.account);
        tvHeaderSub.setText((isEn ? "Staff: " : "Nhân sự: ") + sess.fullName
                + " · " + StaffConfig.getRoleShortBadge(sess.v96Role, isEn)
                + (isEn ? (" · Unread: " + unreadCnt + " · Ready offline: " + cachedBodies)
                : (" · Chưa đọc: " + unreadCnt + " · Đã tải sẵn: " + cachedBodies + " thư")));

        rebuildMailboxChips(sess, isEn);
        renderActiveTabContent(sess);
    }

    private void rebuildMailboxChips(final SecureSessionStore.StaffSession sess, boolean isEn) {
        mailboxChipRow.removeAllViews();

        Button btnAll = createMailboxChipButton(
                isEn ? ("📬 All Mailboxes (" + assignedMailboxes.size() + ")")
                        : ("📬 Tất cả hộp thư (" + assignedMailboxes.size() + ")"),
                "ALL".equalsIgnoreCase(selectedMailbox)
        );
        btnAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedMailbox = "ALL";
                reloadLocalMailAndRenderInstantly(sess);
            }
        });
        mailboxChipRow.addView(btnAll);

        for (final StaffLocalVaultDbV96.AssignedMailboxItem item : assignedMailboxes) {
            boolean sel = item.mailboxEmail.equalsIgnoreCase(selectedMailbox);
            String icon = "PERSONAL".equalsIgnoreCase(item.mailboxType) ? "👤 " : "🏢 ";
            Button chip = createMailboxChipButton(icon + item.mailboxEmail, sel);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedMailbox = item.mailboxEmail;
                    reloadLocalMailAndRenderInstantly(sess);
                }
            });
            mailboxChipRow.addView(chip);
        }
    }

    private Button createMailboxChipButton(String text, boolean active) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setTextColor(active ? Color.WHITE : COLOR_TEAL);
        b.setPadding(dp(10), dp(3), dp(10), dp(3));
        b.setBackground(roundedBox(
                active ? COLOR_TEAL : Color.parseColor("#F0FAFC"),
                14,
                active ? COLOR_TEAL : Color.parseColor("#A7D8E2"),
                1
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(31));
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    void triggerMailPrefetch15d(final boolean triggerPop3, final boolean showBannerFeedback) {
        if (syncInFlight) return;
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) return;
        final boolean isEn = StaffConfig.isEnglish(this);
        final String boxFilter = "ALL".equalsIgnoreCase(selectedMailbox) ? "" : selectedMailbox;

        syncInFlight = true;
        progressTop.setVisibility(View.VISIBLE);
        if (showBannerFeedback) {
            showBanner(isEn
                    ? "⏳ Pulling POP3 & preloading 15-day company emails..."
                    : "⏳ Đang kéo thư mới & tải sẵn toàn bộ email vào bộ nhớ máy...", false);
        }

        mailExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V96SyncAndUploadEngine.MailPrefetchResult res =
                        V96SyncAndUploadEngine.prefetchCompanyMail15Days(
                                CompanyMailMobileActivity.this, sess, boxFilter, triggerPop3, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        syncInFlight = false;
                        if (isFinishing()) return;
                        progressTop.setVisibility(View.GONE);
                        if (res.sessionRevoked) {
                            redirectToAuth(true, res.message);
                            return;
                        }
                        SecureSessionStore.StaffSession latestSess =
                                SecureSessionStore.loadSession(CompanyMailMobileActivity.this);
                        if (latestSess != null) reloadLocalMailAndRenderInstantly(latestSess);
                        if (showBannerFeedback || !res.ok) {
                            showBanner(res.message, !res.ok && !res.fromLocalCacheOnly);
                        }
                    }
                });
            }
        });
    }

    void showBanner(String msg, boolean isError) {
        if (tvStatusBanner == null || msg == null || msg.trim().isEmpty()) return;
        tvStatusBanner.setVisibility(View.VISIBLE);
        tvStatusBanner.setBackgroundColor(isError ? Color.parseColor("#FEE4E2") : Color.parseColor("#ECFDF3"));
        tvStatusBanner.setTextColor(isError ? COLOR_DANGER : COLOR_SUCCESS);
        tvStatusBanner.setText(StaffConfig.scrubEndpointAndOtaSecrets(msg, StaffConfig.isEnglish(this)));
    }

    // =========================================================================
    // 3. Render Danh Sach Thu 15 Ngay & Danh Sach Ho So Trinh/Duyet BGD
    // =========================================================================

    void renderActiveTabContent(final SecureSessionStore.StaffSession sess) {
        listContainer.removeAllViews();
        final boolean isEn = StaffConfig.isEnglish(this);

        if (activeTab == TAB_BGD_APPROVALS) {
            renderBgdApprovalsList(sess, isEn);
            return;
        }

        if (assignedMailboxes.isEmpty()) {
            tvSummaryLine.setText(isEn ? "Waiting for mailbox assignment" : "Trạng thái hộp thư công ty");
            listContainer.addView(buildEmptyStateCard(
                    isEn ? "📭 No Active @annguyenmed.vn Mailbox Assigned Yet"
                            : "📭 Chưa có Hộp thư @annguyenmed.vn Đang Hoạt động",
                    isEn ? "If your account was recently registered, your @annguyenmed.vn mailbox is queued for Admin activation in HR Portal. Tap 'Pull POP3 & Preload' to re-check."
                            : "Nếu bạn vừa đăng ký tài khoản mới, địa chỉ @annguyenmed.vn đã được khởi tạo tự động và đang chờ Quản trị viên kích hoạt trên Cổng Nhân sự HR. Bấm '🔄 Kéo thư mới & Tải sẵn' để kiểm tra lại."
            ));
            return;
        }

        String folderFilter = "INBOX";
        if (activeTab == TAB_UNREAD) folderFilter = "UNREAD";
        else if (activeTab == TAB_STARRED) folderFilter = "STARRED";
        else if (activeTab == TAB_SENT) folderFilter = "SENT";

        List<StaffLocalVaultDbV96.CachedMailMessage> messages =
                StaffLocalVaultDbV96.getInstance(this).queryCachedMailList15d(
                        this, sess.account, selectedMailbox, folderFilter, currentSearchQuery, false);

        int days = StaffConfig.getConfiguredMailPrefetchDays(this);
        tvSummaryLine.setText(isEn
                ? ("Showing " + messages.size() + " email(s) in " + days + "-day instant local DB")
                : ("Hiển thị nhanh " + messages.size() + " thư từ kho lưu sẵn " + days + " ngày trên máy"));

        if (messages.isEmpty()) {
            listContainer.addView(buildEmptyStateCard(
                    isEn ? "No matching emails in local window" : "Không có email khớp bộ lọc hiện tại",
                    isEn ? "Try clearing the search box or tap 'Pull POP3 & Preload' above."
                            : "Hãy xóa từ khóa tìm kiếm, đổi sang hộp thư khác hoặc bấm '🔄 Kéo thư mới & Tải sẵn'."
            ));
            return;
        }

        for (final StaffLocalVaultDbV96.CachedMailMessage msg : messages) {
            listContainer.addView(buildMailRowCard(sess, msg, isEn));
        }
    }

    private View buildMailRowCard(
            final SecureSessionStore.StaffSession sess,
            final StaffLocalVaultDbV96.CachedMailMessage msg,
            final boolean isEn) {

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int bgColor = msg.isRead ? COLOR_CARD : Color.parseColor("#F0FAFC");
        int borderColor = msg.isRead ? Color.parseColor("#D6E2E8") : COLOR_TEAL;
        card.setBackground(roundedBox(bgColor, 12, borderColor, msg.isRead ? 1 : 2));
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpCard.bottomMargin = dp(8);
        card.setLayoutParams(lpCard);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvBoxBadge = new TextView(this);
        tvBoxBadge.setText((msg.isRead ? "" : "🔵 ") + msg.mailboxEmail + (msg.hasCachedBody ? " · ⚡" : ""));
        tvBoxBadge.setTextColor(COLOR_TEAL);
        tvBoxBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
        tvBoxBadge.setTypeface(Typeface.DEFAULT_BOLD);
        metaRow.addView(tvBoxBadge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvDate = new TextView(this);
        tvDate.setText((msg.isStarred ? "⭐ " : "") + (msg.hasAttachments ? "📎 " : "") + msg.dateDisplay);
        tvDate.setTextColor(COLOR_TEXT_MUTED);
        tvDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
        metaRow.addView(tvDate);
        card.addView(metaRow);

        TextView tvParty = new TextView(this);
        String partyLine = "SENT".equalsIgnoreCase(msg.folder)
                ? ((isEn ? "To: " : "Tới: ") + msg.toAddress)
                : ((isEn ? "From: " : "Từ: ") + msg.fromAddress);
        tvParty.setText(partyLine);
        tvParty.setTextColor(COLOR_TEXT_DARK);
        tvParty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvParty.setTypeface(msg.isRead ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        tvParty.setPadding(0, dp(3), 0, dp(2));
        card.addView(tvParty);

        TextView tvSubject = new TextView(this);
        tvSubject.setText(msg.subject);
        tvSubject.setTextColor(COLOR_NAVY);
        tvSubject.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        tvSubject.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvSubject);

        if (!msg.snippet.isEmpty()) {
            TextView tvSnip = new TextView(this);
            tvSnip.setText(msg.snippet);
            tvSnip.setTextColor(COLOR_TEXT_MUTED);
            tvSnip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            tvSnip.setMaxLines(2);
            tvSnip.setPadding(0, dp(3), 0, 0);
            card.addView(tvSnip);
        }

        if (!msg.repliedBy.isEmpty() || !msg.bgdStatus.isEmpty()) {
            TextView tvExtra = new TextView(this);
            StringBuilder sb = new StringBuilder();
            if (!msg.repliedBy.isEmpty()) {
                sb.append(isEn ? "✓ Handled by: " : "✓ Đã phản hồi: ").append(msg.repliedBy);
            }
            if (!msg.bgdStatus.isEmpty()) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("🏛️ ").append(msg.bgdStatus);
            }
            tvExtra.setText(sb.toString());
            tvExtra.setTextColor(COLOR_PURPLE);
            tvExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvExtra.setTypeface(Typeface.DEFAULT_BOLD);
            tvExtra.setPadding(0, dp(4), 0, 0);
            card.addView(tvExtra);
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CompanyMailDialogsV96.openEmailReaderDialog(
                        CompanyMailMobileActivity.this, sess, msg.mailboxEmail, msg.messageId, msg.folder);
            }
        });
        return card;
    }

    private void renderBgdApprovalsList(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        JSONObject bgdWrap = RelayApiClient.getCachedExtraV96ScopeJson(
                this, sess.account, StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS);
        JSONArray items = bgdWrap != null ? bgdWrap.optJSONArray("items") : null;
        int count = items != null ? items.length() : 0;

        tvSummaryLine.setText(isEn
                ? ("BGD Email Approvals (" + count + ")")
                : ("Hồ sơ trình Ban Giám đốc từ Email (" + count + ")"));

        if (items == null || count == 0) {
            listContainer.addView(buildEmptyStateCard(
                    isEn ? "🏛️ No Pending Email Approvals" : "🏛️ Chưa có Hồ sơ Email Trình BGĐ",
                    isEn ? "Open any company email and tap '🏛️ Submit to BGD' to request Director approval."
                            : "Mở bất kỳ email báo giá / hợp đồng / đề xuất nào và bấm '🏛️ Trình BGĐ duyệt' để gửi Ban Giám đốc phê duyệt."
            ));
            return;
        }

        boolean canDecide = sess.canApproveBgd();

        for (int i = 0; i < count; i++) {
            final JSONObject row = items.optJSONObject(i);
            if (row == null) continue;

            final String appId = row.optString("approvalId", "");
            final String boxEmail = row.optString("mailboxEmail", "");
            final String msgId = row.optString("messageId", "");
            final String subject = row.optString("subject", "(Không tiêu đề)");
            final String fromAddr = row.optString("fromAddress", "");
            final String subBy = row.optString("submittedByName", row.optString("submittedBy", ""));
            final String subAt = row.optString("submittedAt", "");
            final String propNote = row.optString("proposalNote", "");
            final String status = row.optString("status", "PENDING_BGD").toUpperCase(Locale.US);
            final String decBy = row.optString("decidedBy", "");
            final String decNote = row.optString("decisionNote", "");

            boolean isPending = "PENDING_BGD".equals(status);
            boolean isApproved = "APPROVED_BGD".equals(status);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundedBox(
                    COLOR_CARD, 12,
                    isPending ? COLOR_WARN : (isApproved ? COLOR_SUCCESS : COLOR_DANGER),
                    isPending ? 2 : 1
            ));
            card.setPadding(dp(13), dp(11), dp(13), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(9);
            card.setLayoutParams(lp);

            TextView tvBadge = new TextView(this);
            String stText = isPending
                    ? (isEn ? "⏳ PENDING DIRECTOR APPROVAL" : "⏳ CHỜ BAN GIÁM ĐỐC DUYỆT")
                    : (isApproved ? (isEn ? "✅ APPROVED BY BGD" : "✅ BAN GIÁM ĐỐC ĐÃ DUYỆT")
                    : (isEn ? "❌ REJECTED BY BGD" : "❌ TỪ CHỐI PHÊ DUYỆT"));
            tvBadge.setText(stText + " · " + appId);
            tvBadge.setTextColor(isPending ? COLOR_WARN : (isApproved ? COLOR_SUCCESS : COLOR_DANGER));
            tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
            tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(tvBadge);

            TextView tvSubj = new TextView(this);
            tvSubj.setText(subject);
            tvSubj.setTextColor(COLOR_NAVY);
            tvSubj.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
            tvSubj.setTypeface(Typeface.DEFAULT_BOLD);
            tvSubj.setPadding(0, dp(4), 0, dp(3));
            card.addView(tvSubj);

            TextView tvMeta = new TextView(this);
            StringBuilder mb = new StringBuilder();
            mb.append(isEn ? "Mailbox: " : "Hộp thư: ").append(boxEmail).append("\n");
            if (!fromAddr.isEmpty()) mb.append(isEn ? "Sender: " : "Từ: ").append(fromAddr).append("\n");
            mb.append(isEn ? "Submitted by: " : "Người trình: ").append(subBy).append(" (").append(subAt).append(")\n");
            mb.append(isEn ? "Proposal: " : "Nội dung trình: ").append(propNote);
            if (!decBy.isEmpty()) {
                mb.append("\n").append(isEn ? "BGD Decision (" : "Ý kiến BGĐ (").append(decBy).append("): ").append(decNote);
            }
            tvMeta.setText(mb.toString());
            tvMeta.setTextColor(COLOR_TEXT_DARK);
            tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            card.addView(tvMeta);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpRow.topMargin = dp(9);
            btnRow.setLayoutParams(lpRow);

            Button btnViewMail = createSmallActionBtn(
                    isEn ? "📖 View Email" : "📖 Mở thư gốc",
                    Color.parseColor("#EBF6F8"), COLOR_TEAL);
            btnViewMail.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!boxEmail.isEmpty() && !msgId.isEmpty()) {
                        CompanyMailDialogsV96.openEmailReaderDialog(
                                CompanyMailMobileActivity.this, sess, boxEmail, msgId, "INBOX");
                    }
                }
            });
            LinearLayout.LayoutParams lpV = new LinearLayout.LayoutParams(0, dp(36), 1f);
            btnRow.addView(btnViewMail, lpV);

            if (canDecide && isPending) {
                lpV.rightMargin = dp(6);
                Button btnApprove = createSmallActionBtn(
                        isEn ? "✅ Approve" : "✅ Duyệt",
                        Color.parseColor("#ECFDF3"), COLOR_SUCCESS);
                btnApprove.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        promptBgdDecisionDialog(sess, appId, subject, "APPROVED", isEn);
                    }
                });
                LinearLayout.LayoutParams lpOk = new LinearLayout.LayoutParams(0, dp(36), 0.9f);
                lpOk.rightMargin = dp(6);
                btnRow.addView(btnApprove, lpOk);

                Button btnReject = createSmallActionBtn(
                        isEn ? "❌ Reject" : "❌ Từ chối",
                        Color.parseColor("#FEE4E2"), COLOR_DANGER);
                btnReject.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        promptBgdDecisionDialog(sess, appId, subject, "REJECTED", isEn);
                    }
                });
                btnRow.addView(btnReject, new LinearLayout.LayoutParams(0, dp(36), 0.9f));
            }

            card.addView(btnRow);
            listContainer.addView(card);
        }
    }

    private void promptBgdDecisionDialog(
            final SecureSessionStore.StaffSession sess,
            final String approvalId,
            String subject,
            final String decisionCode,
            final boolean isEn) {

        final boolean isApprove = "APPROVED".equalsIgnoreCase(decisionCode);
        final EditText etNote = new EditText(this);
        etNote.setHint(isEn ? "Director instruction / note (optional)..." : "Ý kiến chỉ đạo của Ban Giám đốc...");
        etNote.setPadding(dp(14), dp(10), dp(14), dp(10));

        new AlertDialog.Builder(this)
                .setTitle((isApprove ? (isEn ? "✅ Approve Email Proposal" : "✅ Phê duyệt Hồ sơ Email")
                        : (isEn ? "❌ Reject Email Proposal" : "❌ Từ chối Hồ sơ Email")))
                .setMessage(approvalId + "\n" + subject)
                .setView(etNote)
                .setPositiveButton(isApprove ? (isEn ? "Confirm Approve" : "Xác nhận Duyệt")
                        : (isEn ? "Confirm Reject" : "Xác nhận Từ chối"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String note = etNote.getText().toString().trim();
                        progressTop.setVisibility(View.VISIBLE);
                        mailExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                JSONObject params = new JSONObject();
                                try {
                                    params.put("approvalId", approvalId);
                                    params.put("decision", decisionCode);
                                    params.put("decisionNote", note);
                                } catch (JSONException ignored) {}
                                final V96SyncAndUploadEngine.MailActionResult res =
                                        V96SyncAndUploadEngine.executeCompanyMailAction(
                                                CompanyMailMobileActivity.this, sess, "DECIDE_BGD", params, isEn);
                                if (res.ok) {
                                    V96SyncAndUploadEngine.syncSmartDeltaBundleV96(
                                            CompanyMailMobileActivity.this, sess, sess.activeEntity, isEn);
                                }
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing()) return;
                                        progressTop.setVisibility(View.GONE);
                                        if (res.sessionRevoked) {
                                            redirectToAuth(true, res.message);
                                            return;
                                        }
                                        showBanner(res.message, !res.ok);
                                        renderActiveTabContent(sess);
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Hủy", null)
                .show();
    }

    // =========================================================================
    // Shared UI Helpers
    // =========================================================================

    private View buildEmptyStateCard(String title, String subtitle) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 12, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(16), dp(18), dp(16), dp(18));

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(COLOR_NAVY);
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.6f);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(subtitle);
        t2.setTextColor(COLOR_TEXT_MUTED);
        t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        t2.setPadding(0, dp(5), 0, 0);
        card.addView(t2);
        return card;
    }

    Button createSmallActionBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setBackground(roundedBox(bg, 8, Color.parseColor("#BFD4DE"), 1));
        return b;
    }

    int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    GradientDrawable roundedBox(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(strokeDp), strokeColor);
        }
        return gd;
    }
}
