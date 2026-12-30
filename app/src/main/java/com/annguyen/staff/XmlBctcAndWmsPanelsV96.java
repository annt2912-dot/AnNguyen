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
 * Phan khu Lien ket XML -> BCTC Da nam & Ho so Nang luc Dau thau e-GP + Quan ly Luu kho Hang hoa WMS
 * (Phan 6.2 / Giai doan 6 - v2.0.0 Build 10 - Dong bo WebScript v9.6):
 * - Ghep cap 1:1 voi UnifiedOneChannelAndWmsActivity (Phan 6.1).
 * - Doc nhanh tu co so du lieu tam ma hoa 30 ngay (1 thang) StaffLocalVaultDbV96:
 *   1) renderXmlBctcEgpTab   : Hien thi tong quan BCTC da nam (Doanh thu thuan, Von chu so huu,
 *      Loi nhuan sau thue, Tran nang luc du thau e-GP don le & Lien danh An Nguyen + Nam Thanh),
 *      danh sach ho so .xml da lien ket tu 1 Kenh Upload va mo xem tep goc luu tam 30 ngay.
 *   2) renderWmsWarehouseTab : Hien thi ton kho thuc te theo tung kho (WMS_8A / WMS_8B),
 *      canh bao ton toi thieu / han su dung, hang doi To khai Hai quan & Hoa don cho nhap kho,
 *      loc nhanh theo Ma SKU / Ten thiet bi / So Serial (S/N).
 * - An kin thong tin May chu, URL, DriveId va loc sach moi thong bao loi qua StaffConfig.
 */
final class XmlBctcAndWmsPanelsV96 {

    private XmlBctcAndWmsPanelsV96() {}

    // =========================================================================
    // 1. TAB 1: Lien Ket XML -> BCTC Da Nam & Ho So Nang Luc Dau Thau e-GP
    // =========================================================================

    static void renderXmlBctcEgpTab(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final boolean isEn) {

        if (host == null || host.isFinishing() || sess == null) {
            return;
        }
        LinearLayout container = host.getContentContainer();

        if (!sess.canViewXmlBctcEgp()) {
            container.addView(host.buildInfoCard(
                    isEn ? "🔒 Restricted Financial & Bidding Scope"
                            : "🔒 Phân quyền Tài chính BCTC & Đấu thầu e-GP",
                    isEn ? "This module is available for Management, Accounting and Sales/Bidding roles."
                            : "Phân khu này dành cho Ban Giám đốc, Kế toán và Kinh doanh Dự thầu e-GP."
            ));
            return;
        }

        final boolean isSaleOnly = StaffConfig.V96_ROLE_SALE.equals(sess.v96Role);
        String scopeKey = StaffLocalVaultDbV96.scopeXmlBctcEgp(sess.activeEntity);
        JSONObject xmlSnap = RelayApiClient.getCachedExtraV96ScopeJson(host, sess.account, scopeKey);

        // Thong ke Lien danh 2 Phap nhan (neu co san tren kho tam 30 ngay)
        String partnerEntity = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(sess.activeEntity)
                ? LegalInfo.ENTITY_CODE_NAM_THANH : LegalInfo.ENTITY_CODE_AN_NGUYEN;
        JSONObject partnerXmlSnap = RelayApiClient.getCachedExtraV96ScopeJson(
                host, sess.account, StaffLocalVaultDbV96.scopeXmlBctcEgp(partnerEntity));

        LinearLayout headCard = host.createCard();
        LinearLayout topRow = new LinearLayout(host);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = host.createTitle(isEn
                ? ("📊 XML ➔ BCTC & e-GP (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")")
                : ("📊 Liên kết XML ➔ BCTC & Thầu e-GP (" + LegalInfo.getEntityShortName(sess.activeEntity) + ")"));
        topRow.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSync = host.createSmallBtn(
                isEn ? "🔄 Sync" : "🔄 Đồng bộ",
                Color.parseColor("#EBF6F8"),
                UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
        btnSync.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.triggerBackgroundDeltaSync(true);
            }
        });
        topRow.addView(btnSync, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(32)));
        headCard.addView(topRow);

        JSONObject bctcOverview = xmlSnap != null ? xmlSnap.optJSONObject("bctcOverview") : null;
        JSONObject partnerBctcOverview = partnerXmlSnap != null ? partnerXmlSnap.optJSONObject("bctcOverview") : null;

        TextView tvBctc = new TextView(host);
        tvBctc.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEXT_DARK);
        tvBctc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f);
        tvBctc.setPadding(0, host.dp(6), 0, 0);

        if (bctcOverview != null) {
            long avgRev = extractMetricVnd(bctcOverview, "avgAnnualRevenueVnd", "latestRevenueVnd", "netRevenueVnd");
            long equity = extractMetricVnd(bctcOverview, "latestEquityVnd", "ownerEquityVnd", "equityVnd");
            long netProfit = extractMetricVnd(bctcOverview, "latestNetProfitVnd", "profitAfterTaxVnd", "netProfitVnd");
            long maxSim = extractMetricVnd(bctcOverview, "maxSimilarContractVnd", "maxContractVnd", "largestContractVnd");
            long partnerAvgRev = partnerBctcOverview != null
                    ? extractMetricVnd(partnerBctcOverview, "avgAnnualRevenueVnd", "latestRevenueVnd", "netRevenueVnd")
                    : 0L;

            JSONArray yearsArr = bctcOverview.optJSONArray("years");
            int yrCnt = yearsArr != null ? yearsArr.length() : bctcOverview.optInt("yearCount", 0);

            StringBuilder sb = new StringBuilder();
            sb.append(isEn ? "• Cached 30-day BCTC years linked: " : "• Số năm BCTC lưu sẵn trong kho 30 ngày: ")
                    .append(yrCnt > 0 ? yrCnt : 1);

            if (avgRev > 0L) {
                sb.append("\n").append(isEn ? "• Net Revenue (Avg / Latest): " : "• Doanh thu thuần ghi nhận: ")
                        .append(StaffModels.formatVnd(avgRev, isEn));
            }
            if (!isSaleOnly && equity > 0L) {
                sb.append("\n").append(isEn ? "• Owner's Equity: " : "• Vốn chủ sở hữu cuối kỳ: ")
                        .append(StaffModels.formatVnd(equity, isEn));
            }
            if (!isSaleOnly && netProfit != 0L) {
                sb.append("\n").append(isEn ? "• Net Profit After Tax: " : "• Lợi nhuận sau thuế: ")
                        .append(StaffModels.formatVnd(netProfit, isEn));
            }
            if (maxSim > 0L) {
                sb.append("\n").append(isEn ? "• Max Similar Contract (e-GP): " : "• HĐ tương tự lớn nhất (e-GP): ")
                        .append(StaffModels.formatVnd(maxSim, isEn));
            }
            // Uoc tinh nhanh tran goi thau e-GP (he so doanh thu binh quan tham chieu ~ 1.5x -> goi thau ~ avgRev / 1.5)
            if (avgRev > 0L) {
                long singleCap = Math.round(avgRev / 1.5);
                sb.append("\n").append(isEn
                        ? ("• Ref. Single-Entity e-GP Bid Cap: ~" + StaffModels.formatVnd(singleCap, true))
                        : ("• Trần gói thầu e-GP đơn lẻ tham chiếu: ~" + StaffModels.formatVnd(singleCap, false)));
                if (partnerAvgRev > 0L && sess.canAccessEntity(partnerEntity)) {
                    long jvCap = Math.round((avgRev + partnerAvgRev) / 1.5);
                    sb.append("\n").append(isEn
                            ? ("• Joint-Venture (An Nguyen + Nam Thanh) Cap: ~" + StaffModels.formatVnd(jvCap, true))
                            : ("• Trần Liên danh (An Nguyên + Nam Thanh) tham chiếu: ~" + StaffModels.formatVnd(jvCap, false)));
                }
            }
            tvBctc.setText(sb.toString());
        } else {
            tvBctc.setText(isEn
                    ? "Instant 30-day XML -> BCTC & e-GP cache ready. Upload HTKK/eTax .xml or E-Invoice .xml in Tab 1 to auto-link."
                    : "Kho đệm 30 ngày sẵn sàng. Hãy nạp tệp .xml BCTC HTKK/eTax hoặc Hóa đơn điện tử ở Tab '1 Kênh Upload' để tự động liên kết.");
        }
        headCard.addView(tvBctc);

        // Bang tom tat chi tiet tung nam (neu may chu tra ve mang years[])
        JSONArray yearsList = bctcOverview != null ? bctcOverview.optJSONArray("years") : null;
        if (yearsList != null && yearsList.length() > 0) {
            LinearLayout yrBox = new LinearLayout(host);
            yrBox.setOrientation(LinearLayout.VERTICAL);
            yrBox.setBackground(host.roundedBox(Color.parseColor("#F5FAFC"), 9, Color.parseColor("#C2DCE6"), 1));
            yrBox.setPadding(host.dp(10), host.dp(8), host.dp(10), host.dp(8));
            LinearLayout.LayoutParams lpYr = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpYr.topMargin = host.dp(8);
            yrBox.setLayoutParams(lpYr);

            for (int y = 0; y < Math.min(yearsList.length(), 5); y++) {
                JSONObject yObj = yearsList.optJSONObject(y);
                if (yObj == null) continue;
                String yrLabel = yObj.optString("fiscalYear", yObj.optString("year", ""));
                long yRev = extractMetricVnd(yObj, "netRevenueVnd", "revenueVnd", "doanhThuThuan");
                long yProf = extractMetricVnd(yObj, "netProfitVnd", "profitAfterTaxVnd", "loiNhuanSauThue");

                TextView tvLine = new TextView(host);
                tvLine.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_NAVY);
                tvLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
                tvLine.setTypeface(Typeface.DEFAULT_BOLD);
                if (y > 0) tvLine.setPadding(0, host.dp(3), 0, 0);

                String line = "📅 " + (yrLabel.isEmpty() ? ("#" + (y + 1)) : yrLabel)
                        + " — " + (isEn ? "Rev: " : "DT: ") + StaffModels.formatCompactVnd(yRev, isEn)
                        + (!isSaleOnly ? ("  ·  " + (isEn ? "Net: " : "LNST: ") + StaffModels.formatCompactVnd(yProf, isEn)) : "");
                tvLine.setText(line);
                yrBox.addView(tvLine);
            }
            headCard.addView(yrBox);
        }

        container.addView(headCard);

        // Danh sach ban ghi XML / Ho so Thue / e-GP gan day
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
                    String hay = (fName + " " + routeCode + " " + partner + " " + recAt).toLowerCase(Locale.getDefault());
                    if (!hay.contains(qLow)) continue;
                }
                shown++;

                LinearLayout rowCard = host.createCard();
                boolean cached30d = !drvId.isEmpty() && ResourceBlobCacheV96.getCachedMetadata30d(
                        host, sess.account, ResourceBlobCacheV96.buildDriveResourceKey(drvId)) != null;

                TextView tvBadge = new TextView(host);
                tvBadge.setText("🔗 " + routeCode + (cached30d ? " · ⚡30d" : "")
                        + (recAt.isEmpty() ? "" : (" · " + recAt)));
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
                            isEn ? "👁️ Open File (30-Day Cache)" : "👁️ Mở xem tệp gốc (Lưu tạm 30 ngày)",
                            Color.parseColor("#EBF6F8"),
                            UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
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
                            : "Khi nạp tệp .xml ở Tab '1 Kênh Upload', dữ liệu sẽ tự động liên kết sang BCTC & e-GP tại đây."
            ));
        }
    }

    // =========================================================================
    // 2. TAB 2: Quan Ly Luu Kho Hang Hoa WMS (WMS_8A / WMS_8B — Cache 30 Ngay)
    // =========================================================================

    static void renderWmsWarehouseTab(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final boolean isEn) {

        if (host == null || host.isFinishing() || sess == null) {
            return;
        }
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
        topRow.addView(
                host.createTitle(isEn ? "🏭 Warehouse & Inventory (WMS)" : "🏭 Kho Hàng Hóa & Vật tư TBYT (WMS)"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        );

        Button btnRefreshWms = host.createSmallBtn(
                isEn ? "🔄 Sync" : "🔄 Đồng bộ",
                Color.parseColor("#EBF6F8"),
                UnifiedOneChannelAndWmsActivity.COLOR_TEAL);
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

        // 2.1 Canh bao Ton toi thieu & Han su dung (neu co)
        if (alerts != null && alertCnt > 0) {
            LinearLayout alCard = host.createCard();
            alCard.addView(host.createTitle(
                    isEn ? "⚠️ Low-Stock & Expiry Alerts" : "⚠️ Cảnh báo Tồn tối thiểu & Hạn sử dụng"));
            for (int i = 0; i < Math.min(alertCnt, 8); i++) {
                JSONObject al = alerts.optJSONObject(i);
                if (al == null) continue;
                String code = al.optString("sku", al.optString("itemCode", ""));
                String msg = al.optString("message", al.optString("itemName", ""));
                TextView tvA = new TextView(host);
                tvA.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_WARN);
                tvA.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                tvA.setPadding(0, host.dp(4), 0, 0);
                tvA.setText("• " + (code.isEmpty() ? "" : ("[" + code + "] ")) + msg);
                alCard.addView(tvA);
            }
            container.addView(alCard);
        }

        // 2.2 Hang doi To khai Hai quan & Hoa don mua vao cho nhap kho WMS (neu co)
        if (pendingQ != null && pendCnt > 0) {
            LinearLayout pqCard = host.createCard();
            pqCard.addView(host.createTitle(isEn
                    ? ("📦 Pending Customs / Purchase Intake (" + pendCnt + ")")
                    : ("📦 Hàng đợi Hải quan / Hóa đơn Chờ Nhập kho (" + pendCnt + ")")));
            for (int i = 0; i < Math.min(pendCnt, 6); i++) {
                JSONObject pq = pendingQ.optJSONObject(i);
                if (pq == null) continue;
                String refNo = pq.optString("docNumber", pq.optString("invoiceNo", pq.optString("queueId", "#" + (i + 1))));
                String sup = pq.optString("supplierName", pq.optString("partnerName", ""));
                String srcType = pq.optString("sourceType", "INTAKE");
                TextView tvP = new TextView(host);
                tvP.setTextColor(UnifiedOneChannelAndWmsActivity.COLOR_TEXT_DARK);
                tvP.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                tvP.setPadding(0, host.dp(4), 0, 0);
                tvP.setText("• [" + srcType + "] " + refNo + (sup.isEmpty() ? "" : (" — " + sup)));
                pqCard.addView(tvP);
            }
            container.addView(pqCard);
        }

        // 2.3 Danh muc Ton kho Thuc te (Loc nhanh theo Ma SKU / Ten may / Kho / Serial)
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
                String brand = item.optString("manufacturer", item.optString("brand", ""));

                if (!qLow.isEmpty()) {
                    String hay = (sku + " " + name + " " + wh + " " + serialHint + " " + brand)
                            .toLowerCase(Locale.getDefault());
                    if (!hay.contains(qLow)) continue;
                }
                shown++;
                if (shown > 100) break;

                LinearLayout itemCard = host.createCard();
                TextView tvSku = new TextView(host);
                tvSku.setText("🏷️ " + sku
                        + (wh.isEmpty() ? "" : (" · " + wh))
                        + (brand.isEmpty() ? "" : (" · " + brand)));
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
                        + (serialHint.isEmpty() ? "" : ("  ·  S/N · Lô: " + serialHint)));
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

    // =========================================================================
    // 3. Mo Xem Tep Tai Nguyen Luu Tam 30 Ngay (1 Thang) & Helpers
    // =========================================================================

    private static long extractMetricVnd(JSONObject obj, String k1, String k2, String k3) {
        if (obj == null) return 0L;
        if (obj.has(k1)) return obj.optLong(k1, 0L);
        if (obj.has(k2)) return obj.optLong(k2, 0L);
        return obj.optLong(k3, 0L);
    }

    private static void openDriveResourceCached30d(
            final UnifiedOneChannelAndWmsActivity host,
            final SecureSessionStore.StaffSession sess,
            final String driveFileId,
            final String fileName,
            final boolean isEn) {

        Toast.makeText(host,
                isEn ? "Opening from 30-day cache..." : "Đang mở tài liệu (lưu tạm 30 ngày)...",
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
