package com.annguyen.staff;

import android.content.Context;
import android.content.Intent;

/**
 * Lop tuong thich dieu huong nhanh tu Hop viec To-Do Inbox toi cac man hinh dich (v1.5.0 Build 9).
 */
public final class ExecutiveTodoHelper {

    private ExecutiveTodoHelper() {
    }

    public static void openAccountingDesk(Context ctx, int initialTab, String focusId) {
        if (ctx == null) {
            return;
        }
        Intent i = new Intent(ctx, AccountingDeskActivity.class);
        i.putExtra(AccountingDeskActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusId != null && !focusId.trim().isEmpty()) {
            i.putExtra(AccountingDeskActivity.EXTRA_FOCUS_RECORD_ID, focusId.trim());
        }
        ctx.startActivity(i);
    }

    public static void openManagerApproval(Context ctx, int initialTab, String focusId) {
        if (ctx == null) {
            return;
        }
        Intent i = new Intent(ctx, ManagerApprovalActivity.class);
        i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, initialTab);
        if (focusId != null && !focusId.trim().isEmpty()) {
            i.putExtra(ManagerApprovalActivity.EXTRA_FOCUS_RECORD_ID, focusId.trim());
        }
        ctx.startActivity(i);
    }
}
