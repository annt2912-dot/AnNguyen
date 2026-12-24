package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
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

import java.io.File;
import java.security.GeneralSecurityException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ban Lam Viec Di Dong Trung Tam — An Nguyen Staff Mobile v1.5.0_Official (versionCode 9).
 * - Hop nhat 6 vai tro RBAC tren WebScript v8.6 / v8.6.5 / v8.7.0 Unified Master:
 *   ROOT_ADMIN, ADMIN, ACCOUNTANT, CSKH, TECHNICIAN, VIEWER.
 * - Thanh lenh nhanh 1 cham: Quet QR Dang nhap Web/PC, Hop Tiep nhan Gemini PDF AI, Cong WebView SSO
 *   va loi tat mo thang Kho Hang WMS & Hai Quan AI (?view=warehouse_ai).
 * - Hop viec To-Do Inbox nhay thang toi man hinh dich & Tong quan Dong tien / Lai gop 2 Phap nhan.
 * - Giu nguyen bo Cap nhat OTA Ky so RSA-2048 chuan ANMAPK1 (Optional / Mandatory + ApkFileProvider).
 */
public class MainActivity extends Activity {

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_WARN       = Color.parseColor("#B45309");
    private static final int COLOR_RED        = Color.parseColor("#B42318");
    private static final int COLOR_PURPLE     = Color.parseColor("#5B21B6");

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private boolean otaCheckInFlight = false;
    private boolean otaDownloadInFlight = false;
    private AlertDialog activeMandatoryDialog = null;

    // Live Snapshot Counters for Role-Based To-Do Inbox & Dual-Entity Overview
    private JSONObject execDualJson = null;
    private int todoPendingLicCount = 0;
    private int todoReplacePcCount = 0;
    private int todoPendingHrCount = 0;
    private int todoPendingEscalationCount = 0;
    private int todoHoldingIntakeCount = 0;
    private int todoReadyKctDraftsCount = 0;
    private int todoWmsPendingDraftsCount = 0;

    private TextView tvSessionClockBadge = null;
    private Button btnOtaManualCheck = null;
    private TextView tvOtaStatusMessage = null;

    private final Runnable secondTickRunnable = new Runnable() {
        @Override
        public void run() {
            refreshSessionClockAndOtaCooldownUi();
            uiHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(true, null);
            return;
        }
        rebuildWorkspaceUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SecureSessionStore.isUnlockRequired(this)) {
            redirectToAuth(true, null);
            return;
        }
        rebuildWorkspaceUi();
        uiHandler.removeCallbacks(secondTickRunnable);
        uiHandler.post(secondTickRunnable);

        verifyRemoteSessionHeartbeat();
        warmUpV86WorkspaceSnapshots();

        OtaUpdateManager.OtaReleaseInfo cachedRel = OtaUpdateManager.getCachedAvailableRelease(this);
        if (cachedRel != null && cachedRel.isMandatory) {
            showMandatoryUpdateModal(cachedRel);
        } else if (OtaUpdateManager.shouldRunSilentStartupCheck(this) && !otaCheckInFlight && !otaDownloadInFlight) {
            executeOtaCheck(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(secondTickRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        SecureSessionStore.markAppBackgroundedNow(this);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        dismissMandatoryModalQuietly();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private void redirectToAuth(boolean forceUnlock, String revokedReason) {
        dismissMandatoryModalQuietly();
        Intent i = new Intent(this, AuthActivity.class);
        i.putExtra(AuthActivity.EXTRA_FORCE_UNLOCK, forceUnlock);
        if (revokedReason != null && !revokedReason.isEmpty()) {
            i.putExtra(AuthActivity.EXTRA_REVOKED_REASON, revokedReason);
        }
        startActivity(i);
        finish();
    }

    private void dismissMandatoryModalQuietly() {
        if (activeMandatoryDialog != null) {
            try {
                if (activeMandatoryDialog.isShowing()) {
                    activeMandatoryDialog.dismiss();
                }
            } catch (RuntimeException ignored) {
            }
            activeMandatoryDialog = null;
        }
    }

    // =========================================================================
    // HEARTBEAT & WARM-UP DU LIEU TONG HOP WEBSCRIPT v8.6 / v8.6.5
    // =========================================================================
    private void verifyRemoteSessionHeartbeat() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final RelayApiClient.HeartbeatResult hb =
                        RelayApiClient.checkSessionHeartbeat(MainActivity.this, sess, isEn);
                if (hb.revoked) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                SecureSessionStore.clearSessionAndPin(MainActivity.this);
                                redirectToAuth(false, hb.message);
                            }
                        }
                    });
                } else if (hb.ok && hb.latestOtaVersionCode > StaffConfig.APP_VERSION_CODE && !otaCheckInFlight) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !otaCheckInFlight && !otaDownloadInFlight) {
                                executeOtaCheck(false);
                            }
                        }
                    });
                }
            }
        });
    }

    private void warmUpV86WorkspaceSnapshots() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            return;
        }
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                V86RpcBridgeClient.RpcOutcome mainOut = V86RpcBridgeClient.fetchAdminPortalSnapshot(MainActivity.this);
                if (mainOut.sessionRevoked) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, "Phiên thiết bị đã bị Quản trị viên thu hồi.");
                        }
                    });
                    return;
                }
                if (mainOut.ok && mainOut.dataObj != null) {
                    JSONObject cnt = mainOut.dataObj.optJSONObject("counts");
                    if (cnt != null) {
                        todoPendingLicCount = cnt.optInt("pending", 0);
                        todoReplacePcCount = cnt.optInt("replacePending", 0);
                    }
                    JSONObject einvP = mainOut.dataObj.optJSONObject("einvoicePortal");
                    if (einvP != null) {
                        todoReadyKctDraftsCount = einvP.optInt("readyCount", 0);
                    }
                }

                if (!sess.isFieldTechnicianOnly()) {
                    JSONObject siFlt = new JSONObject();
                    try {
                        siFlt.put("limit", 25);
                    } catch (JSONException ignored) {
                    }
                    V86RpcBridgeClient.RpcOutcome siOut =
                            V86RpcBridgeClient.getSmartIntakeRegistryDashboard(MainActivity.this, siFlt);
                    if (siOut.ok && siOut.dataObj != null && siOut.dataObj.optJSONObject("stats") != null) {
                        todoHoldingIntakeCount = siOut.dataObj.optJSONObject("stats").optInt("holdingCount", 0);
                    }
                }

                if (sess.canAccountingAndEinvoice()) {
                    V86RpcBridgeClient.RpcOutcome exOut =
                            V86RpcBridgeClient.getExecutiveDualSnapshot(MainActivity.this);
                    if (exOut.ok && exOut.dataObj != null) {
                        execDualJson = exOut.dataObj;
                        JSONObject opsH = exOut.dataObj.optJSONObject("opsHealth");
                        if (opsH != null) {
                            todoPendingEscalationCount = opsH.optInt("escalationsPendingCount", 0);
                        }
                    }

                    V86RpcBridgeClient.RpcOutcome wmsOut =
                            V86RpcBridgeClient.listWmsPendingQueue(MainActivity.this, "ALL");
                    if (wmsOut.ok && wmsOut.dataObj != null) {
                        JSONArray drafts = wmsOut.dataObj.optJSONArray("drafts");
                        todoWmsPendingDraftsCount = drafts != null ? drafts.length() : 0;
                    }
                }

                if (sess.canManageHr()) {
                    V86RpcBridgeClient.RpcOutcome hrOut =
                            V86RpcBridgeClient.listStaffHrProfiles(MainActivity.this, new JSONObject());
                    if (hrOut.ok && hrOut.dataObj != null && hrOut.dataObj.optJSONObject("kpi") != null) {
                        todoPendingHrCount = hrOut.dataObj.optJSONObject("kpi").optInt("pendingApprovalCount", 0);
                    }
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing()) {
                            rebuildWorkspaceUi();
                        }
                    }
                });
            }
        });
    }

    // =========================================================================
    // GIAO DIEN BAN LAM VIEC TONG HOP 6 VAI TRO RBAC (v1.5.0 BUILD 9)
    // =========================================================================
    private void rebuildWorkspaceUi() {
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null) {
            redirectToAuth(false, null);
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(13), dp(13), dp(13), dp(28));

        // 1. Corporate & Staff Identity Header Card
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.VERTICAL);
        hdr.setBackground(roundedBox(COLOR_NAVY, 15, COLOR_TEAL, 1));
        hdr.setPadding(dp(15), dp(14), dp(15), dp(14));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvAppTitle = new TextView(this);
        tvAppTitle.setTextColor(Color.WHITE);
        tvAppTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvAppTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvAppTitle.setText("AN NGUYÊN STAFF v" + StaffConfig.APP_SEMVER);
        topRow.addView(tvAppTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLang = createMiniHeaderBtn(isEn ? "VI" : "EN");
        LinearLayout.LayoutParams lpLang = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        lpLang.rightMargin = dp(6);
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StaffConfig.toggleLanguage(MainActivity.this);
                rebuildWorkspaceUi();
            }
        });
        topRow.addView(btnLang, lpLang);

        Button btnGear = createMiniHeaderBtn("⚙️");
        btnGear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showOtaServerAndKeyDialog(isEn);
            }
        });
        topRow.addView(btnGear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
        hdr.addView(topRow);

        TextView tvStaffInfo = new TextView(this);
        tvStaffInfo.setTextColor(Color.parseColor("#E6B828"));
        tvStaffInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvStaffInfo.setTypeface(Typeface.DEFAULT_BOLD);
        tvStaffInfo.setPadding(0, dp(4), 0, dp(2));
        tvStaffInfo.setText(sess.fullName + " (" + sess.account + ") · " + sess.getLocalizedRoleBadge(isEn));
        hdr.addView(tvStaffInfo);

        tvSessionClockBadge = new TextView(this);
        tvSessionClockBadge.setTextColor(Color.parseColor("#A7F3D0"));
        tvSessionClockBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        tvSessionClockBadge.setPadding(0, 0, 0, dp(8));
        hdr.addView(tvSessionClockBadge);

        // Entity Switcher Bar (An Nguyen <-> Nam Thanh)
        LinearLayout entRow = new LinearLayout(this);
        entRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean isAnm = StaffConfig.ENTITY_AN_NGUYEN.equals(sess.activeEntity);

        Button btnAnm = createEntityPill("🏥 AN NGUYÊN (0317818605)", isAnm);
        LinearLayout.LayoutParams lpE1 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lpE1.rightMargin = dp(6);
        btnAnm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sess.canAccessEntity(StaffConfig.ENTITY_AN_NGUYEN)) {
                    SecureSessionStore.updateActiveEntity(MainActivity.this, StaffConfig.ENTITY_AN_NGUYEN);
                    rebuildWorkspaceUi();
                }
            }
        });
        entRow.addView(btnAnm, lpE1);

        Button btnNti = createEntityPill("🌐 NAM THANH (0318438162)", !isAnm);
        btnNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sess.canAccessEntity(StaffConfig.ENTITY_NAM_THANH)) {
                    SecureSessionStore.updateActiveEntity(MainActivity.this, StaffConfig.ENTITY_NAM_THANH);
                    rebuildWorkspaceUi();
                }
            }
        });
        entRow.addView(btnNti, new LinearLayout.LayoutParams(0, dp(36), 1f));
        hdr.addView(entRow);

        // Top 3 Quick Action Strip (QR Login PC · Smart Intake Gemini AI · WebView SSO)
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpQuick = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpQuick.topMargin = dp(9);
        quickRow.setLayoutParams(lpQuick);

        Button btnQrPc = createQuickTopBtn(isEn ? "📱 QR Login PC" : "📱 Quét QR PC", Color.parseColor("#0F766E"));
        LinearLayout.LayoutParams lpQ1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpQ1.rightMargin = dp(5);
        btnQrPc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, PortalQrLoginActivity.class));
            }
        });
        quickRow.addView(btnQrPc, lpQ1);

        Button btnSmartAi = createQuickTopBtn(isEn ? "📥 Gemini AI" : "📥 Nạp Hồ Sơ AI", COLOR_PURPLE);
        LinearLayout.LayoutParams lpQ2 = new LinearLayout.LayoutParams(0, dp(40), 1.08f);
        lpQ2.rightMargin = dp(5);
        btnSmartAi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SmartIntakeAiActivity.class));
            }
        });
        quickRow.addView(btnSmartAi, lpQ2);

        Button btnWebSso = createQuickTopBtn(isEn ? "🔒 Web SSO" : "🔒 Cổng Web", Color.parseColor("#1E3A8A"));
        btnWebSso.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PortalWebViewActivity.openPortalHome(MainActivity.this, "AdminPortal v8.6 Unified Master");
            }
        });
        quickRow.addView(btnWebSso, new LinearLayout.LayoutParams(0, dp(40), 0.92f));
        hdr.addView(quickRow);

        // Dedicated v8.6.5 WMS Warehouse & Gemini Customs AI SSO Shortcut
        Button btnWmsPortal = createQuickTopBtn(
                isEn ? "🏭 WMS Warehouse & Customs AI (v8.6.5)" : "🏭 Kho Hàng WMS & Hải Quan AI (v8.6.5)",
                Color.parseColor("#047857"));
        LinearLayout.LayoutParams lpWms = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lpWms.topMargin = dp(6);
        btnWmsPortal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PortalWebViewActivity.openPortalView(
                        MainActivity.this,
                        "warehouse_ai",
                        null,
                        isEn ? "WMS Warehouse & Gemini Customs AI" : "Kho Hàng WMS & Hải Quan AI v8.6.5"
                );
            }
        });
        hdr.addView(btnWmsPortal, lpWms);
        root.addView(hdr);

        // 2. Role-Based To-Do Inbox Card
        View todoCard = buildRoleTodoInboxCard(sess, isEn);
        if (todoCard != null) {
            root.addView(todoCard);
        }

        // 3. Dual-Entity Cashflow & Profit Card (Managers & Accountants only)
        if (sess.canAccountingAndEinvoice() && execDualJson != null) {
            root.addView(buildDualEntitySnapshotCard(isEn));
        }

        // 4. Role-Based Department Cards
        if (sess.isManager()) {
            root.addView(buildManagerExecutiveCard(sess, isEn));
        }
        if (sess.canAccountingAndEinvoice()) {
            root.addView(buildAccountingAndEinvoiceCard(sess, isEn));
        }
        root.addView(buildSalesCsTechAndWordCard(sess, isEn));

        // 5. OTA Software Update Card (ANMAPK1 RSA-2048)
        root.addView(buildOtaUpdateCard(sess, isEn));

        scroll.addView(root);
        setContentView(scroll);
        refreshSessionClockAndOtaCooldownUi();
    }

    private View buildRoleTodoInboxCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        TextView tvHdr = createCardTitle(isEn ? "⚡ Actionable To-Do Inbox" : "⚡ Hộp Việc Cần Xử Lý (1 Chạm Tới Đích)");
        card.addView(tvHdr);

        int itemsAdded = 0;

        if (sess.isManager() && todoPendingLicCount > 0) {
            card.addView(createTodoJumpChip(
                    "🔑 " + todoPendingLicCount + " yêu cầu cấp License ANM4 đang chờ ký duyệt"
                            + (todoReplacePcCount > 0 ? (" (gồm " + todoReplacePcCount + " ca Đổi PC)") : ""),
                    COLOR_WARN,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(MainActivity.this, ManagerApprovalActivity.class);
                            i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, ManagerApprovalActivity.TAB_LICENSE_PIN);
                            startActivity(i);
                        }
                    }));
            itemsAdded++;
        }

        if (sess.canManageHr() && todoPendingHrCount > 0) {
            card.addView(createTodoJumpChip(
                    "👥 " + todoPendingHrCount + " hồ sơ Nhân viên mới (đã xác thực OTP Gmail) chờ phê duyệt",
                    COLOR_PURPLE,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(MainActivity.this, ManagerApprovalActivity.class);
                            i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, ManagerApprovalActivity.TAB_HR_PROFILES);
                            startActivity(i);
                        }
                    }));
            itemsAdded++;
        }

        if (sess.isManager() && todoPendingEscalationCount > 0) {
            card.addView(createTodoJumpChip(
                    "📨 " + todoPendingEscalationCount + " tờ trình nội bộ đang chờ ý kiến chỉ đạo Giám đốc",
                    COLOR_NAVY,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(MainActivity.this, ManagerApprovalActivity.class);
                            i.putExtra(ManagerApprovalActivity.EXTRA_INITIAL_TAB, ManagerApprovalActivity.TAB_ESCALATION_DEVICES);
                            startActivity(i);
                        }
                    }));
            itemsAdded++;
        }

        if (sess.canAccountingAndEinvoice() && todoWmsPendingDraftsCount > 0) {
            card.addView(createTodoJumpChip(
                    "🏭 " + todoWmsPendingDraftsCount + " dự thảo Phiếu Nhập/Xuất Kho (Hải quan / Hóa đơn) chờ duyệt WMS",
                    COLOR_GREEN,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            PortalWebViewActivity.openPortalView(
                                    MainActivity.this,
                                    "wms",
                                    null,
                                    isEn ? "WMS Warehouse Approval Queue" : "Duyệt Nhập/Xuất Kho WMS v8.6.5"
                            );
                        }
                    }));
            itemsAdded++;
        }

        if (sess.canAccountingAndEinvoice() && todoReadyKctDraftsCount > 0) {
            card.addView(createTodoJumpChip(
                    "🧾 " + todoReadyKctDraftsCount + " hóa đơn nháp KCT sẵn sàng đẩy lên einvoice.com.vn",
                    COLOR_GREEN,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(MainActivity.this, AccountingDeskActivity.class);
                            i.putExtra(AccountingDeskActivity.EXTRA_INITIAL_TAB, AccountingDeskActivity.TAB_EINVOICE_DRAFTS);
                            startActivity(i);
                        }
                    }));
            itemsAdded++;
        }

        if (!sess.isFieldTechnicianOnly() && todoHoldingIntakeCount > 0) {
            card.addView(createTodoJumpChip(
                    "🟡 " + todoHoldingIntakeCount + " hồ sơ trong 00_HopThu_ChoPhanLoai chờ xác nhận thư mục",
                    COLOR_TEAL,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(MainActivity.this, SmartIntakeAiActivity.class);
                            i.putExtra(SmartIntakeAiActivity.EXTRA_INITIAL_TAB, SmartIntakeAiActivity.TAB_HOLDING);
                            startActivity(i);
                        }
                    }));
            itemsAdded++;
        }

        if (itemsAdded == 0) {
            TextView tvClean = new TextView(this);
            tvClean.setTextColor(COLOR_GREEN);
            tvClean.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            tvClean.setPadding(0, dp(4), 0, 0);
            tvClean.setText(isEn
                    ? "✓ All queues clear! Tap Refresh anytime to sync latest ERP activity."
                    : "✓ Mọi hàng đợi theo vai trò của bạn hiện đã xử lý gọn gàng!");
            card.addView(tvClean);
        }
        return card;
    }

    private View buildDualEntitySnapshotCard(boolean isEn) {
        LinearLayout card = createCardContainer();
        card.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 14, COLOR_TEAL, 1));

        String monthLbl = execDualJson.optString("currentMonthLabel", "");
        String yrLbl = execDualJson.optString("currentYear", "2026");
        card.addView(createCardTitle(isEn
                ? ("📊 Dual-Entity Snapshot (" + monthLbl + ")")
                : ("📊 Tổng Quan 2 Pháp Nhân · An Nguyên + Nam Thanh (" + monthLbl + ")")));

        JSONObject cash = execDualJson.optJSONObject("cashInflow");
        JSONObject dd = execDualJson.optJSONObject("dealsAndDebt");
        JSONObject bc = execDualJson.optJSONObject("bctcJointCapacity");

        long anMonth = (cash != null && cash.optJSONObject("anNguyen") != null)
                ? cash.optJSONObject("anNguyen").optLong("month", 0L) : 0L;
        long ntMonth = (cash != null && cash.optJSONObject("namThanh") != null)
                ? cash.optJSONObject("namThanh").optLong("month", 0L) : 0L;
        long combYtd = (cash != null && cash.optJSONObject("combined") != null)
                ? cash.optJSONObject("combined").optLong("ytd", 0L) : 0L;

        long combGp = (dd != null && dd.optJSONObject("combined") != null)
                ? dd.optJSONObject("combined").optLong("grossProfitVnd", 0L) : 0L;
        long combAr = (dd != null && dd.optJSONObject("combined") != null)
                ? dd.optJSONObject("combined").optLong("arRemainVnd", 0L) : 0L;
        long jointRev = bc != null ? bc.optLong("combinedLatestRevVnd", 0L) : 0L;

        TextView tvBody = new TextView(this);
        tvBody.setTextColor(COLOR_TEXT_DARK);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvBody.setLineSpacing(0f, 1.25f);
        tvBody.setPadding(0, dp(4), 0, 0);
        tvBody.setText("• Thực thu tháng này: ACB An Nguyên " + formatVnd(anMonth)
                + " | MB Nam Thanh " + formatVnd(ntMonth)
                + "\n• Thực thu lũy kế năm " + yrLbl + " (Cụm 2 Cty): " + formatVnd(combYtd)
                + "\n• Lãi gộp Thương vụ P&L: " + formatVnd(combGp)
                + " | Phải thu còn lại: " + formatVnd(combAr)
                + (jointRev > 0L ? ("\n• Doanh thu thuần BCTC Liên danh gần nhất: " + formatVnd(jointRev)) : ""));
        card.addView(tvBody);
        return card;
    }

    private View buildManagerExecutiveCard(final SecureSessionStore.StaffSession sess, boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createCardTitle(isEn
                ? "🛡️ 1. Executive Management · ANM4 · Staff HR & Deal P&L"
                : "🛡️ 1. Ban Giám Đốc · Ký Duyệt ANM4 · Nhân Sự HR & Lãi Gộp"));

        Button btnPinAndHr = createPrimaryBtn(
                isEn ? "🔑 Approve ANM4 License · Staff HR & VietQR Payroll"
                        : "🔑 Ký Duyệt ANM4 · Duyệt Nhân Sự HR & Chi Lương VietQR",
                COLOR_NAVY);
        btnPinAndHr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, ManagerApprovalActivity.class));
            }
        });
        card.addView(btnPinAndHr, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpR2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpR2.topMargin = dp(7);
        row2.setLayoutParams(lpR2);

        Button btnDealPnl = createSecondaryActionBtn(isEn ? "📈 Deal P&L" : "📈 Thương Vụ P&L");
        LinearLayout.LayoutParams lpB1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lpB1.rightMargin = dp(6);
        btnDealPnl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, WordContractAndDealActivity.class);
                i.putExtra(WordContractAndDealActivity.EXTRA_INITIAL_TAB, WordContractAndDealActivity.TAB_DEAL_PNL);
                startActivity(i);
            }
        });
        row2.addView(btnDealPnl, lpB1);

        Button btnOtaCenter = createSecondaryActionBtn(isEn ? "🚀 Publish OTA" : "🚀 Quản Trị OTA");
        btnOtaCenter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PortalWebViewActivity.openPortalView(MainActivity.this, "staff_admin", null, "Trung Tâm OTA & Thiết Bị");
            }
        });
        row2.addView(btnOtaCenter, new LinearLayout.LayoutParams(0, dp(40), 1f));
        card.addView(row2);
        return card;
    }

    private View buildAccountingAndEinvoiceCard(final SecureSessionStore.StaffSession sess, boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createCardTitle(isEn
                ? "🏦 2. Accounting · E-Invoice Ledger (2023–2026) & ACB/MB"
                : "🏦 2. Kế Toán · Sổ Doanh Thu E-Invoice (2023–2026) & ACB/MB"));

        Button btnEinvoiceSales = createPrimaryBtn(
                isEn ? "🧾 E-Invoice Sales Ledger 2023–2026 & Direct Sync"
                        : "🧾 Sổ Doanh Thu E-Invoice 2023–2026 · Nạp .XLSX & Direct Sync",
                COLOR_TEAL);
        btnEinvoiceSales.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, EinvoiceSalesMobileActivity.class);
                i.putExtra(EinvoiceSalesMobileActivity.EXTRA_INITIAL_COMPANY, sess.activeEntity);
                startActivity(i);
            }
        });
        card.addView(btnEinvoiceSales, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        Button btnAccDesk = createSecondaryActionBtn(
                isEn ? "🏦 ACB 359061018 / MB 363155969 · VietQR & 50-Col KCT Drafts"
                        : "🏦 Báo Có ACB/MB · Công Nợ VietQR MB & Đẩy Nháp KCT 50 Cột");
        LinearLayout.LayoutParams lpAcc = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpAcc.topMargin = dp(7);
        btnAccDesk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, AccountingDeskActivity.class));
            }
        });
        card.addView(btnAccDesk, lpAcc);
        return card;
    }

    private View buildSalesCsTechAndWordCard(final SecureSessionStore.StaffSession sess, boolean isEn) {
        LinearLayout card = createCardContainer();
        boolean isTechOnly = sess.isFieldTechnicianOnly();
        card.addView(createCardTitle(isTechOnly
                ? "🔧 Phân Khu Kỹ Thuật Hiện Trường · BBNT & Bảo Hành Serial"
                : (isEn ? "💼 Sales · CS/Tech · Word A4 Contracts & e-GP Bidding"
                        : "💼 Kinh Doanh · CSKH · Kỹ Thuật · Word A4 & Hồ Sơ Thầu e-GP")));

        if (!isTechOnly) {
            Button btnWordVault = createPrimaryBtn(
                    isEn ? "✍️ Word A4 Contract Generator (Zalo Share) & e-GP Vault"
                            : "✍️ Trộn Hợp Đồng Word Khổ A4 (Gửi Zalo) & Kho Thầu e-GP",
                    COLOR_NAVY);
            btnWordVault.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = new Intent(MainActivity.this, WordContractAndDealActivity.class);
                    i.putExtra(WordContractAndDealActivity.EXTRA_INITIAL_COMPANY, sess.activeEntity);
                    startActivity(i);
                }
            });
            card.addView(btnWordVault, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        }

        LinearLayout rowTools = new LinearLayout(this);
        rowTools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRt = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRt.topMargin = dp(7);
        rowTools.setLayoutParams(lpRt);

        Button btnLookup = createSecondaryActionBtn(isEn ? "🔍 Queue & Serial" : "🔍 Tra Máy & Serial");
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp1.rightMargin = dp(6);
        btnLookup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, CsTechLookupActivity.class));
            }
        });
        rowTools.addView(btnLookup, lp1);

        Button btnVoucher = createSecondaryActionBtn(isEn ? "📸 MST & BBNT" : "📸 Tra MST & BBNT");
        btnVoucher.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, DriveVoucherActivity.class));
            }
        });
        rowTools.addView(btnVoucher, new LinearLayout.LayoutParams(0, dp(42), 1f));
        card.addView(rowTools);

        Button btnSmartIntake = createSecondaryActionBtn(
                isTechOnly
                        ? "📸 Nạp Ảnh Hiện Trường BBNT / Tem Serial (Chống Trùng SHA-256)"
                        : "📥 Hộp Tiếp Nhận Đa Định Dạng (PDF·XML·Word·Excel) & Gemini AI");
        LinearLayout.LayoutParams lpSi = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lpSi.topMargin = dp(7);
        btnSmartIntake.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SmartIntakeAiActivity.class));
            }
        });
        card.addView(btnSmartIntake, lpSi);
        return card;
    }

    // =========================================================================
    // THE CAP NHAT PHAN MEM OTA NOI BO (ANMAPK1 RSA-2048)
    // =========================================================================
    private View buildOtaUpdateCard(final SecureSessionStore.StaffSession sess, final boolean isEn) {
        LinearLayout card = createCardContainer();
        card.addView(createCardTitle(isEn
                ? ("🚀 Internal OTA Update · v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ")")
                : ("🚀 Cập Nhật Phần Mềm OTA · v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ")")));

        tvOtaStatusMessage = new TextView(this);
        tvOtaStatusMessage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvOtaStatusMessage.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvOtaStatusMessage.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpMsg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpMsg.bottomMargin = dp(8);
        card.addView(tvOtaStatusMessage, lpMsg);

        final OtaUpdateManager.OtaReleaseInfo avail = OtaUpdateManager.getCachedAvailableRelease(this);
        if (avail != null && avail.versionCode > StaffConfig.APP_VERSION_CODE) {
            LinearLayout upBox = new LinearLayout(this);
            upBox.setOrientation(LinearLayout.VERTICAL);
            upBox.setBackground(roundedBox(Color.parseColor("#FFFBEB"), 10, COLOR_WARN, 1));
            upBox.setPadding(dp(11), dp(9), dp(11), dp(10));
            LinearLayout.LayoutParams lpUp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpUp.bottomMargin = dp(8);

            TextView tvRel = new TextView(this);
            tvRel.setTextColor(COLOR_TEXT_DARK);
            tvRel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
            tvRel.setText("🌟 Đã có bản mới v" + avail.semVer + " (Build " + avail.versionCode
                    + " · " + avail.formatFileSize() + ")\n" + avail.getLocalizedNotes(isEn));
            upBox.addView(tvRel);

            final ProgressBar dlBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            dlBar.setMax(100);
            dlBar.setVisibility(View.GONE);
            upBox.addView(dlBar);

            final TextView tvProg = new TextView(this);
            tvProg.setTextColor(COLOR_TEXT_MUTED);
            tvProg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
            tvProg.setVisibility(View.GONE);
            upBox.addView(tvProg);

            final Button btnInstallNow = createPrimaryBtn(
                    "⬇️ Tải & Cài Đè Bản v" + avail.semVer + " (Giữ Nguyên Phiên & Vân Tay)",
                    COLOR_GREEN);
            LinearLayout.LayoutParams lpIn = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            lpIn.topMargin = dp(8);
            btnInstallNow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlBar.setVisibility(View.VISIBLE);
                    tvProg.setVisibility(View.VISIBLE);
                    File ready = OtaUpdateManager.getReadyToInstallStagedApk(MainActivity.this);
                    if (ready != null) {
                        launchStagedApkInstaller(ready, isEn);
                    } else {
                        startOtaDownloadAndInstall(avail, sess, dlBar, tvProg, btnInstallNow);
                    }
                }
            });
            upBox.addView(btnInstallNow, lpIn);
            card.addView(upBox, lpUp);
        }

        btnOtaManualCheck = createSecondaryActionBtn(
                isEn ? "🔄 Check for OTA Update" : "🔄 Kiểm Tra Bản Cập Nhật OTA Mới");
        btnOtaManualCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeOtaCheck(true);
            }
        });
        card.addView(btnOtaManualCheck, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        return card;
    }

    private void refreshSessionClockAndOtaCooldownUi() {
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        boolean isEn = StaffConfig.isEnglish(this);
        if (tvSessionClockBadge != null && sess != null) {
            if (sess.offlineDemoMode) {
                tvSessionClockBadge.setText("🧪 Chế độ Kiểm thử Nội bộ (Offline Demo)");
            } else if (sess.portalSessionExpiresAtMs > 0L) {
                long remSec = sess.getRemainingPortalSeconds();
                long mm = remSec / 60L;
                long ss = remSec % 60L;
                tvSessionClockBadge.setText(String.format(Locale.US,
                        isEn ? "🔒 1-Hour Cloud Session ANMSESS1: %02d:%02d remaining"
                                : "🔒 Phiên bảo mật Cổng v8.6.5 (ANMSESS1): còn %02d:%02d",
                        mm, ss));
            } else {
                tvSessionClockBadge.setText("🟢 Phiên di động trực tuyến đã mã hóa AndroidKeyStore");
            }
        }
        refreshOtaCheckButtonState();
    }

    private void refreshOtaCheckButtonState() {
        if (btnOtaManualCheck == null) {
            return;
        }
        boolean isEn = StaffConfig.isEnglish(this);
        if (otaCheckInFlight) {
            btnOtaManualCheck.setEnabled(false);
            btnOtaManualCheck.setText(isEn ? "⏳ Checking OTA channel..." : "⏳ Đang kiểm tra kênh Staff_Apk_Releases...");
            return;
        }
        long remSec = OtaUpdateManager.getRemainingCooldownSeconds(this);
        if (remSec > 0L) {
            btnOtaManualCheck.setEnabled(false);
            btnOtaManualCheck.setText(String.format(Locale.US,
                    isEn ? "⏳ Next manual check in %02d:%02d" : "⏳ Kiểm tra thủ công tiếp theo sau %02d:%02d",
                    remSec / 60L, remSec % 60L));
        } else {
            btnOtaManualCheck.setEnabled(!otaDownloadInFlight);
            btnOtaManualCheck.setText(isEn ? "🔄 Check for OTA Update" : "🔄 Kiểm Tra Bản Cập Nhật OTA Mới");
        }
    }

    private void showOtaInlineBanner(String msg, boolean isError) {
        if (tvOtaStatusMessage == null || msg == null || msg.isEmpty()) {
            return;
        }
        tvOtaStatusMessage.setText(msg);
        tvOtaStatusMessage.setTextColor(isError ? COLOR_RED : COLOR_GREEN);
        tvOtaStatusMessage.setBackground(roundedBox(
                isError ? Color.parseColor("#FEE4E2") : Color.parseColor("#DCFAE6"),
                9,
                isError ? Color.parseColor("#FDA29B") : Color.parseColor("#75E0A7"),
                1));
        tvOtaStatusMessage.setVisibility(View.VISIBLE);
    }

    private void executeOtaCheck(final boolean isManualPress) {
        if (otaCheckInFlight || otaDownloadInFlight) {
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        final boolean isEn = StaffConfig.isEnglish(this);
        otaCheckInFlight = true;
        refreshOtaCheckButtonState();

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.CheckResult res =
                        OtaUpdateManager.checkForUpdate(MainActivity.this, sess, isManualPress, isEn);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        otaCheckInFlight = false;
                        if (isFinishing()) {
                            return;
                        }
                        if (res.sessionRevoked) {
                            SecureSessionStore.clearSessionAndPin(MainActivity.this);
                            redirectToAuth(false, res.message);
                            return;
                        }
                        rebuildWorkspaceUi();
                        if (isManualPress || res.updateAvailable) {
                            showOtaInlineBanner(res.message, !res.ok && !res.cooldownBlocked);
                        }
                        if (res.updateAvailable && res.releaseInfo != null && res.releaseInfo.isMandatory) {
                            showMandatoryUpdateModal(res.releaseInfo);
                        }
                    }
                });
            }
        });
    }

    private void startOtaDownloadAndInstall(
            final OtaUpdateManager.OtaReleaseInfo release,
            final SecureSessionStore.StaffSession sess,
            final ProgressBar bar,
            final TextView tvProg,
            final Button triggerBtn) {
        if (otaDownloadInFlight || release == null) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        otaDownloadInFlight = true;
        if (triggerBtn != null) {
            triggerBtn.setEnabled(false);
        }

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.DownloadResult dl = OtaUpdateManager.downloadAndVerifyRelease(
                        MainActivity.this,
                        sess,
                        release,
                        isEn,
                        new OtaUpdateManager.ProgressListener() {
                            @Override
                            public void onProgress(final int percent, final String statusText) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (bar != null) {
                                            bar.setProgress(percent);
                                        }
                                        if (tvProg != null) {
                                            tvProg.setText(statusText);
                                        }
                                    }
                                });
                            }
                        }
                );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        otaDownloadInFlight = false;
                        if (triggerBtn != null) {
                            triggerBtn.setEnabled(true);
                        }
                        if (isFinishing()) {
                            return;
                        }
                        if (dl.ok && dl.stagedApkFile != null) {
                            launchStagedApkInstaller(dl.stagedApkFile, isEn);
                        } else {
                            showOtaInlineBanner(dl.message, true);
                            if (tvProg != null) {
                                tvProg.setText(dl.message);
                            }
                        }
                    }
                });
            }
        });
    }

    private void launchStagedApkInstaller(File stagedApk, boolean isEn) {
        if (stagedApk == null || !stagedApk.exists()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            Intent permIntent = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(permIntent);
            Toast.makeText(
                    this,
                    isEn ? "Please toggle 'Allow from this source' once, then return to tap Install."
                            : "Hãy gạt bật 'Cho phép từ nguồn này' 1 lần, sau đó quay lại bấm Cài đặt.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent installIntent = ApkFileProvider.buildInstallIntent(this, stagedApk);
            startActivity(installIntent);
        } catch (Exception ex) {
            showOtaInlineBanner((isEn ? "Installer launch error: " : "Lỗi mở trình cài đặt APK: ") + ex.getMessage(), true);
        }
    }

    private void showMandatoryUpdateModal(final OtaUpdateManager.OtaReleaseInfo release) {
        if (release == null || isFinishing()) {
            return;
        }
        if (activeMandatoryDialog != null && activeMandatoryDialog.isShowing()) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(this);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(12));

        TextView tvBody = new TextView(this);
        tvBody.setTextColor(COLOR_TEXT_DARK);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvBody.setText((isEn
                ? "An Nguyen Management published a MANDATORY update v" + release.semVer
                + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nRelease Notes:\n"
                : "Ban Giám đốc An Nguyên đã phát hành BẢN CẬP NHẬT BẮT BUỘC v" + release.semVer
                + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nNội dung nâng cấp:\n")
                + release.getLocalizedNotes(isEn));
        box.addView(tvBody);

        final ProgressBar modalBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        modalBar.setMax(100);
        modalBar.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBar.topMargin = dp(12);
        box.addView(modalBar, lpBar);

        final TextView tvModalProg = new TextView(this);
        tvModalProg.setTextColor(COLOR_TEXT_MUTED);
        tvModalProg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvModalProg.setPadding(0, dp(4), 0, dp(10));
        tvModalProg.setText(isEn
                ? "SHA-256 + RSA-2048 (ANMAPK1) verified before install."
                : "Tự động đối chiếu SHA-256 + chữ ký RSA-2048 (ANMAPK1) trước khi cài đè.");
        box.addView(tvModalProg);

        final Button btnNow = createPrimaryBtn(
                isEn ? ("⬇️ UPDATE NOW TO v" + release.semVer) : ("⬇️ TẢI & CẬP NHẬT NGAY LÊN v" + release.semVer),
                COLOR_WARN);
        btnNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File ready = OtaUpdateManager.getReadyToInstallStagedApk(MainActivity.this);
                if (ready != null) {
                    launchStagedApkInstaller(ready, isEn);
                } else {
                    startOtaDownloadAndInstall(release, sess, modalBar, tvModalProg, btnNow);
                }
            }
        });
        box.addView(btnNow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        Button btnEmergency = createSecondaryActionBtn(
                isEn ? "⚙️ Server Settings / Sign Out" : "⚙️ Cấu hình Máy chủ / Đăng xuất");
        LinearLayout.LayoutParams lpEm = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        lpEm.topMargin = dp(8);
        btnEmergency.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showOtaServerAndKeyDialog(isEn);
            }
        });
        box.addView(btnEmergency, lpEm);

        activeMandatoryDialog = new AlertDialog.Builder(this)
                .setTitle(isEn ? "⚠️ Mandatory Software Update" : "⚠️ Yêu cầu Cập nhật Phần mềm Bắt buộc")
                .setView(box)
                .setCancelable(false)
                .create();
        activeMandatoryDialog.show();
    }

    private void showOtaServerAndKeyDialog(final boolean isEn) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        TextView tvStatus = new TextView(this);
        tvStatus.setTextColor(COLOR_TEXT_MUTED);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tvStatus.setText(StaffConfig.isUsingCustomRelayEndpoint(this)
                ? (isEn ? "Endpoint: Using Custom HTTPS Relay URL" : "Máy chủ hiện tại: Đang dùng URL HTTPS tùy chỉnh")
                : (isEn ? "Endpoint: Pre-embedded XOR An Nguyen WebScript" : "Máy chủ hiện tại: Cổng WebScript An Nguyên nhúng sẵn XOR"));
        box.addView(tvStatus);

        box.addView(createDialogLabel(isEn
                ? "1. Custom Relay HTTPS URL (blank = embedded An Nguyen default):"
                : "1. URL Google Apps Script HTTPS tùy chỉnh (để trống = mặc định An Nguyên):"));
        final EditText etUrl = createDialogInput("https://...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        if (StaffConfig.isUsingCustomRelayEndpoint(this)) {
            etUrl.setText(StaffConfig.getActiveRelayUrl(this));
        }
        box.addView(etUrl);

        box.addView(createDialogLabel(isEn
                ? "2. Custom Relay Secret Token (blank = embedded token):"
                : "2. Khóa Relay Secret Token (để trống = dùng khóa mặc định nhúng sẵn):"));
        final EditText etToken = createDialogInput("X-Relay-Token",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        box.addView(etToken);

        box.addView(createDialogLabel(isEn
                ? "3. Custom RSA-2048 Public Key XML / PEM for ANMAPK1 (optional):"
                : "3. Khóa công khai RSA-2048 (<RSAKeyValue> hoặc PEM — để trống = mặc định):"));
        final EditText etRsa = createDialogInput("<RSAKeyValue><Modulus>...</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        box.addView(etRsa);

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle(isEn ? "⚙️ OTA Server & RSA-2048 Verifier" : "⚙️ Cấu hình Máy chủ OTA & Khóa RSA-2048")
                .setView(sv)
                .setPositiveButton(isEn ? "Save" : "Lưu cấu hình", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String u = etUrl.getText().toString().trim();
                        String t = etToken.getText().toString().trim();
                        String k = etRsa.getText().toString().trim();

                        if (!u.isEmpty() && !u.startsWith("https://")) {
                            Toast.makeText(MainActivity.this,
                                    "URL Máy chủ bắt buộc bắt đầu bằng https://", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (!k.isEmpty()) {
                            try {
                                StaffConfig.parseRsaPublicKey(k);
                            } catch (GeneralSecurityException ex) {
                                Toast.makeText(MainActivity.this,
                                        "Khóa RSA-2048 không hợp lệ: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                                return;
                            }
                            StaffConfig.saveCustomRsaPublicKey(MainActivity.this, k);
                        }
                        StaffConfig.saveCustomRelayEndpoint(MainActivity.this, u, t);
                        Toast.makeText(MainActivity.this, "Đã lưu cấu hình Máy chủ & Khóa OTA.", Toast.LENGTH_SHORT).show();
                        rebuildWorkspaceUi();
                    }
                })
                .setNeutralButton(isEn ? "Reset Default" : "Khôi phục mặc định", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StaffConfig.resetToEmbeddedRelayEndpoint(MainActivity.this);
                        StaffConfig.saveCustomRsaPublicKey(MainActivity.this, "");
                        Toast.makeText(MainActivity.this, "Đã khôi phục cổng WebScript mặc định.", Toast.LENGTH_SHORT).show();
                        rebuildWorkspaceUi();
                    }
                })
                .setNegativeButton(isEn ? "Sign Out" : "Đăng xuất", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SecureSessionStore.clearSessionAndPin(MainActivity.this);
                        redirectToAuth(false, null);
                    }
                })
                .show();
    }

    // =========================================================================
    // SHARED UI HELPERS
    // =========================================================================
    private LinearLayout createCardContainer() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(COLOR_CARD, 14, Color.parseColor("#D6E2E8"), 1));
        card.setPadding(dp(14), dp(13), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView createCardTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(7));
        return tv;
    }

    private View createTodoJumpChip(String label, int accentColor, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(label + " ➔");
        tv.setTextColor(accentColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, accentColor, 1));
        tv.setPadding(dp(11), dp(8), dp(11), dp(8));
        tv.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private Button createMiniHeaderBtn(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setBackground(roundedBox(Color.parseColor("#1E3A8A"), 8, Color.parseColor("#60A5FA"), 1));
        return b;
    }

    private Button createEntityPill(String text, boolean active) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(active ? COLOR_NAVY : Color.WHITE);
        b.setBackground(roundedBox(
                active ? Color.parseColor("#E6B828") : Color.parseColor("#1D6490"),
                9,
                active ? Color.parseColor("#E6B828") : Color.parseColor("#5EEAD4"),
                1));
        return b;
    }

    private Button createQuickTopBtn(String text, int bg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setBackground(roundedBox(bg, 9, Color.parseColor("#99F6E4"), 1));
        return b;
    }

    private Button createPrimaryBtn(String text, int bg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedBox(bg, 10, bg, 1));
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private Button createSecondaryActionBtn(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(COLOR_NAVY);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedBox(Color.parseColor("#EFF6FF"), 10, Color.parseColor("#BFDBFE"), 1));
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private TextView createDialogLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COLOR_NAVY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(8), 0, dp(3));
        return tv;
    }

    private EditText createDialogInput(String hint, int inputType, boolean multiline) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine(!multiline);
        if (multiline) {
            et.setMinLines(3);
            et.setGravity(Gravity.TOP | Gravity.START);
        }
        et.setTextColor(COLOR_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        et.setBackground(roundedBox(Color.parseColor("#FAFCFF"), 9, Color.parseColor("#CBD5E1"), 1));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        return et;
    }

    private static String formatVnd(long amount) {
        return String.format(Locale.US, "%,d", amount).replace(',', '.') + " đ";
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
