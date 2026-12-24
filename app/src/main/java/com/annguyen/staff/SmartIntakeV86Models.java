package com.annguyen.staff;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mo hinh du lieu & Bo Tien Xu Ly Tren RAM Dien Thoai (Client Pre-Scanner) cho
 * Hop Tiep Nhan Ho So Da Dinh Dang (Smart File Intake) & Gemini PDF AI Grounded (v1.5.0 Build 9).
 * - Bam SHA-256 IN HOA chong trung ngay tren RAM dien thoai.
 * - Tu thu nho va nen anh chup BBNT / Hop dong / Tem Serial tren RAM (ro net chu, gui 4G 1-2s).
 * - Tu boc tach so bo Hoa don Dien tu (.xml), Hop dong Word (.docx OOXML), Bang tinh (.xlsx OOXML,
 *   .xls HTML ECUS5 Hai quan, .csv) ngay tren may truoc khi goi Gemini AI Grounded.
 * - Khong phu thuoc thu vien ngoai, 0 xin quyen Bo nho hay Camera nhay cam.
 */
public final class SmartIntakeV86Models {

    public static final String TAX_AN_NGUYEN = "0317818605";
    public static final String TAX_NAM_THANH = "0318438162";

    private static final int MAX_IMAGE_LONG_EDGE_PX = 1900;
    private static final int JPEG_COMPRESS_QUALITY = 84;
    private static final int MAX_EXTRACTED_TEXT_CHARS = 28_000;

    private SmartIntakeV86Models() {
    }

    public static final class RouteOption {
        public final String code;
        public final String labelVi;
        public final String labelEn;

        public RouteOption(String code, String labelVi, String labelEn) {
            this.code = code;
            this.labelVi = labelVi;
            this.labelEn = labelEn;
        }

        public String getLabel(boolean isEn) {
            return isEn ? labelEn : labelVi;
        }
    }

    public static final RouteOption[] ROUTE_CATALOG = new RouteOption[]{
            new RouteOption("DOSSIER_HD_BAN",
                    "📄 Hợp đồng Bán ra / Kinh tế",
                    "📄 Sales / Commercial Contract"),
            new RouteOption("DOSSIER_HD_MUA",
                    "🛒 Hợp đồng Mua vào (NCC)",
                    "🛒 Purchase / Supplier Contract"),
            new RouteOption("DOSSIER_PHU_LUC",
                    "📎 Phụ lục Hợp đồng",
                    "📎 Contract Addendum"),
            new RouteOption("DOSSIER_BBNT_BG",
                    "✅ Biên bản Bàn giao & Nghiệm thu (BBNT)",
                    "✅ Handover & Acceptance Certificate"),
            new RouteOption("DOSSIER_CONG_NO_UQ",
                    "🤝 Đối chiếu Công nợ / Thỏa thuận / Ủy quyền",
                    "🤝 Debt Reconciliation / Authorization"),
            new RouteOption("DOSSIER_PHAP_LY",
                    "🏛 Pháp lý · Thuế eTax · CO/CQ · Tờ khai HQ",
                    "🏛 Legal · eTax · CO/CQ · Customs"),
            new RouteOption("EINVOICE_OUT",
                    "🧾 Hóa đơn Điện tử Bán ra (GTGT / KCT)",
                    "🧾 Outbound E-Invoice (Sales)"),
            new RouteOption("EINVOICE_IN",
                    "🧾 Hóa đơn Điện tử Mua vào (Đầu vào)",
                    "🧾 Inbound E-Invoice (Purchase)"),
            new RouteOption("BANK_STATEMENT",
                    "🏦 Sao kê Ngân hàng / Ủy nhiệm chi (ACB · MB)",
                    "🏦 Bank Statement / Payment Voucher"),
            new RouteOption("BCTC_EXCEL",
                    "📊 Báo cáo Tài chính Excel Đa năm",
                    "📊 Financial Statement Excel"),
            new RouteOption("FIELD_PHOTO",
                    "📸 Ảnh Hiện trường BBNT & Tem Serial TBYT",
                    "📸 Field Install & Serial Tag Photo"),
            new RouteOption("HOLDING_INBOX",
                    "📥 Hộp thư Chờ phân loại (00_HopThu)",
                    "📥 Holding Inbox (Pending Review)")
    };

    public static final String[] VAT_MODES = new String[]{
            "AUTO", "KCT", "VAT_5", "VAT_8", "VAT_10", "NO_VALUE"
    };

    public static String getRouteLabel(String routeCode, boolean isEn) {
        String c = safeNfc(routeCode).toUpperCase(Locale.US);
        for (RouteOption opt : ROUTE_CATALOG) {
            if (opt.code.equals(c)) {
                return opt.getLabel(isEn);
            }
        }
        return c.isEmpty() ? ROUTE_CATALOG[ROUTE_CATALOG.length - 1].getLabel(isEn) : c;
    }

    public static int findRouteIndex(String routeCode) {
        String c = safeNfc(routeCode).toUpperCase(Locale.US);
        for (int i = 0; i < ROUTE_CATALOG.length; i++) {
            if (ROUTE_CATALOG[i].code.equals(c)) {
                return i;
            }
        }
        return ROUTE_CATALOG.length - 1;
    }

    public static int findVatIndex(String vatMode) {
        String v = safeNfc(vatMode).toUpperCase(Locale.US);
        for (int i = 0; i < VAT_MODES.length; i++) {
            if (VAT_MODES[i].equals(v)) {
                return i;
            }
        }
        return 0;
    }

    public static final class GeminiStatusSummary {
        public final boolean enabled;
        public final boolean hasApiKey;
        public final String activeModel;
        public final String channelLabel;

        public GeminiStatusSummary(boolean enabled, boolean hasApiKey, String activeModel, String channelLabel) {
            this.enabled = enabled;
            this.hasApiKey = hasApiKey;
            this.activeModel = safeNfc(activeModel);
            this.channelLabel = safeNfc(channelLabel);
        }

        public static GeminiStatusSummary fromJson(JSONObject obj) {
            if (obj == null) {
                return new GeminiStatusSummary(false, false, "", "");
            }
            String model = obj.optString("lastVerifiedModel", obj.optString("pinnedModel", "gemini-3.8-flash"));
            String ch = obj.optString("lastVerifiedChannel", obj.optString("authMode", "AUTO"));
            return new GeminiStatusSummary(
                    obj.optBoolean("enabled", true),
                    obj.optBoolean("hasApiKey", false),
                    model,
                    ch
            );
        }
    }

    /**
     * Mot tep dang nam trong Bang Xem Truoc Phan Luong (Staging Queue) tren dien thoai.
     */
    public static final class StagedIntakeItem {
        public final String localId;
        public String fileName;
        public String mimeType;
        public byte[] rawBytes;
        public long originalSizeBytes;
        public String sha256Hex;
        public String formatBadge;

        public boolean selectedForSync = true;
        public boolean duplicateOnServer = false;
        public String duplicateExistingPath = "";
        public String duplicateIntakeId = "";

        public boolean aiAnalyzed = false;
        public String aiEngineUsed = "";
        public String aiModelUsed = "";
        public String aiReasoningVi = "";

        public String companyId;
        public String fiscalYear;
        public String routeCode;
        public int confidencePct;
        public String partnerName = "";
        public String partnerTax = "";
        public String matchedCustomerId = "";
        public String docNumber = "";
        public String docTitle = "";
        public String signDate = "";
        public String parentContractNo = "";
        public long amountVnd = 0L;
        public String vatMode = "AUTO";
        public String serialNumbersCsv = "";
        public String clientExtractedText = "";

        public boolean isInternalBetweenTwoCompanies = false;
        public boolean savedSuccess = false;
        public String savedIntakeId = "";
        public String savedDriveUrl = "";
        public String savedDrivePath = "";
        public String savedSyncedTablesSummary = "";
        public boolean mirroredToCounterpart = false;
        public String errorMessage = "";

        public StagedIntakeItem(
                String localId,
                String fileName,
                String mimeType,
                byte[] rawBytes,
                long originalSizeBytes,
                String sha256Hex,
                String formatBadge,
                String defaultCompanyId) {
            this.localId = localId;
            this.fileName = safeNfc(fileName);
            this.mimeType = safeNfc(mimeType);
            this.rawBytes = rawBytes;
            this.originalSizeBytes = originalSizeBytes;
            this.sha256Hex = safeNfc(sha256Hex).toUpperCase(Locale.US);
            this.formatBadge = safeNfc(formatBadge);
            this.companyId = StaffConfig.normalizeEntityCode(defaultCompanyId);
            this.fiscalYear = String.valueOf(Calendar.getInstance().get(Calendar.YEAR));
            this.routeCode = "HOLDING_INBOX";
            this.confidencePct = 50;
        }

        public void applyGeminiAnalysisResult(JSONObject aiRes) {
            if (aiRes == null || !aiRes.optBoolean("ok", false)) {
                return;
            }
            this.aiAnalyzed = true;
            this.aiEngineUsed = aiRes.optString("engineUsed", "GEMINI_AI");
            this.aiModelUsed = aiRes.optString("modelUsed", "");

            JSONObject dup = aiRes.optJSONObject("duplicateHit");
            if (dup != null) {
                this.duplicateOnServer = true;
                this.duplicateIntakeId = dup.optString("intakeId", "");
                this.duplicateExistingPath = dup.optString("drivePathDisplay", "");
                this.selectedForSync = false;
            }

            JSONObject cl = aiRes.optJSONObject("classified");
            if (cl == null) {
                return;
            }
            this.companyId = StaffConfig.normalizeEntityCode(cl.optString("companyId", this.companyId));
            String fy = safeNfc(cl.optString("fiscalYear", ""));
            if (fy.matches("20\\d{2}")) {
                this.fiscalYear = fy;
            }
            String rc = safeNfc(cl.optString("routeCode", ""));
            if (!rc.isEmpty()) {
                this.routeCode = rc;
            }
            this.confidencePct = Math.max(40, Math.min(99, cl.optInt("confidence", 90)));
            this.isInternalBetweenTwoCompanies = cl.optBoolean("isInternalBetweenTwoCompanies", false);
            this.partnerName = safeNfc(cl.optString("partnerName", this.partnerName));
            this.partnerTax = safeNfc(cl.optString("partnerTax", this.partnerTax));
            this.matchedCustomerId = safeNfc(cl.optString("matchedCustomerId", ""));
            this.docNumber = safeNfc(cl.optString("docNumber", this.docNumber));
            this.docTitle = safeNfc(cl.optString("docTitle", this.docTitle));
            this.signDate = safeNfc(cl.optString("signDate", this.signDate));
            this.parentContractNo = safeNfc(cl.optString("parentContractNo", this.parentContractNo));
            this.amountVnd = Math.max(0L, cl.optLong("amountVnd", this.amountVnd));
            String vm = safeNfc(cl.optString("vatMode", ""));
            if (!vm.isEmpty()) {
                this.vatMode = vm;
            }
            JSONArray snArr = cl.optJSONArray("serialNumbers");
            if (snArr != null && snArr.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < snArr.length(); i++) {
                    String s = safeNfc(snArr.optString(i, ""));
                    if (!s.isEmpty()) {
                        if (sb.length() > 0) {
                            sb.append(", ");
                        }
                        sb.append(s);
                    }
                }
                this.serialNumbersCsv = sb.toString();
            }
            this.aiReasoningVi = safeNfc(cl.optString("classificationReasoningVi", ""));
            String extTxt = safeNfc(aiRes.optString("extractedText", cl.optString("extractedText", "")));
            if (!extTxt.isEmpty()) {
                this.clientExtractedText = extTxt;
            }
        }
    }

    /**
     * Ban ghi da luu tren bang Smart_Intake_Registry (dung cho Tab 2 So Ho So & Tab 3 Hop Cho Phan Loai).
     */
    public static final class RegistryRecordItem {
        public final String intakeId;
        public final String createdAt;
        public final String uploadedBy;
        public final String sha256;
        public final String fileName;
        public final long fileSizeBytes;
        public final String companyId;
        public final String fiscalYear;
        public final String routeCode;
        public final int confidencePct;
        public final String reviewStatus;
        public final boolean isHolding;
        public final String partnerName;
        public final String partnerTax;
        public final String docNumber;
        public final String signDate;
        public final long amountVnd;
        public final String vatMode;
        public final String serialNumbers;
        public final String driveFileId;
        public final String driveFileUrl;
        public final String drivePathDisplay;
        public final String syncedTablesDisplay;
        public final String snippet;

        public RegistryRecordItem(JSONObject j) {
            this.intakeId = safeNfc(j.optString("intakeId", ""));
            this.createdAt = safeNfc(j.optString("createdAt", ""));
            this.uploadedBy = safeNfc(j.optString("uploadedBy", ""));
            this.sha256 = safeNfc(j.optString("sha256", ""));
            this.fileName = safeNfc(j.optString("fileName", ""));
            this.fileSizeBytes = j.optLong("fileSizeBytes", 0L);
            this.companyId = StaffConfig.normalizeEntityCode(j.optString("companyId", "AN_NGUYEN"));
            this.fiscalYear = safeNfc(j.optString("fiscalYear", ""));
            this.routeCode = safeNfc(j.optString("routeCode", "HOLDING_INBOX"));
            this.confidencePct = j.optInt("confidencePct", 0);
            this.reviewStatus = safeNfc(j.optString("reviewStatus", ""));
            this.isHolding = j.optBoolean("isHolding", "HOLDING_INBOX".equalsIgnoreCase(this.routeCode));
            this.partnerName = safeNfc(j.optString("partnerName", ""));
            this.partnerTax = safeNfc(j.optString("partnerTax", ""));
            this.docNumber = safeNfc(j.optString("docNumber", ""));
            this.signDate = safeNfc(j.optString("signDate", ""));
            this.amountVnd = j.optLong("amountVnd", 0L);
            this.vatMode = safeNfc(j.optString("vatMode", "AUTO"));
            this.serialNumbers = safeNfc(j.optString("serialNumbers", ""));
            this.driveFileId = safeNfc(j.optString("driveFileId", ""));
            this.driveFileUrl = safeNfc(j.optString("driveFileUrl", ""));
            this.drivePathDisplay = safeNfc(j.optString("drivePathDisplay", ""));
            JSONArray st = j.optJSONArray("syncedTables");
            if (st != null && st.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < st.length(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(st.optString(i, ""));
                }
                this.syncedTablesDisplay = sb.toString();
            } else {
                this.syncedTablesDisplay = "";
            }
            this.snippet = safeNfc(j.optString("snippet", ""));
        }

        public boolean isPotentialInterCompany() {
            return TAX_AN_NGUYEN.equals(partnerTax) || TAX_NAM_THANH.equals(partnerTax)
                    || partnerName.toUpperCase(Locale.US).contains("TBYT AN NGUYÊN")
                    || partnerName.toUpperCase(Locale.US).contains("QUỐC TẾ NAM THANH");
        }
    }

    // =========================================================================
    // BO TIEN XU LY & DOC SO BO TREN RAM DIEN THOAI (0 CAN THU VIEN NGOAI)
    // =========================================================================

    public static byte[] optimizeImageBytesIfPhoto(byte[] rawBytes, String mimeType, String fileName) {
        if (rawBytes == null || rawBytes.length < 380 * 1024) {
            return rawBytes;
        }
        String m = mimeType == null ? "" : mimeType.toLowerCase(Locale.US);
        String fn = fileName == null ? "" : fileName.toLowerCase(Locale.US);
        boolean isImg = m.startsWith("image/") || fn.endsWith(".jpg") || fn.endsWith(".jpeg") || fn.endsWith(".png");
        if (!isImg) {
            return rawBytes;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, bounds);
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0) {
                return rawBytes;
            }
            int sample = 1;
            while ((w / sample) > MAX_IMAGE_LONG_EDGE_PX * 2 || (h / sample) > MAX_IMAGE_LONG_EDGE_PX * 2) {
                sample *= 2;
            }
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, decodeOpts);
            if (bmp == null) {
                return rawBytes;
            }
            int curLong = Math.max(bmp.getWidth(), bmp.getHeight());
            if (curLong > MAX_IMAGE_LONG_EDGE_PX) {
                float ratio = (float) MAX_IMAGE_LONG_EDGE_PX / (float) curLong;
                int nw = Math.max(1, Math.round(bmp.getWidth() * ratio));
                int nh = Math.max(1, Math.round(bmp.getHeight() * ratio));
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true);
                if (scaled != bmp) {
                    bmp.recycle();
                    bmp = scaled;
                }
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_COMPRESS_QUALITY, bos);
            bmp.recycle();
            byte[] compressed = bos.toByteArray();
            return (compressed.length > 0 && compressed.length < rawBytes.length) ? compressed : rawBytes;
        } catch (OutOfMemoryError | RuntimeException ex) {
            return rawBytes;
        }
    }

    public static StagedIntakeItem preScanFileBytesOnRam(
            String localId,
            String rawFileName,
            String rawMimeType,
            byte[] originalBytes,
            String defaultCompanyId,
            boolean isFieldTechOnly) {
        String cleanName = safeNfc(rawFileName.isEmpty() ? "HoSo_TaiLen.pdf" : rawFileName);
        String ext = extractExtensionLower(cleanName);
        String mime = resolveMimeType(rawMimeType, ext);

        byte[] workingBytes = optimizeImageBytesIfPhoto(originalBytes, mime, cleanName);
        if (workingBytes != originalBytes && mime.startsWith("image/")) {
            mime = "image/jpeg";
            if (ext.equals("png") || ext.equals("webp")) {
                cleanName = cleanName.replaceAll("\\.[A-Za-z0-9]+$", ".jpg");
                ext = "jpg";
            }
        }

        String sha256 = V86RpcBridgeClient.computeSha256HexUpper(workingBytes);
        String badge = resolveFormatBadge(ext, mime);

        StagedIntakeItem item = new StagedIntakeItem(
                localId,
                cleanName,
                mime,
                workingBytes,
                originalBytes != null ? originalBytes.length : 0L,
                sha256,
                badge,
                defaultCompanyId
        );

        if (isFieldTechOnly) {
            item.routeCode = "FIELD_PHOTO";
            item.confidencePct = 88;
            return item;
        }

        // 1. Hoa don Dien tu XML chuan Tong cuc Thue
        if ("xml".equals(ext) || mime.contains("xml")) {
            String xmlText = new String(workingBytes, StandardCharsets.UTF_8);
            parseVietnameseEinvoiceXmlPreScan(item, xmlText);
            return item;
        }

        // 2. Hop dong / Bien ban Word (.docx OOXML)
        if ("docx".equals(ext)) {
            String docxText = extractDocxPlainTextOnRam(workingBytes);
            if (!docxText.isEmpty()) {
                item.clientExtractedText = truncateText(docxText, MAX_EXTRACTED_TEXT_CHARS);
                applyHeuristicBusinessTextPreScan(item, docxText + "\n" + cleanName);
            } else {
                item.routeCode = "DOSSIER_HD_BAN";
                item.confidencePct = 68;
            }
            return item;
        }

        // 3. Bang tinh Excel (.xlsx OOXML: Bao cao ban hang, BCTC, Sao ke ACB/MB, To khai Hai quan)
        if ("xlsx".equals(ext) || "xlsm".equals(ext)) {
            String xlsxText = extractXlsxSharedStringsOnRam(workingBytes);
            if (!xlsxText.isEmpty()) {
                item.clientExtractedText = truncateText(xlsxText, MAX_EXTRACTED_TEXT_CHARS);
                applyExcelHeuristicPreScan(item, xlsxText + "\n" + cleanName);
            }
            return item;
        }

        // 4. Tep .xls (bao gom HTML-XLS xuat tu ECUS5/VNACCS Hai quan) / .csv / .txt / .anmreq
        if ("xls".equals(ext) || "csv".equals(ext) || "txt".equals(ext) || "anmreq".equals(ext)) {
            String rawTxt = extractPrintableUtf8Preview(workingBytes);
            if (!rawTxt.isEmpty()) {
                item.clientExtractedText = truncateText(rawTxt, MAX_EXTRACTED_TEXT_CHARS);
                applyExcelHeuristicPreScan(item, rawTxt + "\n" + cleanName);
            }
            return item;
        }

        // 5. Anh chup chung tu
        if (mime.startsWith("image/")) {
            String fnFold = foldVi(cleanName);
            if (fnFold.contains("bbnt") || fnFold.contains("ban giao") || fnFold.contains("nghiem thu")) {
                item.routeCode = "DOSSIER_BBNT_BG";
                item.confidencePct = 76;
            } else if (fnFold.contains("unc") || fnFold.contains("chuyen khoan") || fnFold.contains("vietqr")) {
                item.routeCode = "BANK_STATEMENT";
                item.confidencePct = 75;
            } else {
                item.routeCode = "FIELD_PHOTO";
                item.confidencePct = 74;
            }
            return item;
        }

        // 6. Tep PDF: nhan dien nhanh tu ten tep & san sang cho Gemini Native PDF Vision doc sau
        if ("pdf".equals(ext) || "application/pdf".equals(mime)) {
            applyHeuristicBusinessTextPreScan(item, cleanName);
            if ("HOLDING_INBOX".equals(item.routeCode)) {
                item.routeCode = "DOSSIER_HD_BAN";
                item.confidencePct = 65;
            }
        }
        return item;
    }

    private static void parseVietnameseEinvoiceXmlPreScan(StagedIntakeItem item, String xml) {
        if (xml == null || xml.isEmpty()) {
            return;
        }
        String nBanBlock = extractXmlBlock(xml, "NBan");
        String nMuaBlock = extractXmlBlock(xml, "NMua");
        String sellerName = extractXmlTag(nBanBlock, "Ten");
        String sellerTax = extractXmlTag(nBanBlock, "MST");
        String buyerName = extractXmlTag(nMuaBlock, "Ten");
        if (buyerName.isEmpty()) {
            buyerName = extractXmlTag(nMuaBlock, "HVTNMHang");
        }
        String buyerTax = extractXmlTag(nMuaBlock, "MST");
        String buyerBudget = extractXmlTag(nMuaBlock, "MDVQHNSach");

        String khms = extractXmlTag(xml, "KHMSHDon");
        String kh = extractXmlTag(xml, "KHHDon");
        String shd = extractXmlTag(xml, "SHDon");
        String nLap = extractXmlTag(xml, "NLap");
        String totalStr = extractXmlTag(xml, "TgTTTBSo");
        String tSuat = extractXmlTag(xml, "TSuat");

        if (TAX_AN_NGUYEN.equals(sellerTax)) {
            item.companyId = StaffConfig.ENTITY_AN_NGUYEN;
            item.routeCode = "EINVOICE_OUT";
            item.partnerName = buyerName;
            item.partnerTax = !buyerTax.isEmpty() ? buyerTax : buyerBudget;
        } else if (TAX_NAM_THANH.equals(sellerTax)) {
            item.companyId = StaffConfig.ENTITY_NAM_THANH;
            item.routeCode = "EINVOICE_OUT";
            item.partnerName = buyerName;
            item.partnerTax = !buyerTax.isEmpty() ? buyerTax : buyerBudget;
        } else if (TAX_AN_NGUYEN.equals(buyerTax)) {
            item.companyId = StaffConfig.ENTITY_AN_NGUYEN;
            item.routeCode = "EINVOICE_IN";
            item.partnerName = sellerName;
            item.partnerTax = sellerTax;
        } else if (TAX_NAM_THANH.equals(buyerTax)) {
            item.companyId = StaffConfig.ENTITY_NAM_THANH;
            item.routeCode = "EINVOICE_IN";
            item.partnerName = sellerName;
            item.partnerTax = sellerTax;
        } else {
            item.routeCode = "EINVOICE_OUT";
            item.partnerName = !buyerName.isEmpty() ? buyerName : sellerName;
            item.partnerTax = !buyerTax.isEmpty() ? buyerTax : sellerTax;
        }

        if ((TAX_AN_NGUYEN.equals(sellerTax) && TAX_NAM_THANH.equals(buyerTax))
                || (TAX_NAM_THANH.equals(sellerTax) && TAX_AN_NGUYEN.equals(buyerTax))) {
            item.isInternalBetweenTwoCompanies = true;
        }

        if (nLap.length() >= 10 && nLap.substring(0, 10).matches("20\\d{2}-\\d{2}-\\d{2}")) {
            item.signDate = nLap.substring(0, 10);
            item.fiscalYear = nLap.substring(0, 4);
        }
        if (!shd.isEmpty()) {
            item.docNumber = (!khms.isEmpty() || !kh.isEmpty()) ? (khms + kh + "#" + shd) : shd;
        }
        try {
            String digits = totalStr.split("[.,]")[0].replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                item.amountVnd = Long.parseLong(digits);
            }
        } catch (NumberFormatException ignored) {
        }

        String tsUpper = tSuat.toUpperCase(Locale.US);
        if (tsUpper.contains("KCT") || tsUpper.contains("KHONG")) {
            item.vatMode = "KCT";
        } else if (tsUpper.contains("5")) {
            item.vatMode = "VAT_5";
        } else if (tsUpper.contains("8")) {
            item.vatMode = "VAT_8";
        } else if (tsUpper.contains("10")) {
            item.vatMode = "VAT_10";
        }
        item.confidencePct = 98;
        item.clientExtractedText = "HÓA ĐƠN ĐIỆN TỬ XML: " + item.docNumber
                + " | Ngày: " + item.signDate
                + " | Bên bán: " + sellerName + " (" + sellerTax + ")"
                + " | Bên mua: " + buyerName + " (" + buyerTax + ")"
                + " | Tổng TT: " + item.amountVnd + " VNĐ (" + item.vatMode + ")";
    }

    private static String extractDocxPlainTextOnRam(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    String xml = readZipEntryUtf8(zis, 512 * 1024);
                    String plain = xml.replaceAll("</w:p>", "\n")
                            .replaceAll("</w:tr>", "\n")
                            .replaceAll("</w:tc>", "\t")
                            .replaceAll("<[^>]+>", "")
                            .replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"");
                    sb.append(plain);
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        return safeNfc(sb.toString());
    }

    private static String extractXlsxSharedStringsOnRam(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if ("xl/workbook.xml".equals(name) || "xl/sharedStrings.xml".equals(name)) {
                    String xml = readZipEntryUtf8(zis, 512 * 1024);
                    String plain = xml.replaceAll("</si>", "\n")
                            .replaceAll("<[^>]+>", " ")
                            .replaceAll("\\s{2,}", " ");
                    sb.append(plain).append("\n");
                }
            }
        } catch (IOException ignored) {
        }
        return safeNfc(sb.toString());
    }

    private static String readZipEntryUtf8(ZipInputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = zis.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() >= maxBytes) {
                break;
            }
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String extractPrintableUtf8Preview(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        int take = Math.min(bytes.length, 220 * 1024);
        String raw = new String(bytes, 0, take, StandardCharsets.UTF_8);
        if (raw.contains("<table") || raw.contains("<tr") || raw.contains("<td")) {
            raw = raw.replaceAll("(?i)</tr>", "\n")
                    .replaceAll("(?i)</td>", "\t")
                    .replaceAll("<[^>]+>", " ");
        }
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < raw.length() && clean.length() < MAX_EXTRACTED_TEXT_CHARS; i++) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\t' || (c >= 32 && c != 0xFFFD)) {
                clean.append(c);
            }
        }
        return safeNfc(clean.toString());
    }

    private static void applyExcelHeuristicPreScan(StagedIntakeItem item, String combinedText) {
        String fold = foldVi(combinedText);
        if (combinedText.contains(TAX_NAM_THANH) || combinedText.contains("363155969") || fold.contains("quoc te nam thanh")) {
            item.companyId = StaffConfig.ENTITY_NAM_THANH;
        } else if (combinedText.contains(TAX_AN_NGUYEN) || combinedText.contains("359061018") || fold.contains("tbyt an nguyen")) {
            item.companyId = StaffConfig.ENTITY_AN_NGUYEN;
        }

        if (fold.contains("bao cao ban hang") || (fold.contains("ky hieu") && fold.contains("ma cua cqt"))) {
            item.routeCode = "EINVOICE_OUT";
            item.confidencePct = 94;
        } else if (fold.contains("bang can doi ke toan") || fold.contains("ket qua hoat dong kinh doanh") || fold.contains("b01 dn") || fold.contains("b01a dnn")) {
            item.routeCode = "BCTC_EXCEL";
            item.confidencePct = 93;
        } else if (fold.contains("to khai hang hoa nhap khau") || fold.contains("ecus") || fold.contains("vnaccs") || fold.contains("ma hs") || fold.contains("thong quan")) {
            item.routeCode = "DOSSIER_PHAP_LY";
            item.docTitle = "Tờ khai Hải quan / Chứng từ Nhập khẩu TBYT";
            item.confidencePct = 89;
        } else if (fold.contains("sao ke") || fold.contains("phat sinh co") || fold.contains("so du cuoi")) {
            item.routeCode = "BANK_STATEMENT";
            item.confidencePct = 90;
        } else {
            applyHeuristicBusinessTextPreScan(item, combinedText);
        }
    }

    private static void applyHeuristicBusinessTextPreScan(StagedIntakeItem item, String text) {
        String fold = foldVi(text);
        if (text.contains(TAX_NAM_THANH) || fold.contains("quoc te nam thanh") || fold.contains("nti")) {
            item.companyId = StaffConfig.ENTITY_NAM_THANH;
        } else if (text.contains(TAX_AN_NGUYEN) || fold.contains("tbyt an nguyen") || fold.contains("anm")) {
            item.companyId = StaffConfig.ENTITY_AN_NGUYEN;
        }

        Matcher mYr = Pattern.compile("\\b(202[0-9])\\b").matcher(text);
        if (mYr.find()) {
            item.fiscalYear = mYr.group(1);
        }

        if (fold.contains("phu luc") || fold.contains("plhd")) {
            item.routeCode = "DOSSIER_PHU_LUC";
            item.confidencePct = 82;
        } else if (fold.contains("nghiem thu") || fold.contains("ban giao") || fold.contains("bbnt")) {
            item.routeCode = "DOSSIER_BBNT_BG";
            item.confidencePct = 84;
        } else if (fold.contains("cong no") || fold.contains("thoa thuan") || fold.contains("uy quyen") || fold.contains("bbtt")) {
            item.routeCode = "DOSSIER_CONG_NO_UQ";
            item.confidencePct = 82;
        } else if (fold.contains("xac nhan nghia vu thue") || fold.contains("kqxn") || fold.contains("dkkd")
                || fold.contains("certificate") || fold.contains("to khai") || fold.contains("hai quan")) {
            item.routeCode = "DOSSIER_PHAP_LY";
            item.confidencePct = 84;
        } else if (fold.contains("sao ke") || fold.contains("uy nhiem chi") || fold.contains("unc")) {
            item.routeCode = "BANK_STATEMENT";
            item.confidencePct = 83;
        } else if (fold.contains("hoa don") || fold.contains("c25tan") || fold.contains("c26tan") || fold.contains("c26tyy")) {
            item.routeCode = "EINVOICE_OUT";
            item.confidencePct = 82;
        } else if (fold.contains("hop dong") || fold.contains("hdmb") || fold.contains("hdkt") || fold.contains("bao gia")) {
            item.routeCode = "DOSSIER_HD_BAN";
            item.confidencePct = 78;
        }
    }

    public static boolean isValidVietnamTaxCode(String raw) {
        String s = safeNfc(raw).replaceAll("\\s+", "");
        if (s.matches("^[123]\\d{6}$") || s.matches("^0\\d{11}$")) {
            return true;
        }
        String m = s.replace("-", "");
        if (!m.matches("^\\d{10}(\\d{3})?$")) {
            return false;
        }
        int[] weights = new int[]{31, 29, 23, 19, 17, 13, 7, 5, 3};
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (m.charAt(i) - '0') * weights[i];
        }
        int check = (10 - (sum % 11)) % 10;
        return check == (m.charAt(9) - '0');
    }

    public static String formatVnd(long amount) {
        return String.format(Locale.US, "%,d", amount).replace(',', '.') + " đ";
    }

    public static String formatSizeKb(long bytes) {
        if (bytes <= 0L) {
            return "0 KB";
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return Math.max(1L, Math.round(bytes / 1024.0)) + " KB";
    }

    private static String extractXmlBlock(String xml, String tag) {
        int s = xml.indexOf("<" + tag + ">");
        if (s < 0) {
            return "";
        }
        int e = xml.indexOf("</" + tag + ">", s);
        return e < 0 ? "" : xml.substring(s, e);
    }

    private static String extractXmlTag(String xml, String tag) {
        if (xml == null || xml.isEmpty()) {
            return "";
        }
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int s = xml.indexOf(open);
        if (s < 0) {
            return "";
        }
        int cs = s + open.length();
        int e = xml.indexOf(close, cs);
        return e < 0 ? "" : safeNfc(xml.substring(cs, e));
    }

    private static String extractExtensionLower(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot >= fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).trim().toLowerCase(Locale.US);
    }

    private static String resolveMimeType(String rawMime, String ext) {
        String m = safeNfc(rawMime).toLowerCase(Locale.US);
        if (!m.isEmpty() && !"application/octet-stream".equals(m)) {
            return m;
        }
        if ("pdf".equals(ext)) return "application/pdf";
        if ("xml".equals(ext)) return "text/xml";
        if ("docx".equals(ext)) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if ("doc".equals(ext)) return "application/msword";
        if ("xlsx".equals(ext) || "xlsm".equals(ext)) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if ("xls".equals(ext)) return "application/vnd.ms-excel";
        if ("csv".equals(ext)) return "text/csv";
        if ("jpg".equals(ext) || "jpeg".equals(ext)) return "image/jpeg";
        if ("png".equals(ext)) return "image/png";
        if ("webp".equals(ext)) return "image/webp";
        if ("zip".equals(ext)) return "application/zip";
        return "application/octet-stream";
    }

    private static String resolveFormatBadge(String ext, String mime) {
        if ("xml".equals(ext)) return "🧾 XML HĐĐT";
        if ("pdf".equals(ext)) return "📕 PDF";
        if ("docx".equals(ext) || "doc".equals(ext)) return "📘 WORD";
        if ("xlsx".equals(ext) || "xls".equals(ext) || "xlsm".equals(ext)) return "📗 EXCEL";
        if ("csv".equals(ext)) return "📊 CSV";
        if (mime.startsWith("image/")) return "📸 ẢNH";
        if ("zip".equals(ext)) return "📦 ZIP";
        return "📄 FILE";
    }

    private static String truncateText(String s, int maxChars) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxChars ? s : s.substring(0, maxChars);
    }

    public static String foldVi(String input) {
        if (input == null) {
            return "";
        }
        String nfd = Normalizer.normalize(input, Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    public static String safeNfc(String s) {
        if (s == null) {
            return "";
        }
        String trimmed = s.replaceAll("[\\u200B-\\u200D\\uFEFF]", "").trim();
        return Normalizer.normalize(trimmed, Normalizer.Form.NFC);
    }

    public static List<RegistryRecordItem> parseRegistryList(JSONArray arr) {
        List<RegistryRecordItem> out = new ArrayList<RegistryRecordItem>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null) {
                out.add(new RegistryRecordItem(obj));
            }
        }
        return out;
    }
}
