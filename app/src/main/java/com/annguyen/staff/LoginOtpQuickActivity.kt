package com.annguyen.staff

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.CountDownTimer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Man hinh Dang nhap 2 Tang tren Android APK Nhan Vien (v8.8.0):
 *  - Hien thi Ma thiet bi di dong (MB-XXXXXX) & Trang thai Thiet bi Tin cay
 *  - Tab 1: Ma dang nhap nhanh (Quick Code 4-12 ky tu) khi dien thoai da TRUSTED
 *  - Tab 2: Email + Mat khau -> Tu dong bat Hop thoai OTP Email 6 so neu dang nhap lan dau tren may moi
 */
class LoginOtpQuickActivity : AppCompatActivity() {

    private val bgPool = Executors.newCachedThreadPool()

    private lateinit var tvMachineChip: TextView
    private lateinit var tvTrustBadge: TextView
    private lateinit var btnTabQuick: Button
    private lateinit var btnTabPassword: Button
    private lateinit var paneQuick: LinearLayout
    private lateinit var panePassword: LinearLayout
    private lateinit var trustedChipsWrap: LinearLayout
    private lateinit var edtQuickEmail: EditText
    private lateinit var edtQuickCode: EditText
    private lateinit var btnSubmitQuick: Button
    private lateinit var edtLoginEmail: EditText
    private lateinit var edtLoginPass: EditText
    private lateinit var btnSubmitPass: Button
    private lateinit var tvErrorBanner: TextView

    private var currentMachineCode: String = "MB-••••••"
    private var trustedAccountsJson: JSONArray = JSONArray()
    private var otpTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Neu phien ANMSESS1 01 gio van con hieu luc -> Vao thang Ban lam viec Phong ban
        val activeSess = TrustedDeviceManager.loadValidSession(this)
        if (activeSess != null) {
            openMainWorkspaceAndFinish(null)
            return
        }

        currentMachineCode = TrustedDeviceManager.getSavedMachineCode(this)
        buildLoginScreenUi()
        inspectDeviceTrustAsync("")
    }

    override fun onDestroy() {
        otpTimer?.cancel()
        super.onDestroy()
    }

    private fun buildLoginScreenUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKitMobileV88.COLOR_BG)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiKitMobileV88.dp(this@LoginOtpQuickActivity, 16)
            setPadding(pad, UiKitMobileV88.dp(this@LoginOtpQuickActivity, 24), pad, pad)
        }

        // 1. Header Thuong hieu Da Phap nhan
        val hdrCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(this@LoginOtpQuickActivity, 16)
            setPadding(p, p, p, p)
            background = UiKitMobileV88.roundedBg(UiKitMobileV88.COLOR_NAVY, UiKitMobileV88.COLOR_NAVY_DARK, 16, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKitMobileV88.dp(this@LoginOtpQuickActivity, 14) }
        }
        hdrCard.addView(TextView(this).apply {
            text = "AN NGUYÊN & NAM THANH ERP"
            setTextColor(UiKitMobileV88.COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
        })
        hdrCard.addView(TextView(this).apply {
            text = "Bàn Làm Việc Nhân Viên Mobile (v8.8.0)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, UiKitMobileV88.dp(context, 3), 0, UiKitMobileV88.dp(context, 4))
        })
        hdrCard.addView(TextView(this).apply {
            text = "Quét QR Mở Khóa Web/WinApp · OTP Bảo Mật 2 Lớp · 9 Phòng Ban"
            setTextColor(Color.parseColor("#E0F2FE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
        })
        root.addView(hdrCard)

        // 2. The Dang nhap chinh
        val card = UiKitMobileV88.makeCard(this, 14)

        // Thanh Ma thiet bi MB-XXXXXX & Trang thai Tin cay
        val devRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiKitMobileV88.dp(context, 10)
            setPadding(p, p, p, p)
            background = UiKitMobileV88.roundedBg(Color.parseColor("#F8FAFC"), UiKitMobileV88.COLOR_BORDER, 10, 2)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKitMobileV88.dp(context, 12) }
        }
        tvMachineChip = TextView(this).apply {
            text = "📱 $currentMachineCode 📋"
            setTextColor(UiKitMobileV88.COLOR_NAVY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                copyClipboard(currentMachineCode)
                Toast.makeText(context, "✓ Đã sao chép Mã thiết bị: $currentMachineCode", Toast.LENGTH_SHORT).show()
            }
        }
        tvTrustBadge = UiKitMobileV88.makeBadge(
            this,
            "⏳ Kiểm tra máy...",
            UiKitMobileV88.COLOR_AMBER_SOFT,
            UiKitMobileV88.COLOR_AMBER
        )
        devRow.addView(tvMachineChip)
        devRow.addView(tvTrustBadge)
        card.addView(devRow)

        // Thanh chuyen 2 che do: Mat khau | Ma nhanh
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKitMobileV88.dp(context, 10) }
        }
        btnTabPassword = Button(this).apply {
            text = "🔐 Email & Mật khẩu"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiKitMobileV88.dp(context, 5)
            }
            setOnClickListener { switchAuthMode(useQuick = false) }
        }
        btnTabQuick = Button(this).apply {
            text = "⚡ Mã đăng nhập nhanh"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = UiKitMobileV88.dp(context, 5)
            }
            setOnClickListener { switchAuthMode(useQuick = true) }
        }
        tabRow.addView(btnTabPassword)
        tabRow.addView(btnTabQuick)
        card.addView(tabRow)

        // Pane A: Email & Mat khau
        panePassword = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panePassword.addView(UiKitMobileV88.makeLabel(this, "Email tài khoản được cấp (*)"))
        edtLoginEmail = UiKitMobileV88.makeInput(this, "Nhập Email nhân sự...", mono = true).apply {
            setText(TrustedDeviceManager.getLastTrustedEmail(context))
        }
        panePassword.addView(edtLoginEmail)

        panePassword.addView(UiKitMobileV88.makeLabel(this, "Mật khẩu đăng nhập (*)"))
        edtLoginPass = UiKitMobileV88.makeInput(this, "Nhập mật khẩu...", isPassword = true)
        panePassword.addView(edtLoginPass)

        btnSubmitPass = UiKitMobileV88.makeButton(
            this,
            "🔐 Đăng nhập Hệ thống v8.8.0",
            UiKitMobileV88.COLOR_NAVY,
            Color.WHITE,
            14
        ) { submitPasswordLogin() }
        panePassword.addView(btnSubmitPass)
        card.addView(panePassword)

        // Pane B: Ma dang nhap nhanh (Quick Code)
        paneQuick = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        paneQuick.addView(
            UiKitMobileV88.makeBodyText(
                this,
                "Dành cho điện thoại đã xác thực OTP lần đầu: chọn tài khoản bên dưới và nhập Mã đăng nhập nhanh (4–12 ký tự).",
                UiKitMobileV88.COLOR_TEAL,
                12.2f
            )
        )
        trustedChipsWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKitMobileV88.dp(context, 6), 0, 0)
        }
        paneQuick.addView(trustedChipsWrap)

        paneQuick.addView(UiKitMobileV88.makeLabel(this, "Email tài khoản"))
        edtQuickEmail = UiKitMobileV88.makeInput(this, "Email tài khoản tin cậy...", mono = true).apply {
            setText(TrustedDeviceManager.getLastTrustedEmail(context))
        }
        paneQuick.addView(edtQuickEmail)

        paneQuick.addView(UiKitMobileV88.makeLabel(this, "⚡ Mã đăng nhập nhanh (4–12 ký tự)"))
        edtQuickCode = UiKitMobileV88.makeInput(this, "Nhập Mã đăng nhập nhanh...", isPassword = true)
        paneQuick.addView(edtQuickCode)

        btnSubmitQuick = UiKitMobileV88.makeButton(
            this,
            "⚡ Mở Khóa Nhanh Bàn Làm Việc",
            UiKitMobileV88.COLOR_TEAL,
            Color.WHITE,
            14
        ) { submitQuickCodeLogin() }
        paneQuick.addView(btnSubmitQuick)
        card.addView(paneQuick)

        tvErrorBanner = TextView(this).apply {
            setTextColor(UiKitMobileV88.COLOR_RED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, UiKitMobileV88.dp(context, 10), 0, 0)
            visibility = View.GONE
        }
        card.addView(tvErrorBanner)
        root.addView(card)

        // Nut Cau hinh Cong ket noi (Keystore) & Kiem tra OTA
        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        utilRow.addView(UiKitMobileV88.makeButton(
            this,
            "⚙ Cấu hình Cổng Kết nối",
            Color.WHITE,
            UiKitMobileV88.COLOR_MUTED,
            0
        ) { showEndpointOverrideDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiKitMobileV88.dp(context, 6)
            }
        })
        utilRow.addView(UiKitMobileV88.makeButton(
            this,
            "🚀 Kiểm tra Bản mới APK",
            Color.WHITE,
            UiKitMobileV88.COLOR_TEAL,
            0
        ) { AndroidOtaSelfUpdaterV88.checkUpdateInteractive(this, silentIfUpToDate = false) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = UiKitMobileV88.dp(context, 6)
            }
        })
        root.addView(utilRow)

        scroll.addView(root)
        setContentView(scroll)
        switchAuthMode(useQuick = false)
    }

    private fun switchAuthMode(useQuick: Boolean) {
        showError("")
        paneQuick.visibility = if (useQuick) View.VISIBLE else View.GONE
        panePassword.visibility = if (useQuick) View.GONE else View.VISIBLE

        btnTabQuick.background = UiKitMobileV88.roundedBg(
            if (useQuick) UiKitMobileV88.COLOR_TEAL else Color.parseColor("#F1F5F9"),
            if (useQuick) UiKitMobileV88.COLOR_TEAL else UiKitMobileV88.COLOR_BORDER,
            9, 2
        )
        btnTabQuick.setTextColor(if (useQuick) Color.WHITE else UiKitMobileV88.COLOR_TEXT)

        btnTabPassword.background = UiKitMobileV88.roundedBg(
            if (!useQuick) UiKitMobileV88.COLOR_NAVY else Color.parseColor("#F1F5F9"),
            if (!useQuick) UiKitMobileV88.COLOR_NAVY else UiKitMobileV88.COLOR_BORDER,
            9, 2
        )
        btnTabPassword.setTextColor(if (!useQuick) Color.WHITE else UiKitMobileV88.COLOR_TEXT)
    }

    private fun showError(msg: String) {
        tvErrorBanner.text = msg
        tvErrorBanner.visibility = if (msg.isBlank()) View.GONE else View.VISIBLE
    }

    private fun inspectDeviceTrustAsync(emailOpt: String) {
        bgPool.execute {
            try {
                val p = JSONObject().apply {
                    if (emailOpt.isNotBlank()) put("email", emailOpt)
                }
                val res = StaffRpcClientV88.postMobileAction(this, "staff_mobile_inspect_device_v88", p)
                val mach = res.optString("machineCode", currentMachineCode)
                val accounts = res.optJSONArray("trustedAccounts") ?: JSONArray()
                TrustedDeviceManager.saveMachineCode(this, mach)

                runOnUiThread {
                    currentMachineCode = mach
                    trustedAccountsJson = accounts
                    tvMachineChip.text = "📱 $currentMachineCode 📋"
                    renderTrustedAccountChips()
                    if (accounts.length() > 0) {
                        tvTrustBadge.text = "🟢 Tin cậy (${accounts.length()} TK)"
                        tvTrustBadge.background = UiKitMobileV88.roundedBg(
                            UiKitMobileV88.COLOR_GREEN_SOFT,
                            UiKitMobileV88.COLOR_GREEN,
                            999, 1
                        )
                        tvTrustBadge.setTextColor(UiKitMobileV88.COLOR_GREEN)
                        switchAuthMode(useQuick = true)
                    } else {
                        tvTrustBadge.text = "🟡 Thiết bị mới (OTP)"
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun renderTrustedAccountChips() {
        trustedChipsWrap.removeAllViews()
        for (i in 0 until trustedAccountsJson.length()) {
            val acc = trustedAccountsJson.optJSONObject(i) ?: continue
            val em = acc.optString("emailHintLower", "")
            val disp = acc.optString("displayName", acc.optString("maskedEmail", em))
            val dept = acc.optString("deptRoleV88", "TRUSTED")
            val btn = UiKitMobileV88.makeButton(
                this,
                "👤 $disp ($dept)",
                UiKitMobileV88.COLOR_TEAL_SOFT,
                UiKitMobileV88.COLOR_TEAL,
                4
            ) {
                edtQuickEmail.setText(em)
                edtQuickCode.requestFocus()
            }
            trustedChipsWrap.addView(btn)
            if (i == 0 && edtQuickEmail.text.toString().isBlank()) {
                edtQuickEmail.setText(em)
            }
        }
    }

    private fun submitPasswordLogin() {
        val email = edtLoginEmail.text.toString().trim()
        val pass = edtLoginPass.text.toString().trim()
        if (email.isEmpty() || (!email.contains("@") && !email.equals("admin", true))) {
            showError("Vui lòng nhập đầy đủ địa chỉ Email tài khoản.")
            return
        }
        if (pass.isEmpty()) {
            showError("Vui lòng nhập Mật khẩu đăng nhập.")
            return
        }

        btnSubmitPass.isEnabled = false
        btnSubmitPass.text = "⏳ Đang kiểm tra tài khoản & thiết bị..."
        showError("")

        bgPool.execute {
            try {
                val req = JSONObject().apply {
                    put("email", email)
                    put("password", pass)
                }
                val res = StaffRpcClientV88.postMobileAction(this, "staff_mobile_login_v88", req)
                runOnUiThread {
                    btnSubmitPass.isEnabled = true
                    btnSubmitPass.text = "🔐 Đăng nhập Hệ thống v8.8.0"
                    if (res.optBoolean("requireOtp", false) || res.optString("status") == "OTP_REQUIRED") {
                        showFirstDeviceOtpDialog(res)
                    } else {
                        TrustedDeviceManager.saveAuthenticatedSession(this, res)
                        val onceQuick = res.optJSONObject("trustedDevice")?.optString("quickLoginCodeOnce", "")
                        openMainWorkspaceAndFinish(onceQuick)
                    }
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    btnSubmitPass.isEnabled = true
                    btnSubmitPass.text = "🔐 Đăng nhập Hệ thống v8.8.0"
                    showError(ex.message ?: "Đăng nhập không thành công.")
                }
            }
        }
    }

    private fun submitQuickCodeLogin() {
        val email = edtQuickEmail.text.toString().trim()
        val quick = edtQuickCode.text.toString().trim()
        if (quick.length < 4) {
            showError("Vui lòng nhập Mã đăng nhập nhanh (tối thiểu 4 ký tự).")
            return
        }

        btnSubmitQuick.isEnabled = false
        btnSubmitQuick.text = "⏳ Đang xác thực Mã đăng nhập nhanh..."
        showError("")

        bgPool.execute {
            try {
                val req = JSONObject().apply {
                    put("email", email)
                    put("machineCode", currentMachineCode)
                    put("quickCode", quick)
                }
                val res = StaffRpcClientV88.postMobileAction(this, "staff_mobile_quick_login_v88", req)
                runOnUiThread {
                    btnSubmitQuick.isEnabled = true
                    btnSubmitQuick.text = "⚡ Mở Khóa Nhanh Bàn Làm Việc"
                    TrustedDeviceManager.saveAuthenticatedSession(this, res)
                    openMainWorkspaceAndFinish(null)
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    btnSubmitQuick.isEnabled = true
                    btnSubmitQuick.text = "⚡ Mở Khóa Nhanh Bàn Làm Việc"
                    showError(ex.message ?: "Mã đăng nhập nhanh không chính xác.")
                }
            }
        }
    }

    private fun showFirstDeviceOtpDialog(initialOtpRes: JSONObject) {
        otpTimer?.cancel()
        var activeOtpChalId = initialOtpRes.optString("otpChallengeId", "")
        val maskedMail = initialOtpRes.optString("maskedEmail", initialOtpRes.optString("email", ""))
        val machPreview = initialOtpRes.optString("machineCodePreview", currentMachineCode)
        val ttlSec = initialOtpRes.optInt("expiresInSec", 300)

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(context, 18)
            setPadding(p, UiKitMobileV88.dp(context, 12), p, UiKitMobileV88.dp(context, 6))
        }
        wrap.addView(
            UiKitMobileV88.makeBodyText(
                this,
                "Điện thoại đăng nhập lần đầu ($machPreview): Vui lòng nhập mã OTP gồm 06 chữ số vừa gửi tới Email $maskedMail.",
                UiKitMobileV88.COLOR_NAVY,
                13f
            )
        )
        val tvCountdown = UiKitMobileV88.makeLabel(this, "⏱ Hiệu lực còn lại: ${ttlSec}s").apply {
            setTextColor(UiKitMobileV88.COLOR_AMBER)
        }
        wrap.addView(tvCountdown)

        wrap.addView(UiKitMobileV88.makeLabel(this, "Mã OTP 6 chữ số (*)"))
        val edtOtp = UiKitMobileV88.makeInput(this, "Nhập 6 số OTP từ Email...", isNumeric = true, mono = true)
        wrap.addView(edtOtp)

        wrap.addView(UiKitMobileV88.makeLabel(this, "⚡ Đặt Mã đăng nhập nhanh cho những lần sau (Tùy chọn, 4–12 ký tự)"))
        val edtPrefQuick = UiKitMobileV88.makeInput(this, "Để trống nếu muốn tự cấp 6 số...", isPassword = true)
        wrap.addView(edtPrefQuick)

        val tvOtpErr = UiKitMobileV88.makeBodyText(this, "", UiKitMobileV88.COLOR_RED, 12.4f).apply {
            visibility = View.GONE
            setPadding(0, UiKitMobileV88.dp(context, 6), 0, 0)
        }
        wrap.addView(tvOtpErr)

        val dlg = AlertDialog.Builder(this)
            .setTitle("📩 Xác thực OTP Thiết Bị Mới")
            .setView(wrap)
            .setCancelable(false)
            .setPositiveButton("✅ Xác nhận OTP", null)
            .setNeutralButton("📨 Gửi lại OTP", null)
            .setNegativeButton("Đóng") { d, _ ->
                otpTimer?.cancel()
                d.dismiss()
            }
            .create()

        dlg.setOnShowListener {
            val btnVerify = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            val btnResend = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)

            fun startTimer(seconds: Int) {
                otpTimer?.cancel()
                otpTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
                    override fun onTick(millisUntilFinished: Long) {
                        val s = millisUntilFinished / 1000L
                        tvCountdown.text = String.format("⏱ Hiệu lực mã OTP còn lại: %02d:%02d", s / 60, s % 60)
                    }
                    override fun onFinish() {
                        tvCountdown.text = "⌛ Mã OTP đã hết hạn — Bấm [Gửi lại OTP]."
                    }
                }.start()
            }
            startTimer(ttlSec)

            btnVerify.setOnClickListener {
                val otp = edtOtp.text.toString().replace(Regex("[^0-9]"), "")
                val prefQuick = edtPrefQuick.text.toString().trim()
                if (otp.length != 6) {
                    tvOtpErr.text = "Vui lòng nhập đủ 06 chữ số OTP."
                    tvOtpErr.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                if (prefQuick.isNotEmpty() && (prefQuick.length < 4 || prefQuick.length > 12)) {
                    tvOtpErr.text = "Mã đăng nhập nhanh tùy chọn cần từ 4 đến 12 ký tự."
                    tvOtpErr.visibility = View.VISIBLE
                    return@setOnClickListener
                }

                btnVerify.isEnabled = false
                tvOtpErr.visibility = View.GONE
                bgPool.execute {
                    try {
                        val vReq = JSONObject().apply {
                            put("otpChallengeId", activeOtpChalId)
                            put("otpCode", otp)
                            put("preferredQuickCode", prefQuick)
                        }
                        val vRes = StaffRpcClientV88.postMobileAction(this, "staff_mobile_verify_otp_v88", vReq)
                        runOnUiThread {
                            otpTimer?.cancel()
                            dlg.dismiss()
                            TrustedDeviceManager.saveAuthenticatedSession(this, vRes)
                            val onceQuick = vRes.optJSONObject("trustedDevice")?.optString("quickLoginCodeOnce", "")
                            openMainWorkspaceAndFinish(onceQuick)
                        }
                    } catch (ex: Exception) {
                        runOnUiThread {
                            btnVerify.isEnabled = true
                            tvOtpErr.text = ex.message ?: "Xác thực OTP thất bại."
                            tvOtpErr.visibility = View.VISIBLE
                        }
                    }
                }
            }

            btnResend.setOnClickListener {
                btnResend.isEnabled = false
                bgPool.execute {
                    try {
                        val rRes = StaffRpcClientV88.postMobileAction(
                            this,
                            "staff_mobile_resend_otp_v88",
                            JSONObject().put("otpChallengeId", activeOtpChalId)
                        )
                        runOnUiThread {
                            btnResend.isEnabled = true
                            activeOtpChalId = rRes.optString("otpChallengeId", activeOtpChalId)
                            startTimer(rRes.optInt("expiresInSec", 300))
                            Toast.makeText(this, "📨 Đã gửi lại mã OTP mới qua Email!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread {
                            btnResend.isEnabled = true
                            tvOtpErr.text = ex.message ?: "Chưa thể gửi lại OTP."
                            tvOtpErr.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    private fun showEndpointOverrideDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKitMobileV88.dp(context, 18)
            setPadding(p, p, p, 0)
        }
        val fpShort = ArmoredEndpointVaultV88.getEndpointFingerprintShort(this)
        val hasOv = ArmoredEndpointVaultV88.hasCustomOverride(this)
        wrap.addView(
            UiKitMobileV88.makeBodyText(
                this,
                "Vân tay cổng hiện hành: $fpShort (${if (hasOv) "Ghi đè Keystore" else "Niêm phong mặc định"})\nChỉ nhập URL https:// mới khi Quản trị viên IT yêu cầu chuyển máy chủ.",
                UiKitMobileV88.COLOR_MUTED
            )
        )
        val edtUrl = UiKitMobileV88.makeInput(this, "https://...", mono = true)
        wrap.addView(edtUrl)

        AlertDialog.Builder(this)
            .setTitle("⚙ Cấu hình Cổng Kết Nối Bảo Mật")
            .setView(wrap)
            .setPositiveButton("💾 Lưu Keystore") { _, _ ->
                try {
                    val u = edtUrl.text.toString().trim()
                    if (u.isNotEmpty()) {
                        ArmoredEndpointVaultV88.saveCustomEndpointOverride(this, u)
                        Toast.makeText(this, "✓ Đã mã hóa & lưu cổng kết nối mới.", Toast.LENGTH_SHORT).show()
                        inspectDeviceTrustAsync("")
                    }
                } catch (ex: Exception) {
                    Toast.makeText(this, ex.message, Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Khôi phục Mặc định") { _, _ ->
                ArmoredEndpointVaultV88.clearCustomEndpointOverride(this)
                Toast.makeText(this, "✓ Đã khôi phục cổng niêm phong mặc định.", Toast.LENGTH_SHORT).show()
                inspectDeviceTrustAsync("")
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun openMainWorkspaceAndFinish(onceQuickCodeOpt: String?) {
        val it = Intent(this, MainStaffWorkspaceActivity::class.java).apply {
            if (!onceQuickCodeOpt.isNullOrBlank()) {
                putExtra("EXTRA_ISSUED_QUICK_CODE_ONCE", onceQuickCodeOpt)
            }
        }
        startActivity(it)
        finish()
    }

    private fun copyClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("ANM_DEVICE_CODE", text))
    }
}
