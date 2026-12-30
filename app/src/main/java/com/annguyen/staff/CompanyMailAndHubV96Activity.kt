package com.annguyen.staff

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Trung tam Duyet Mail Cong ty (@annguyenmed.vn - Tai san 15 ngay),
 * 1 Kenh Upload (> 10 MB cat manh <= 4 MB), Lien ket XML -> BCTC/e-GP & Kho WMS (Dem 30 ngay).
 */
class CompanyMailAndHubV96Activity : AppCompatActivity() {

    companion object {
        private const val REQ_PICK_1CHANNEL_FILE = 9610
        private const val CHUNK_THRESHOLD_10MB = 10 * 1024 * 1024
        private const val MAX_CHUNK_4MB = 4 * 1024 * 1024
    }

    private val ioPool = Executors.newCachedThreadPool()
    private lateinit var session: TrustedDeviceManager.ActiveStaffSession
    private var activeTab = 0
    private var activeEntity = "AN_NGUYEN"
    private var selectedMailbox = "ALL"
    private var searchKeyword = ""

    private var stagedBytes: ByteArray? = null
    private var stagedName: String = ""
    private var stagedMime: String = "application/octet-stream"

    private lateinit var tvSubHeader: TextView
    private lateinit var btnEntityChip: Button
    private lateinit var progressTop: ProgressBar
    private lateinit var etSearch: EditText
    private val tabBtns = arrayOfNulls<Button>(4)
    private lateinit var bodyContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loaded = TrustedDeviceManager.loadValidSession(this)
        if (loaded == null) {
            startActivity(Intent(this, LoginOtpQuickActivity::class.java))
            finish()
            return
        }
        session = loaded
        activeEntity = if (session.legalEntity == "NAM_THANH") "NAM_THANH" else "AN_NGUYEN"
        activeTab = intent.getIntExtra("EXTRA_TAB", 0).coerceIn(0, 3)

        buildScaffoldUi()
        renderCurrentTab()
        if (activeTab == 0) syncMail15dInBackground(triggerPop3 = false)
        else V96VaultAndSyncManager.kickOffBackgroundSync(this, session, activeEntity)
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN && ::session.isInitialized) {
            SlidingSessionTrackerV96.onUserInteraction(this, session.sessionToken)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        ioPool.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || requestCode != REQ_PICK_1CHANNEL_FILE) return
        val uri = data?.data ?: return
        stagePickedFile(uri)
    }

    private fun buildScaffoldUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F2F6F8"))
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F4C68"))
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnBack = makeBtn("← Quay lại", "#186182", "#FFFFFF") { finish() }
        val tvTitle = TextView(this).apply {
            text = "  ⚡ Mail 15d · 1 Kênh · XML & WMS"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnEntityChip = makeBtn(entityLabel(activeEntity), "#E6B828", "#0F4C68") {
            activeEntity = if (activeEntity == "AN_NGUYEN") "NAM_THANH" else "AN_NGUYEN"
            btnEntityChip.text = entityLabel(activeEntity)
            renderCurrentTab()
        }
        topRow.addView(btnBack)
        topRow.addView(tvTitle)
        topRow.addView(btnEntityChip)
        hdr.addView(topRow)

        tvSubHeader = TextView(this).apply {
            setTextColor(Color.parseColor("#CBE4EE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
            setPadding(0, dp(5), 0, 0)
        }
        hdr.addView(tvSubHeader)
        root.addView(hdr)

        progressTop = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        root.addView(progressTop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val hsv = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = arrayOf("✉️ Mail 15 Ngày", "📥 1 Kênh Upload", "📊 XML · BCTC/e-GP", "🏭 Kho WMS & 30d")
        for (i in names.indices) {
            val b = makeBtn(names[i], "#EEF4F7", "#0F4C68") {
                activeTab = i
                refreshTabStyles()
                renderCurrentTab()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    rightMargin = dp(6)
                }
            }
            tabBtns[i] = b
            tabRow.addView(b)
        }
        hsv.addView(tabRow)
        bar.addView(hsv)

        etSearch = EditText(this).apply {
            isSingleLine = true
            hint = "🔍 Tìm tức thì trên DB tạm (tiêu đề mail, SKU, Serial, tên file XML)..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = box("#F5F8FA", 8, "#CBD8E0", 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply {
                topMargin = dp(7)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchKeyword = s?.toString()?.trim().orEmpty()
                    if (activeTab != 1) renderCurrentTab()
                }
            })
        }
        bar.addView(etSearch)
        root.addView(bar)

        val sv = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(26))
        }
        sv.addView(bodyContainer)
        root.addView(sv)

        setContentView(root)
        refreshTabStyles()
    }

    private fun refreshTabStyles() {
        for (i in tabBtns.indices) {
            val b = tabBtns[i] ?: continue
            val sel = i == activeTab
            b.setTextColor(if (sel) Color.WHITE else Color.parseColor("#0F4C68"))
            b.background = box(if (sel) "#0F4C68" else "#EEF4F7", 8, if (sel) "#E6B828" else "#CFDCE2", 1)
        }
    }

    private fun renderCurrentTab() {
        val vault = StaffLocalVaultDbV96.getInstance(this)
        val (mCnt, sCnt, bCnt) = vault.getVaultSummary(session.userEmail)
        tvSubHeader.text = "${session.displayName} · Mail 15d: $mCnt thư · Kho tạm 30d: $sCnt phân khu / $bCnt tệp"
        etSearch.visibility = if (activeTab == 1) View.GONE else View.VISIBLE
        bodyContainer.removeAllViews()
        when (activeTab) {
            0 -> renderMail15dTab(vault)
            1 -> renderOneChannelUploadTab()
            2 -> renderXmlBctcEgpTab(vault)
            else -> renderWmsAndVault30dTab(vault, mCnt, sCnt, bCnt)
        }
    }

    /* ==================== TAB 0: DUYET MAIL CONG TY 15 NGAY ==================== */

    private fun renderMail15dTab(vault: StaffLocalVaultDbV96) {
        val actCard = makeCard()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeBtn("✍️ Soạn thư mới", "#0E7A3E", "#FFFFFF") {
            openComposeMailDialog(null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
        })
        row.addView(makeBtn("🔄 Kéo POP3 & Tải sẵn 15d", "#007C92", "#FFFFFF") {
            syncMail15dInBackground(triggerPop3 = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1.25f)
        })
        actCard.addView(row)

        val mbSnap = vault.loadSnapshot30d(session.userEmail, "ASSIGNED_MAILBOXES")
        val mbArr = mbSnap?.optJSONArray("items")
        if (mbArr != null && mbArr.length() > 0) {
            val hsv = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(8), 0, 0)
            }
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chips.addView(makeBtn("📬 Tất cả", if (selectedMailbox == "ALL") "#0F4C68" else "#EEF4F7", if (selectedMailbox == "ALL") "#FFFFFF" else "#0F4C68") {
                selectedMailbox = "ALL"
                renderCurrentTab()
            }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { rightMargin = dp(6) } })
            for (i in 0 until mbArr.length()) {
                val em = mbArr.optJSONObject(i)?.optString("mailboxEmail", "").orEmpty()
                if (em.isEmpty()) continue
                val sel = em.equals(selectedMailbox, ignoreCase = true)
                chips.addView(makeBtn(em, if (sel) "#007C92" else "#F0FAFC", if (sel) "#FFFFFF" else "#007C92") {
                    selectedMailbox = em
                    renderCurrentTab()
                }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { rightMargin = dp(6) } })
            }
            hsv.addView(chips)
            actCard.addView(hsv)
        }
        bodyContainer.addView(actCard)

        val mails = vault.queryMails15d(session.userEmail, selectedMailbox, searchKeyword)
        if (mails.isEmpty()) {
            bodyContainer.addView(makeInfoCard(
                "📭 Kho Mail Công ty 15 Ngày (@annguyenmed.vn)",
                "Bấm '🔄 Kéo POP3 & Tải sẵn 15d' để nạp toàn bộ email công ty trong 15 ngày gần nhất vào bộ nhớ mã hóa trên điện thoại."
            ))
            return
        }
        for (m in mails) {
            val card = makeCard()
            val ck = m.optString("compositeKey")
            val box = m.optString("mailboxEmail")
            val mid = m.optString("messageId")
            val subj = m.optString("subject", "(Không tiêu đề)")
            val from = m.optString("from", "")
            val dt = m.optString("dateDisplay", "")
            val hasBody = m.optBoolean("_hasBody", false)

            card.addView(TextView(this).apply {
                text = "$box · $dt" + (if (hasBody) " · ⚡15d" else "")
                setTextColor(Color.parseColor("#007C92"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = subj
                setTextColor(Color.parseColor("#0F4C68"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(2))
            })
            card.addView(TextView(this).apply {
                text = "Từ: $from\n${m.optString("snippet")}"
                setTextColor(Color.parseColor("#526873"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                maxLines = 3
            })
            card.setOnClickListener { openMailReaderModal(vault, m, ck, box, mid) }
            bodyContainer.addView(card)
        }
    }

    private fun syncMail15dInBackground(triggerPop3: Boolean) {
        progressTop.visibility = View.VISIBLE
        ioPool.execute {
            val vault = StaffLocalVaultDbV96.getInstance(this)
            var msg = "Đã làm tươi kho Mail công ty 15 ngày."
            try {
                val req = JSONObject().apply {
                    put("action", "apk96_mail_prefetch_15d")
                    put("account", session.userEmail)
                    put("sessionToken", session.sessionToken)
                    put("portalSessionToken", session.sessionToken)
                    put("daysWindow", 15)
                    put("maxBodiesPerBatch", 30)
                    put("triggerPop3Sync", triggerPop3)
                    put("mailboxEmail", if (selectedMailbox == "ALL") "" else selectedMailbox)
                    put("cachedMessageIds", vault.getCachedMailBodyKeys(session.userEmail))
                }
                val res = StaffRpcClientV88.postRawPayload(this, req)
                if (res.optBoolean("ok", false)) {
                    val n = vault.upsertMailBatch15d(session.userEmail, res.optJSONArray("messages15d"), res.optJSONObject("prefetchedBodies"))
                    val assigned = res.optJSONArray("assignedMailboxes")
                    if (assigned != null) vault.saveSnapshot30d(session.userEmail, "ASSIGNED_MAILBOXES", "", JSONObject().put("items", assigned))
                    msg = "✓ Đã đồng bộ & lưu sẵn $n email trong 15 ngày gần nhất."
                } else {
                    msg = StaffRpcClientV88.sanitizeMessage(res.optString("message", res.optString("error", msg)))
                }
            } catch (ex: Exception) {
                msg = StaffRpcClientV88.sanitizeMessage(ex.message ?: msg)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                progressTop.visibility = View.GONE
                if (triggerPop3) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                renderCurrentTab()
            }
        }
    }

    private fun openMailReaderModal(vault: StaffLocalVaultDbV96, hdr: JSONObject, compKey: String, box: String, mid: String) {
        val dlg = Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F4C68"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        top.addView(makeBtn("← Đóng", "#186182", "#FFFFFF") { dlg.dismiss() })
        top.addView(TextView(this).apply {
            text = "  $box"
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(makeBtn("↩️ Trả lời", "#0E7A3E", "#FFFFFF") {
            dlg.dismiss()
            openComposeMailDialog(hdr)
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { rightMargin = dp(6) } })
        top.addView(makeBtn("🏛️ Trình BGĐ", "#B45309", "#FFFFFF") {
            submitEmailToBgd(box, mid, hdr.optString("subject"), hdr.optString("from"))
        })
        root.addView(top)

        val attBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        root.addView(attBox)

        val wv = WebView(this).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
            }
        }
        root.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dlg.setContentView(root)
        dlg.show()

        fun bindBody(bObj: JSONObject) {
            attBox.removeAllViews()
            val atts = bObj.optJSONArray("attachments")
            if (atts != null && atts.length() > 0) {
                for (i in 0 until atts.length()) {
                    val a = atts.optJSONObject(i) ?: continue
                    val aId = a.optString("attachmentId", i.toString())
                    val fn = a.optString("fileName", "DinhKem_$i.pdf")
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(makeBtn("👁️ $fn (Lưu 30d)", "#EBF6F8", "#007C92") {
                        openMailAttachment30d(vault, box, mid, aId, fn)
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(34), 1.3f).apply { rightMargin = dp(6) } })
                    row.addView(makeBtn("📥 ➔ 1 Kênh", "#ECFDF5", "#0E7A3E") {
                        pushMailAttTo1Channel(box, mid, aId, fn)
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(34), 0.7f) })
                    attBox.addView(row)
                }
            }
            val rawHtml = bObj.optString("bodyHtml").ifBlank {
                "<pre style='white-space:pre-wrap;font-family:sans-serif'>${bObj.optString("bodyText").replace("<", "&lt;")}</pre>"
            }.replace(Regex("(?is)<script[^>]*>.*?</script>"), "")
            wv.loadDataWithBaseURL("about:blank", "<html><meta name='viewport' content='width=device-width,initial-scale=1'><body>$rawHtml</body></html>", "text/html", "UTF-8", null)
        }

        val cached = vault.loadMailBody15d(session.userEmail, compKey)
        if (cached != null) {
            bindBody(cached)
        } else {
            wv.loadDataWithBaseURL("about:blank", "<p>⏳ Đang tải nội dung thư & lưu đệm 15 ngày...</p>", "text/html", "UTF-8", null)
            ioPool.execute {
                try {
                    val req = JSONObject().apply {
                        put("action", "apk96_mail_action")
                        put("mailAction", "GET_DETAIL")
                        put("account", session.userEmail)
                        put("sessionToken", session.sessionToken)
                        put("portalSessionToken", session.sessionToken)
                        put("mailboxEmail", box)
                        put("messageId", mid)
                    }
                    val res = StaffRpcClientV88.postRawPayload(this, req)
                    val det = res.optJSONObject("detail")?.let { it.optJSONObject("message") ?: it }
                    if (det != null) {
                        val saveObj = JSONObject().apply {
                            put("bodyHtml", det.optString("bodyHtml", det.optString("htmlBody")))
                            put("bodyText", det.optString("bodyText", det.optString("textBody")))
                            put("attachments", det.optJSONArray("attachments") ?: JSONArray())
                        }
                        vault.saveMailBody15d(session.userEmail, compKey, saveObj)
                        runOnUiThread { if (!isFinishing && dlg.isShowing) bindBody(saveObj) }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun openMailAttachment30d(vault: StaffLocalVaultDbV96, box: String, mid: String, attId: String, fileName: String) {
        val resKey = "MAILATT:$box|$mid|$attId"
        val cached = vault.openCachedResourceBlob30d(this, session.userEmail, resKey)
        if (cached != null) {
            openFileViaProvider(cached.first, cached.second)
            return
        }
        Toast.makeText(this, "⏳ Đang tải & lưu tạm 30 ngày: $fileName...", Toast.LENGTH_SHORT).show()
        ioPool.execute {
            try {
                val req = JSONObject().apply {
                    put("action", "apk96_download_resource_30d")
                    put("resourceKind", "MAIL_ATTACHMENT")
                    put("account", session.userEmail)
                    put("sessionToken", session.sessionToken)
                    put("portalSessionToken", session.sessionToken)
                    put("mailboxEmail", box)
                    put("messageId", mid)
                    put("attachmentId", attId)
                }
                val res = StaffRpcClientV88.postRawPayload(this, req)
                val b64 = res.optString("fileBase64", "")
                if (res.optBoolean("ok", false) && b64.isNotEmpty()) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val mime = res.optString("mimeType", "application/octet-stream")
                    val f = vault.saveResourceBlob30d(this, session.userEmail, resKey, fileName, mime, bytes)
                    runOnUiThread { if (!isFinishing) openFileViaProvider(f, mime) }
                }
            } catch (ex: Exception) {
                runOnUiThread { Toast.makeText(this, StaffRpcClientV88.sanitizeMessage(ex.message ?: "Lỗi mở tệp"), Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun pushMailAttTo1Channel(box: String, mid: String, attId: String, fn: String) {
        ioPool.execute {
            try {
                val req = JSONObject().apply {
                    put("action", "apk96_mail_action")
                    put("mailAction", "PUSH_ATTACHMENT_1CHANNEL")
                    put("account", session.userEmail)
                    put("sessionToken", session.sessionToken)
                    put("portalSessionToken", session.sessionToken)
                    put("mailboxEmail", box)
                    put("messageId", mid)
                    put("attachmentId", attId)
                }
                val res = StaffRpcClientV88.postRawPayload(this, req)
                val ok = res.optBoolean("ok", false)
                runOnUiThread {
                    Toast.makeText(this, if (ok) "✓ Đã đẩy '$fn' sang 1 Kênh Upload ERP!" else StaffRpcClientV88.sanitizeMessage(res.optString("message", "Chưa đẩy được tệp.")), Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {}
        }
    }

    private fun submitEmailToBgd(box: String, mid: String, subject: String, from: String) {
        val et = EditText(this).apply { hint = "Nhập đề xuất kính trình Ban Giám đốc..."; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        AlertDialog.Builder(this)
            .setTitle("🏛️ Trình Ban Giám đốc Phê duyệt")
            .setMessage(subject)
            .setView(et)
            .setPositiveButton("Gửi trình") { _, _ ->
                val note = et.text.toString().trim()
                ioPool.execute {
                    try {
                        val req = JSONObject().apply {
                            put("action", "apk96_mail_action")
                            put("mailAction", "SUBMIT_BGD")
                            put("account", session.userEmail)
                            put("sessionToken", session.sessionToken)
                            put("portalSessionToken", session.sessionToken)
                            put("mailboxEmail", box)
                            put("messageId", mid)
                            put("subject", subject)
                            put("fromAddress", from)
                            put("proposalNote", note)
                        }
                        val res = StaffRpcClientV88.postRawPayload(this, req)
                        runOnUiThread { Toast.makeText(this, StaffRpcClientV88.sanitizeMessage(res.optString("message", "Đã trình BGĐ.")), Toast.LENGTH_LONG).show() }
                    } catch (_: Exception) {}
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun openComposeMailDialog(replyTo: JSONObject?) {
        val boxLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val etTo = EditText(this).apply {
            hint = "Người nhận (To: email@...)"
            setText(replyTo?.optString("from", "").orEmpty())
        }
        val etSubj = EditText(this).apply {
            hint = "Tiêu đề thư"
            if (replyTo != null) setText("Re: " + replyTo.optString("subject"))
        }
        val etBody = EditText(this).apply {
            hint = "Nội dung email (tự gắn chữ ký HTML pháp nhân $activeEntity)..."
            minLines = 5
        }
        boxLayout.addView(etTo)
        boxLayout.addView(etSubj)
        boxLayout.addView(etBody)

        AlertDialog.Builder(this)
            .setTitle(if (replyTo == null) "✍️ Soạn Email Công ty" else "↩️ Trả lời Email")
            .setView(boxLayout)
            .setPositiveButton("🚀 Gửi ngay") { _, _ ->
                val toAddr = etTo.text.toString().trim()
                val subj = etSubj.text.toString().trim()
                val body = etBody.text.toString().trim()
                if (!toAddr.contains("@") || subj.isEmpty()) {
                    Toast.makeText(this, "Vui lòng nhập đủ Email nhận & Tiêu đề.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                ioPool.execute {
                    try {
                        val fromBox = replyTo?.optString("mailboxEmail").orEmpty().ifBlank {
                            if (selectedMailbox != "ALL") selectedMailbox else session.userEmail
                        }
                        val req = JSONObject().apply {
                            put("action", "apk96_mail_action")
                            put("mailAction", "SEND_OR_REPLY")
                            put("account", session.userEmail)
                            put("sessionToken", session.sessionToken)
                            put("portalSessionToken", session.sessionToken)
                            put("mailboxEmail", fromBox)
                            put("messageId", replyTo?.optString("messageId").orEmpty())
                            put("to", toAddr)
                            put("subject", subj)
                            put("bodyText", body)
                            put("signatureEntity", activeEntity)
                            put("appendPersonalSignature", true)
                        }
                        val res = StaffRpcClientV88.postRawPayload(this, req)
                        runOnUiThread {
                            Toast.makeText(this, StaffRpcClientV88.sanitizeMessage(res.optString("message", "Đã gửi email.")), Toast.LENGTH_LONG).show()
                        }
                    } catch (ex: Exception) {
                        runOnUiThread { Toast.makeText(this, StaffRpcClientV88.sanitizeMessage(ex.message ?: "Lỗi gửi mail"), Toast.LENGTH_LONG).show() }
                    }
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    /* ==================== TAB 1: 1 KENH UPLOAD (>10MB CAT MANH <=4MB) ==================== */

    private fun renderOneChannelUploadTab() {
        val card = makeCard()
        card.addView(makeTitle("📥 Cổng 1 Kênh Upload Tập trung (WebScript v9.6)"))
        card.addView(TextView(this).apply {
            text = "• Hỗ trợ Sao kê Ngân hàng Excel/CSV (MB, ACB, Techcombank, VCB...), Hóa đơn/BCTC .xml, Hợp đồng/BBNT .pdf/.docx.\n" +
                "• Quy tắc v9.6: Tệp <= 10 MB đẩy nguyên 1 lượt; chỉ tự động phân mảnh <= 4 MB/mảnh khi tệp > 10 MB."
            setTextColor(Color.parseColor("#526873"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setPadding(0, dp(4), 0, dp(10))
        })

        card.addView(makeBtn("📂 Chọn Tệp (Sao kê Excel / XML / PDF / Word...)", "#007C92", "#FFFFFF") {
            val it = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(it, "Chọn tệp nạp vào 1 Kênh Upload"), REQ_PICK_1CHANNEL_FILE)
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)) })

        val bytes = stagedBytes
        val infoTv = TextView(this).apply {
            setPadding(0, dp(10), 0, dp(8))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            if (bytes != null && bytes.isNotEmpty()) {
                val chunked = bytes.size > CHUNK_THRESHOLD_10MB
                val chunks = if (chunked) (bytes.size + MAX_CHUNK_4MB - 1) / MAX_CHUNK_4MB else 1
                setTextColor(Color.parseColor("#0F4C68"))
                setTypeface(typeface, Typeface.BOLD)
                text = "📄 $stagedName (${bytes.size / 1024} KB)\n" +
                    if (chunked) "🧩 Tệp > 10 MB: Tự cắt $chunks mảnh (<= 4 MB/mảnh)"
                    else "⚡ Tệp <= 10 MB: Đẩy nguyên tệp 1 lượt (không phân mảnh)"
            } else {
                setTextColor(Color.parseColor("#526873"))
                text = "Chưa chọn tệp tải lên."
            }
        }
        card.addView(infoTv)

        val chkBank = CheckBox(this).apply {
            text = "🏦 Đọc ghi sổ Sao kê Đa Ngân hàng Excel/CSV (MB · ACB · TCB · VCB...)"
            isChecked = stagedName.lowercase(Locale.US).let { it.endsWith(".xlsx") || it.endsWith(".xls") || it.endsWith(".csv") }
        }
        card.addView(chkBank)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val tvStage = TextView(this).apply {
            setTextColor(Color.parseColor("#007C92"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
        }
        card.addView(tvStage)

        val btnPush = makeBtn("🚀 ĐẨY LÊN 1 KÊNH UPLOAD (AI TỰ PHÂN LOẠI)", "#0E7A3E", "#FFFFFF") {
            val raw = stagedBytes ?: return@makeBtn
            executeOneChannelUpload(raw, stagedName, stagedMime, chkBank.isChecked, bar, tvStage)
        }.apply {
            isEnabled = bytes != null && bytes.isNotEmpty()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) }
        }
        card.addView(btnPush)
        bodyContainer.addView(card)
    }

    private fun stagePickedFile(uri: Uri) {
        progressTop.visibility = View.VISIBLE
        ioPool.execute {
            try {
                var name = "AnNguyen_Intake.bin"
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0) ?: name
                }
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val bos = ByteArrayOutputStream()
                contentResolver.openInputStream(uri)?.use { ins ->
                    val buf = ByteArray(16384)
                    var n: Int
                    while (ins.read(buf).also { n = it } != -1) {
                        bos.write(buf, 0, n)
                        if (bos.size() > 64 * 1024 * 1024) throw Exception("Tệp vượt giới hạn an toàn 64 MB.")
                    }
                }
                val arr = bos.toByteArray()
                runOnUiThread {
                    progressTop.visibility = View.GONE
                    stagedBytes = arr
                    stagedName = name
                    stagedMime = mime
                    renderCurrentTab()
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    progressTop.visibility = View.GONE
                    Toast.makeText(this, ex.message ?: "Không đọc được tệp.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun executeOneChannelUpload(raw: ByteArray, fName: String, fMime: String, isBank: Boolean, bar: ProgressBar, tvStage: TextView) {
        bar.visibility = View.VISIBLE
        bar.progress = 8
        tvStage.text = "⏳ Đang khởi tạo tải lên 1 Kênh..."
        ioPool.execute {
            try {
                val chunked = raw.size > CHUNK_THRESHOLD_10MB
                val totalChunks = if (chunked) (raw.size + MAX_CHUNK_4MB - 1) / MAX_CHUNK_4MB else 1
                val upId = "MUP96-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase(Locale.US)

                if (!chunked) {
                    val req = JSONObject().apply {
                        put("action", "apk96_upload_1channel")
                        put("account", session.userEmail)
                        put("sessionToken", session.sessionToken)
                        put("portalSessionToken", session.sessionToken)
                        put("activeEntity", activeEntity)
                        put("isChunked", false)
                        put("totalChunks", 1)
                        put("totalSizeBytes", raw.size)
                        put("fileName", fName)
                        put("mimeType", fMime)
                        put("preferBankStatementParser", isBank)
                        put("fileBase64", Base64.encodeToString(raw, Base64.NO_WRAP))
                    }
                    val res = StaffRpcClientV88.postRawPayload(this, req)
                    if (!res.optBoolean("ok", false)) throw Exception(res.optString("message", res.optString("error", "Máy chủ từ chối tệp tải lên.")))
                } else {
                    for (idx in 0 until totalChunks) {
                        val st = idx * MAX_CHUNK_4MB
                        val ed = minOf(raw.size, st + MAX_CHUNK_4MB)
                        val slice = raw.copyOfRange(st, ed)
                        val pct = 10 + (idx * 85 / totalChunks)
                        runOnUiThread {
                            bar.progress = pct
                            tvStage.text = "Đang tải mảnh 4 MB thứ ${idx + 1}/$totalChunks..."
                        }
                        val req = JSONObject().apply {
                            put("action", "apk96_upload_1channel")
                            put("account", session.userEmail)
                            put("sessionToken", session.sessionToken)
                            put("portalSessionToken", session.sessionToken)
                            put("activeEntity", activeEntity)
                            put("isChunked", true)
                            put("uploadSessionId", upId)
                            put("chunkIndex", idx)
                            put("totalChunks", totalChunks)
                            put("totalSizeBytes", raw.size)
                            put("fileName", fName)
                            put("mimeType", fMime)
                            put("chunkBase64", Base64.encodeToString(slice, Base64.NO_WRAP))
                        }
                        val res = StaffRpcClientV88.postRawPayload(this, req)
                        if (!res.optBoolean("ok", false)) throw Exception(res.optString("message", "Lỗi ghép mảnh thứ ${idx + 1}."))
                    }
                }
                V96VaultAndSyncManager.kickOffBackgroundSync(this, session, activeEntity)
                runOnUiThread {
                    stagedBytes = null
                    stagedName = ""
                    Toast.makeText(this, "✓ Đã nạp '$fName' vào 1 Kênh Upload thành công!", Toast.LENGTH_LONG).show()
                    renderCurrentTab()
                }
            } catch (ex: Exception) {
                val clean = StaffRpcClientV88.sanitizeMessage(ex.message ?: "Lỗi tải tệp lên 1 Kênh.")
                runOnUiThread {
                    tvStage.text = "❌ $clean"
                    Toast.makeText(this, clean, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /* ==================== TAB 2: XML -> BCTC & e-GP (DEM 30 NGAY) ==================== */

    private fun renderXmlBctcEgpTab(vault: StaffLocalVaultDbV96) {
        val snap = vault.loadSnapshot30d(session.userEmail, "XML_BCTC_EGP_$activeEntity")
        val ov = snap?.optJSONObject("bctcOverview")
        val nf = NumberFormat.getInstance(Locale("vi", "VN"))

        val head = makeCard()
        head.addView(makeTitle("📊 Liên kết XML ➔ BCTC Đa năm & e-GP (${entityLabel(activeEntity)})"))
        val avgRev = ov?.optLong("avgAnnualRevenueVnd", ov.optLong("latestRevenueVnd", 0L)) ?: 0L
        val cap = if (avgRev > 0L) Math.round(avgRev / 1.5) else 0L
        head.addView(TextView(this).apply {
            setPadding(0, dp(6), 0, 0)
            setTextColor(Color.parseColor("#13262F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.1f)
            text = if (avgRev > 0L) {
                "• Doanh thu thuần BCTC XML: ${nf.format(avgRev)} đ\n• Trần gói thầu e-GP đơn lẻ tham chiếu: ~${nf.format(cap)} đ"
            } else {
                "Kho đệm 30 ngày sẵn sàng. Thả tệp .xml BCTC HTKK hoặc Hóa đơn điện tử ở Tab '1 Kênh Upload' để tự động liên kết."
            }
        })
        bodyContainer.addView(head)

        val recs = snap?.optJSONArray("recentXmlRecords")
        if (recs != null) {
            for (i in 0 until recs.length()) {
                val r = recs.optJSONObject(i) ?: continue
                val fn = r.optString("fileName", "HoSo.xml")
                val partner = r.optString("partnerName")
                if (searchKeyword.isNotEmpty() && !(fn + " " + partner).contains(searchKeyword, ignoreCase = true)) continue
                val c = makeCard()
                c.addView(makeTitle("🔗 $fn"))
                c.addView(TextView(this).apply {
                    text = "${r.optString("routeCode")} · $partner · ${nf.format(r.optLong("amountVnd", 0L))} đ"
                    setTextColor(Color.parseColor("#526873"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                })
                bodyContainer.addView(c)
            }
        }
    }

    /* ==================== TAB 3: KHO WMS & QUAN TRI DB TAM 30 NGAY ==================== */

    private fun renderWmsAndVault30dTab(vault: StaffLocalVaultDbV96, mCnt: Int, sCnt: Int, bCnt: Int) {
        val vCard = makeCard()
        vCard.addView(makeTitle("🗂️ Cơ sở Dữ liệu Tạm Mã hóa AES-256-GCM & Cập nhật"))
        vCard.addView(TextView(this).apply {
            text = "• Mail công ty tải sẵn (vòng đời 15 ngày): $mCnt email\n" +
                "• Phân khu nghiệp vụ & Tệp lưu tạm (vòng đời 1 tháng / 30 ngày): $sCnt phân khu · $bCnt tệp\n" +
                "• Tự động kiểm tra bản mới chạy ngầm mỗi 4 tiếng (00h, 04h, 08h, 12h, 16h, 20h)."
            setTextColor(Color.parseColor("#13262F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6), 0, dp(8))
        })
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeBtn("🧹 Dọn mục hết hạn", "#0F4C68", "#FFFFFF") {
            val (dm, ds) = vault.purgeExpired15dAnd30d()
            Toast.makeText(this, "✓ Đã dọn $dm thư >15d & $ds mục >30d.", Toast.LENGTH_SHORT).show()
            renderCurrentTab()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) } })
        btnRow.addView(makeBtn("🔄 Kiểm tra cập nhật", "#007C92", "#FFFFFF") {
            AndroidOtaSelfUpdaterV88.checkUpdateInteractive(this, silentIfUpToDate = false)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
        vCard.addView(btnRow)
        bodyContainer.addView(vCard)

        val wms = vault.loadSnapshot30d(session.userEmail, "WMS_CATALOG_STOCK")
        val cat = wms?.optJSONArray("catalogBalances")
        if (cat != null && cat.length() > 0) {
            for (i in 0 until minOf(cat.length(), 80)) {
                val it = cat.optJSONObject(i) ?: continue
                val sku = it.optString("sku", it.optString("itemCode"))
                val nm = it.optString("itemName", it.optString("name"))
                if (searchKeyword.isNotEmpty() && !(sku + " " + nm).contains(searchKeyword, ignoreCase = true)) continue
                val c = makeCard()
                c.addView(makeTitle("🏷️ $sku — $nm"))
                c.addView(TextView(this).apply {
                    text = "Kho: ${it.optString("warehouseCode")} · Tồn: ${it.optDouble("onHandQty", 0.0)} ${it.optString("unit", "Cái")}"
                    setTextColor(Color.parseColor("#0E7A3E"))
                    setTypeface(typeface, Typeface.BOLD)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                })
                bodyContainer.addView(c)
            }
        }
    }

    private fun openFileViaProvider(file: java.io.File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val it = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(it)
        } catch (_: Exception) {
            Toast.makeText(this, "Đã lưu tạm 30 ngày: ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun entityLabel(code: String): String = if (code == "NAM_THANH") "Nam Thanh ⇄" else "An Nguyên ⇄"
    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun box(fillHex: String, radiusDp: Int, strokeHex: String = fillHex, strokeDp: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box("#FFFFFF", 11, "#D6E2E8", 1)
            setPadding(dp(13), dp(11), dp(13), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9)
            }
        }
    }

    private fun makeTitle(t: String): TextView {
        return TextView(this).apply {
            text = t
            setTextColor(Color.parseColor("#0F4C68"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f)
            setTypeface(typeface, Typeface.BOLD)
        }
    }

    private fun makeInfoCard(title: String, sub: String): LinearLayout {
        return makeCard().apply {
            addView(makeTitle(title))
            addView(TextView(this@CompanyMailAndHubV96Activity).apply {
                text = sub
                setTextColor(Color.parseColor("#526873"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.9f)
                setPadding(0, dp(4), 0, 0)
            })
        }
    }

    private fun makeBtn(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = box(bgHex, 8)
            setOnClickListener { onClick() }
        }
    }
}
