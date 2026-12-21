package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Bo tong hop Hop viec Can xu ly Hom nay (Role-Based To-Do Inbox) va Khung Tong quan
 * Dong tien & Cong no 2 Phap nhan (An Nguyen + Nam Thanh) — Giai doan 3.1 (v1.2.0 Build 3).
 */
public final class ExecutiveTodoHelper {

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_GOLD = Color.parseColor("#E6B828");
    private static final int COLOR_CARD = Color.WHITE;
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");
    private static final int COLOR_WARN = Color.parseColor("#B54708");
    private static final int COLOR_SUCCESS = Color.parseColor("#0E763C");
    private static final int COLOR_PURPLE = Color.parseColor("#5925DC");

    public interface TodoActionListener {
        void onTodoItemClicked(StaffModels.TodoInboxItem item);
        void onRefreshInboxRequested();
    }

    private ExecutiveTodoHelper() {}

    // =========================================================================
    // 1. Role-Based To-Do Inbox Synthesizer (Manager / Accountant / CS-Tech)
    // =========================================================================
    public static List<StaffModels.TodoInboxItem> buildRoleBasedTodoInbox(
            SecureSessionStore.StaffSession sess,
            StaffModels.DualEntityExecutiveSnapshot execSnap,
            StaffModels.CsTechWorkspaceSnapshot activeCsSnap,
            StaffModels.AccountingWorkspaceSnapshot activeAccSnap,
            boolean isEn) {

        List<StaffModels.TodoInboxItem> items = new ArrayList<StaffModels.TodoInboxItem>();
        if (sess == null) {
            return items;
        }

        String role = StaffConfig.normalizeRole(sess.role);
        String activeEnt = LegalInfo.normalizeEntityCode(sess.activeEntity);
        String entShort = LegalInfo.getEntityShortName(activeEnt);
        boolean canAn = sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN);
        boolean canNt = sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH);

        // --- A. QUAN LY / BAN GIAM DOC (MANAGER_ADMIN) ---
        if (StaffConfig.ROLE_MANAGER_ADMIN.equals(role)) {
            int escCount = 0;
            int repPcCount = 0;
            int openSignCount = 0;
            int unmBankCount = 0;
            int pendEinvCount = 0;
            long overdueDebtVnd = 0L;
            int missingBbntCount = 0;

            if (execSnap != null && execSnap.ok) {
                escCount = execSnap.getConsolidatedEscalatedCount(canAn, canNt);
                repPcCount = (canAn ? execSnap.anNguyen.replacePcPendingCount : 0)
                        + (canNt ? execSnap.namThanh.replacePcPendingCount : 0);
                openSignCount = (canAn ? execSnap.anNguyen.openLicenseQueueCount : 0)
                        + (canNt ? execSnap.namThanh.openLicenseQueueCount : 0);
                unmBankCount = execSnap.getConsolidatedUnmatchedBankCount(canAn, canNt);
                pendEinvCount = execSnap.getConsolidatedPendingEinvoiceCount(canAn, canNt);
                overdueDebtVnd = execSnap.getConsolidatedOverdueVnd(canAn, canNt);
                missingBbntCount = (canAn ? execSnap.anNguyen.missingBbntContractCount : 0)
                        + (canNt ? execSnap.namThanh.missingBbntContractCount : 0);
            } else if (activeCsSnap != null && activeCsSnap.ok) {
                escCount = activeCsSnap.escalatedManagerCount;
                repPcCount = activeCsSnap.replacePcCount;
                openSignCount = activeCsSnap.getTotalOpenQueueCount();
            }

            if (escCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-MGR-ESC",
                        StaffModels.TODO_SEV_URGENT,
                        "BOTH",
                        StaffModels.TODO_TARGET_MGR_ESCALATED_SIGN,
                        escCount,
                        0L,
                        isEn ? (escCount + " escalated ticket(s) awaiting Manager decision")
                                : (escCount + " hồ sơ nhân viên Trình Quản lý duyệt đang chờ xử lý"),
                        isEn ? "Tap to inspect staff escalation note, [GIA_HD:...] price & approve."
                                : "Chạm để xem ghi chú vướng mắc, giá thỏa thuận [GIA_HD:...] và xử lý từ xa.",
                        "",
                        ""
                ));
            }

            if (repPcCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-MGR-SWAP",
                        StaffModels.TODO_SEV_URGENT,
                        activeEnt,
                        StaffModels.TODO_TARGET_MGR_REPLACE_PC_SIGN,
                        repPcCount,
                        0L,
                        isEn ? (repPcCount + " hardware-fault PC swap request(s) (Revoke old -> Issue new)")
                                : (repPcCount + " yêu cầu xin Đổi PC hỏng Mainboard chờ duyệt PIN ANM4"),
                        isEn ? "Auto-revokes old device key and logs 0 VND warranty swap in Tax_Ledger_KCT."
                                : "Thu hồi Key máy cũ và ghi vết cấp đổi 0 đ minh bạch vào sổ Tax_Ledger_KCT.",
                        "",
                        ""
                ));
            }

            if (unmBankCount > 0 || pendEinvCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-MGR-FIN",
                        StaffModels.TODO_SEV_ACTION,
                        activeEnt,
                        unmBankCount > 0
                                ? StaffModels.TODO_TARGET_ACC_UNMATCHED_BANK
                                : StaffModels.TODO_TARGET_ACC_EINVOICE_PUSH,
                        unmBankCount + pendEinvCount,
                        0L,
                        isEn ? (unmBankCount + " unmatched ACB/MB credit(s) · " + pendEinvCount + " KCT draft(s) pending")
                                : (unmBankCount + " báo Có ACB/MB chưa khớp · " + pendEinvCount + " HĐ nháp KCT chờ đẩy"),
                        isEn ? "Tap to open Accounting Desk for manual reconciliation & einvoice.com.vn push."
                                : "Chạm mở Bàn Kế toán để khớp lệnh chuyển khoản và đẩy nháp einvoice.com.vn.",
                        "",
                        ""
                ));
            }

            if (overdueDebtVnd > 0L || missingBbntCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-MGR-DEBT",
                        overdueDebtVnd > 0L ? StaffModels.TODO_SEV_URGENT : StaffModels.TODO_SEV_INFO,
                        activeEnt,
                        overdueDebtVnd > 0L
                                ? StaffModels.TODO_TARGET_ACC_RECEIVABLES
                                : StaffModels.TODO_TARGET_DRIVE_MISSING_BBNT,
                        missingBbntCount,
                        overdueDebtVnd,
                        isEn ? ("Overdue receivables: " + StaffModels.formatCompactVnd(overdueDebtVnd, true)
                                + " · Missing BBNT: " + missingBbntCount)
                                : ("Công nợ quá hạn: " + StaffModels.formatCompactVnd(overdueDebtVnd, false)
                                + " · HĐ thiếu BBNT: " + missingBbntCount),
                        isEn ? "Tap to review contract collection schedule & missing handover records."
                                : "Chạm để kiểm tra tiến độ thu hồi công nợ và nhắc tải Biên bản bàn giao lên Drive.",
                        "",
                        ""
                ));
            } else if (openSignCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-MGR-OPEN",
                        StaffModels.TODO_SEV_INFO,
                        activeEnt,
                        StaffModels.TODO_TARGET_MGR_OPEN_SIGN,
                        openSignCount,
                        0L,
                        isEn ? (openSignCount + " open license/batch seat request(s) in queue")
                                : (openSignCount + " yêu cầu cấp phép / suất Hợp đồng Lô đang mở"),
                        isEn ? "Tap to review active Requests_Queue." : "Chạm để xem danh sách hồ sơ đang mở.",
                        "",
                        ""
                ));
            }
            return items;
        }

        // --- B. KE TOAN & HOA DON (ACCOUNTANT) ---
        if (StaffConfig.ROLE_ACCOUNTANT.equals(role)) {
            int unmCnt = 0;
            long unmVnd = 0L;
            int einvPend = 0;
            int noBbnt = 0;
            long ovdVnd = 0L;
            long dueSoonVnd = 0L;
            String missingContractCode = "";
            String missingCustomerName = "";

            if (activeAccSnap != null && activeAccSnap.ok) {
                unmCnt = activeAccSnap.unmatchedBankCount;
                unmVnd = activeAccSnap.unmatchedBankAmountVnd;
                einvPend = activeAccSnap.pendingEinvoiceCount;
                noBbnt = activeAccSnap.missingBbntCount;
                for (StaffModels.ContractReceivableItem cr : activeAccSnap.receivables) {
                    if (cr.isOverdue()) {
                        ovdVnd += cr.outstandingVnd;
                    } else if (cr.isDueSoon()) {
                        dueSoonVnd += cr.outstandingVnd;
                    }
                    if (missingContractCode.isEmpty() && cr.isMissingBbntAfterHandover()) {
                        missingContractCode = cr.contractNo;
                        missingCustomerName = cr.customerName;
                    }
                }
            } else if (execSnap != null && execSnap.ok) {
                StaffModels.EntityFinancialSummary ef = execSnap.getForEntity(activeEnt);
                unmCnt = ef.unmatchedBankTxCount;
                unmVnd = ef.unmatchedBankAmountVnd;
                einvPend = ef.pendingEinvoiceDraftCount;
                noBbnt = ef.missingBbntContractCount;
                ovdVnd = ef.receivableOverdueVnd;
                dueSoonVnd = ef.receivableDueSoonVnd;
            }

            if (unmCnt > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-ACC-BANK",
                        StaffModels.TODO_SEV_URGENT,
                        activeEnt,
                        StaffModels.TODO_TARGET_ACC_UNMATCHED_BANK,
                        unmCnt,
                        unmVnd,
                        isEn ? (unmCnt + " ACB/MB credit(s) unmatched (" + StaffModels.formatCompactVnd(unmVnd, true) + ")")
                                : (unmCnt + " giao dịch ACB/MB báo Có chưa khớp khách (" + StaffModels.formatCompactVnd(unmVnd, false) + ")"),
                        isEn ? ("Workspace " + entShort + ": Customer transfer missing ANM-... VietQR code.")
                                : ("Pháp nhân " + entShort + ": Khách chuyển khoản thiếu mã ANM-... cần khớp lệnh thủ công."),
                        "",
                        ""
                ));
            }

            if (einvPend > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-ACC-EINV",
                        StaffModels.TODO_SEV_ACTION,
                        activeEnt,
                        StaffModels.TODO_TARGET_ACC_EINVOICE_PUSH,
                        einvPend,
                        0L,
                        isEn ? (einvPend + " KCT draft invoice(s) not yet pushed to einvoice.com.vn")
                                : (einvPend + " hóa đơn nháp KCT chưa đẩy lên einvoice.com.vn"),
                        isEn ? "Verify buyer Modulo-11 Tax ID / DVQHNS and push 50-col KCT draft."
                                : "Kiểm tra MST / ĐVQHNS khách hàng và bấm đẩy ngầm bản nháp 50 cột KCT lên web Thái Sơn.",
                        "",
                        ""
                ));
            }

            if (noBbnt > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-ACC-BBNT",
                        StaffModels.TODO_SEV_ACTION,
                        activeEnt,
                        StaffModels.TODO_TARGET_DRIVE_MISSING_BBNT,
                        noBbnt,
                        0L,
                        isEn ? (noBbnt + " delivered contract(s) missing signed BBNT on Drive")
                                : (noBbnt + " hợp đồng đã giao hàng nhưng chưa tải BBNT lên Google Drive"),
                        isEn ? "Tap to snap or attach PDF handover voucher straight into customer Drive folder."
                                : "Chạm để chụp hoặc chọn tệp PDF Biên bản nghiệm thu lưu thẳng vào cây thư mục Drive.",
                        missingContractCode,
                        missingCustomerName
                ));
            }

            if (ovdVnd > 0L || dueSoonVnd > 0L) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-ACC-DEBT",
                        ovdVnd > 0L ? StaffModels.TODO_SEV_URGENT : StaffModels.TODO_SEV_INFO,
                        activeEnt,
                        StaffModels.TODO_TARGET_ACC_RECEIVABLES,
                        1,
                        ovdVnd > 0L ? ovdVnd : dueSoonVnd,
                        isEn ? ("Receivables · Overdue: " + StaffModels.formatCompactVnd(ovdVnd, true)
                                + " | Due 7d: " + StaffModels.formatCompactVnd(dueSoonVnd, true))
                                : ("Công nợ phải thu · Quá hạn: " + StaffModels.formatCompactVnd(ovdVnd, false)
                                + " | Sắp đến hạn: " + StaffModels.formatCompactVnd(dueSoonVnd, false)),
                        isEn ? "Tap to view contract payment milestones & copy reminder."
                                : "Chạm để đối chiếu đợt thanh toán hợp đồng và nhắc thu công nợ.",
                        "",
                        ""
                ));
            }
            return items;
        }

        // --- C. KINH DOANH / CSKH / KY THUAT (STAFF_TECH_CS) ---
        if (activeCsSnap != null && activeCsSnap.ok) {
            int waitOpen = activeCsSnap.pendingQueueCount + activeCsSnap.waitingPaymentCount;
            if (waitOpen > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-CS-OPEN",
                        StaffModels.TODO_SEV_ACTION,
                        activeEnt,
                        StaffModels.TODO_TARGET_CSTECH_PENDING,
                        waitOpen,
                        0L,
                        isEn ? (waitOpen + " license request(s) waiting processing / payment (" + entShort + ")")
                                : (waitOpen + " yêu cầu bản quyền đang chờ xử lý / thanh toán (" + entShort + ")"),
                        isEn ? "Tap to copy Zalo status reply, attach [GIA_HD:...] or escalate to Manager."
                                : "Chạm để chép phản hồi Zalo cho bác sĩ, gắn giá hợp đồng hoặc Trình Quản lý duyệt.",
                        "",
                        ""
                ));
            }

            if (activeCsSnap.replacePcCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-CS-SWAP",
                        StaffModels.TODO_SEV_URGENT,
                        activeEnt,
                        StaffModels.TODO_TARGET_CSTECH_REPLACE_PC,
                        activeCsSnap.replacePcCount,
                        0L,
                        isEn ? (activeCsSnap.replacePcCount + " warranty PC swap ticket(s) to verify Hardware IDs")
                                : (activeCsSnap.replacePcCount + " hồ sơ xin Đổi PC hỏng phần cứng cần kiểm tra mã máy"),
                        isEn ? "Verify old ANM-... code & new Windows/Mainboard IDs for warranty swap."
                                : "Đối chiếu mã máy cũ ANM-... và cặp Windows/Mainboard ID máy mới cho phòng khám.",
                        "",
                        ""
                ));
            }

            if (activeCsSnap.expiringTrialsCount > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-CS-TRIAL",
                        StaffModels.TODO_SEV_INFO,
                        activeEnt,
                        StaffModels.TODO_TARGET_CSTECH_TRIALS,
                        activeCsSnap.expiringTrialsCount,
                        0L,
                        isEn ? (activeCsSnap.expiringTrialsCount + " 03-hour hardware trial(s) ended / nearing 180m limit")
                                : (activeCsSnap.expiringTrialsCount + " máy dùng thử 03 giờ sắp hết / đã hết phút cần tư vấn chốt gói"),
                        isEn ? "Tap to follow up with doctor on BASIC / PRO1 / PRO2 activation."
                                : "Chạm để liên hệ phòng khám hỗ trợ kích hoạt gói BASIC / PRO1 / PRO2 chính thức.",
                        "",
                        ""
                ));
            }

            int expWar = 0;
            for (StaffModels.EquipmentWarrantyItem w : activeCsSnap.warranties) {
                if (w.daysRemaining >= 0 && w.daysRemaining <= 30) {
                    expWar++;
                }
            }
            if (expWar > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-CS-WAR",
                        StaffModels.TODO_SEV_INFO,
                        activeEnt,
                        StaffModels.TODO_TARGET_CSTECH_WARRANTIES,
                        expWar,
                        0L,
                        isEn ? (expWar + " clinical device(s) nearing warranty expiry (<= 30 days)")
                                : (expWar + " thiết bị nhãn khoa sắp hết hạn bảo hành Serial (<= 30 ngày)"),
                        isEn ? "Tap to inspect Serial number & schedule end-of-warranty checkup."
                                : "Chạm để tra số Serial và nhắc lịch kiểm tra định kỳ cuối kỳ bảo hành.",
                        "",
                        ""
                ));
            }
        }

        if (execSnap != null && execSnap.ok) {
            int missingBbnt = execSnap.getForEntity(activeEnt).missingBbntContractCount;
            if (missingBbnt > 0) {
                items.add(new StaffModels.TodoInboxItem(
                        "TODO-CS-BBNT",
                        StaffModels.TODO_SEV_ACTION,
                        activeEnt,
                        StaffModels.TODO_TARGET_DRIVE_MISSING_BBNT,
                        missingBbnt,
                        0L,
                        isEn ? (missingBbnt + " handover dossier(s) waiting BBNT / Serial photo upload")
                                : (missingBbnt + " hồ sơ bàn giao máy cần chụp bù BBNT / Tem Serial đẩy Drive"),
                        isEn ? "Snap voucher photo (auto RAM JPEG compression) into customer Drive folder."
                                : "Chụp ảnh chứng từ (tự nén JPEG trên RAM) đẩy thẳng vào thư mục khách hàng.",
                        "",
                        ""
                ));
            }
        }

        return items;
    }

    // =========================================================================
    // 2. Native Card UI: Top Role-Based To-Do Inbox ("Can xu ly hom nay")
    // =========================================================================
    public static View buildTodoInboxCardView(
            final Activity activity,
            final SecureSessionStore.StaffSession sess,
            final List<StaffModels.TodoInboxItem> todoItems,
            final String lastSyncedHm,
            final boolean isOfflineDemo,
            final boolean isEn,
            final TodoActionListener listener) {

        LinearLayout card = createCardShell(activity, Color.parseColor("#CBDCE4"));

        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        int totalItems = todoItems == null ? 0 : todoItems.size();
        TextView tvTitle = new TextView(activity);
        tvTitle.setText(isEn
                ? ("📥 Today's Action Inbox (" + totalItems + ")")
                : ("📥 Hộp việc Cần xử lý Hôm nay (" + totalItems + ")"));
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefresh = createSmallOutlineBtn(activity, isEn ? "🔄 Sync" : "🔄 Làm mới");
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) {
                    listener.onRefreshInboxRequested();
                }
            }
        });
        headerRow.addView(btnRefresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 31)));
        card.addView(headerRow);

        TextView tvMeta = new TextView(activity);
        String roleName = StaffConfig.getRoleDisplayName(sess != null ? sess.role : "", isEn);
        String srcLabel = isOfflineDemo
                ? (isEn ? "Test Dataset" : "Dữ liệu Kiểm thử")
                : (isEn ? "Live Cloud" : "Đồng bộ Trực tuyến");
        String timePart = (lastSyncedHm == null || lastSyncedHm.isEmpty()) ? "" : (" · " + lastSyncedHm);
        tvMeta.setText("🎯 " + roleName + " · [" + srcLabel + timePart + "]");
        tvMeta.setTextColor(COLOR_TEXT_MUTED);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvMeta.setPadding(0, dp(activity, 3), 0, dp(activity, 8));
        card.addView(tvMeta);

        if (todoItems == null || todoItems.isEmpty()) {
            TextView tvClear = new TextView(activity);
            tvClear.setText(isEn
                    ? "✅ All urgent tasks for your role are clear! Tap Sync anytime to check new items."
                    : "✅ Chưa có đầu việc tồn đọng khẩn trong ca! Bấm 'Làm mới' bất kỳ lúc nào để kiểm tra hồ sơ mới.");
            tvClear.setTextColor(COLOR_SUCCESS);
            tvClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            tvClear.setBackground(roundedBox(activity, Color.parseColor("#ECFDF3"), 10, Color.parseColor("#75E0A7"), 1));
            tvClear.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
            card.addView(tvClear);
            return card;
        }

        for (int i = 0; i < todoItems.size(); i++) {
            final StaffModels.TodoInboxItem item = todoItems.get(i);
            boolean isUrgent = StaffModels.TODO_SEV_URGENT.equals(item.severity);
            boolean isAction = StaffModels.TODO_SEV_ACTION.equals(item.severity);

            int fill = isUrgent ? Color.parseColor("#FFF5F4")
                    : (isAction ? Color.parseColor("#FFFAEB") : Color.parseColor("#F3F8FA"));
            int stroke = isUrgent ? Color.parseColor("#FDA29B")
                    : (isAction ? Color.parseColor("#FEC84B") : Color.parseColor("#B8D9E5"));
            int accent = isUrgent ? COLOR_DANGER : (isAction ? COLOR_WARN : COLOR_TEAL);
            String dot = isUrgent ? "🔴 " : (isAction ? "🟠 " : "🔵 ");

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(roundedBox(activity, fill, 10, stroke, 1));
            row.setPadding(dp(activity, 12), dp(activity, 9), dp(activity, 12), dp(activity, 9));
            LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lpRow.topMargin = dp(activity, 7);
            }
            row.setLayoutParams(lpRow);

            TextView tvItemTitle = new TextView(activity);
            tvItemTitle.setText(dot + item.title);
            tvItemTitle.setTextColor(accent);
            tvItemTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
            tvItemTitle.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(tvItemTitle);

            if (!item.subtitle.isEmpty()) {
                TextView tvItemSub = new TextView(activity);
                tvItemSub.setText(item.subtitle + "  →");
                tvItemSub.setTextColor(COLOR_TEXT_DARK);
                tvItemSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
                tvItemSub.setPadding(0, dp(activity, 3), 0, 0);
                row.addView(tvItemSub);
            }

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) {
                        listener.onTodoItemClicked(item);
                    }
                }
            });
            card.addView(row);
        }

        return card;
    }

    // =========================================================================
    // 3. Native Card UI: Dual-Entity Executive Snapshot (An Nguyen + Nam Thanh)
    // =========================================================================
    public static View buildDualEntityExecutiveCardView(
            final Activity activity,
            final SecureSessionStore.StaffSession sess,
            final StaffModels.DualEntityExecutiveSnapshot snap,
            final boolean isEn,
            final Runnable onOpenAccountingDesk) {

        final boolean canAn = sess != null && sess.canAccessEntity(LegalInfo.ENTITY_CODE_AN_NGUYEN);
        final boolean canNt = sess != null && sess.canAccessEntity(LegalInfo.ENTITY_CODE_NAM_THANH);
        final boolean bothEntities = canAn && canNt;

        LinearLayout card = createCardShell(activity, Color.parseColor("#B9D3DF"));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(bothEntities
                ? (isEn ? "👁 Dual-Entity Cashflow & Receivables (An Nguyen + Nam Thanh)"
                        : "👁 Tổng quan Dòng tiền & Công nợ 2 Pháp nhân (An Nguyên + Nam Thanh)")
                : (isEn ? ("👁 Entity Cashflow & Receivables (" + LegalInfo.getEntityShortName(sess != null ? sess.activeEntity : "") + ")")
                        : ("👁 Tổng quan Dòng tiền & Công nợ (" + LegalInfo.getEntityShortName(sess != null ? sess.activeEntity : "") + ")")));
        tvTitle.setTextColor(COLOR_NAVY);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.3f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvTitle);

        if (snap == null || !snap.ok) {
            TextView tvWait = new TextView(activity);
            tvWait.setText(isEn
                    ? "Syncing ACB (359061018) & MB Bank (363155969) executive figures..."
                    : "Đang đồng bộ số liệu dòng tiền báo Có ACB (359061018) & MB Bank (363155969)...");
            tvWait.setTextColor(COLOR_TEXT_MUTED);
            tvWait.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvWait.setPadding(0, dp(activity, 8), 0, dp(activity, 4));
            card.addView(tvWait);
            return card;
        }

        long todaySum = snap.getConsolidatedInflowTodayVnd(canAn, canNt);
        long monthSum = snap.getConsolidatedInflowMonthVnd(canAn, canNt);
        long ovdSum = snap.getConsolidatedOverdueVnd(canAn, canNt);
        long dueSum = snap.getConsolidatedDueSoonVnd(canAn, canNt);

        LinearLayout heroBox = new LinearLayout(activity);
        heroBox.setOrientation(LinearLayout.VERTICAL);
        heroBox.setBackground(roundedBox(activity, COLOR_NAVY, 11, COLOR_GOLD, 1));
        heroBox.setPadding(dp(activity, 13), dp(activity, 11), dp(activity, 13), dp(activity, 11));
        LinearLayout.LayoutParams lpHero = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHero.topMargin = dp(activity, 9);
        lpHero.bottomMargin = dp(activity, 10);
        heroBox.setLayoutParams(lpHero);

        TextView tvHeroTop = new TextView(activity);
        tvHeroTop.setText((isEn ? "💰 Today Bank Inflow: " : "💰 Thực thu Báo Có Hôm nay: ")
                + StaffModels.formatVnd(todaySum, isEn));
        tvHeroTop.setTextColor(COLOR_GOLD);
        tvHeroTop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvHeroTop.setTypeface(Typeface.DEFAULT_BOLD);
        heroBox.addView(tvHeroTop);

        TextView tvHeroSub = new TextView(activity);
        tvHeroSub.setText((isEn ? "• Month-to-Date Inflow: " : "• Lũy kế thu trong tháng: ")
                + StaffModels.formatVnd(monthSum, isEn)
                + "\n" + (isEn ? "• Receivables Overdue: " : "• Công nợ Quá hạn: ")
                + StaffModels.formatCompactVnd(ovdSum, isEn)
                + (isEn ? "  |  Due <= 7d: " : "  |  Sắp đến hạn: ")
                + StaffModels.formatCompactVnd(dueSum, isEn));
        tvHeroSub.setTextColor(Color.WHITE);
        tvHeroSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
        tvHeroSub.setPadding(0, dp(activity, 4), 0, 0);
        heroBox.addView(tvHeroSub);
        card.addView(heroBox);

        LinearLayout colsRow = new LinearLayout(activity);
        colsRow.setOrientation(LinearLayout.HORIZONTAL);

        if (canAn) {
            View colAn = buildSingleEntityMiniColumn(activity, snap.anNguyen, true, isEn);
            LinearLayout.LayoutParams lpAn = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (canNt) {
                lpAn.rightMargin = dp(activity, 6);
            }
            colsRow.addView(colAn, lpAn);
        }
        if (canNt) {
            View colNt = buildSingleEntityMiniColumn(activity, snap.namThanh, false, isEn);
            LinearLayout.LayoutParams lpNt = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colsRow.addView(colNt, lpNt);
        }
        card.addView(colsRow);

        LinearLayout actRow = new LinearLayout(activity);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpAct = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpAct.topMargin = dp(activity, 10);
        actRow.setLayoutParams(lpAct);

        Button btnOpenAcc = createSmallOutlineBtn(activity,
                isEn ? "🧾 Open Accounting Desk" : "🧾 Mở Sổ Báo Có & HĐ KCT");
        btnOpenAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onOpenAccountingDesk != null) {
                    onOpenAccountingDesk.run();
                }
            }
        });

        Button btnCopyReport = createSmallOutlineBtn(activity,
                isEn ? "📋 Copy Zalo Report" : "📋 Chép Báo cáo Zalo");
        btnCopyReport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String report = snap.buildZaloExecutiveReport(canAn, canNt, isEn);
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("AnNguyen_Executive_Snapshot", report));
                    Toast.makeText(activity,
                            isEn ? "Copied executive cashflow summary!"
                                    : "Đã chép báo cáo tổng quan dòng tiền 2 pháp nhân!",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });

        LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, dp(activity, 38), 1f);
        lpB1.rightMargin = dp(activity, 6);
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(0, dp(activity, 38), 1f);
        actRow.addView(btnOpenAcc, lpB1);
        actRow.addView(btnCopyReport, lpB2);
        card.addView(actRow);

        return card;
    }

    private static View buildSingleEntityMiniColumn(
            Context ctx,
            StaffModels.EntityFinancialSummary ef,
            boolean isAnNguyen,
            boolean isEn) {

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundedBox(
                ctx,
                isAnNguyen ? Color.parseColor("#F2F9FB") : Color.parseColor("#F6F5FF"),
                10,
                isAnNguyen ? Color.parseColor("#B5DCE6") : Color.parseColor("#D4CFFE"),
                1
        ));
        box.setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9));

        TextView tvHead = new TextView(ctx);
        tvHead.setText(isAnNguyen ? "🏢 AN NGUYÊN" : "🏢 NAM THANH");
        tvHead.setTextColor(isAnNguyen ? COLOR_NAVY : COLOR_PURPLE);
        tvHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvHead.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tvHead);

        TextView tvBank = new TextView(ctx);
        tvBank.setText(ef.bankAccountShort);
        tvBank.setTextColor(COLOR_TEXT_MUTED);
        tvBank.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f);
        tvBank.setTypeface(Typeface.MONOSPACE);
        tvBank.setPadding(0, dp(ctx, 1), 0, dp(ctx, 5));
        box.addView(tvBank);

        StringBuilder lines = new StringBuilder();
        lines.append(isEn ? "• Today: " : "• Hôm nay: ")
                .append(StaffModels.formatCompactVnd(ef.inflowTodayVnd, isEn)).append("\n");
        lines.append(isEn ? "• Month: " : "• Tháng: ")
                .append(StaffModels.formatCompactVnd(ef.inflowMonthVnd, isEn)).append("\n");
        lines.append(isEn ? "• Unmatched: " : "• Chưa khớp: ")
                .append(ef.unmatchedBankTxCount)
                .append(isEn ? " | E-Inv: " : " | Nháp: ")
                .append(ef.pendingEinvoiceDraftCount).append("\n");
        lines.append(isEn ? "• Overdue: " : "• Quá hạn: ")
                .append(StaffModels.formatCompactVnd(ef.receivableOverdueVnd, isEn)).append("\n");
        lines.append(isEn ? "• Due 7d: " : "• Sắp hạn: ")
                .append(StaffModels.formatCompactVnd(ef.receivableDueSoonVnd, isEn));

        TextView tvMetrics = new TextView(ctx);
        tvMetrics.setText(lines.toString());
        tvMetrics.setTextColor(COLOR_TEXT_DARK);
        tvMetrics.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
        box.addView(tvMetrics);

        return box;
    }

    // =========================================================================
    // 4. Quick Preview Dialog Helper
    // =========================================================================
    public static void showAccountingAndExecutivePreviewDialog(
            final Activity activity,
            final StaffModels.AccountingWorkspaceSnapshot accSnap,
            final boolean isEn) {

        if (accSnap == null || !accSnap.ok) {
            Toast.makeText(activity,
                    isEn ? "Accounting snapshot is still syncing..."
                            : "Đang tải dữ liệu đối soát Kế toán & Ngân hàng...",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 18), dp(activity, 12), dp(activity, 18), dp(activity, 8));

        StringBuilder sb = new StringBuilder();
        sb.append("🏢 ").append(LegalInfo.getEntityDisplayName(accSnap.entityCode)).append("\n\n");

        sb.append(isEn ? "1. RECENT BANK CREDITS (ACB / MB BANK):\n" : "1. GIAO DỊCH BÁO CÓ GẦN ĐÂY (ACB / MB BANK):\n");
        for (StaffModels.BankTransactionItem tx : accSnap.bankTransactions) {
            sb.append("• [").append(tx.getStatusBadge(isEn)).append("] ")
                    .append(tx.bankName).append(" ").append(tx.accountNumber)
                    .append(" · +").append(StaffModels.formatVnd(tx.amountVnd, isEn)).append("\n")
                    .append("  ND: ").append(tx.transferContent).append("\n");
        }

        sb.append("\n").append(isEn ? "2. E-INVOICE KCT DRAFTS (einvoice.com.vn):\n"
                : "2. HÓA ĐƠN NHÁP 50 CỘT KCT (einvoice.com.vn):\n");
        for (StaffModels.EinvoiceDraftItem dr : accSnap.einvoiceDrafts) {
            sb.append("• ").append(dr.draftId).append(" [").append(dr.getStatusBadge(isEn)).append("] ")
                    .append(StaffModels.formatVnd(dr.amountVnd, isEn)).append(" — ")
                    .append(dr.buyerUnitName).append("\n");
        }

        TextView tvContent = new TextView(activity);
        tvContent.setText(sb.toString().trim());
        tvContent.setTextColor(COLOR_TEXT_DARK);
        tvContent.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        body.addView(tvContent);
        scroll.addView(body);

        new AlertDialog.Builder(activity)
                .setTitle(isEn ? "📊 Bank & KCT E-Invoice Quick View" : "📊 Xem nhanh Báo Có & HĐ Nháp KCT")
                .setView(scroll)
                .setPositiveButton(isEn ? "Close" : "Đóng", (DialogInterface.OnClickListener) null)
                .show();
    }

    private static int dp(Context ctx, int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                ctx.getResources().getDisplayMetrics()
        );
    }

    private static GradientDrawable roundedBox(Context ctx, int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(ctx, strokeDp), stroke);
        }
        return gd;
    }

    private static LinearLayout createCardShell(Context ctx, int borderColor) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(ctx, COLOR_CARD, 14, borderColor, 1));
        card.setPadding(dp(ctx, 15), dp(ctx, 14), dp(ctx, 15), dp(ctx, 14));
        return card;
    }

    private static Button createSmallOutlineBtn(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(COLOR_TEAL);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(ctx, 10), dp(ctx, 2), dp(ctx, 10), dp(ctx, 2));
        b.setBackground(roundedBox(ctx, Color.parseColor("#E8F5F8"), 8, Color.parseColor("#9FD3DF"), 1));
        return b;
    }
}
