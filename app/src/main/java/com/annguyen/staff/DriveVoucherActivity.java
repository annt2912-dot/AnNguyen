package com.annguyen.staff;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Man hinh Tra Cuu Ma So Thue Tu Dong & Chup Chung Tu BBNT / Tem Serial Day Thang Google Drive
 * (v1.5.0_Official Build 9 — Banking-Safe RASP Clean: 0 xin quyen CAMERA hay bo nho ngoai).
 * - Ket noi truc tiep V86RpcBridgeClient.lookupTaxIdAuto(...) & action staff_mobile_upload_voucher.
 */
public class DriveVoucherActivity extends Activity {

    public static final String EXTRA_INITIAL_TAB = "extra_initial_tab";
    public static final String EXTRA_INITIAL_TAX = "extra_initial_tax";
    public static final String EXTRA_INITIAL_CUSTOMER = "extra_initial_customer";

    public static final int TAB_TAX_LOOKUP = 0;
    public static final int TAB_VOUCHER_UPLOAD = 1;

    private static final int REQ_CAMERA_CAPTURE = 9101;
    private static final int REQ_PICK_IMAGE = 9102;
    private static final long MAX_IMAGE_BYTES = 12L * 1024L * 1024L;

    private static final int COLOR_NAVY       = Color.parseColor("#155178");
    private static final int COLOR_TEAL       = Color.parseColor("#0D6770");
    private static final int COLOR_BG         = Color.parseColor("#EEF4F7");
    private static final int COLOR_CARD       = Color.parseColor("#FFFFFF");
    private static final int COLOR_TEXT_DARK  = Color.parseColor("#0F172A");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#475569");
    private static final int COLOR_GREEN      = Color.parseColor("#0E7A3E");
    private static final int COLOR_RED        = Color.parseColor("#B42318");

    private static final String[] CAPTURE_TYPES = new String[]{
            "BBNT_PHOTO",
            "SERIAL_TAG_PHOTO",
            "DELIVERY_SLIP_PHOTO",
            "INSTALL_SITE_PHOTO"
    };
    private static final String[] CAPTURE_LABELS_VI = new String[]{
            "📄 Ảnh Biên bản Bàn giao & Nghiệm thu (BBNT)",
            "🏷 Ảnh Tem Serial (S/N) Thiết bị Y tế",
            "🚚 Ảnh Phiếu Giao hàng / Vận đơn",
            "🏥 Ảnh Lắp đặt Thiết bị tại Phòng khám / Bệnh viện"
    };

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private String activeEntity = StaffConfig.ENTITY_AN_NGUYEN;
    private File pendingPhotoFile = null;
    private byte[] stagedPhotoBytes = null;
    private String stagedPhotoName = "";
    private boolean busyInFlight = false;

    private Button btnEntityAnm;
    private Button btnEntityNti;
    private EditText etTaxInput;
    private TextView tvTaxResult;
    private Spinner spCaptureType;
    private EditText etCustName;
    private EditText etCustTax;
    private EditText etContractCode;
    private EditText etDeviceModel;
    private EditText etSerialNo;
    private EditText etTechNote;
    private TextView tvStagedPhotoInfo;
    private ProgressBar progressBar;
    private TextView tvBanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess != null) {
            activeEntity = sess.activeEntity;
        }
        buildLayout();

        Intent i = getIntent();
        if (i != null) {
            String initTax = i.getStringExtra(EXTRA_INITIAL_TAX);
            String initCust = i.getStringExtra(EXTRA_INITIAL_CUSTOMER);
            if (initTax != null && !initTax.trim().isEmpty()) {
                etTaxInput.setText(initTax.trim());
                etCustTax.setText(initTax.trim());
            }
            if (initCust != null && !initCust.trim().isEmpty()) {
                etCustName.setText(initCust.trim());
            }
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
        cleanupPendingPhoto();
        super.onDestroy();
    }

    private void buildLayout() {
        final boolean isEn = StaffConfig.isEnglish(this);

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
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setText(isEn
                ? "📸 Tax ID Lookup & Drive BBNT / Serial Upload"
                : "📸 Tra Cứu MST & Chụp Chứng Từ BBNT / Serial");
        hdr.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setTextColor(Color.parseColor("#E6B828"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setPadding(0, dp(3), 0, dp(8));
        tvSub.setText("Tự nén ảnh trên RAM · Lưu thẳng Kho Google Drive Công ty · 0 xin quyền Camera/Bộ nhớ");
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
                SecureSessionStore.updateActiveEntity(DriveVoucherActivity.this, activeEntity);
                refreshEntityPills();
            }
        });
        entRow.addView(btnEntityAnm, lpE1);

        btnEntityNti = createEntityPill("🌐 NAM THANH");
        btnEntityNti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activeEntity = StaffConfig.ENTITY_NAM_THANH;
                SecureSessionStore.updateActiveEntity(DriveVoucherActivity.this, activeEntity);
                refreshEntityPills();
            }
        });
        entRow.addView(btnEntityNti, new LinearLayout.LayoutParams(0, dp(36), 1f));
        hdr.addView(entRow);
        root.addView(hdr);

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

        // 2. Tax Lookup Card
        LinearLayout taxCard = createCard();
        TextView tvTaxHdr = new TextView(this);
        tvTaxHdr.setTextColor(COLOR_NAVY);
        tvTaxHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tvTaxHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvTaxHdr.setText("🔍 1. Tra Cứu Mã Số Thuế / ĐVQHNS Tự Động");
        taxCard.addView(tvTaxHdr);

        LinearLayout taxRow = new LinearLayout(this);
        taxRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpTr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpTr.topMargin = dp(7);
        taxRow.setLayoutParams(lpTr);

        etTaxInput = createInput("Nhập MST 10/13 số hoặc ĐVQHNS 7 số...");
        LinearLayout.LayoutParams lpTi = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpTi.rightMargin = dp(6);
        taxRow.addView(etTaxInput, lpTi);

        Button btnLookup = createActionBtn("🔍 Tra Cứu", COLOR_TEAL, Color.WHITE);
        btnLookup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeTaxLookup();
            }
        });
        taxRow.addView(btnLookup, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        taxCard.addView(taxRow);

        tvTaxResult = new TextView(this);
        tvTaxResult.setTextColor(COLOR_TEXT_DARK);
        tvTaxResult.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tvTaxResult.setBackground(roundedBox(Color.parseColor("#F8FAFC"), 9, Color.parseColor("#E2E8F0"), 1));
        tvTaxResult.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvTaxResult.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpRes = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpRes.topMargin = dp(8);
        tvTaxResult.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("TaxLookup", tvTaxResult.getText().toString()));
                    Toast.makeText(DriveVoucherActivity.this, "Đã sao chép thông tin MST!", Toast.LENGTH_SHORT).show();
                }
            }
        });
        taxCard.addView(tvTaxResult, lpRes);
        root.addView(taxCard);

        // 3. Drive Voucher Capture & Upload Card
        LinearLayout upCard = createCard();
        TextView tvUpHdr = new TextView(this);
        tvUpHdr.setTextColor(COLOR_NAVY);
        tvUpHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tvUpHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvUpHdr.setText("☁️ 2. Chụp & Đẩy Ảnh BBNT / Tem Serial Lên Google Drive");
        upCard.addView(tvUpHdr);

        upCard.addView(createLabel("Loại chứng từ hiện trường:"));
        spCaptureType = createSpinner(CAPTURE_LABELS_VI);
        upCard.addView(spCaptureType);

        upCard.addView(createLabel("Tên Phòng khám / Bệnh viện / Khách hàng (*):"));
        etCustName = createInput("Tên đơn vị nhận bàn giao...");
        upCard.addView(etCustName);

        upCard.addView(createLabel("Mã số thuế Khách hàng (Tùy chọn):"));
        etCustTax = createInput("Giữ nguyên số 0 đầu...");
        upCard.addView(etCustTax);

        upCard.addView(createLabel("Số Hợp đồng / Mã Lô (Tùy chọn):"));
        etContractCode = createInput("VD: 1512/HĐKT/PNT-AN");
        upCard.addView(etContractCode);

        LinearLayout devRow = new LinearLayout(this);
        devRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpDr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpDr.topMargin = dp(6);
        devRow.setLayoutParams(lpDr);

        etDeviceModel = createInput("Model thiết bị");
        LinearLayout.LayoutParams lpD1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpD1.rightMargin = dp(6);
        devRow.addView(etDeviceModel, lpD1);

        etSerialNo = createInput("Số Serial (S/N)");
        devRow.addView(etSerialNo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        upCard.addView(devRow);

        upCard.addView(createLabel("Ghi chú Kỹ thuật viên:"));
        etTechNote = createInput("Tình trạng bàn giao, vị trí phòng máy...");
        upCard.addView(etTechNote);

        LinearLayout picRow = new LinearLayout(this);
        picRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpPic = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpPic.topMargin = dp(10);
        picRow.setLayoutParams(lpPic);

        Button btnSnap = createActionBtn("📸 Chụp Ảnh BBNT", COLOR_NAVY, Color.WHITE);
        LinearLayout.LayoutParams lpP1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        lpP1.rightMargin = dp(6);
        btnSnap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchBankingSafeCamera();
            }
        });
        picRow.addView(btnSnap, lpP1);

        Button btnPick = createActionBtn("🖼 Chọn Ảnh Có Sẵn", Color.parseColor("#EFF6FF"), COLOR_NAVY);
        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchImagePicker();
            }
        });
        picRow.addView(btnPick, new LinearLayout.LayoutParams(0, dp(44), 1f));
        upCard.addView(picRow);

        tvStagedPhotoInfo = new TextView(this);
        tvStagedPhotoInfo.setTextColor(COLOR_TEXT_MUTED);
        tvStagedPhotoInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvStagedPhotoInfo.setPadding(0, dp(8), 0, dp(8));
        tvStagedPhotoInfo.setText("Chưa chọn ảnh chứng từ.");
        upCard.addView(tvStagedPhotoInfo);

        Button btnUpload = createActionBtn("☁️ ĐẨY ẢNH CHỨNG TỪ LÊN GOOGLE DRIVE", COLOR_GREEN, Color.WHITE);
        btnUpload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeUploadVoucherToDrive();
            }
        });
        upCard.addView(btnUpload, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        root.addView(upCard);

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
        refreshEntityPills();
    }

    private void refreshEntityPills() {
        boolean isAnm = StaffConfig.ENTITY_AN_NGUYEN.equals(activeEntity);
        styleEntityPill(btnEntityAnm, isAnm);
        styleEntityPill(btnEntityNti, !isAnm);
    }

    private void executeTaxLookup() {
        if (busyInFlight) {
            return;
        }
        final String code = etTaxInput.getText().toString().trim();
        if (code.isEmpty()) {
            showBanner("Vui lòng nhập Mã số thuế hoặc Mã ĐVQHNS.", true);
            return;
        }
        setBusy(true, "🔍 Đang tra cứu thông tin Pháp nhân cho mã " + code + "...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final V86RpcBridgeClient.RpcOutcome out =
                        V86RpcBridgeClient.lookupTaxIdAuto(DriveVoucherActivity.this, code, true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "");
                        if (out.ok && out.dataObj != null && out.dataObj.optBoolean("found", false)) {
                            JSONObject p = out.dataObj.optJSONObject("partner");
                            if (p != null) {
                                String nm = p.optString("legalName", "");
                                String addr = p.optString("address", "");
                                String normCode = out.dataObj.optString("normalizedCode", code);
                                if (!nm.isEmpty()) {
                                    etCustName.setText(nm);
                                }
                                etCustTax.setText(normCode);
                                tvTaxResult.setText("✅ " + nm
                                        + "\n• MST/ĐVQHNS: " + normCode
                                        + (addr.isEmpty() ? "" : ("\n• Địa chỉ: " + addr))
                                        + "\n(Chạm vào ô này để sao chép nhanh)");
                                tvTaxResult.setVisibility(View.VISIBLE);
                                showBanner("✓ Đã tự động điền tên & MST xuống phiếu chụp chứng từ!", false);
                            }
                        } else {
                            showBanner("Không tìm thấy mã thuế " + code + ": " + out.errorMessage, true);
                        }
                    }
                });
            }
        });
    }

    private void launchBankingSafeCamera() {
        cleanupPendingPhoto();
        try {
            File dir = new File(getCacheDir(), "camera_staging");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File img = new File(dir, "BBNT_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg");
            Uri uri = ApkFileProvider.createTempCaptureUri(this, img);
            pendingPhotoFile = img;

            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(cam, REQ_CAMERA_CAPTURE);
        } catch (RuntimeException ex) {
            cleanupPendingPhoto();
            showBanner("Không mở được Máy ảnh hệ thống: " + ex.getMessage(), true);
        }
    }

    private void launchImagePicker() {
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("image/*");
            startActivityForResult(pick, REQ_PICK_IMAGE);
        } catch (RuntimeException ex) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("image/*");
            startActivityForResult(fallback, REQ_PICK_IMAGE);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            cleanupPendingPhoto();
            return;
        }
        if (requestCode == REQ_CAMERA_CAPTURE) {
            if (pendingPhotoFile != null && pendingPhotoFile.exists() && pendingPhotoFile.length() > 512L) {
                try {
                    byte[] raw = readFileBytes(pendingPhotoFile);
                    stageCompressedPhoto(pendingPhotoFile.getName(), raw);
                } catch (IOException ex) {
                    showBanner("Lỗi đọc ảnh chụp: " + ex.getMessage(), true);
                } finally {
                    cleanupPendingPhoto();
                }
            } else if (data != null && data.getExtras() != null && data.getExtras().get("data") instanceof Bitmap) {
                Bitmap bmp = (Bitmap) data.getExtras().get("data");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, bos);
                stageCompressedPhoto("BBNT_" + System.currentTimeMillis() + ".jpg", bos.toByteArray());
            }
        } else if (requestCode == REQ_PICK_IMAGE && data != null && data.getData() != null) {
            try {
                byte[] raw = readUriBytes(data.getData());
                stageCompressedPhoto("Voucher_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg", raw);
            } catch (IOException ex) {
                showBanner("Lỗi đọc ảnh đã chọn: " + ex.getMessage(), true);
            }
        }
    }

    private void stageCompressedPhoto(String name, byte[] raw) {
        byte[] optimized = SmartIntakeV86Models.optimizeImageBytesIfPhoto(raw, "image/jpeg", name);
        stagedPhotoBytes = optimized;
        stagedPhotoName = name;
        tvStagedPhotoInfo.setTextColor(COLOR_GREEN);
        tvStagedPhotoInfo.setText("✅ Đã sẵn sàng tải lên: " + name + " (" + SmartIntakeV86Models.formatSizeKb(optimized.length) + ")");
    }

    private void executeUploadVoucherToDrive() {
        if (busyInFlight) {
            return;
        }
        if (stagedPhotoBytes == null || stagedPhotoBytes.length == 0) {
            showBanner("Vui lòng chụp hoặc chọn ảnh chứng từ trước khi tải lên.", true);
            return;
        }
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(this);
        if (sess == null || sess.offlineDemoMode) {
            showBanner("Vui lòng đăng nhập tài khoản trực tuyến để đẩy ảnh lên Google Drive.", true);
            return;
        }

        final String captureType = CAPTURE_TYPES[Math.max(0, spCaptureType.getSelectedItemPosition())];
        final String custName = etCustName.getText().toString().trim();
        final String custTax = etCustTax.getText().toString().trim();
        final String contractCode = etContractCode.getText().toString().trim();
        final String model = etDeviceModel.getText().toString().trim();
        final String serial = etSerialNo.getText().toString().trim();
        final String note = etTechNote.getText().toString().trim();
        final String b64 = Base64.encodeToString(stagedPhotoBytes, Base64.NO_WRAP);

        setBusy(true, "☁️ Đang tải ảnh chứng từ lên Google Drive (" + activeEntity + ")...");
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
                    req.put("action", "staff_mobile_upload_voucher");
                    req.put("sessionToken", sess.getEffectiveRpcToken());
                    req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(DriveVoucherActivity.this));
                    req.put("companyId", activeEntity);
                    req.put("captureType", captureType);
                    req.put("fileName", stagedPhotoName);
                    req.put("fileBase64", b64);
                    req.put("customerName", custName);
                    req.put("customerTaxId", custTax);
                    req.put("batchContractCode", contractCode);
                    req.put("deviceModel", model);
                    req.put("serialNumber", serial);
                    req.put("techNote", note);

                    final JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(
                            DriveVoucherActivity.this, req, 60_000);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "");
                            if (resp != null && resp.optBoolean("ok", false)) {
                                stagedPhotoBytes = null;
                                tvStagedPhotoInfo.setTextColor(COLOR_TEXT_MUTED);
                                tvStagedPhotoInfo.setText("Đã tải ảnh lên thành công! Có thể chụp tiếp chứng từ mới.");
                                showBanner("✅ Đã lưu chứng từ lên Google Drive & ghi nhật ký hiện trường!", false);
                            } else {
                                String err = resp != null ? resp.optString("error", resp.optString("message", "Lỗi tải ảnh.")) : "Máy chủ không phản hồi.";
                                showBanner("❌ " + err, true);
                            }
                        }
                    });
                } catch (final IOException | JSONException ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "");
                            showBanner("Lỗi kết nối khi tải ảnh: " + ex.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void cleanupPendingPhoto() {
        if (pendingPhotoFile != null && pendingPhotoFile.exists()) {
            pendingPhotoFile.delete();
        }
        pendingPhotoFile = null;
    }

    private byte[] readFileBytes(File f) throws IOException {
        InputStream is = new FileInputStream(f);
        try {
            return readStream(is);
        } finally {
            try { is.close(); } catch (IOException ignored) {}
        }
    }

    private byte[] readUriBytes(Uri uri) throws IOException {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) {
            throw new IOException("Không mở được tệp ảnh.");
        }
        try {
            return readStream(is);
        } finally {
            try { is.close(); } catch (IOException ignored) {}
        }
    }

    private byte[] readStream(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() > MAX_IMAGE_BYTES) {
                throw new IOException("Ảnh vượt quá giới hạn 12 MB.");
            }
        }
        return bos.toByteArray();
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
        et.setInputType(InputType.TYPE_CLASS_TEXT);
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
