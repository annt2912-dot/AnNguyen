package com.annguyen.staff

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Trung tam Quet QR CameraX + ML Kit & Nhap Ma May Tinh (PC-XXXXXX / WB-XXXXXX) hoac Ma Ghep 6 Ky Tu:
 *  - Che do 1 (Mac dinh): Duyet mo khoa phien 01 gio cho Web Admin Portal & WinApp Desktop
 *    (staff_mobile_qr_inspect -> staff_mobile_qr_approve / staff_mobile_qr_deny).
 *  - Che do 2 (EXTRA_RETURN_BARCODE_ONLY = true): Quet Ma vach / QR Serial cho Kho WMS & Bao hanh TBYT.
 */
class QrApproveAuthActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_RETURN_BARCODE_ONLY = "EXTRA_RETURN_BARCODE_ONLY"
        const val RESULT_SCANNED_VALUE = "RESULT_SCANNED_VALUE"
        private const val REQ_CAMERA_PERM = 8801
    }

    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val rpcExecutor = Executors.newSingleThreadExecutor()

    private lateinit var previewView: PreviewView
    private lateinit var tvCameraHint: TextView
    private lateinit var edtManualCode: EditText
    private lateinit var tvStatusBanner: TextView

    private var barcodeOnlyMode: Boolean = false
    @Volatile
    private var scanPaused: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        barcodeOnlyMode = intent.getBooleanExtra(EXTRA_RETURN_BARCODE_ONLY, false)
        buildScannerUi()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCameraAnalyzer()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA_PERM) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCameraAnalyzer()
            } else {
                tvCameraHint.text = "⚠ Chưa cấp quyền Camera — Bạn vẫn có thể nhập Mã máy tính (PC- / WB-) hoặc Mã ghép 6 ký tự bên dưới."
            }
        }
    }

    override fun onDestroy() {
        cameraExecutor.shutdownNow()
        rpcExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildScannerUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKitMobileV88.COLOR_BG)
        }

        // Thanh tieu de
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiKitMobileV88.dp(context, 14)
            setPadding(p, p, p, p)
            setBackgroundColor(UiKitMobileV88.COLOR_NAVY)
        }
        topBar.addView(TextView(this).apply {
            text = if (barcodeOnlyMode) "📷 Quét Mã Vạch / Serial Thiết Bị" else "📱 Mở Khóa QR Web & WinApp (v8.8.0)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(UiKitMobileV88.makeButton(this, "Đóng", UiKitMobileV88.COLOR_RED_SOFT, UiKitMobileV88.COLOR_RED, 0) {
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        root.addView(topBar)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(context, 14)
            setPadding(p, p, p, p)
        }

        // Khung CameraX Preview
        val camFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                UiKitMobileV88.dp(context, 280)
            ).apply { bottomMargin = UiKitMobileV88.dp(context, 12) }
            background = UiKitMobileV88.roundedBg(Color.BLACK, UiKitMobileV88.COLOR_NAVY, 14, 4)
        }
        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        camFrame.addView(previewView)

        tvCameraHint = TextView(this).apply {
            text = if (barcodeOnlyMode) {
                "Đưa mã vạch / QR Serial thiết bị vào giữa khung hình"
            } else {
                "Hướng camera vào Mã QR trên màn hình Cổng Web hoặc WinApp PC"
            }
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#990F172A"))
            gravity = Gravity.CENTER
            val p = UiKitMobileV88.dp(context, 8)
            setPadding(p, p, p, p)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        camFrame.addView(tvCameraHint)
        body.addView(camFrame)

        // Khung nhap Ma may tinh (PC-XXXXXX / WB-XXXXXX) hoac Ma ghep 6 ky tu
        val manualCard = UiKitMobileV88.makeCard(this, 12)
        manualCard.addView(
            UiKitMobileV88.makeSectionTitle(
                this,
                if (barcodeOnlyMode) "⌨ Hoặc nhập tay Mã SKU / Serial" else "🖥 Mở khóa Không Cần Camera (Mã Máy / Mã Ghép)"
            )
        )
        if (!barcodeOnlyMode) {
            manualCard.addView(
                UiKitMobileV88.makeBodyText(
                    this,
                    "Nhập Mã máy tính hiển thị trên WinApp (PC-XXXXXX), trình duyệt Web (WB-XXXXXX) hoặc Mã ghép phiên 6 ký tự:",
                    UiKitMobileV88.COLOR_MUTED,
                    12.3f
                )
            )
        }
        edtManualCode = UiKitMobileV88.makeInput(
            this,
            if (barcodeOnlyMode) "Nhập mã Serial / SKU..." else "VD: PC-K8M4Q2 hoặc WB-A9H2P7 hoặc 6 ký tự...",
            mono = true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiKitMobileV88.dp(context, 8) }
        }
        manualCard.addView(edtManualCode)

        manualCard.addView(
            UiKitMobileV88.makeButton(
                this,
                if (barcodeOnlyMode) "✓ Dùng Mã Này" else "🔍 Kiểm Tra & Xác Nhận Mở Khóa",
                UiKitMobileV88.COLOR_TEAL,
                Color.WHITE,
                10
            ) {
                val code = edtManualCode.text.toString().trim()
                if (code.isEmpty()) {
                    Toast.makeText(this, "Vui lòng nhập mã trước khi xác nhận.", Toast.LENGTH_SHORT).show()
                    return@makeButton
                }
                handleDetectedCode(code)
            }
        )

        tvStatusBanner = UiKitMobileV88.makeBodyText(this, "", UiKitMobileV88.COLOR_NAVY, 12.6f).apply {
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, UiKitMobileV88.dp(context, 8), 0, 0)
            visibility = View.GONE
        }
        manualCard.addView(tvStatusBanner)
        body.addView(manualCard)

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)
    }

    private fun startCameraAnalyzer() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val options = if (barcodeOnlyMode) {
                    BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(
                            Barcode.FORMAT_QR_CODE,
                            Barcode.FORMAT_CODE_128,
                            Barcode.FORMAT_CODE_39,
                            Barcode.FORMAT_EAN_13,
                            Barcode.FORMAT_DATA_MATRIX
                        )
                        .build()
                } else {
                    BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .build()
                }
                val scanner = BarcodeScanning.getClient(options)

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor) { imageProxy: ImageProxy ->
                    processFrame(scanner, imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (ex: Exception) {
                runOnUiThread {
                    tvCameraHint.text = "Không khởi tạo được Camera: ${ex.message}"
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.annotation.OptIn(markerClass = [androidx.camera.core.ExperimentalGetImage::class])
    private fun processFrame(
        scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
        imageProxy: ImageProxy
    ) {
        if (scanPaused) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }
        val img = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        scanner.process(img)
            .addOnSuccessListener { barcodes ->
                if (!scanPaused && barcodes.isNotEmpty()) {
                    for (bc in barcodes) {
                        val raw = bc.rawValue?.trim() ?: continue
                        if (barcodeOnlyMode && raw.isNotEmpty()) {
                            scanPaused = true
                            runOnUiThread { handleDetectedCode(raw) }
                            break
                        } else if (raw.startsWith("ANMQR88|") || raw.startsWith("ANMQR87|") || raw.startsWith("QR8")) {
                            scanPaused = true
                            runOnUiThread { handleDetectedCode(raw) }
                            break
                        }
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun vibrateShort() {
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(65, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(65)
            }
        } catch (_: Exception) {
        }
    }

    private fun handleDetectedCode(rawCodeOrPayload: String) {
        vibrateShort()
        if (barcodeOnlyMode) {
            val res = Intent().putExtra(RESULT_SCANNED_VALUE, rawCodeOrPayload)
            setResult(Activity.RESULT_OK, res)
            finish()
            return
        }

        val sess = TrustedDeviceManager.loadValidSession(this)
        if (sess == null) {
            Toast.makeText(this, "Phiên đăng nhập trên điện thoại đã hết hạn. Vui lòng đăng nhập lại.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, LoginOtpQuickActivity::class.java))
            finish()
            return
        }

        scanPaused = true
        tvStatusBanner.text = "⏳ Đang kiểm tra thông tin máy tính đích trên máy chủ..."
        tvStatusBanner.setTextColor(UiKitMobileV88.COLOR_NAVY)
        tvStatusBanner.visibility = View.VISIBLE

        rpcExecutor.execute {
            try {
                val p = JSONObject().apply {
                    put("sessionToken", sess.sessionToken)
                    put("qrPayload", rawCodeOrPayload)
                }
                val inspectRes = StaffRpcClientV88.postMobileAction(this, "staff_mobile_qr_inspect", p)
                runOnUiThread {
                    tvStatusBanner.visibility = View.GONE
                    showApproveConfirmationDialog(sess, rawCodeOrPayload, inspectRes)
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    scanPaused = false
                    tvStatusBanner.text = "❌ ${ex.message}"
                    tvStatusBanner.setTextColor(UiKitMobileV88.COLOR_RED)
                    tvStatusBanner.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun showApproveConfirmationDialog(
        sess: TrustedDeviceManager.ActiveStaffSession,
        codeOrQrPayload: String,
        info: JSONObject
    ) {
        val mach = info.optString("machineCode", "—")
        val platVn = info.optString("targetPlatformLabelVn", info.optString("targetPlatform", "Máy tính"))
        val label = info.optString("targetClientLabel", "")
        val trusted = info.optBoolean("isTargetAlreadyTrusted", false)
        val remSec = info.optInt("remainingSec", 120)

        val trustNotice = if (trusted) {
            "🟢 Thiết bị đích ĐÃ TIN CẬY với tài khoản của bạn — Bấm Xác nhận để mở khóa ngay 1 chạm!"
        } else {
            "🟡 Thiết bị đích ĐĂNG NHẬP LẦN ĐẦU — Sau khi bạn xác nhận, hệ thống sẽ gửi thêm mã OTP 6 số về Email ${sess.userEmail} để nhập trên màn hình máy tính."
        }

        val msg = "Tài khoản mở khóa: ${sess.displayName} (${sess.userEmail})\n" +
            "• Nền tảng đích: $platVn\n" +
            "• Mã máy đích: $mach\n" +
            "• Tên thiết bị: $label\n" +
            "• Hiệu lực còn: ${remSec}s\n\n" +
            trustNotice

        AlertDialog.Builder(this)
            .setTitle("🔐 Xác Nhận Mở Khóa Máy Tính?")
            .setMessage(msg)
            .setCancelable(false)
            .setPositiveButton("✅ Xác nhận Mở khóa") { _, _ ->
                executeApproveOrDeny(sess.sessionToken, codeOrQrPayload, approve = true)
            }
            .setNeutralButton("⛔ Từ chối") { _, _ ->
                executeApproveOrDeny(sess.sessionToken, codeOrQrPayload, approve = false)
            }
            .setNegativeButton("Quét lại") { d, _ ->
                scanPaused = false
                d.dismiss()
            }
            .show()
    }

    private fun executeApproveOrDeny(sessionToken: String, codeOrQrPayload: String, approve: Boolean) {
        tvStatusBanner.text = if (approve) "⏳ Đang gửi lệnh mở khóa an toàn..." else "⏳ Đang từ chối phiên..."
        tvStatusBanner.setTextColor(UiKitMobileV88.COLOR_TEAL)
        tvStatusBanner.visibility = View.VISIBLE

        rpcExecutor.execute {
            try {
                val action = if (approve) "staff_mobile_qr_approve" else "staff_mobile_qr_deny"
                val res = StaffRpcClientV88.postMobileAction(
                    this,
                    action,
                    JSONObject().apply {
                        put("sessionToken", sessionToken)
                        put("qrPayload", codeOrQrPayload)
                    }
                )
                runOnUiThread {
                    vibrateShort()
                    val msg = res.optString("message", if (approve) "🟢 Đã mở khóa thành công!" else "⛔ Đã từ chối phiên QR.")
                    AlertDialog.Builder(this)
                        .setTitle(if (approve) "🟢 Đã Xác Nhận Mở Khóa" else "⛔ Đã Từ Chối")
                        .setMessage(msg)
                        .setPositiveButton("Hoàn tất") { _, _ -> finish() }
                        .setNeutralButton("Quét máy khác") { _, _ ->
                            edtManualCode.setText("")
                            tvStatusBanner.visibility = View.GONE
                            scanPaused = false
                        }
                        .show()
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    scanPaused = false
                    tvStatusBanner.text = "❌ ${ex.message}"
                    tvStatusBanner.setTextColor(UiKitMobileV88.COLOR_RED)
                }
            }
        }
    }
}
