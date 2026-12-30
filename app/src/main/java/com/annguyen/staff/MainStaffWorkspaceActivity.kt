package com.annguyen.staff

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Ban Lam Viec Nhan Vien Di Dong Da Phan Khu (v8.8.0) — Dieu phoi dong theo 9 Phong ban.
 * Dong bo 2 chieu voi WebScript AUTH_8A, RBAC_8B, Z_880, WMS_8A va AMIS_9A..9C.
 */
class MainStaffWorkspaceActivity : AppCompatActivity() {

    companion object {
        private const val REQ_SCAN_WMS_BARCODE = 8810
        private const val REQ_CAPTURE_BBNT_PHOTO = 8811
    }

    private val bgPool = Executors.newCachedThreadPool()
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var session: TrustedDeviceManager.ActiveStaffSession
    private lateinit var profile: DeptHomeRouter.DeptMobileProfile

    private var activeCompanyId: String = "AN_NGUYEN"
    private var activeModuleCode: String = DeptHomeRouter.MOD_QR_APPROVER

    private lateinit var tvTopIdentity: TextView
    private lateinit var tvSessionClock: TextView
    private lateinit var btnCompAnm: Button
    private lateinit var btnCompNti: Button
    private lateinit var tvDeptBannerBadge: TextView
    private lateinit var tvDeptBannerDesc: TextView
    private lateinit var moduleTabStrip: LinearLayout
    private lateinit var contentContainer: LinearLayout

    // Tham chieu tam cho Camera Scan / Photo
    private var pendingBarcodeTargetInput: EditText? = null
    private var capturedPhotoBase64: String = ""
    private var tvPhotoStatusRef: TextView? = null

    private val sessionTicker = object : Runnable {
        override fun run() {
            val cur = TrustedDeviceManager.loadValidSession(this@MainStaffWorkspaceActivity)
            if (cur == null || cur.isExpired()) {
                Toast.makeText(
                    this@MainStaffWorkspaceActivity,
                    "⏰ Phiên làm việc 01 giờ đã kết thúc để bảo mật dữ liệu. Vui lòng đăng nhập lại.",
                    Toast.LENGTH_LONG
                ).show()
                performLogout()
                return
            }
            val rem = cur.remainingSeconds()
            tvSessionClock.text = String.format("⏱ %02d:%02d", rem / 60, rem % 60)
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loaded = TrustedDeviceManager.loadValidSession(this)
        if (loaded == null) {
            startActivity(Intent(this, LoginOtpQuickActivity::class.java))
            finish()
            return
        }
        session = loaded
        profile = DeptHomeRouter.resolveProfile(session)
        activeCompanyId = if (session.legalEntity == "NAM_THANH") "NAM_THANH" else "AN_NGUYEN"
        activeModuleCode = profile.defaultTab

        buildShellUi()
        renderDepartmentTabsAndContent()
        uiHandler.post(sessionTicker)

        // Neu vua xac thuc OTP lan dau va duoc cap Ma dang nhap nhanh -> Hien hop thong bao 1 lan
        val issuedQuickOnce = intent.getStringExtra("EXTRA_ISSUED_QUICK_CODE_ONCE")
        if (!issuedQuickOnce.isNullOrBlank()) {
            showIssuedQuickCodeOnceDialog(issuedQuickOnce)
        }

        refreshWorkspaceProfileSilent()
        OtaFourHourJobServiceV96.scheduleNextFourHourCheck(this)
        V96VaultAndSyncManager.kickOffBackgroundSync(this, session, activeCompanyId)
        AndroidOtaSelfUpdaterV88.checkUpdateInteractive(this, silentIfUpToDate = true)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev?.action == android.view.MotionEvent.ACTION_DOWN && ::session.isInitialized) {
            SlidingSessionTrackerV96.onUserInteraction(this, session.sessionToken)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        bgPool.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return

        if (requestCode == REQ_SCAN_WMS_BARCODE) {
            val code = data?.getStringExtra(QrApproveAuthActivity.RESULT_SCANNED_VALUE).orEmpty()
            if (code.isNotEmpty()) {
                pendingBarcodeTargetInput?.setText(code)
                Toast.makeText(this, "✓ Đã quét mã: $code", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == REQ_CAPTURE_BBNT_PHOTO) {
            @Suppress("DEPRECATION")
            val bmp = data?.extras?.get("data") as? Bitmap
            if (bmp != null) {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 86, bos)
                val bytes = bos.toByteArray()
                capturedPhotoBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                tvPhotoStatusRef?.text = "🟢 Đã chụp ảnh chứng từ (${bytes.size / 1024} KB) — Sẵn sàng tải lên Drive."
                tvPhotoStatusRef?.setTextColor(UiKitMobileV88.COLOR_GREEN)
            }
        }
    }

    /* ==================== 1. KHUNG SHELL DIEU HANH CHINH ==================== */

    private fun buildShellUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKitMobileV88.COLOR_BG)
        }

        // 1.1. Thanh Dinh (Thong tin Nhan su + Dong ho 60:00 + Quet QR Nhanh + Thoat)
        val topHdr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(context, 12)
            setPadding(p, p, p, UiKitMobileV88.dp(context, 10))
            setBackgroundColor(UiKitMobileV88.COLOR_NAVY)
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvTopIdentity = TextView(this).apply {
            text = "${session.displayName}\n${session.userEmail} · ${session.machineCode}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvSessionClock = UiKitMobileV88.makeBadge(this, "⏱ 60:00", Color.parseColor("#1E3A5F"), UiKitMobileV88.COLOR_GOLD)
        row1.addView(tvTopIdentity)
        row1.addView(tvSessionClock)
        topHdr.addView(row1)

        // Hang 2: Chuyen Phap nhan + Nut Quet QR 1 cham + Thoat
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKitMobileV88.dp(context, 8), 0, 0)
        }
        btnCompAnm = makeMiniTopButton("🏥 An Nguyên") { switchCompany("AN_NGUYEN") }
        btnCompNti = makeMiniTopButton("🌐 Nam Thanh") { switchCompany("NAM_THANH") }
        val btnQuickQr = makeMiniTopButton("📱 Quét QR", UiKitMobileV88.COLOR_TEAL, Color.WHITE) {
            startActivity(Intent(this, QrApproveAuthActivity::class.java))
        }
        val btnLogout = makeMiniTopButton("🚪 Thoát", UiKitMobileV88.COLOR_RED_SOFT, UiKitMobileV88.COLOR_RED) {
            performLogout()
        }

        row2.addView(btnCompAnm)
        row2.addView(btnCompNti)
        row2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        row2.addView(btnQuickQr)
        row2.addView(btnLogout)
        topHdr.addView(row2)
        root.addView(topHdr)

        // 1.2. Dai Cockpit Phong Ban
        val deptStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val px = UiKitMobileV88.dp(context, 12)
            val py = UiKitMobileV88.dp(context, 8)
            setPadding(px, py, px, py)
            setBackgroundColor(Color.WHITE)
        }
        tvDeptBannerBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setTypeface(typeface, Typeface.BOLD)
        }
        tvDeptBannerDesc = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            setTextColor(UiKitMobileV88.COLOR_MUTED)
            setPadding(0, UiKitMobileV88.dp(context, 2), 0, 0)
        }
        deptStrip.addView(tvDeptBannerBadge)
        deptStrip.addView(tvDeptBannerDesc)
        deptStrip.addView(V96VaultAndSyncManager.buildQuickV96Toolbar(this))
        root.addView(deptStrip)

        // 1.3. Thanh Tab Mo-dun Ngang (Chi hien thi dung cac mo-dun cua Phong ban)
        val hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#E2E8F0"))
            val px = UiKitMobileV88.dp(context, 8)
            val py = UiKitMobileV88.dp(context, 6)
            setPadding(px, py, px, py)
        }
        moduleTabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        hScroll.addView(moduleTabStrip)
        root.addView(hScroll)

        // 1.4. Vung Noi dung Nghiep vu Cuon Doc
        val vScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(context, 12)
            setPadding(p, p, p, p)
        }
        vScroll.addView(contentContainer)
        root.addView(vScroll)

        setContentView(root)
        updateCompanyButtonsUi()
    }

    private fun makeMiniTopButton(
        text: String,
        bg: Int = Color.WHITE,
        fg: Int = UiKitMobileV88.COLOR_NAVY,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            val px = UiKitMobileV88.dp(context, 9)
            val py = UiKitMobileV88.dp(context, 6)
            setPadding(px, py, px, py)
            background = UiKitMobileV88.roundedBg(bg, bg, 8, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = UiKitMobileV88.dp(context, 6) }
            setOnClickListener { onClick() }
        }
    }

    private fun switchCompany(nextComp: String) {
        val ent = session.legalEntity.uppercase()
        if (!session.isRootAdmin && ent != "BOTH" && ent != nextComp) {
            Toast.makeText(this, "Tài khoản của bạn được phân quyền riêng cho $ent.", Toast.LENGTH_SHORT).show()
            return
        }
        activeCompanyId = nextComp
        updateCompanyButtonsUi()
        renderActiveModulePane()
    }

    private fun updateCompanyButtonsUi() {
        val isAnm = (activeCompanyId == "AN_NGUYEN")
        btnCompAnm.background = UiKitMobileV88.roundedBg(
            if (isAnm) UiKitMobileV88.COLOR_GOLD else Color.parseColor("#1E3A5F"),
            UiKitMobileV88.COLOR_GOLD, 8, 1
        )
        btnCompAnm.setTextColor(if (isAnm) UiKitMobileV88.COLOR_NAVY_DARK else Color.WHITE)

        btnCompNti.background = UiKitMobileV88.roundedBg(
            if (!isAnm) UiKitMobileV88.COLOR_GOLD else Color.parseColor("#1E3A5F"),
            UiKitMobileV88.COLOR_GOLD, 8, 1
        )
        btnCompNti.setTextColor(if (!isAnm) UiKitMobileV88.COLOR_NAVY_DARK else Color.WHITE)
    }

    private fun renderDepartmentTabsAndContent() {
        val roSuffix = if (profile.isReadOnlyMode) " · 🔒 CHỈ XEM" else ""
        tvDeptBannerBadge.text = "${profile.badgeText} — ${profile.labelVn}$roSuffix"
        tvDeptBannerBadge.setTextColor(profile.accentColor())
        tvDeptBannerDesc.text = profile.shortDescVn

        moduleTabStrip.removeAllViews()
        for (mod in profile.allowedModules) {
            val isAct = (mod == activeModuleCode)
            val btn = Button(this).apply {
                text = DeptHomeRouter.getTabShortTitle(mod)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTypeface(typeface, Typeface.BOLD)
                minHeight = 0
                minimumHeight = 0
                val px = UiKitMobileV88.dp(context, 12)
                val py = UiKitMobileV88.dp(context, 7)
                setPadding(px, py, px, py)
                setTextColor(if (isAct) Color.WHITE else UiKitMobileV88.COLOR_TEXT)
                background = UiKitMobileV88.roundedBg(
                    if (isAct) profile.accentColor() else Color.WHITE,
                    if (isAct) profile.accentColor() else UiKitMobileV88.COLOR_BORDER,
                    999,
                    1
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = UiKitMobileV88.dp(context, 6) }
                setOnClickListener {
                    activeModuleCode = mod
                    renderDepartmentTabsAndContent()
                }
            }
            moduleTabStrip.addView(btn)
        }

        renderActiveModulePane()
    }

    private fun refreshWorkspaceProfileSilent() {
        bgPool.execute {
            try {
                val res = StaffRpcClientV88.postMobileAction(
                    this,
                    "staff_mobile_workspace_profile_v88",
                    JSONObject().put("sessionToken", session.sessionToken)
                )
                TrustedDeviceManager.updateWorkspaceProfileInSession(this, res)
                val reloaded = TrustedDeviceManager.loadValidSession(this) ?: return@execute
                val newProf = DeptHomeRouter.resolveProfile(reloaded)
                runOnUiThread {
                    val changed = (newProf.deptRole != profile.deptRole || newProf.allowedModules != profile.allowedModules)
                    session = reloaded
                    profile = newProf
                    if (changed) {
                        if (!profile.allowedModules.contains(activeModuleCode)) {
                            activeModuleCode = profile.defaultTab
                        }
                        renderDepartmentTabsAndContent()
                    }
                }
            } catch (ex: RpcSessionExpiredExceptionV88) {
                runOnUiThread { performLogout() }
            } catch (_: Exception) {
            }
        }
    }

    private fun renderActiveModulePane() {
        contentContainer.removeAllViews()
        when (activeModuleCode) {
            DeptHomeRouter.MOD_QR_APPROVER -> buildQrApproverPane()
            DeptHomeRouter.MOD_EXEC_OVERVIEW -> buildExecOverviewPane()
            DeptHomeRouter.MOD_FIELD_BBNT -> buildFieldBbntAndSerialPane()
            DeptHomeRouter.MOD_WMS_STOCK -> buildWmsStockAndScanPane()
            DeptHomeRouter.MOD_SALES_CRM -> buildSalesCrmAndPayReqPane()
            DeptHomeRouter.MOD_ACC_PAYREQ -> buildAccountantPayApprovalPane()
            DeptHomeRouter.MOD_LICENSE_PIN -> buildAdminLicensePinPane()
            DeptHomeRouter.MOD_HR_DEVICES -> buildHrAndTrustedDevicesAdminPane()
            DeptHomeRouter.MOD_MY_SECURITY -> buildMyPersonalSecurityPane()
            else -> buildQrApproverPane()
        }
    }

    /* ==================== 2. CAC PHAN KHU NGHIEP VU THEO PHONG BAN ==================== */

    /** 2.1. Mo khoa QR 1 cham & Nhap Ma May Tinh cho Web Admin Portal / WinApp */
    private fun buildQrApproverPane() {
        val card = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_NAVY)
        card.addView(UiKitMobileV88.makeSectionTitle(this, "📱 Mở Khóa Cổng Web & WinApp PC 1 Chạm"))
        card.addView(
            UiKitMobileV88.makeBodyText(
                this,
                "Dùng điện thoại đã đăng nhập của bạn để quét mã QR hoặc nhập Mã máy tính (PC-XXXXXX / WB-XXXXXX) mở phiên làm việc 60 phút mà không cần gõ mật khẩu trên máy tính."
            )
        )
        card.addView(
            UiKitMobileV88.makeButton(
                this,
                "📷 Mở Camera Quét Mã QR Đăng Nhập",
                UiKitMobileV88.COLOR_NAVY,
                Color.WHITE,
                12
            ) {
                startActivity(Intent(this, QrApproveAuthActivity::class.java))
            }
        )

        card.addView(UiKitMobileV88.makeLabel(this, "Hoặc nhập nhanh Mã máy tính (PC- / WB-) / Mã ghép 6 ký tự:", 14))
        val edtQuickPair = UiKitMobileV88.makeInput(this, "VD: PC-X8K4M2 hoặc WB-A9P3Q7...", mono = true)
        card.addView(edtQuickPair)

        val tvResult = UiKitMobileV88.makeBodyText(this, "", UiKitMobileV88.COLOR_TEAL, 12.6f).apply {
            setPadding(0, UiKitMobileV88.dp(context, 8), 0, 0)
        }
        card.addView(
            UiKitMobileV88.makeButton(
                this,
                "✅ Kiểm Tra & Mở Khóa Máy Tính Ngay",
                UiKitMobileV88.COLOR_TEAL,
                Color.WHITE,
                8
            ) {
                val code = edtQuickPair.text.toString().trim()
                if (code.isEmpty()) {
                    Toast.makeText(this, "Vui lòng nhập Mã máy tính hoặc Mã ghép.", Toast.LENGTH_SHORT).show()
                    return@makeButton
                }
                tvResult.text = "⏳ Đang kiểm tra máy tính [$code]..."
                bgPool.execute {
                    try {
                        val info = StaffRpcClientV88.postMobileAction(
                            this,
                            "staff_mobile_qr_inspect",
                            JSONObject().put("sessionToken", session.sessionToken).put("code", code)
                        )
                        runOnUiThread {
                            val mach = info.optString("machineCode", code)
                            val plat = info.optString("targetPlatformLabelVn", "")
                            val needOtp = info.optBoolean("willRequireFirstTimeEmailOtp", false)
                            AlertDialog.Builder(this)
                                .setTitle("Xác nhận mở khóa $mach?")
                                .setMessage(
                                    "Nền tảng: $plat\nThiết bị: ${info.optString("targetClientLabel")}\n\n" +
                                        if (needOtp) "🟡 Máy mới lần đầu: Sau khi duyệt sẽ gửi thêm OTP 6 số về Email ${session.userEmail}."
                                        else "🟢 Máy đã tin cậy: Mở khóa tức thì!"
                                )
                                .setPositiveButton("✅ Mở khóa") { _, _ ->
                                    bgPool.execute {
                                        try {
                                            val okRes = StaffRpcClientV88.postMobileAction(
                                                this,
                                                "staff_mobile_qr_approve",
                                                JSONObject().put("sessionToken", session.sessionToken).put("code", code)
                                            )
                                            runOnUiThread {
                                                edtQuickPair.setText("")
                                                tvResult.text = okRes.optString("message", "🟢 Đã mở khóa thành công!")
                                            }
                                        } catch (e2: Exception) {
                                            runOnUiThread { tvResult.text = "❌ ${e2.message}" }
                                        }
                                    }
                                }
                                .setNegativeButton("Hủy", null)
                                .show()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread { tvResult.text = "❌ ${ex.message}" }
                    }
                }
            }
        )
        card.addView(tvResult)
        contentContainer.addView(card)
    }

    /** 2.2. Tong quan Dieu hanh 2 Phap nhan & Hop viec Hom nay + Gui To trinh */
    private fun buildExecOverviewPane() {
        val card = UiKitMobileV88.makeCard(this, 12, profile.accentColor())
        card.addView(UiKitMobileV88.makeSectionTitle(this, "📊 Hộp Việc Hôm Nay & Tổng Quan ($activeCompanyId)"))
        val tvSnap = UiKitMobileV88.makeBodyText(this, "⏳ Đang đồng bộ dữ liệu điều hành...", UiKitMobileV88.COLOR_TEXT)
        card.addView(tvSnap)
        card.addView(UiKitMobileV88.makeButton(this, "🔄 Làm mới dữ liệu", Color.WHITE, UiKitMobileV88.COLOR_NAVY, 8) {
            renderActiveModulePane()
        })
        contentContainer.addView(card)

        if (!profile.isReadOnlyMode) {
            val escCard = UiKitMobileV88.makeCard(this, 12)
            escCard.addView(UiKitMobileV88.makeSectionTitle(this, "📨 Gửi Tờ Trình Nội Bộ / Báo Cáo Nhanh"))
            escCard.addView(UiKitMobileV88.makeLabel(this, "Tiêu đề tờ trình / Vấn đề cần duyệt (*)"))
            val edtTitle = UiKitMobileV88.makeInput(this, "Nhập tiêu đề ngắn gọn...")
            escCard.addView(edtTitle)
            escCard.addView(UiKitMobileV88.makeLabel(this, "Nội dung chi tiết / Đề xuất"))
            val edtNote = UiKitMobileV88.makeInput(this, "Nhập nội dung...")
            escCard.addView(edtNote)
            escCard.addView(
                UiKitMobileV88.makeButton(this, "📨 Gửi Tờ Trình ($activeCompanyId)", UiKitMobileV88.COLOR_TEAL, Color.WHITE, 10) {
                    val t = edtTitle.text.toString().trim()
                    if (t.isEmpty()) {
                        Toast.makeText(this, "Vui lòng nhập tiêu đề tờ trình.", Toast.LENGTH_SHORT).show()
                        return@makeButton
                    }
                    bgPool.execute {
                        try {
                            val pl = JSONObject().apply {
                                put("sessionToken", session.sessionToken)
                                put("companyId", activeCompanyId)
                                put("payload", JSONObject().put("title", t).put("detail", edtNote.text.toString().trim()).put("priority", "HIGH"))
                            }
                            StaffRpcClientV88.postMobileAction(this, "staff_mobile_escalate", pl)
                            runOnUiThread {
                                edtTitle.setText("")
                                edtNote.setText("")
                                Toast.makeText(this, "🟢 Đã gửi tờ trình lên Ban Giám đốc!", Toast.LENGTH_SHORT).show()
                            }
                        } catch (ex: Exception) {
                            runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                        }
                    }
                }
            )
            contentContainer.addView(escCard)
        }

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.postMobileAction(
                    this,
                    "staff_mobile_overview",
                    JSONObject().put("sessionToken", session.sessionToken).put("companyId", activeCompanyId)
                )
                val todos = res.optJSONArray("todos") ?: JSONArray()
                val sb = StringBuilder()
                val exec = res.optJSONObject("executiveSnapshot")
                if (exec != null) {
                    sb.append("🏢 ĐIỀU HÀNH SONG SONG 2 PHÁP NHÂN:\n")
                    sb.append("• Tóm tắt máy chủ: ").append(exec.optString("generatedAt", "Live")).append("\n\n")
                }
                sb.append("📋 HỘP VIỆC CẦN XỬ LÝ (${todos.length()} mục):\n")
                if (todos.length() == 0) {
                    sb.append("• Không có đầu việc tồn đọng quá hạn.")
                } else {
                    for (i in 0 until minOf(todos.length(), 15)) {
                        val item = todos.optJSONObject(i) ?: continue
                        sb.append("${i + 1}. [${item.optString("severity", "INFO")}] ")
                            .append(item.optString("title", item.optString("summary", "Công việc")))
                            .append("\n")
                    }
                }
                runOnUiThread { tvSnap.text = sb.toString() }
            } catch (ex: Exception) {
                runOnUiThread { tvSnap.text = "❌ ${ex.message}" }
            }
        }
    }

    /** 2.3. Ky su Hien truong: Chup BBNT / Tem Serial len Drive & Tra cuu Bao hanh */
    private fun buildFieldBbntAndSerialPane() {
        capturedPhotoBase64 = ""
        val upCard = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_AMBER)
        upCard.addView(UiKitMobileV88.makeSectionTitle(this, "🔧 Chụp Biên Bản BBNT / Tem Serial Thiết Bị ($activeCompanyId)"))

        upCard.addView(UiKitMobileV88.makeLabel(this, "Bệnh viện / Phòng khám / Mã Hợp đồng (*)"))
        val edtCust = UiKitMobileV88.makeInput(this, "VD: BV Chợ Rẫy / HĐ-2026-015...")
        upCard.addView(edtCust)

        upCard.addView(UiKitMobileV88.makeLabel(this, "Số Serial Thiết bị Y tế (Có thể bấm Quét mã vạch)"))
        val edtSerial = UiKitMobileV88.makeInput(this, "Nhập hoặc quét số Serial...", mono = true)
        upCard.addView(edtSerial)

        upCard.addView(UiKitMobileV88.makeButton(this, "📷 Quét Mã Vạch / QR Serial", Color.WHITE, UiKitMobileV88.COLOR_NAVY, 6) {
            pendingBarcodeTargetInput = edtSerial
            val it = Intent(this, QrApproveAuthActivity::class.java).putExtra(QrApproveAuthActivity.EXTRA_RETURN_BARCODE_ONLY, true)
            @Suppress("DEPRECATION")
            startActivityForResult(it, REQ_SCAN_WMS_BARCODE)
        })

        val tvPhotoSt = UiKitMobileV88.makeBodyText(this, "Chưa đính kèm ảnh chụp chứng từ.", UiKitMobileV88.COLOR_MUTED)
        tvPhotoStatusRef = tvPhotoSt

        if (!profile.isReadOnlyMode) {
            upCard.addView(UiKitMobileV88.makeButton(this, "📸 Mở Camera Chụp Ảnh BBNT / Tem Máy", UiKitMobileV88.COLOR_AMBER, Color.WHITE, 10) {
                val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                @Suppress("DEPRECATION")
                startActivityForResult(camIntent, REQ_CAPTURE_BBNT_PHOTO)
            })
            upCard.addView(tvPhotoSt)

            upCard.addView(UiKitMobileV88.makeButton(this, "☁ Tải Chứng Từ Hiện Trường Lên Kho Drive", UiKitMobileV88.COLOR_GREEN, Color.WHITE, 10) {
                val cust = edtCust.text.toString().trim()
                if (cust.isEmpty() || capturedPhotoBase64.isEmpty()) {
                    Toast.makeText(this, "Vui lòng nhập Tên đơn vị và Chụp ảnh chứng từ trước khi tải lên.", Toast.LENGTH_LONG).show()
                    return@makeButton
                }
                bgPool.execute {
                    try {
                        val payload = JSONObject().apply {
                            put("companyId", activeCompanyId)
                            put("customerName", cust)
                            put("serialNumber", edtSerial.text.toString().trim())
                            put("voucherType", "BBNT_SERIAL_PHOTO")
                            put("fileName", "BBNT_${System.currentTimeMillis()}.jpg")
                            put("mimeType", "image/jpeg")
                            put("fileBase64", capturedPhotoBase64)
                        }
                        StaffRpcClientV88.postMobileAction(
                            this,
                            "staff_mobile_upload_voucher",
                            JSONObject().put("sessionToken", session.sessionToken).put("payload", payload)
                        )
                        runOnUiThread {
                            capturedPhotoBase64 = ""
                            edtSerial.setText("")
                            tvPhotoSt.text = "🟢 Đã lưu ảnh BBNT / Serial lên Kho Drive thành công!"
                            Toast.makeText(this, "🟢 Đã tải chứng từ lên máy chủ!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            })
        }
        contentContainer.addView(upCard)

        // The Tra cuu So Bao hanh & Lo Hop dong
        val lkCard = UiKitMobileV88.makeCard(this, 12)
        lkCard.addView(UiKitMobileV88.makeSectionTitle(this, "🔍 Sổ Thiết Bị Bảo Hành & Lô Lắp Đặt"))
        val tvLookup = UiKitMobileV88.makeBodyText(this, "⏳ Đang tải danh mục hiện trường...", UiKitMobileV88.COLOR_TEXT)
        lkCard.addView(tvLookup)
        contentContainer.addView(lkCard)

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.postMobileAction(
                    this,
                    "staff_mobile_lookup",
                    JSONObject().put("sessionToken", session.sessionToken).put("companyId", activeCompanyId)
                )
                val warranties = res.optJSONArray("warranties") ?: res.optJSONArray("items") ?: JSONArray()
                val sb = StringBuilder("Tổng số bản ghi hiện trường: ${warranties.length()}\n")
                for (i in 0 until minOf(warranties.length(), 20)) {
                    val w = warranties.optJSONObject(i) ?: continue
                    sb.append("• ").append(w.optString("serialNumber", w.optString("deviceCode", "TB")))
                        .append(" — ").append(w.optString("equipmentName", w.optString("customerName", "")))
                        .append(" [").append(w.optString("warrantyStatus", w.optString("status", "ACTIVE"))).append("]\n")
                }
                runOnUiThread { tvLookup.text = sb.toString() }
            } catch (ex: Exception) {
                runOnUiThread { tvLookup.text = "Thông báo tra cứu: ${ex.message}" }
            }
        }
    }

    /** 2.4. Quan ly Kho WMS (6 Kho): Tra cuu Ton kho + Quet Barcode Lap phieu Nhap/Xuat */
    private fun buildWmsStockAndScanPane() {
        if (profile.canPostWmsInOut) {
            val txCard = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_TEAL)
            txCard.addView(UiKitMobileV88.makeSectionTitle(this, "📦 Lập Nhanh Phiếu Nhập / Xuất Kho WMS ($activeCompanyId)"))

            val spType = Spinner(this).apply {
                adapter = ArrayAdapter(
                    context,
                    android.R.layout.simple_spinner_dropdown_item,
                    listOf("IN — Nhập kho", "OUT — Xuất kho giao/lắp đặt", "TRANSFER — Chuyển kho nội bộ")
                )
            }
            txCard.addView(spType)

            txCard.addView(UiKitMobileV88.makeLabel(this, "Mã Kho (VD: KHO_CHINH_HCM, KHO_BAO_HANH, KHO_DEMO...)"))
            val edtWh = UiKitMobileV88.makeInput(this, "KHO_CHINH_HCM", mono = true).apply { setText("KHO_CHINH_HCM") }
            txCard.addView(edtWh)

            txCard.addView(UiKitMobileV88.makeLabel(this, "Mã Hàng SKU / Số Serial (*)"))
            val edtSku = UiKitMobileV88.makeInput(this, "Quét hoặc nhập SKU...", mono = true)
            txCard.addView(edtSku)
            txCard.addView(UiKitMobileV88.makeButton(this, "📷 Quét Barcode / QR Hàng Hóa", Color.WHITE, UiKitMobileV88.COLOR_NAVY, 6) {
                pendingBarcodeTargetInput = edtSku
                val it = Intent(this, QrApproveAuthActivity::class.java).putExtra(QrApproveAuthActivity.EXTRA_RETURN_BARCODE_ONLY, true)
                @Suppress("DEPRECATION")
                startActivityForResult(it, REQ_SCAN_WMS_BARCODE)
            })

            txCard.addView(UiKitMobileV88.makeLabel(this, "Số lượng (*)"))
            val edtQty = UiKitMobileV88.makeInput(this, "1", isNumeric = true).apply { setText("1") }
            txCard.addView(edtQty)

            txCard.addView(UiKitMobileV88.makeLabel(this, "Ghi chú / Khách hàng / Số chứng từ"))
            val edtNote = UiKitMobileV88.makeInput(this, "Ghi chú phiếu kho...")
            txCard.addView(edtNote)

            txCard.addView(UiKitMobileV88.makeButton(this, "💾 Ghi Sổ Thẻ Kho WMS", UiKitMobileV88.COLOR_TEAL, Color.WHITE, 10) {
                val sku = edtSku.text.toString().trim()
                val qty = edtQty.text.toString().trim().toIntOrNull() ?: 0
                if (sku.isEmpty() || qty <= 0) {
                    Toast.makeText(this, "Vui lòng nhập Mã SKU và Số lượng > 0.", Toast.LENGTH_SHORT).show()
                    return@makeButton
                }
                val txMode = spType.selectedItem.toString().substringBefore(" —").trim()
                bgPool.execute {
                    try {
                        val txPayload = JSONObject().apply {
                            put("companyId", activeCompanyId)
                            put("txType", txMode)
                            put("warehouseCode", edtWh.text.toString().trim().ifEmpty { "KHO_CHINH_HCM" })
                            put("sku", sku)
                            put("quantity", qty)
                            put("note", edtNote.text.toString().trim())
                        }
                        StaffRpcClientV88.invokeRpcObject(this, "adminWms87PostTransaction", session.sessionToken, txPayload)
                        runOnUiThread {
                            edtSku.setText("")
                            edtNote.setText("")
                            Toast.makeText(this, "🟢 Đã ghi sổ phiếu kho WMS ($txMode)!", Toast.LENGTH_SHORT).show()
                            renderActiveModulePane()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            })
            contentContainer.addView(txCard)
        }

        // Danh sach Ton kho WMS
        val listCard = UiKitMobileV88.makeCard(this, 12)
        listCard.addView(
            UiKitMobileV88.makeSectionTitle(
                this,
                "📋 Tồn Kho Hàng Hóa & Thiết Bị ($activeCompanyId)" + if (!profile.canPostWmsInOut) " [Chế độ Tra cứu]" else ""
            )
        )
        val tvStock = UiKitMobileV88.makeBodyText(this, "⏳ Đang đồng bộ tồn kho 6 Kho WMS...", UiKitMobileV88.COLOR_TEXT)
        listCard.addView(tvStock)
        contentContainer.addView(listCard)

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.invokeRpcObject(
                    this,
                    "adminZ872FetchSingleDataset",
                    session.sessionToken,
                    "INVENTORY_WMS_ALL",
                    activeCompanyId
                )
                val data = res.optJSONObject("data") ?: res
                val items = data.optJSONArray("stockBalances")
                    ?: data.optJSONArray("items")
                    ?: data.optJSONArray("products")
                    ?: JSONArray()
                val sb = StringBuilder("Tổng mã hàng theo dõi: ${items.length()}\n")
                for (i in 0 until minOf(items.length(), 30)) {
                    val it = items.optJSONObject(i) ?: continue
                    val sku = it.optString("sku", it.optString("itemCode", "SKU"))
                    val name = it.optString("itemName", it.optString("productName", ""))
                    val qty = it.optDouble("onHandQty", it.optDouble("qty", 0.0))
                    val wh = it.optString("warehouseCode", "")
                    sb.append("• [$sku] $name — Tồn: $qty ${it.optString("unit", "")} ($wh)\n")
                }
                runOnUiThread { tvStock.text = sb.toString() }
            } catch (ex: Exception) {
                runOnUiThread { tvStock.text = "Chưa tải được dữ liệu WMS: ${ex.message}" }
            }
        }
    }

    /** 2.5. Kinh doanh & CSKH: Tra cuu MST Benh vien/Khach hang + Lap De nghi Chi */
    private fun buildSalesCrmAndPayReqPane() {
        val taxCard = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_TEAL)
        taxCard.addView(UiKitMobileV88.makeSectionTitle(this, "🏥 Tra Cứu Nhanh Mã Số Thuế Đơn Vị / Bệnh Viện"))
        val edtTax = UiKitMobileV88.makeInput(this, "Nhập Mã số thuế (VD: 0317818605)...", mono = true)
        taxCard.addView(edtTax)
        val tvTaxOut = UiKitMobileV88.makeBodyText(this, "", UiKitMobileV88.COLOR_TEXT).apply {
            setPadding(0, UiKitMobileV88.dp(context, 8), 0, 0)
        }
        taxCard.addView(UiKitMobileV88.makeButton(this, "🔍 Tra Cứu Thông Tin Pháp Nhân", UiKitMobileV88.COLOR_NAVY, Color.WHITE, 8) {
            val mst = edtTax.text.toString().trim()
            if (mst.length < 10) {
                Toast.makeText(this, "Vui lòng nhập Mã số thuế hợp lệ (>= 10 số).", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            tvTaxOut.text = "⏳ Đang tra cứu MST $mst..."
            bgPool.execute {
                try {
                    val res = StaffRpcClientV88.postMobileAction(
                        this,
                        "staff_mobile_tax_lookup",
                        JSONObject().put("sessionToken", session.sessionToken).put("taxCode", mst)
                    )
                    runOnUiThread {
                        tvTaxOut.text = "🏢 Tên ĐV: ${res.optString("companyName", res.optString("name", "—"))}\n" +
                            "📍 Địa chỉ: ${res.optString("address", "—")}\n" +
                            "📌 Trạng thái: ${res.optString("status", "Đang hoạt động")}"
                    }
                } catch (ex: Exception) {
                    runOnUiThread { tvTaxOut.text = "❌ ${ex.message}" }
                }
            }
        })
        taxCard.addView(tvTaxOut)
        contentContainer.addView(taxCard)

        if (profile.canCreatePayReq && !profile.isReadOnlyMode) {
            val payCard = UiKitMobileV88.makeCard(this, 12)
            payCard.addView(UiKitMobileV88.makeSectionTitle(this, "💳 Lập Đề Nghị Chi Công Tác / Dự Án ($activeCompanyId)"))
            payCard.addView(UiKitMobileV88.makeLabel(this, "Nội dung đề nghị chi (*)"))
            val edtTitle = UiKitMobileV88.makeInput(this, "VD: Tạm ứng công tác phí lắp đặt BV...")
            payCard.addView(edtTitle)
            payCard.addView(UiKitMobileV88.makeLabel(this, "Người thụ hưởng / Nhà cung cấp (*)"))
            val edtBen = UiKitMobileV88.makeInput(this, session.displayName).apply { setText(session.displayName) }
            payCard.addView(edtBen)
            payCard.addView(UiKitMobileV88.makeLabel(this, "Số tiền đề nghị (VNĐ) (*)"))
            val edtAmt = UiKitMobileV88.makeInput(this, "VD: 2500000", isNumeric = true)
            payCard.addView(edtAmt)

            payCard.addView(UiKitMobileV88.makeButton(this, "➕ Gửi Đề Nghị Thanh Toán Sang Kế Toán", UiKitMobileV88.COLOR_TEAL, Color.WHITE, 10) {
                val title = edtTitle.text.toString().trim()
                val amt = edtAmt.text.toString().trim().toLongOrNull() ?: 0L
                if (title.isEmpty() || amt <= 0L) {
                    Toast.makeText(this, "Vui lòng nhập Nội dung và Số tiền > 0.", Toast.LENGTH_SHORT).show()
                    return@makeButton
                }
                bgPool.execute {
                    try {
                        val p = JSONObject().apply {
                            put("companyId", activeCompanyId)
                            put("title", title)
                            put("beneficiary", edtBen.text.toString().trim())
                            put("amountVnd", amt)
                        }
                        StaffRpcClientV88.invokeRpcObject(this, "adminAmis87CreatePaymentRequest", session.sessionToken, p)
                        runOnUiThread {
                            edtTitle.setText("")
                            edtAmt.setText("")
                            Toast.makeText(this, "🟢 Đã gửi Đề nghị chi sang Phòng Kế toán!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            })
            contentContainer.addView(payCard)
        }
    }

    /** 2.6. Phong Ke toan & Ban Giam doc: Duyet De nghi Chi MISA AMIS */
    private fun buildAccountantPayApprovalPane() {
        val card = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_PURPLE)
        card.addView(UiKitMobileV88.makeSectionTitle(this, "🧾 Phê Duyệt Đề Nghị Chi MISA AMIS ($activeCompanyId)", UiKitMobileV88.COLOR_PURPLE))
        val listWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tvLoading = UiKitMobileV88.makeBodyText(this, "⏳ Đang tải danh sách đề nghị thanh toán...")
        listWrap.addView(tvLoading)
        card.addView(listWrap)
        contentContainer.addView(card)

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.invokeRpcObject(
                    this,
                    "adminZ872FetchSingleDataset",
                    session.sessionToken,
                    "AMIS_WORKFLOW_CHAT_ALL",
                    activeCompanyId
                )
                val data = res.optJSONObject("data") ?: res
                val payObj = data.optJSONObject("paymentRequests") ?: data
                val reqs = payObj.optJSONArray("requests") ?: payObj.optJSONArray("items") ?: JSONArray()

                runOnUiThread {
                    listWrap.removeAllViews()
                    if (reqs.length() == 0) {
                        listWrap.addView(UiKitMobileV88.makeBodyText(this, "Không có đề nghị chi nào trong kỳ."))
                        return@runOnUiThread
                    }
                    for (i in 0 until minOf(reqs.length(), 25)) {
                        val r = reqs.optJSONObject(i) ?: continue
                        val reqId = r.optString("requestId", r.optString("id", ""))
                        val st = r.optString("status", "PENDING").uppercase()
                        val title = r.optString("title", r.optString("description", ""))
                        val ben = r.optString("beneficiary", "")
                        val amt = r.optLong("amountVnd", 0L)

                        val itemBox = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            val p = UiKitMobileV88.dp(context, 10)
                            setPadding(p, p, p, p)
                            val bg = if (st.contains("PENDING")) UiKitMobileV88.COLOR_AMBER_SOFT else Color.parseColor("#F8FAFC")
                            background = UiKitMobileV88.roundedBg(bg, UiKitMobileV88.COLOR_BORDER, 10, 1)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = UiKitMobileV88.dp(context, 8) }
                        }
                        itemBox.addView(
                            UiKitMobileV88.makeBodyText(
                                this,
                                "[$reqId · $st] ${UiKitMobileV88.formatVnd(amt)}\n$title — Thụ hưởng: $ben",
                                UiKitMobileV88.COLOR_TEXT
                            )
                        )
                        if (profile.canApprovePayReq && st.contains("PENDING") && reqId.isNotEmpty()) {
                            itemBox.addView(
                                UiKitMobileV88.makeButton(this, "✅ Duyệt Đã Chi & Ghi Sổ ($reqId)", UiKitMobileV88.COLOR_GREEN, Color.WHITE, 6) {
                                    bgPool.execute {
                                        try {
                                            StaffRpcClientV88.invokeRpcObject(
                                                this,
                                                "adminAmis87MarkPaymentRequestCompleted",
                                                session.sessionToken,
                                                reqId,
                                                "Duyệt từ App Android v8.8.0"
                                            )
                                            runOnUiThread {
                                                Toast.makeText(this, "🟢 Đã duyệt & ghi sổ $reqId!", Toast.LENGTH_SHORT).show()
                                                renderActiveModulePane()
                                            }
                                        } catch (e2: Exception) {
                                            runOnUiThread { Toast.makeText(this, "❌ ${e2.message}", Toast.LENGTH_LONG).show() }
                                        }
                                    }
                                }
                            )
                        }
                        listWrap.addView(itemBox)
                    }
                }
            } catch (ex: Exception) {
                runOnUiThread { tvLoading.text = "❌ ${ex.message}" }
            }
        }
    }

    /** 2.7. Ban Giam doc: Cap Ban quyen Bang Thi Luc So ANM4 tu xa bang Ma PIN Ky so */
    private fun buildAdminLicensePinPane() {
        val card = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_GREEN)
        card.addView(UiKitMobileV88.makeSectionTitle(this, "🔑 Phê Duyệt Bản Quyền ANM4 Bằng Mã PIN", UiKitMobileV88.COLOR_GREEN))
        card.addView(UiKitMobileV88.makeLabel(this, "Mã Yêu cầu (ReqID trên Requests_Queue) (*)"))
        val edtReqId = UiKitMobileV88.makeInput(this, "VD: REQ-20261225-001...", mono = true)
        card.addView(edtReqId)

        card.addView(UiKitMobileV88.makeLabel(this, "Gói Bản quyền cấp"))
        val spTier = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("PRO1", "PRO2", "BASIC"))
        }
        card.addView(spTier)

        card.addView(UiKitMobileV88.makeLabel(this, "🔐 Mã PIN Ký số RSA-2048 (*)"))
        val edtPin = UiKitMobileV88.makeInput(this, "Nhập Mã PIN Ký số ANM4...", isPassword = true)
        card.addView(edtPin)

        card.addView(UiKitMobileV88.makeButton(this, "🔐 Ký Số & Cấp Bản Quyền Ngay", UiKitMobileV88.COLOR_NAVY, Color.WHITE, 12) {
            val reqId = edtReqId.text.toString().trim()
            val pin = edtPin.text.toString().trim()
            if (reqId.isEmpty() || pin.length < 4) {
                Toast.makeText(this, "Vui lòng nhập Mã Yêu cầu và Mã PIN hợp lệ.", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            edtPin.setText("")
            bgPool.execute {
                try {
                    val form = JSONObject().put("reqId", reqId).put("tier", spTier.selectedItem.toString()).put("expiryMode", "PERPETUAL")
                    StaffRpcClientV88.postMobileAction(
                        this,
                        "staff_mobile_approve_pin",
                        JSONObject().put("sessionToken", session.sessionToken).put("signingPin", pin).put("formObj", form)
                    )
                    runOnUiThread {
                        edtReqId.setText("")
                        Toast.makeText(this, "🟢 Đã ký & cấp bản quyền cho $reqId thành công!", Toast.LENGTH_LONG).show()
                    }
                } catch (ex: Exception) {
                    runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                }
            }
        })
        contentContainer.addView(card)
    }

    /** 2.8. Admin & HR_ADMIN: Phan quyen 8 Phong ban & Khoa/Mo/Buoc OTP lai Thiet bi Tin cay */
    private fun buildHrAndTrustedDevicesAdminPane() {
        val assignCard = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_NAVY)
        assignCard.addView(UiKitMobileV88.makeSectionTitle(this, "🏢 Bổ Nhiệm / Đổi Phòng Ban Nhân Sự (Đồng bộ Web · WinApp · APK)"))
        assignCard.addView(UiKitMobileV88.makeLabel(this, "Email nhân sự cần phân quyền (*)"))
        val edtTargetEmail = UiKitMobileV88.makeInput(this, "Nhập Email nhân viên...", mono = true)
        assignCard.addView(edtTargetEmail)

        assignCard.addView(UiKitMobileV88.makeLabel(this, "Chọn Phòng ban chuẩn v8.8.0 (*)"))
        val roleItems = listOf(
            "ACCOUNTANT — Phòng Kế toán & Thuế",
            "SALES — Kinh doanh & Đấu thầu e-GP",
            "ENGINEER — Kỹ sư & Bảo hành TBYT",
            "WAREHOUSE — Kho vận WMS (6 Kho)",
            "HR_ADMIN — Hành chính — Nhân sự",
            "CSKH — Chăm sóc Khách hàng",
            "VIEWER — Kiểm soát (Chỉ xem)",
            "ADMIN — Ban Giám đốc / Quản trị"
        )
        val spDept = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, roleItems)
        }
        assignCard.addView(spDept)

        assignCard.addView(UiKitMobileV88.makeButton(this, "💾 Lưu Phân Quyền Phòng Ban", UiKitMobileV88.COLOR_TEAL, Color.WHITE, 10) {
            val em = edtTargetEmail.text.toString().trim()
            if (!em.contains("@")) {
                Toast.makeText(this, "Vui lòng nhập Email nhân sự hợp lệ.", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            val roleCode = spDept.selectedItem.toString().substringBefore(" —").trim()
            bgPool.execute {
                try {
                    val res = StaffRpcClientV88.invokeRpcObject(
                        this,
                        "adminRbac88AssignUserDepartment",
                        session.sessionToken,
                        JSONObject().put("email", em).put("deptRoleV88", roleCode)
                    )
                    runOnUiThread {
                        Toast.makeText(this, res.optString("message", "✓ Đã cập nhật phòng ban!"), Toast.LENGTH_LONG).show()
                    }
                } catch (ex: Exception) {
                    runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                }
            }
        })
        contentContainer.addView(assignCard)

        // Danh sach Thiet bi Tin cay toan Cong ty
        val devCard = UiKitMobileV88.makeCard(this, 12)
        devCard.addView(UiKitMobileV88.makeSectionTitle(this, "🛡 Sổ Thiết Bị Tin Cậy Toàn Công Ty (WB-* · PC-* · MB-*)"))
        val devListWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tvLoading = UiKitMobileV88.makeBodyText(this, "⏳ Đang tải danh sách thiết bị...")
        devListWrap.addView(tvLoading)
        devCard.addView(devListWrap)
        contentContainer.addView(devCard)

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.invokeRpcObject(this, "adminAuth88ListTrustedDevices", session.sessionToken, "")
                val devs = res.optJSONArray("devices") ?: JSONArray()
                runOnUiThread {
                    devListWrap.removeAllViews()
                    devListWrap.addView(
                        UiKitMobileV88.makeBodyText(
                            this,
                            "Tổng: ${res.optInt("totalCount", devs.length())} thiết bị · Tin cậy: ${res.optInt("trustedCount", 0)} · Đã khóa: ${res.optInt("revokedCount", 0)}",
                            UiKitMobileV88.COLOR_NAVY
                        )
                    )
                    for (i in 0 until minOf(devs.length(), 30)) {
                        val d = devs.optJSONObject(i) ?: continue
                        val recId = d.optString("deviceRecordId", "")
                        val mach = d.optString("machineCode", "")
                        val st = d.optString("trustStatus", "TRUSTED").uppercase()
                        val em = d.optString("userEmail", "")
                        val dept = d.optString("deptRoleV88", "")

                        val rowBox = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            val p = UiKitMobileV88.dp(context, 10)
                            setPadding(p, p, p, p)
                            background = UiKitMobileV88.roundedBg(
                                if (st == "TRUSTED") Color.parseColor("#F8FAFC") else UiKitMobileV88.COLOR_RED_SOFT,
                                UiKitMobileV88.COLOR_BORDER, 10, 1
                            )
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = UiKitMobileV88.dp(context, 8) }
                        }
                        rowBox.addView(
                            UiKitMobileV88.makeBodyText(
                                this,
                                "[$mach · $st] $em ($dept)\n${d.optString("platformLabelVn")} — ${d.optString("deviceLabel")}",
                                UiKitMobileV88.COLOR_TEXT
                            )
                        )
                        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                        val nextToggle = if (st == "TRUSTED") "REVOKED" else "TRUSTED"
                        val toggleLabel = if (st == "TRUSTED") "🔒 Khóa máy" else "🔓 Mở lại"
                        actRow.addView(UiKitMobileV88.makeButton(
                            this,
                            toggleLabel,
                            if (st == "TRUSTED") UiKitMobileV88.COLOR_RED_SOFT else UiKitMobileV88.COLOR_GREEN,
                            if (st == "TRUSTED") UiKitMobileV88.COLOR_RED else Color.WHITE,
                            6
                        ) {
                            changeRemoteDeviceTrust(recId, nextToggle)
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                rightMargin = UiKitMobileV88.dp(context, 5)
                                topMargin = UiKitMobileV88.dp(context, 6)
                            }
                        })
                        actRow.addView(UiKitMobileV88.makeButton(
                            this,
                            "📩 Buộc OTP lại",
                            Color.WHITE,
                            UiKitMobileV88.COLOR_NAVY,
                            6
                        ) {
                            changeRemoteDeviceTrust(recId, "RESET_REOTP")
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                leftMargin = UiKitMobileV88.dp(context, 5)
                                topMargin = UiKitMobileV88.dp(context, 6)
                            }
                        })
                        rowBox.addView(actRow)
                        devListWrap.addView(rowBox)
                    }
                }
            } catch (ex: Exception) {
                runOnUiThread { tvLoading.text = "❌ ${ex.message}" }
            }
        }
    }

    private fun changeRemoteDeviceTrust(deviceRecordId: String, nextAction: String) {
        bgPool.execute {
            try {
                val res = StaffRpcClientV88.invokeRpcObject(
                    this,
                    "adminAuth88SetTrustedDeviceStatus",
                    session.sessionToken,
                    deviceRecordId,
                    nextAction,
                    "Điều khiển từ App Android v8.8.0"
                )
                runOnUiThread {
                    Toast.makeText(this, res.optString("message", "✓ Đã cập nhật thiết bị!"), Toast.LENGTH_SHORT).show()
                    renderActiveModulePane()
                }
            } catch (ex: Exception) {
                runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    /** 2.9. Bao mat Ca nhan: Doi Ma dang nhap nhanh & Xem Thiet bi Tin cay cua toi */
    private fun buildMyPersonalSecurityPane() {
        val qcCard = UiKitMobileV88.makeCard(this, 12, UiKitMobileV88.COLOR_TEAL)
        qcCard.addView(UiKitMobileV88.makeSectionTitle(this, "⚡ Đặt / Đổi Mã Đăng Nhập Nhanh Cho Điện Thoại Này (${session.machineCode})"))
        qcCard.addView(
            UiKitMobileV88.makeBodyText(
                this,
                "Mã đăng nhập nhanh (4–12 ký tự) gắn riêng với phần cứng chiếc điện thoại này để bạn mở khóa nhanh ở những lần đăng nhập tiếp theo mà không cần nhập mật khẩu dài hay OTP."
            )
        )
        val edtNewQc = UiKitMobileV88.makeInput(this, "Nhập Mã đăng nhập nhanh mới (4–12 số/ký tự)...", isPassword = true)
        qcCard.addView(edtNewQc)
        qcCard.addView(UiKitMobileV88.makeButton(this, "💾 Lưu Mã Nhanh Điện Thoại Này", UiKitMobileV88.COLOR_TEAL, Color.WHITE, 10) {
            val code = edtNewQc.text.toString().trim()
            if (code.length < 4 || code.length > 12) {
                Toast.makeText(this, "Mã đăng nhập nhanh phải từ 4 đến 12 ký tự.", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            bgPool.execute {
                try {
                    val res = StaffRpcClientV88.postMobileAction(
                        this,
                        "staff_mobile_set_quick_code_v88",
                        JSONObject().put("sessionToken", session.sessionToken).put("quickCode", code)
                    )
                    runOnUiThread {
                        edtNewQc.setText("")
                        Toast.makeText(this, res.optString("message", "✓ Đã cập nhật Mã đăng nhập nhanh!"), Toast.LENGTH_LONG).show()
                        renderActiveModulePane()
                    }
                } catch (ex: Exception) {
                    runOnUiThread { Toast.makeText(this, "❌ ${ex.message}", Toast.LENGTH_LONG).show() }
                }
            }
        })
        contentContainer.addView(qcCard)

        val myDevCard = UiKitMobileV88.makeCard(this, 12)
        myDevCard.addView(UiKitMobileV88.makeSectionTitle(this, "💻 Danh Sách Thiết Bị Đã Xác Thực OTP Của Tôi"))
        val tvMyDevs = UiKitMobileV88.makeBodyText(this, "⏳ Đang tải danh sách thiết bị cá nhân...")
        myDevCard.addView(tvMyDevs)
        myDevCard.addView(UiKitMobileV88.makeButton(this, "🚀 Kiểm tra Bản Cập nhật App Android (OTA)", Color.WHITE, UiKitMobileV88.COLOR_NAVY, 10) {
            AndroidOtaSelfUpdaterV88.checkUpdateInteractive(this, silentIfUpToDate = false)
        })
        contentContainer.addView(myDevCard)

        bgPool.execute {
            try {
                val res = StaffRpcClientV88.postMobileAction(
                    this,
                    "staff_mobile_my_devices_v88",
                    JSONObject().put("sessionToken", session.sessionToken)
                )
                val list = res.optJSONArray("devices") ?: JSONArray()
                val sb = StringBuilder()
                for (i in 0 until list.length()) {
                    val d = list.optJSONObject(i) ?: continue
                    val mach = d.optString("machineCode")
                    val curTag = if (mach == session.machineCode) " (Điện thoại này)" else ""
                    sb.append("• [$mach$curTag] ${d.optString("platformLabelVn")}\n")
                        .append("  ${d.optString("deviceLabel")} · Mã nhanh: ${d.optString("quickCodeHint", "Chưa đặt")}\n")
                        .append("  Cuối: ${d.optString("lastLoginInfo")}\n\n")
                }
                runOnUiThread {
                    tvMyDevs.text = if (sb.isEmpty()) "Chưa ghi nhận thiết bị nào." else sb.toString().trim()
                }
            } catch (ex: Exception) {
                runOnUiThread { tvMyDevs.text = "❌ ${ex.message}" }
            }
        }
    }

    private fun showIssuedQuickCodeOnceDialog(quickCodeOnce: String) {
        AlertDialog.Builder(this)
            .setTitle("🎉 Đã Xác Nhận Điện Thoại Tin Cậy!")
            .setMessage(
                "Mã thiết bị của bạn: ${session.machineCode}\n" +
                    "Mã đăng nhập nhanh vừa cấp: $quickCodeOnce\n\n" +
                    "Từ lần đăng nhập sau trên điện thoại này, bạn chỉ cần nhập Mã đăng nhập nhanh mà không cần nhận lại OTP Email."
            )
            .setPositiveButton("📋 Sao chép Mã Nhanh") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("ANM_QUICK_CODE", quickCodeOnce))
                Toast.makeText(this, "✓ Đã sao chép Mã đăng nhập nhanh!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đã lưu", null)
            .show()
    }

    private fun performLogout() {
        uiHandler.removeCallbacksAndMessages(null)
        TrustedDeviceManager.clearSessionOnly(this)
        startActivity(Intent(this, LoginOtpQuickActivity::class.java))
        finish()
    }
}
