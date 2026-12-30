package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;

/**
 * Dieu phoi Ban lam viec Thong minh theo 4 Nhom Vai tro RBAC_13B (Giai doan 7 & 8 - v2.0.0 WebScript v9.6):
 * - Hien thi tuc thi tu DB tam SQLite (Mail cong ty tai san 15 ngay & Tai nguyen 1 thang / 30 ngay).
 * - Phan luong chuyen biet theo 4 nhom vai tro:
 *   1) Ban Giam doc / Admin (ROOT_ADMIN, ADMIN): Duyet Email BGD, Ky ANM4, Mail, 1 Kenh Upload, XML BCTC/e-GP, WMS, AMIS.
 *   2) Ke toan (ACCOUNTANT): Mail cong ty, Nap Sao ke da ngan hang 1 Kenh, AMIS & E-Invoice KCT, XML BCTC, WMS.
 *   3) Kinh doanh & CSKH (SALE, CSKH): Mail cong ty (Trinh BGD), 1 Kenh Upload, Nang luc thau e-GP, Ban quyen.
 *   4) Ky su & Thu kho (TECHNICIAN, WAREHOUSE): Kho Hang Hoa WMS, Chup/Nap Bien ban & Serial 1 Kenh, Mail cong ty.
 * - Tich hop Mo khoa nhanh QR / Ma ghep noi 6 ky tu cho Web & WinApp (QR_7A / Z_960).
 * - Tich hop duy nhat 01 nut bam "Kiem tra cap nhat" an nguon (StealthUpdateButtonHelper).
 */
public final class V96WorkspaceHubCardHelper {

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_CARD = Color.WHITE;
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    private static final int COLOR_WARN = Color.parseColor("#B54708");
    private static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    private V96WorkspaceHubCardHelper() {}

    private static int dp(Context ctx, int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics());
    }

    private static GradientDrawable roundedBox(Context ctx, int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(ctx, strokeDp), strokeColor);
        }
        return gd;
    }

    public static View buildRoleBasedV96HubCard(
            final Activity activity,
            final SecureSessionStore.StaffSession sess,
            final ExecutorService ioExecutor,
            final ExecutorService otaExecutor,
            final boolean isEn,
            final Runnable onManualDeltaSyncRequested,
            final StealthUpdateButtonHelper.OnSessionRevokedListener revokedListener) {

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(activity, COLOR_CARD, 14, COLOR_NAVY, 1));
        card.setPadding(dp(activity, 15), dp(activity, 14), dp(activity, 15), dp(activity, 15));

        // 1. Header Row: Role Title + Instant Cache Badge
        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(isEn ? "⚡ WebScript v9.6 Smart Workspace" : "⚡ Trung tâm Điều hành Nhanh (v9.6)");
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnDelta = createOutlineBtn(activity, isEn ? "⚡ Sync" : "⚡ Đồng bộ", COLOR_TEAL);
        btnDelta.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onManualDeltaSyncRequested != null) {
                    onManualDeltaSyncRequested.run();
                }
            }
        });
        topRow.addView(btnDelta, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 32)));
        card.addView(topRow);

        StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(activity);
        int unreadMail = vault.getUnreadCachedMailCount15d(activity, sess.account);
        int cachedMailBodies = vault.getTotalCachedMailBodiesCount15d(activity, sess.account);
        int cachedScopes = vault.getActiveSnapshotCount(sess.account);
        int outboxCnt = vault.getPendingOutboxCount(sess.account);
        int mailDays = StaffConfig.getConfiguredMailPrefetchDays(activity);

        JSONObject bgdWrap = RelayApiClient.getCachedExtraV96ScopeJson(
                activity, sess.account, StaffLocalVaultDbV96.SCOPE_MAIL_BGD_APPROVALS);
        int pendingBgdMail = countPendingBgdApprovals(bgdWrap);

        TextView tvVaultLine = new TextView(activity);
        tvVaultLine.setTextColor(COLOR_TEXT_MUTED);
        tvVaultLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvVaultLine.setPadding(0, dp(activity, 4), 0, dp(activity, 9));
        String roleName = StaffConfig.getV96RoleDisplayName(sess.v96Role, isEn);
        tvVaultLine.setText("👤 " + roleName + "\n"
                + (isEn
                ? ("⚡ Local DB: Mail " + mailDays + "d (" + cachedMailBodies + " ready) · Cache 30d (" + cachedScopes + " scopes)"
                  + (outboxCnt > 0 ? (" · Outbox: " + outboxCnt) : ""))
                : ("⚡ Kho tạm trên máy: Mail " + mailDays + " ngày (" + cachedMailBodies + " thư sẵn) · Tài nguyên 1 tháng (" + cachedScopes + " phân khu)"
                  + (outboxCnt > 0 ? (" · Chờ gửi: " + outboxCnt) : ""))));
        card.addView(tvVaultLine);

        // 2. Primary Button: Company Mail (@annguyenmed.vn) — Available to all active staff
        String mailLabel;
        if (sess.canApproveBgd() && pendingBgdMail > 0) {
            mailLabel = isEn
                    ? ("✉️ Company Mail (" + unreadMail + " unread · 🏛️ " + pendingBgdMail + " BGD)")
                    : ("✉️ Mail Công ty (" + unreadMail + " mới · 🏛️ " + pendingBgdMail + " chờ BGĐ)");
        } else if (unreadMail > 0) {
            mailLabel = isEn
                    ? ("✉️ Company Mail @annguyenmed.vn (" + unreadMail + " unread)")
                    : ("✉️ Duyệt Mail Công ty (" + unreadMail + " thư chưa đọc)");
        } else {
            mailLabel = isEn
                    ? ("✉️ Company Mail @annguyenmed.vn (Instant " + mailDays + "d)")
                    : ("✉️ Duyệt Mail Công ty @annguyenmed.vn (Sẵn " + mailDays + " ngày)");
        }
        Button btnMail = createSolidBtn(activity, mailLabel, COLOR_NAVY);
        btnMail.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(activity, CompanyMailMobileActivity.class);
                if (sess.canApproveBgd() && pendingBgdMail > 0 && unreadMail == 0) {
                    i.putExtra(CompanyMailMobileActivity.EXTRA_INITIAL_TAB, CompanyMailMobileActivity.TAB_BGD_APPROVALS);
                }
                activity.startActivity(i);
            }
        });
        card.addView(btnMail, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 43)));

        // 3. Row 2: 1-Channel Smart Upload (>10MB/4MB) + Warehouse WMS / XML BCTC
        LinearLayout row2 = new LinearLayout(activity);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpR2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpR2.topMargin = dp(activity, 7);
        row2.setLayoutParams(lpR2);

        Button btnOneCh = createSolidBtn(activity,
                isEn ? "📥 1-Channel Upload" : "📥 1 Kênh Upload",
                COLOR_SUCCESS);
        btnOneCh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedHub(activity, UnifiedOneChannelAndWmsActivity.TAB_ONE_CHANNEL_UPLOAD);
            }
        });

        final boolean showWmsPrimary = sess.isFieldEngineerOrWarehouseOnly() || !sess.canViewXmlBctcEgp();
        Button btnRight2 = createSolidBtn(activity,
                showWmsPrimary
                        ? (isEn ? "🏭 Warehouse WMS" : "🏭 Kho Hàng WMS")
                        : (isEn ? "📊 XML · BCTC/e-GP" : "📊 XML · BCTC/e-GP"),
                showWmsPrimary ? COLOR_TEAL : COLOR_PURPLE);
        btnRight2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUnifiedHub(activity, showWmsPrimary
                        ? UnifiedOneChannelAndWmsActivity.TAB_WMS_WAREHOUSE
                        : UnifiedOneChannelAndWmsActivity.TAB_XML_BCTC_EGP);
            }
        });

        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, dp(activity, 41), 1f);
        lpL.rightMargin = dp(activity, 6);
        LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(0, dp(activity, 41), 1f);
        row2.addView(btnOneCh, lpL);
        row2.addView(btnRight2, lpR);
        card.addView(row2);

        // 4. Row 3: Role-adaptive Secondary Strip (WMS + AMIS Brief / 30d Cache + QR Web/WinApp Unlock)
        LinearLayout row3 = new LinearLayout(activity);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpR3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpR3.topMargin = dp(activity, 7);
        row3.setLayoutParams(lpR3);

        Button btnExtraLeft;
        if (!showWmsPrimary && sess.canManageWms()) {
            btnExtraLeft = createOutlineBtn(activity, isEn ? "🏭 Kho WMS" : "🏭 Kho Hàng WMS", COLOR_TEAL);
            btnExtraLeft.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUnifiedHub(activity, UnifiedOneChannelAndWmsActivity.TAB_WMS_WAREHOUSE);
                }
            });
        } else {
            btnExtraLeft = createOutlineBtn(activity, isEn ? "🗂️ 30d Local DB" : "🗂️ Kho Tạm 30 Ngày", COLOR_NAVY);
            btnExtraLeft.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUnifiedHub(activity, UnifiedOneChannelAndWmsActivity.TAB_CACHED_30D_VAULT);
                }
            });
        }

        Button btnQrUnlock = createOutlineBtn(activity,
                isEn ? "🔑 Unlock Web/PC" : "🔑 Mở khóa Web/PC",
                COLOR_WARN);
        btnQrUnlock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showApproveWebOrWinAppQrDialog(activity, sess, ioExecutor, isEn);
            }
        });

        LinearLayout.LayoutParams lp3L = new LinearLayout.LayoutParams(0, dp(activity, 38), 1f);
        lp3L.rightMargin = dp(activity, 6);
        LinearLayout.LayoutParams lp3R = new LinearLayout.LayoutParams(0, dp(activity, 38), 1f);
        row3.addView(btnExtraLeft, lp3L);
        row3.addView(btnQrUnlock, lp3R);
        card.addView(row3);

        // 5. AMIS Accounting Brief Line for Director / Admin / Accountant
        if (sess.canAccountingAndAmis()) {
            JSONObject amisObj = RelayApiClient.getCachedExtraV96ScopeJson(
                    activity, sess.account, StaffLocalVaultDbV96.scopeAmisBrief(sess.activeEntity));
            JSONArray payReqs = amisObj != null ? amisObj.optJSONArray("paymentRequests") : null;
            int payCnt = payReqs != null ? payReqs.length() : 0;
            if (payCnt > 0) {
                TextView tvAmis = new TextView(activity);
                tvAmis.setTextColor(COLOR_WARN);
                tvAmis.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
                tvAmis.setTypeface(Typeface.DEFAULT_BOLD);
                tvAmis.setPadding(0, dp(activity, 7), 0, 0);
                tvAmis.setText(isEn
                        ? ("📒 AMIS Accounting (TT99/2025): " + payCnt + " payment request(s) synced in 30d cache.")
                        : ("📒 Kế toán AMIS (TT99/2025): " + payCnt + " đề nghị thanh toán đang đồng bộ trong kho 30 ngày."));
                card.addView(tvAmis);
            }
        }

        // 6. Single Stealth Check-Update Button (0 OTA Server / 0 Relay Link info exposed)
        Button btnStealthUpdate = StealthUpdateButtonHelper.createSingleCheckUpdateButton(
                activity, otaExecutor, revokedListener);
        LinearLayout.LayoutParams lpUpd = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40));
        lpUpd.topMargin = dp(activity, 8);
        card.addView(btnStealthUpdate, lpUpd);

        return card;
    }

    private static void openUnifiedHub(Activity activity, int initialTab) {
        Intent i = new Intent(activity, UnifiedOneChannelAndWmsActivity.class);
        i.putExtra(UnifiedOneChannelAndWmsActivity.EXTRA_INITIAL_TAB, initialTab);
        activity.startActivity(i);
    }

    private static int countPendingBgdApprovals(JSONObject bgdWrap) {
        if (bgdWrap == null) return 0;
        JSONArray arr = bgdWrap.optJSONArray("items");
        if (arr == null) return 0;
        int cnt = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject r = arr.optJSONObject(i);
            if (r != null && "PENDING_BGD".equalsIgnoreCase(r.optString("status", ""))) {
                cnt++;
            }
        }
        return cnt;
    }

    private static void showApproveWebOrWinAppQrDialog(
            final Activity activity,
            final SecureSessionStore.StaffSession sess,
            final ExecutorService ioExecutor,
            final boolean isEn) {

        final EditText etCode = new EditText(activity);
        etCode.setSingleLine(true);
        etCode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        etCode.setHint(isEn ? "Enter 6-char Web/PC pairing code..." : "Nhập Mã ghép nối 6 ký tự trên màn hình Web / Máy tính...");
        etCode.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));

        new AlertDialog.Builder(activity)
                .setTitle(isEn ? "🔑 Approve Web / WinApp Login" : "🔑 Mở khóa Nhanh Cổng Web / WinApp")
                .setMessage(isEn
                        ? ("Authorize instant login for " + sess.account + " using the pairing code displayed on your PC screen:")
                        : ("Nhập mã ghép nối đang hiển thị trên màn hình Máy tính để mở khóa phiên làm việc cho " + sess.account + ":"))
                .setView(etCode)
                .setPositiveButton(isEn ? "Approve Login" : "Xác nhận Mở khóa", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String code = etCode.getText().toString().trim();
                        if (code.length() < 4) {
                            Toast.makeText(activity,
                                    isEn ? "Invalid pairing code." : "Vui lòng nhập đúng mã ghép nối.",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final JSONObject resp = V96SyncAndUploadEngine.approveWebOrWinAppQrLogin(
                                        activity, sess, code, isEn);
                                activity.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (activity.isFinishing()) return;
                                        boolean ok = resp != null && resp.optBoolean("ok", false);
                                        String msg = resp != null
                                                ? StaffConfig.scrubEndpointAndOtaSecrets(
                                                resp.optString("message", ok
                                                        ? (isEn ? "✓ Web/PC unlocked!" : "✓ Đã mở khóa Web/WinApp thành công!")
                                                        : (isEn ? "Pairing code expired or invalid." : "Mã ghép nối không hợp lệ hoặc đã hết hạn.")),
                                                isEn)
                                                : "";
                                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                .show();
    }

    private static Button createSolidBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(ctx, 10), dp(ctx, 3), dp(ctx, 10), dp(ctx, 3));
        b.setBackground(roundedBox(ctx, bgColor, 9, bgColor, 0));
        return b;
    }

    private static Button createOutlineBtn(Context ctx, String label, int fgColor) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(ctx, 10), dp(ctx, 2), dp(ctx, 10), dp(ctx, 2));
        b.setBackground(roundedBox(ctx, Color.parseColor("#F4F9FB"), 8, Color.parseColor("#B8D4E0"), 1));
        return b;
    }
}
