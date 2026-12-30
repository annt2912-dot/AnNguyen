package com.annguyen.staff;

import android.content.ActivityNotFoundException;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/**
 * Bang Hien thi Nhanh Lien ket XML -> BCTC & Dau thau e-GP va Kho Hang Hoa WMS
 * (Ghep cap voi UnifiedOneChannelAndWmsActivity - v2.0.0 Dong bo WebScript v9.6):
 * - Doc du lieu tu DB tam 30 ngay (StaffLocalVaultDbV96) va mo xem tep goc luu tam 1 thang
 *   qua ResourceBlobCacheV96 + ApkFileProvider.
 */
final class XmlBctcAndWmsPanelsV96 {

    private XmlBctcAndWmsPanelsV96() {}

    static void renderXmlBctcEgpTab(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final boolean isEn) {

        LinearLayout container = host.getContentContainer();
        if (!sess.canViewXmlBctcEgp()) {
            container.addView(host.buildInfoCard(
                    isEn ? "🔒 Restricted Financial & Bidding Scope" : "🔒 Phân quyền Tài chính BCTC & Đấu thầu e-GP",
                    isEn ? "Available for Management, Accounting and Sales/Bidding roles."
                            : "Phân khu này dành cho Ban Giám đốc, Kế toán và Kinh doanh Dự thầu e-GP."
            ));
            return;
        }

        String scopeKey = StaffLocalVaultDbV96.scopeXmlBctcEgp(sess.activeEntity);
        JSONObject xmlSnap = RelayApiClient.getCachedExtraV96ScopeJson(host, sess.account, scopeKey);

        LinearLayout headCard = host.createCard();
        LinearLayout topRow = new LinearLayout(host);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = host.createTitle(isEn
                ? ("📊 XML ➔ BCTC & e-GP (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")")
                : ("📊 Liên kết XML ➔ BCTC & Thầu e-GP (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")"));
        topRow.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSync = host.createSmallBtn(isEn ? "🔄 Sync" : "🔄 Đồng bộ",
                Color.parseColor("#EBF6F8"), UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
        btnSync.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.triggerBackgroundDeltaSync(true);
            }
        });
        topRow.addView(btnSync, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(32)));
        headCard.addView(topRow);

        JSONObject bctcOverview = xmlSnap != null ? xmlSnap.optJSONObject("bctcOverview") : null;
        TextView tvBctc = new TextView(host);
        tvBctc.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEXT_DARK);
        tvBctc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvBctc.setPadding(0, host.dp(6), 0, 0);
        if (bctcOverview != null) {
            JSONArray yearsArr = bctcOverview.optJSONArray("years");
            int yrCnt = yearsArr != null ? yearsArr.length() : bctcOverview.optInt("yearCount", 0);
            long maxSim = bctcOverview.optLong("maxSimilarContractVnd", 0L);
            long avgRev = bctcOverview.optLong("avgAnnualRevenueVnd", bctcOverview.optLong("latestRevenueVnd", 0L));
            StringBuilder sb = new StringBuilder();
            sb.append(isEn ? "• Linked BCTC years (30d cache): " : "• Số năm BCTC đã liên kết (lưu tạm 30 ngày): ")
                    .append(yrCnt > 0 ? yrCnt : 1).append("\n");
            if (avgRev > 0L) {
                sb.append(isEn ? "• Net Revenue: " : "• Doanh thu thuần ghi nhận: ")
                        .append(StaffModels.formatVnd(avgRev, isEn)).append("\n");
            }
            if (maxSim > 0L) {
                sb.append(isEn ? "• Max Similar Contract (e-GP): " : "• HĐ tương tự lớn nhất (e-GP): ")
                        .append(StaffModels.formatVnd(maxSim, isEn));
            } else {
                sb.append(isEn ? "• Upload HTKK/eTax .xml or E-Invoice .xml in Tab 1 to auto-link."
                        : "• Nạp tệp .xml BCTC HTKK/eTax hoặc Hóa đơn ở Tab '1 Kênh Upload' để tự liên kết.");
            }
            tvBctc.setText(sb.toString());
        } else {
            tvBctc.setText(isEn
                    ? "Ready to display linked .xml BCTC & e-GP records from 1-Channel Hub."
                    : "Sẵn sàng hiển thị dữ liệu .xml liên kết sang BCTC đa năm & Hồ sơ năng lực e-GP.");
        }
        headCard.addView(tvBctc);
        container.addView(headCard);

        JSONArray records = xmlSnap != null ? xmlSnap.optJSONArray("recentXmlRecords") : null;
        int total = records != null ? records.length() : 0;
        String qLow = host.getCurrentFilterQuery().toLowerCase(Locale.getDefault());
        int shown = 0;

        if (records != null) {
            for (int i = 0; i < total; i++) {
                JSONObject r = records.optJSONObject(i);
                if (r == null) continue;
                final String fName = r.optString("fileName", "Document.xml");
                final String routeCode = r.optString("routeCode", "XML_LINKED");
                final String partner = r.optString("partnerName", "");
                final long amt = r.optLong("amountVnd", 0L);
                final String drvId = r.optString("driveFileId", "");
                final String recAt = r.optString("recordedAt", "");

                if (!qLow.isEmpty()) {
                    String hay = (fName + " " + routeCode + " " + partner).toLowerCase(Locale.getDefault());
                    if (!hay.contains(qLow)) continue;
                }
                shown++;

                LinearLayout rowCard = host.createCard();
                boolean cached30d = !drvId.isEmpty() && ResourceBlobCacheV96.getCachedMetadata30d(
                        host, sess.account, ResourceBlobCacheV96.buildDriveResourceKey(drvId)) != null;
                TextView tvBadge = new TextView(host);
                tvBadge.setText("🔗 " + routeCode + (cached30d ? " · ⚡30d" : "") + (recAt.isEmpty() ? "" : (" · " + recAt)));
                tvBadge.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_PURPLE);
                tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
                rowCard.addView(tvBadge);

                TextView tvFn = new TextView(host);
                tvFn.setText(fName);
                tvFn.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_NAVY);
                tvFn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f);
                tvFn.setTypeface(Typeface.DEFAULT_BOLD);
                tvFn.setPadding(0, host.dp(3), 0, host.dp(2));
                rowCard.addView(tvFn);

                if (!partner.isEmpty() || amt > 0L) {
                    TextView tvSub = new TextView(host);
                    tvSub.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEXT_DARK);
                    tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    tvSub.setText((partner.isEmpty() ? "" : (partner + "  "))
                            + (amt > 0L ? ("· " + StaffModels.formatVnd(amt, isEn)) : ""));
                    rowCard.addView(tvSub);
                }

                if (!drvId.isEmpty()) {
                    Button btnOpen = host.createSmallBtn(
                            isEn ? "👁️ Open File (30d Cache)" : "👁️ Mở tệp gốc (Lưu tạm 30 ngày)",
                            Color.parseColor("#EBF6F8"), UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
                    LinearLayout.LayoutParams lpO = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, host.dp(35));
                    lpO.topMargin = host.dp(7);
                    btnOpen.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openDriveResourceCached30d(host, sess, drvId, fName, isEn);
                        }
                    });
                    rowCard.addView(btnOpen, lpO);
                }
                container.addView(rowCard);
            }
        }

        if (shown == 0) {
            container.addView(host.buildInfoCard(
                    isEn ? "No linked XML records matching filter" : "Chưa có bản ghi XML / BCTC khớp bộ lọc",
                    isEn ? "Upload .xml files in Tab 1 (1-Channel Upload) to link automatically."
                            : "Khi nạp tệp .xml ở Tab '1 Kênh Upload', dữ liệu tự động liên kết sang BCTC & e-GP tại đây."
            ));
        }
    }

    static void renderWmsWarehouseTab(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final boolean isEn) {

        LinearLayout container = host.getContentContainer();
        JSONObject wmsSnap = RelayApiClient.getCachedExtraV96ScopeJson(
                host, sess.account, StaffLocalVaultDbV96.SCOPE_WMS_CATALOG_STOCK);

        JSONArray warehouses = wmsSnap != null ? wmsSnap.optJSONArray("warehouses") : null;
        JSONArray catalog = wmsSnap != null ? wmsSnap.optJSONArray("catalogBalances") : null;
        JSONArray alerts = wmsSnap != null ? wmsSnap.optJSONArray("lowStockExpiryAlerts") : null;
        JSONArray pendingQ = wmsSnap != null ? wmsSnap.optJSONArray("pendingSyncQueue") : null;

        int whCnt = warehouses != null ? warehouses.length() : 0;
        int skuCnt = catalog != null ? catalog.length() : 0;
        int alertCnt = alerts != null ? alerts.length() : 0;
        int pendCnt = pendingQ != null ? pendingQ.length() : 0;

        LinearLayout sumCard = host.createCard();
        LinearLayout topRow = new LinearLayout(host);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(host.createTitle(isEn ? "🏭 Warehouse & Inventory (WMS)" : "🏭 Kho Hàng Hóa & Vật tư TBYT (WMS)"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefreshWms = host.createSmallBtn(isEn ? "🔄 Sync" : "🔄 Đồng bộ",
                Color.parseColor("#EBF6F8"), UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
        btnRefreshWms.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.triggerBackgroundDeltaSync(true);
            }
        });
        topRow.addView(btnRefreshWms, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(32)));
        sumCard.addView(topRow);

        TextView tvKpi = new TextView(host);
        tvKpi.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEXT_DARK);
        tvKpi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvKpi.setPadding(0, host.dp(6), 0, 0);
        tvKpi.setText(isEn
                ? ("• Active Warehouses: " + whCnt + "  ·  Catalog SKUs: " + skuCnt
                  + "\n• Low-Stock / Expiry Alerts: " + alertCnt + "  ·  Pending Customs/Invoice Intake: " + pendCnt)
                : ("• Số kho hoạt động: " + whCnt + " kho  ·  Danh mục vật tư/máy: " + skuCnt + " mã"
                  + "\n• Cảnh báo tồn tối thiểu / hạn dùng: " + alertCnt + "  ·  Hàng đợi Hải quan/HĐ chờ nhập kho: " + pendCnt));
        sumCard.addView(tvKpi);
        container.addView(sumCard);

        if (alerts != null && alertCnt > 0) {
            LinearLayout alCard = host.createCard();
            alCard.addView(host.createTitle(isEn ? "⚠️ Stock & Expiry Alerts" : "⚠️ Cảnh báo Tồn tối thiểu & Hạn sử dụng"));
            for (int i = 0; i < Math.min(alertCnt, 8); i++) {
                JSONObject al = alerts.optJSONObject(i);
                if (al == null) continue;
                TextView tvA = new TextView(host);
                tvA.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_WARN);
                tvA.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                tvA.setPadding(0, host.dp(4), 0, 0);
                tvA.setText("• " + al.optString("sku", al.optString("itemCode", ""))
                        + " — " + al.optString("itemName", al.optString("message", al.toString())));
                alCard.addView(tvA);
            }
            container.addView(alCard);
        }

        String qLow = host.getCurrentFilterQuery().toLowerCase(Locale.getDefault());
        int shown = 0;
        if (catalog != null) {
            for (int i = 0; i < skuCnt; i++) {
                JSONObject item = catalog.optJSONObject(i);
                if (item == null) continue;
                String sku = item.optString("sku", item.optString("itemCode", item.optString("code", "SKU-" + (i + 1))));
                String name = item.optString("itemName", item.optString("name", item.optString("productName", "")));
                String unit = item.optString("unit", item.optString("uom", "Cái"));
                String wh = item.optString("warehouseCode", item.optString("warehouseName", ""));
                double qty = item.optDouble("onHandQty", item.optDouble("balanceQty", item.optDouble("qty", 0.0)));
                String serialHint = item.optString("serialSummary", item.optString("lotNo", ""));

                if (!qLow.isEmpty()) {
                    String hay = (sku + " " + name + " " + wh + " " + serialHint).toLowerCase(Locale.getDefault());
                    if (!hay.contains(qLow)) continue;
                }
                shown++;
                if (shown > 80) break;

                LinearLayout itemCard = host.createCard();
                TextView tvSku = new TextView(host);
                tvSku.setText("🏷️ " + sku + (wh.isEmpty() ? "" : (" · " + wh)));
                tvSku.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
                tvSku.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
                tvSku.setTypeface(Typeface.DEFAULT_BOLD);
                itemCard.addView(tvSku);

                TextView tvNm = new TextView(host);
                tvNm.setText(name.isEmpty() ? sku : name);
                tvNm.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_NAVY);
                tvNm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.3f);
                tvNm.setTypeface(Typeface.DEFAULT_BOLD);
                tvNm.setPadding(0, host.dp(3), 0, host.dp(2));
                itemCard.addView(tvNm);

                TextView tvQty = new TextView(host);
                String qtyFmt = (qty == Math.floor(qty))
                        ? String.valueOf((long) qty) : String.format(Locale.US, "%.2f", qty);
                tvQty.setText((isEn ? "On-hand: " : "Tồn thực tế: ") + qtyFmt + " " + unit
                        + (serialHint.isEmpty() ? "" : ("  ·  S/N: " + serialHint)));
                tvQty.setTextColor(qty > 0
                        ? UnifiedOneChannelAndWmsActivity.COLOR_SUCCESS
                        : UnifiedOneChannelAndWmsActivity.COLOR_DANGER);
                tvQty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
                tvQty.setTypeface(Typeface.DEFAULT_BOLD);
                itemCard.addView(tvQty);

                container.addView(itemCard);
            }
        }

        if (shown == 0) {
            container.addView(host.buildInfoCard(
                    isEn ? "No WMS inventory items matched" : "Chưa có mặt hàng tồn kho khớp bộ lọc",
                    isEn ? "Tap Sync above or upload Customs Declaration / Purchase Invoice XML/Excel in Tab 1."
                            : "Bấm '🔄 Đồng bộ' ở góc trên hoặc nạp Tờ khai Hải quan / Hóa đơn mua hàng tại Tab '1 Kênh Upload'."
            ));
        }
    }

    private static void openDriveResourceCached30d(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final String driveFileId,
            final String fileName,
            final boolean isEn) {

        Toast.makeText(host, isEn ? "Opening from 30-day cache..." : "Đang mở tài liệu (lưu tạm 30 ngày)...",
                Toast.LENGTH_SHORT).show();
        host.getHubExecutor().execute(new Runnable() {
            @Override
            public void run() {
                final V96SyncAndUploadEngine.ResourceFetchResult res =
                        V96SyncAndUploadEngine.fetchOrOpenResource30d(
                                host,
                                sess,
                                ResourceBlobCacheV96.buildDriveResourceKey(driveFileId),
                                driveFileId,
                                false,
                                "",
                                "",
                                "",
                                fileName,
                                false,
                                isEn
                        );
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (host.isFinishing()) return;
                        if (res.sessionRevoked) {
                            host.redirectToAuth(true, res.message);
                            return;
                        }
                        if (!res.ok || res.viewerFile == null) {
                            host.showBanner(res.message, true);
                            return;
                        }
                        try {
                            host.startActivity(ApkFileProvider.buildOpenDocumentIntent(
                                    host, res.viewerFile, res.mimeType));
                        } catch (ActivityNotFoundException | IOException noViewer) {
                            try {
                                host.startActivity(ApkFileProvider.buildShareDocumentIntent(
                                        host, res.viewerFile, res.mimeType, res.fileName));
                            } catch (IOException ignored) {
                                host.showBanner(res.message, false);
                            }
                        }
                    }
                });
            }
        });
    }
}
