package com.annguyen.staff;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Trinh Doc HTML Co Lap An Toan, Mo Xem Dinh Kem Luu Tam 30 Ngay, Day 1 Kenh ERP
 * & Soan/Tra Loi/Chuyen Tiep Email Cong Ty (@annguyenmed.vn) (Phan 5.2 / Giai doan 5 - v2.0.0):
 * - Ghep cap 1:1 voi CompanyMailMobileActivity (Phan 5.1).
 * - Hien thi noi dung thu HTML + anh inline data:image (cid:) trong khung WebView tat JavaScript,
 *   chan tai mang ngoai, mo nhanh tu DB tam 15 ngay StaffLocalVaultDbV96.
 * - Mo xem & chia se tep dinh kem luu tam 1 thang (30 ngay) qua ResourceBlobCacheV96 + ApkFileProvider,
 *   hoac day thang dinh kem sang 1 Kenh Upload ERP de AI phan loai ngam & ghi so.
 * - Soan moi / Reply / Reply All / Forward kem Chu ky HTML ca nhan dong (An Nguyen / Nam Thanh),
 *   khoa chong tra loi dup 15 phut tren hop thu dung chung va tu luu Hang doi Ngoai tuyen khi mat song.
 * - Trinh Ban Giam doc phe duyet Email bao gia / hop dong / de xuat ngay tren dien thoai.
 */
final class CompanyMailDialogsV96 {

    private static final long MAX_COMPOSE_ATTACHMENT_BYTES = 8L * 1024L * 1024L;

    // Trang thai tep dinh kem dang chon trong hop thoai Soan thu hien tai
    private static final List<JSONObject> sPendingComposeAttachments = new ArrayList<JSONObject>();
    private static TextView sActiveComposeAttachmentLabel = null;

    private CompanyMailDialogsV96() {}

    // =========================================================================
    // 1. Trinh Doc Email HTML Co Lap An Toan + Dinh Kem 30 Ngay + 1 Kenh ERP
    // =========================================================================

    static void openEmailReaderDialog(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final String mailboxEmail,
            final String messageId,
            final String folder) {

        if (host == null || host.isFinishing() || sess == null) {
            return;
        }
        final boolean isEn = StaffConfig.isEnglish(host);
        final ExecutorService exec = host.getMailExecutor();
        final StaffLocalVaultDbV96 vault = StaffLocalVaultDbV96.getInstance(host);

        StaffLocalVaultDbV96.CachedMailMessage initialMsg =
                vault.loadSingleCachedMail15d(host, sess.account, mailboxEmail, messageId);

        if (initialMsg != null && !initialMsg.isRead) {
            vault.updateLocalMailFlags(sess.account, mailboxEmail, messageId, true, null, false);
            host.reloadLocalMailAndRenderInstantly(sess);
            markReadOnServerQuietly(host, exec, sess, mailboxEmail, messageId, folder, isEn);
        }

        final Dialog readerDialog = new Dialog(host, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CompanyMailMobileActivity.COLOR_BG);

        // Thanh dinh Trinh doc thu
        LinearLayout topBar = new LinearLayout(host);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(CompanyMailMobileActivity.COLOR_NAVY);
        topBar.setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(10));

        Button btnClose = new Button(host);
        btnClose.setAllCaps(false);
        btnClose.setText(isEn ? "← Close" : "← Đóng");
        btnClose.setTextColor(Color.WHITE);
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnClose.setTypeface(Typeface.DEFAULT_BOLD);
        btnClose.setBackground(host.roundedBox(Color.parseColor("#186182"), 8, Color.parseColor("#3B84A5"), 1));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                readerDialog.dismiss();
            }
        });
        topBar.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(34)));

        TextView tvTopBox = new TextView(host);
        tvTopBox.setText("  " + mailboxEmail);
        tvTopBox.setTextColor(Color.WHITE);
        tvTopBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        tvTopBox.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(tvTopBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean initialStarred = initialMsg != null && initialMsg.isStarred;
        final Button btnStar = new Button(host);
        btnStar.setAllCaps(false);
        btnStar.setText(initialStarred ? "⭐" : "☆");
        btnStar.setTextColor(CompanyMailMobileActivity.COLOR_GOLD);
        btnStar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        btnStar.setBackground(host.roundedBox(Color.parseColor("#186182"), 8, Color.parseColor("#3B84A5"), 1));
        btnStar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean nextStar = !"⭐".equals(btnStar.getText().toString());
                btnStar.setText(nextStar ? "⭐" : "☆");
                vault.updateLocalMailFlags(sess.account, mailboxEmail, messageId, null, nextStar, false);
                host.reloadLocalMailAndRenderInstantly(sess);
                toggleStarOnServerQuietly(host, exec, sess, mailboxEmail, messageId, folder, nextStar, isEn);
            }
        });
        topBar.addView(btnStar, new LinearLayout.LayoutParams(host.dp(42), host.dp(34)));
        root.addView(topBar);

        ScrollView sv = new ScrollView(host);
        LinearLayout contentBox = new LinearLayout(host);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(22));

        // The Thong tin Tieu de & Nguoi gui/nhan
        LinearLayout metaCard = new LinearLayout(host);
        metaCard.setOrientation(LinearLayout.VERTICAL);
        metaCard.setBackground(host.roundedBox(CompanyMailMobileActivity.COLOR_CARD, 11, Color.parseColor("#D6E2E8"), 1));
        metaCard.setPadding(host.dp(13), host.dp(11), host.dp(13), host.dp(11));

        final TextView tvSubj = new TextView(host);
        tvSubj.setTextColor(CompanyMailMobileActivity.COLOR_NAVY);
        tvSubj.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvSubj.setTypeface(Typeface.DEFAULT_BOLD);
        tvSubj.setText(initialMsg != null ? initialMsg.subject : (isEn ? "(Loading email...)" : "(Đang tải thư...)"));
        metaCard.addView(tvSubj);

        final TextView tvAddrs = new TextView(host);
        tvAddrs.setTextColor(CompanyMailMobileActivity.COLOR_TEXT_MUTED);
        tvAddrs.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.7f);
        tvAddrs.setPadding(0, host.dp(5), 0, 0);
        if (initialMsg != null) {
            tvAddrs.setText(buildHeaderAddressSummary(initialMsg, isEn));
        }
        metaCard.addView(tvAddrs);

        // Thanh Thao tac Nhanh: Tra loi | Tra loi tat ca | Chuyen tiep | Trinh BGD
        HorizontalScrollView hsvAct = new HorizontalScrollView(host);
        hsvAct.setHorizontalScrollBarEnabled(false);
        LinearLayout actBar = new LinearLayout(host);
        actBar.setOrientation(LinearLayout.HORIZONTAL);
        actBar.setPadding(0, host.dp(9), 0, 0);

        final StaffLocalVaultDbV96.CachedMailMessage[] liveMsgRef =
                new StaffLocalVaultDbV96.CachedMailMessage[]{initialMsg};

        if (canSendFromMailbox(host, mailboxEmail, sess)) {
            Button bReply = host.createSmallActionBtn(
                    isEn ? "↩️ Reply" : "↩️ Trả lời",
                    Color.parseColor("#ECFDF3"), CompanyMailMobileActivity.COLOR_SUCCESS);
            bReply.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    claimLockAndOpenReply(host, sess, liveMsgRef[0], "REPLY", isEn);
                }
            });
            addActionBtnWithGap(host, actBar, bReply);

            Button bReplyAll = host.createSmallActionBtn(
                    isEn ? "↩️ Reply All" : "↩️ Trả lời tất cả",
                    Color.parseColor("#EBF6F8"), CompanyMailMobileActivity.COLOR_TEAL);
            bReplyAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    claimLockAndOpenReply(host, sess, liveMsgRef[0], "REPLY_ALL", isEn);
                }
            });
            addActionBtnWithGap(host, actBar, bReplyAll);

            Button bForward = host.createSmallActionBtn(
                    isEn ? "↪️ Forward" : "↪️ Chuyển tiếp",
                    Color.parseColor("#EBF6F8"), CompanyMailMobileActivity.COLOR_NAVY);
            bForward.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (liveMsgRef[0] != null) {
                        openComposeOrReplyDialog(host, "FORWARD", liveMsgRef[0]);
                    }
                }
            });
            addActionBtnWithGap(host, actBar, bForward);
        }

        if (canSubmitBgdFromMailbox(host, mailboxEmail, sess)) {
            Button bSubmitBgd = host.createSmallActionBtn(
                    isEn ? "🏛️ Submit to BGD" : "🏛️ Trình BGĐ duyệt",
                    Color.parseColor("#FFFAEB"), CompanyMailMobileActivity.COLOR_WARN);
            bSubmitBgd.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (liveMsgRef[0] != null) {
                        promptSubmitEmailToBgdDialog(host, sess, liveMsgRef[0], isEn);
                    }
                }
            });
            addActionBtnWithGap(host, actBar, bSubmitBgd);
        }

        hsvAct.addView(actBar);
        metaCard.addView(hsvAct);
        contentBox.addView(metaCard);

        // Khu vuc Tep Dinh kem (Mo xem luu tam 30 ngay + Day 1 Kenh Upload ERP)
        final LinearLayout attachmentsHost = new LinearLayout(host);
        attachmentsHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpAtt = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpAtt.topMargin = host.dp(8);
        attachmentsHost.setLayoutParams(lpAtt);
        contentBox.addView(attachmentsHost);

        // Khung WebView HTML Co lap An toan (0 JS, 0 External Network, Ho tro data:image cid:)
        LinearLayout bodyCard = new LinearLayout(host);
        bodyCard.setOrientation(LinearLayout.VERTICAL);
        bodyCard.setBackground(host.roundedBox(CompanyMailMobileActivity.COLOR_CARD, 11, Color.parseColor("#D6E2E8"), 1));
        bodyCard.setPadding(host.dp(6), host.dp(6), host.dp(6), host.dp(6));
        LinearLayout.LayoutParams lpBody = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBody.topMargin = host.dp(8);
        bodyCard.setLayoutParams(lpBody);

        final WebView webBody = new WebView(host);
        WebSettings ws = webBody.getSettings();
        ws.setJavaScriptEnabled(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setBlockNetworkLoads(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        webBody.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }
        });
        bodyCard.addView(webBody, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentBox.addView(bodyCard);

        sv.addView(contentBox);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        readerDialog.setContentView(root);
        readerDialog.show();

        if (initialMsg != null && initialMsg.hasCachedBody) {
            renderBodyAndAttachmentsIntoReader(host, sess, initialMsg, webBody, attachmentsHost, isEn);
        } else {
            renderHtmlIntoSandboxedWebView(webBody, isEn
                    ? "<p style='color:#526873'>⏳ Loading email body & saving into 15-day local DB...</p>"
                    : "<p style='color:#526873'>⏳ Đang tải nội dung thư & lưu vào bộ đệm 15 ngày...</p>");
            exec.execute(new Runnable() {
                @Override
                public void run() {
                    JSONObject p = new JSONObject();
                    try {
                        p.put("mailboxEmail", mailboxEmail);
                        p.put("messageId", messageId);
                        p.put("folder", folder);
                    } catch (JSONException ignored) {}
                    final V96SyncAndUploadEngine.MailActionResult res =
                            V96SyncAndUploadEngine.executeCompanyMailAction(host, sess, "GET_DETAIL", p, isEn);
                    final StaffLocalVaultDbV96.CachedMailMessage fresh =
                            vault.loadSingleCachedMail15d(host, sess.account, mailboxEmail, messageId);
                    host.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (host.isFinishing() || !readerDialog.isShowing()) return;
                            if (fresh != null && fresh.hasCachedBody) {
                                liveMsgRef[0] = fresh;
                                tvSubj.setText(fresh.subject);
                                tvAddrs.setText(buildHeaderAddressSummary(fresh, isEn));
                                renderBodyAndAttachmentsIntoReader(host, sess, fresh, webBody, attachmentsHost, isEn);
                                host.reloadLocalMailAndRenderInstantly(sess);
                            } else {
                                renderHtmlIntoSandboxedWebView(webBody, "<p style='color:#B42318'>"
                                        + escapeHtml(res.message) + "</p>");
                            }
                        }
                    });
                }
            });
        }
    }

    private static void renderBodyAndAttachmentsIntoReader(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final StaffLocalVaultDbV96.CachedMailMessage msg,
            WebView webBody,
            LinearLayout attachmentsHost,
            final boolean isEn) {

        attachmentsHost.removeAllViews();
        JSONArray atts = msg.attachmentsArray;
        if (atts != null && atts.length() > 0) {
            LinearLayout attCard = new LinearLayout(host);
            attCard.setOrientation(LinearLayout.VERTICAL);
            attCard.setBackground(host.roundedBox(Color.parseColor("#F8FBFD"), 10, Color.parseColor("#BFD8E2"), 1));
            attCard.setPadding(host.dp(11), host.dp(9), host.dp(11), host.dp(9));

            TextView tvAttHead = new TextView(host);
            tvAttHead.setText(isEn
                    ? ("📎 Attachments (" + atts.length() + " · Cached 30 days once opened)")
                    : ("📎 Tệp đính kèm (" + atts.length() + " · Tự động lưu tạm 1 tháng khi mở xem)"));
            tvAttHead.setTextColor(CompanyMailMobileActivity.COLOR_NAVY);
            tvAttHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvAttHead.setTypeface(Typeface.DEFAULT_BOLD);
            attCard.addView(tvAttHead);

            for (int i = 0; i < atts.length(); i++) {
                JSONObject at = atts.optJSONObject(i);
                if (at == null) continue;
                final String attId = at.optString("attachmentId", String.valueOf(i));
                final String attName = at.optString("fileName", "attachment_" + i);
                final long sz = at.optLong("sizeBytes", 0L);

                String rKey = ResourceBlobCacheV96.buildMailAttachmentKey(msg.mailboxEmail, msg.messageId, attId);
                boolean cached30d = ResourceBlobCacheV96.getCachedMetadata30d(host, sess.account, rKey) != null;

                LinearLayout row = new LinearLayout(host);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, host.dp(7), 0, host.dp(3));

                TextView tvName = new TextView(host);
                String szStr = sz > 0L ? (" (" + Math.max(1L, sz / 1024L) + " KB)") : "";
                tvName.setText("• " + attName + szStr + (cached30d ? " · ⚡30d" : ""));
                tvName.setTextColor(CompanyMailMobileActivity.COLOR_TEXT_DARK);
                tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                tvName.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(tvName);

                LinearLayout bRow = new LinearLayout(host);
                bRow.setOrientation(LinearLayout.HORIZONTAL);
                bRow.setPadding(0, host.dp(4), 0, 0);

                Button btnOpen30d = host.createSmallActionBtn(
                        isEn ? "👁️ Open (30d Cache)" : "👁️ Mở xem (Lưu 30 ngày)",
                        Color.parseColor("#EBF6F8"), CompanyMailMobileActivity.COLOR_TEAL);
                btnOpen30d.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        downloadAndOpenAttachment30d(host, sess, msg.mailboxEmail, msg.messageId, attId, attName, isEn);
                    }
                });

                Button btnPush1Ch = host.createSmallActionBtn(
                        isEn ? "📥 Push ➔ 1-Channel ERP" : "📥 Đẩy ➔ 1 Kênh ERP",
                        Color.parseColor("#ECFDF3"), CompanyMailMobileActivity.COLOR_SUCCESS);
                btnPush1Ch.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pushAttachmentToOneChannelErp(host, sess, msg.mailboxEmail, msg.messageId, attId, attName, isEn);
                    }
                });

                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, host.dp(34), 1f);
                lp1.rightMargin = host.dp(6);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, host.dp(34), 1f);
                bRow.addView(btnOpen30d, lp1);
                bRow.addView(btnPush1Ch, lp2);
                row.addView(bRow);
                attCard.addView(row);
            }
            attachmentsHost.addView(attCard);
        }

        String html = msg.bodyHtml;
        if (html == null || html.trim().isEmpty()) {
            html = "<div style='white-space:pre-wrap;font-family:sans-serif;font-size:14px;color:#13262F'>"
                    + escapeHtml(msg.bodyText) + "</div>";
        }
        renderHtmlIntoSandboxedWebView(webBody, html);
    }

    private static void renderHtmlIntoSandboxedWebView(WebView webView, String rawBodyHtml) {
        String sanitized = (rawBodyHtml == null ? "" : rawBodyHtml)
                .replaceAll("(?is)<script[^>]*>.*?</script>", "")
                .replaceAll("(?i)\\son[a-z]+\\s*=", " data-blocked-ev=");
        String doc = "<!DOCTYPE html><html><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width, initial-scale=1.0'>"
                + "<style>body{font-family:-apple-system,Roboto,Arial,sans-serif;font-size:14px;line-height:1.5;color:#13262F;margin:8px;word-wrap:break-word;}img{max-width:100%;height:auto;}table{max-width:100%;overflow-x:auto;}</style>"
                + "</head><body>" + sanitized + "</body></html>";
        webView.loadDataWithBaseURL("about:blank", doc, "text/html", "UTF-8", null);
    }

    private static void downloadAndOpenAttachment30d(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final String mailboxEmail,
            final String messageId,
            final String attachmentId,
            final String fileName,
            final boolean isEn) {

        Toast.makeText(host, isEn ? "Opening attachment..." : "Đang mở tệp đính kèm...", Toast.LENGTH_SHORT).show();
        host.getMailExecutor().execute(new Runnable() {
            @Override
            public void run() {
                final V96SyncAndUploadEngine.ResourceFetchResult res =
                        V96SyncAndUploadEngine.fetchOrOpenResource30d(
                                host,
                                sess,
                                ResourceBlobCacheV96.buildMailAttachmentKey(mailboxEmail, messageId, attachmentId),
                                "",
                                true,
                                mailboxEmail,
                                messageId,
                                attachmentId,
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
                            Toast.makeText(host, res.message, Toast.LENGTH_LONG).show();
                            return;
                        }
                        try {
                            Intent openIntent = ApkFileProvider.buildOpenDocumentIntent(
                                    host, res.viewerFile, res.mimeType);
                            host.startActivity(openIntent);
                        } catch (ActivityNotFoundException | IOException noViewer) {
                            try {
                                Intent shareIntent = ApkFileProvider.buildShareDocumentIntent(
                                        host, res.viewerFile, res.mimeType, res.fileName);
                                host.startActivity(shareIntent);
                            } catch (IOException ioEx) {
                                Toast.makeText(host, res.message, Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                });
            }
        });
    }

    private static void pushAttachmentToOneChannelErp(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final String mailboxEmail,
            final String messageId,
            final String attachmentId,
            final String fileName,
            final boolean isEn) {

        Toast.makeText(host, isEn
                ? ("Pushing '" + fileName + "' to 1-Channel Hub...")
                : ("Đang đẩy '" + fileName + "' sang 1 Kênh Upload ERP..."), Toast.LENGTH_SHORT).show();
        host.getMailExecutor().execute(new Runnable() {
            @Override
            public void run() {
                JSONObject p = new JSONObject();
                try {
                    p.put("mailboxEmail", mailboxEmail);
                    p.put("messageId", messageId);
                    p.put("attachmentId", attachmentId);
                } catch (JSONException ignored) {}
                final V96SyncAndUploadEngine.MailActionResult res =
                        V96SyncAndUploadEngine.executeCompanyMailAction(
                                host, sess, "PUSH_ATTACHMENT_1CHANNEL", p, isEn);
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (host.isFinishing()) return;
                        Toast.makeText(host,
                                res.ok ? (isEn ? ("✓ Pushed '" + fileName + "' to 1-Channel AI Hub!")
                                        : ("✓ Đã đưa '" + fileName + "' vào 1 Kênh Upload để AI phân loại & ghi sổ!"))
                                        : res.message,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private static void promptSubmitEmailToBgdDialog(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final StaffLocalVaultDbV96.CachedMailMessage msg,
            final boolean isEn) {

        final EditText etProposal = new EditText(host);
        etProposal.setHint(isEn
                ? "Enter summary / proposal for Board of Directors..."
                : "Nhập tóm tắt đề xuất kính trình Ban Giám đốc phê duyệt...");
        etProposal.setMinLines(2);
        etProposal.setPadding(host.dp(14), host.dp(10), host.dp(14), host.dp(10));

        new AlertDialog.Builder(host)
                .setTitle(isEn ? "🏛️ Submit Email to BGD" : "🏛️ Trình Ban Giám đốc Phê duyệt")
                .setMessage(msg.subject)
                .setView(etProposal)
                .setPositiveButton(isEn ? "Submit" : "Gửi trình BGĐ", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String note = etProposal.getText().toString().trim();
                        host.getMailExecutor().execute(new Runnable() {
                            @Override
                            public void run() {
                                JSONObject p = new JSONObject();
                                try {
                                    p.put("mailboxEmail", msg.mailboxEmail);
                                    p.put("messageId", msg.messageId);
                                    p.put("subject", msg.subject);
                                    p.put("fromAddress", msg.fromAddress);
                                    p.put("proposalNote", note);
                                } catch (JSONException ignored) {}
                                final V96SyncAndUploadEngine.MailActionResult res =
                                        V96SyncAndUploadEngine.executeCompanyMailAction(
                                                host, sess, "SUBMIT_BGD", p, isEn);
                                if (res.ok && !res.queuedOffline) {
                                    V96SyncAndUploadEngine.syncSmartDeltaBundleV96(
                                            host, sess, sess.activeEntity, isEn);
                                }
                                host.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (host.isFinishing()) return;
                                        Toast.makeText(host, res.message, Toast.LENGTH_LONG).show();
                                        host.renderActiveTabContent(sess);
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(isEn ? "Cancel" : "Hủy", null)
                .show();
    }

    // =========================================================================
    // 2. Soan Thu / Reply / Forward + Khoa Chong Tra Loi Dup 15 Phut + Chu Ky Dong
    // =========================================================================

    private static void claimLockAndOpenReply(
            final CompanyMailMobileActivity host,
            final SecureSessionStore.StaffSession sess,
            final StaffLocalVaultDbV96.CachedMailMessage origMsg,
            final String mode,
            final boolean isEn) {
        if (origMsg == null) return;
        host.getMailExecutor().execute(new Runnable() {
            @Override
            public void run() {
                JSONObject p = new JSONObject();
                try {
                    p.put("mailboxEmail", origMsg.mailboxEmail);
                    p.put("messageId", origMsg.messageId);
                } catch (JSONException ignored) {}
                final V96SyncAndUploadEngine.MailActionResult lockRes =
                        V96SyncAndUploadEngine.executeCompanyMailAction(
                                host, sess, "CLAIM_REPLY_LOCK", p, isEn);
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (host.isFinishing()) return;
                        if (!lockRes.ok && "ALREADY_CLAIMED_BY_COLLEAGUE".equalsIgnoreCase(lockRes.errorCode)) {
                            new AlertDialog.Builder(host)
                                    .setTitle(isEn ? "⚠️ Colleague Replying" : "⚠️ Cảnh báo Trả lời Đúp")
                                    .setMessage(lockRes.message)
                                    .setPositiveButton(isEn ? "Compose Anyway" : "Vẫn mở soạn thư", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            openComposeOrReplyDialog(host, mode, origMsg);
                                        }
                                    })
                                    .setNegativeButton(isEn ? "Cancel" : "Đóng", null)
                                    .show();
                            return;
                        }
                        openComposeOrReplyDialog(host, mode, origMsg);
                    }
                });
            }
        });
    }

    static void openComposeOrReplyDialog(
            final CompanyMailMobileActivity host,
            final String mode,
            final StaffLocalVaultDbV96.CachedMailMessage origMsg) {

        if (host == null || host.isFinishing()) return;
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(host);
        if (sess == null) return;
        final boolean isEn = StaffConfig.isEnglish(host);

        List<String> sendableBoxes = getSendableMailboxesForUser(host, sess);
        if (sendableBoxes.isEmpty()) {
            Toast.makeText(host, isEn
                    ? "You do not have send permission on assigned mailboxes."
                    : "Tài khoản chưa được cấp quyền gửi thư đi từ hộp thư @annguyenmed.vn.", Toast.LENGTH_LONG).show();
            return;
        }

        sPendingComposeAttachments.clear();
        String curSelectedBox = host.getSelectedMailbox();
        String initialFromBox = (origMsg != null && sendableBoxes.contains(origMsg.mailboxEmail))
                ? origMsg.mailboxEmail
                : (!"ALL".equalsIgnoreCase(curSelectedBox) && sendableBoxes.contains(curSelectedBox)
                ? curSelectedBox : sendableBoxes.get(0));

        final String[] chosenFromBox = new String[]{initialFromBox};
        final String[] chosenBrandEntity = new String[]{sess.activeEntity};

        final Dialog dlg = new Dialog(host, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CompanyMailMobileActivity.COLOR_BG);

        // Thanh dinh Soan thu
        LinearLayout top = new LinearLayout(host);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(CompanyMailMobileActivity.COLOR_NAVY);
        top.setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(10));

        Button bCancel = new Button(host);
        bCancel.setAllCaps(false);
        bCancel.setText(isEn ? "Cancel" : "Hủy");
        bCancel.setTextColor(Color.WHITE);
        bCancel.setBackground(host.roundedBox(Color.parseColor("#186182"), 8, Color.parseColor("#3B84A5"), 1));
        bCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sActiveComposeAttachmentLabel = null;
                dlg.dismiss();
            }
        });
        top.addView(bCancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(34)));

        TextView tvTitle = new TextView(host);
        String tStr = "FORWARD".equals(mode) ? (isEn ? "  ↪️ Forward" : "  ↪️ Chuyển tiếp")
                : ("NEW".equals(mode) ? (isEn ? "  ✍️ New Email" : "  ✍️ Soạn thư mới")
                : (isEn ? "  ↩️ Reply" : "  ↩️ Trả lời thư"));
        tvTitle.setText(tStr);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button bSend = new Button(host);
        bSend.setAllCaps(false);
        bSend.setText(isEn ? "🚀 Send" : "🚀 Gửi ngay");
        bSend.setTextColor(Color.WHITE);
        bSend.setTypeface(Typeface.DEFAULT_BOLD);
        bSend.setBackground(host.roundedBox(CompanyMailMobileActivity.COLOR_SUCCESS, 8, Color.parseColor("#6CE9A6"), 1));
        top.addView(bSend, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(36)));
        root.addView(top);

        ScrollView sv = new ScrollView(host);
        LinearLayout form = new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(24));

        // Chon Hop thu Gui di
        final Button btnFromPicker = host.createSmallActionBtn(
                (isEn ? "From: " : "Gửi từ: ") + chosenFromBox[0] + " ▾",
                Color.WHITE, CompanyMailMobileActivity.COLOR_NAVY);
        final List<String> finalSendable = sendableBoxes;
        btnFromPicker.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String[] arr = finalSendable.toArray(new String[0]);
                new AlertDialog.Builder(host)
                        .setTitle(isEn ? "Send From Mailbox" : "Chọn Hộp thư Gửi đi")
                        .setItems(arr, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int idx) {
                                chosenFromBox[0] = arr[idx];
                                btnFromPicker.setText((isEn ? "From: " : "Gửi từ: ") + arr[idx] + " ▾");
                            }
                        })
                        .show();
            }
        });
        form.addView(btnFromPicker, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(38)));

        // Chon Phap nhan gan Chu ky HTML Ca nhan dong (An Nguyen <-> Nam Thanh)
        final Button btnSigBrand = host.createSmallActionBtn(
                (isEn ? "Signature: " : "Chữ ký pháp nhân: ") + LegalInfo.getEntityShortName(chosenBrandEntity[0]) + " ⇄",
                Color.parseColor("#F0FAFC"), CompanyMailMobileActivity.COLOR_TEAL);
        LinearLayout.LayoutParams lpSig = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(36));
        lpSig.topMargin = host.dp(6);
        btnSigBrand.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chosenBrandEntity[0] = LegalInfo.ENTITY_CODE_AN_NGUYEN.equals(chosenBrandEntity[0])
                        ? LegalInfo.ENTITY_CODE_NAM_THANH : LegalInfo.ENTITY_CODE_AN_NGUYEN;
                btnSigBrand.setText((isEn ? "Signature: " : "Chữ ký pháp nhân: ")
                        + LegalInfo.getEntityShortName(chosenBrandEntity[0]) + " ⇄");
            }
        });
        form.addView(btnSigBrand, lpSig);

        final EditText etTo = createFormInput(host, isEn ? "To (recipient@domain.com)" : "Người nhận (To: email@...)");
        etTo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final EditText etCc = createFormInput(host, isEn ? "Cc (optional)" : "Đồng kính gửi (Cc - không bắt buộc)");
        etCc.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final EditText etSubject = createFormInput(host, isEn ? "Subject" : "Tiêu đề thư");

        if (origMsg != null) {
            if ("REPLY".equals(mode) || "REPLY_ALL".equals(mode)) {
                etTo.setText(extractCleanEmailAddr(origMsg.fromAddress));
                if ("REPLY_ALL".equals(mode) && !origMsg.ccAddress.isEmpty()) {
                    etCc.setText(origMsg.ccAddress);
                }
                String s = origMsg.subject;
                etSubject.setText(s.toLowerCase(Locale.US).startsWith("re:") ? s : ("Re: " + s));
            } else if ("FORWARD".equals(mode)) {
                String s = origMsg.subject;
                etSubject.setText(s.toLowerCase(Locale.US).startsWith("fwd:") ? s : ("Fwd: " + s));
            }
        }
        form.addView(etTo);
        form.addView(etCc);
        form.addView(etSubject);

        // Thanh Dinh kem Tep khi Soan thu
        LinearLayout attBar = new LinearLayout(host);
        attBar.setOrientation(LinearLayout.HORIZONTAL);
        attBar.setGravity(Gravity.CENTER_VERTICAL);
        attBar.setPadding(0, host.dp(8), 0, host.dp(4));

        Button btnPickFile = host.createSmallActionBtn(
                isEn ? "📎 Attach File" : "📎 Đính kèm tệp",
                Color.WHITE, CompanyMailMobileActivity.COLOR_TEAL);
        btnPickFile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.setType("*/*");
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                host.startActivityForResult(
                        Intent.createChooser(pick, isEn ? "Select attachment" : "Chọn tệp đính kèm"),
                        CompanyMailMobileActivity.REQ_PICK_COMPOSE_ATTACHMENT
                );
            }
        });
        attBar.addView(btnPickFile, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(34)));

        sActiveComposeAttachmentLabel = new TextView(host);
        sActiveComposeAttachmentLabel.setTextColor(CompanyMailMobileActivity.COLOR_TEXT_MUTED);
        sActiveComposeAttachmentLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f);
        sActiveComposeAttachmentLabel.setPadding(host.dp(8), 0, 0, 0);
        sActiveComposeAttachmentLabel.setText("FORWARD".equals(mode) && origMsg != null && origMsg.hasAttachments
                ? (isEn ? "Includes original attachments" : "Tự kèm tệp gốc của thư chuyển tiếp")
                : (isEn ? "No extra files" : "Chưa đính thêm tệp"));
        attBar.addView(sActiveComposeAttachmentLabel);
        form.addView(attBar);

        final EditText etBody = new EditText(host);
        etBody.setHint(isEn
                ? "Write email content here (personal corporate HTML signature is appended automatically)..."
                : "Nhập nội dung email tại đây (hệ thống tự động gắn chữ ký HTML cá nhân theo pháp nhân đã chọn)...");
        etBody.setMinLines(8);
        etBody.setGravity(Gravity.TOP | Gravity.START);
        etBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.4f);
        etBody.setTextColor(CompanyMailMobileActivity.COLOR_TEXT_DARK);
        etBody.setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(10));
        etBody.setBackground(host.roundedBox(Color.WHITE, 10, Color.parseColor("#CBD8E0"), 1));
        LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpB.topMargin = host.dp(6);
        form.addView(etBody, lpB);

        sv.addView(form);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bSend.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String toVal = etTo.getText().toString().trim();
                final String ccVal = etCc.getText().toString().trim();
                final String subjVal = etSubject.getText().toString().trim();
                final String bodyVal = etBody.getText().toString().trim();

                if (toVal.isEmpty() || !toVal.contains("@")) {
                    Toast.makeText(host,
                            isEn ? "Please enter a valid recipient email." : "Vui lòng nhập địa chỉ email người nhận hợp lệ.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (subjVal.isEmpty()) {
                    Toast.makeText(host,
                            isEn ? "Please enter email subject." : "Vui lòng nhập tiêu đề email.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }

                bSend.setEnabled(false);
                bSend.setText(isEn ? "⏳ Sending..." : "⏳ Đang gửi...");

                final JSONArray attArr = new JSONArray();
                for (JSONObject aObj : sPendingComposeAttachments) {
                    attArr.put(aObj);
                }

                host.getMailExecutor().execute(new Runnable() {
                    @Override
                    public void run() {
                        String actionCode = "FORWARD".equals(mode) ? "FORWARD"
                                : ("REPLY_ALL".equals(mode) ? "REPLY_ALL" : "SEND_OR_REPLY");
                        JSONObject p = new JSONObject();
                        try {
                            p.put("mailboxEmail", chosenFromBox[0]);
                            p.put("messageId", origMsg != null ? origMsg.messageId : "");
                            p.put("to", toVal);
                            p.put("cc", ccVal);
                            p.put("subject", subjVal);
                            p.put("bodyText", bodyVal);
                            p.put("signatureEntity", chosenBrandEntity[0]);
                            p.put("appendPersonalSignature", true);
                            p.put("includeOriginalAttachments", "FORWARD".equals(mode));
                            if (attArr.length() > 0) {
                                p.put("attachments", attArr);
                            }
                        } catch (JSONException ignored) {}

                        final V96SyncAndUploadEngine.MailActionResult res =
                                V96SyncAndUploadEngine.executeCompanyMailAction(
                                        host, sess, actionCode, p, isEn);
                        host.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (host.isFinishing()) return;
                                bSend.setEnabled(true);
                                bSend.setText(isEn ? "🚀 Send" : "🚀 Gửi ngay");
                                if (res.sessionRevoked) {
                                    dlg.dismiss();
                                    host.redirectToAuth(true, res.message);
                                    return;
                                }
                                if (res.ok) {
                                    sActiveComposeAttachmentLabel = null;
                                    dlg.dismiss();
                                    Toast.makeText(host,
                                            res.queuedOffline ? res.message
                                                    : (isEn ? ("✓ Email sent via " + chosenFromBox[0])
                                                    : ("✓ Đã gửi email thành công từ " + chosenFromBox[0])),
                                            Toast.LENGTH_LONG).show();
                                    if (!res.queuedOffline) {
                                        host.triggerMailPrefetch15d(false, false);
                                    }
                                } else {
                                    Toast.makeText(host, res.message, Toast.LENGTH_LONG).show();
                                }
                            }
                        });
                    }
                });
            }
        });

        dlg.setContentView(root);
        dlg.show();
    }

    static void handlePickedComposeAttachment(
            final CompanyMailMobileActivity host,
            ExecutorService executor,
            final Uri uri) {
        if (host == null || executor == null || uri == null) return;
        final boolean isEn = StaffConfig.isEnglish(host);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = V96SyncAndUploadEngine.queryDisplayNameFromUri(host, uri);
                    String mime = host.getContentResolver().getType(uri);
                    if (mime == null || mime.trim().isEmpty()) {
                        mime = ApkFileProvider.guessMimeTypeFromFileName(name);
                    }
                    byte[] raw = V96SyncAndUploadEngine.readBytesFromContentUri(
                            host, uri, MAX_COMPOSE_ATTACHMENT_BYTES);
                    final JSONObject att = new JSONObject();
                    att.put("fileName", name);
                    att.put("mimeType", mime);
                    att.put("sizeBytes", raw.length);
                    att.put("base64", Base64.encodeToString(raw, Base64.NO_WRAP));
                    host.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            sPendingComposeAttachments.add(att);
                            if (sActiveComposeAttachmentLabel != null) {
                                sActiveComposeAttachmentLabel.setText(isEn
                                        ? ("Attached " + sPendingComposeAttachments.size() + " file(s)")
                                        : ("Đã đính kèm " + sPendingComposeAttachments.size() + " tệp"));
                            }
                        }
                    });
                } catch (IOException | JSONException ex) {
                    host.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(host,
                                    isEn ? "Attachment exceeds 8 MB direct email limit."
                                            : "Tệp đính kèm vượt giới hạn 8 MB gửi mail trực tiếp.",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        });
    }

    // =========================================================================
    // 3. Internal Sync & Formatting Helpers
    // =========================================================================

    private static void markReadOnServerQuietly(
            final CompanyMailMobileActivity host,
            ExecutorService exec,
            final SecureSessionStore.StaffSession sess,
            final String box,
            final String msgId,
            final String folder,
            final boolean isEn) {
        exec.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject p = new JSONObject();
                try {
                    p.put("mailboxEmail", box);
                    p.put("messageId", msgId);
                    p.put("folder", folder);
                    p.put("isRead", true);
                } catch (JSONException ignored) {}
                V96SyncAndUploadEngine.executeCompanyMailAction(host, sess, "UPDATE_FLAGS", p, isEn);
            }
        });
    }

    private static void toggleStarOnServerQuietly(
            final CompanyMailMobileActivity host,
            ExecutorService exec,
            final SecureSessionStore.StaffSession sess,
            final String box,
            final String msgId,
            final String folder,
            final boolean starred,
            final boolean isEn) {
        exec.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject p = new JSONObject();
                try {
                    p.put("mailboxEmail", box);
                    p.put("messageId", msgId);
                    p.put("folder", folder);
                    p.put("isStarred", starred);
                } catch (JSONException ignored) {}
                V96SyncAndUploadEngine.executeCompanyMailAction(host, sess, "UPDATE_FLAGS", p, isEn);
            }
        });
    }

    private static List<String> getSendableMailboxesForUser(
            CompanyMailMobileActivity host,
            SecureSessionStore.StaffSession sess) {
        List<String> out = new ArrayList<String>();
        for (StaffLocalVaultDbV96.AssignedMailboxItem item : host.getAssignedMailboxes()) {
            if (item.canSend || sess.canApproveBgd()) {
                out.add(item.mailboxEmail);
            }
        }
        return out;
    }

    private static boolean canSendFromMailbox(
            CompanyMailMobileActivity host,
            String mailboxEmail,
            SecureSessionStore.StaffSession sess) {
        if (sess.canApproveBgd()) return true;
        for (StaffLocalVaultDbV96.AssignedMailboxItem item : host.getAssignedMailboxes()) {
            if (item.mailboxEmail.equalsIgnoreCase(mailboxEmail)) {
                return item.canSend;
            }
        }
        return false;
    }

    private static boolean canSubmitBgdFromMailbox(
            CompanyMailMobileActivity host,
            String mailboxEmail,
            SecureSessionStore.StaffSession sess) {
        if (sess.canApproveBgd()) return true;
        for (StaffLocalVaultDbV96.AssignedMailboxItem item : host.getAssignedMailboxes()) {
            if (item.mailboxEmail.equalsIgnoreCase(mailboxEmail)) {
                return item.canSubmitBgd;
            }
        }
        return true;
    }

    private static String extractCleanEmailAddr(String rawFrom) {
        if (rawFrom == null) return "";
        int lt = rawFrom.indexOf('<');
        int gt = rawFrom.indexOf('>');
        if (lt >= 0 && gt > lt) {
            return rawFrom.substring(lt + 1, gt).trim();
        }
        return rawFrom.trim();
    }

    private static String buildHeaderAddressSummary(StaffLocalVaultDbV96.CachedMailMessage m, boolean isEn) {
        StringBuilder sb = new StringBuilder();
        sb.append(isEn ? "From: " : "Từ: ").append(m.fromAddress);
        if (!m.toAddress.isEmpty()) {
            sb.append("\n").append(isEn ? "To: " : "Tới: ").append(m.toAddress);
        }
        if (!m.ccAddress.isEmpty()) {
            sb.append("\nCc: ").append(m.ccAddress);
        }
        if (!m.dateDisplay.isEmpty()) {
            sb.append("\n").append(isEn ? "Date: " : "Thời gian: ").append(m.dateDisplay);
        }
        return sb.toString();
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static EditText createFormInput(CompanyMailMobileActivity host, String hint) {
        EditText et = new EditText(host);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        et.setTextColor(CompanyMailMobileActivity.COLOR_TEXT_DARK);
        et.setPadding(host.dp(11), host.dp(8), host.dp(11), host.dp(8));
        et.setBackground(host.roundedBox(Color.WHITE, 9, Color.parseColor("#CBD8E0"), 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, host.dp(41));
        lp.topMargin = host.dp(6);
        et.setLayoutParams(lp);
        return et;
    }

    private static void addActionBtnWithGap(CompanyMailMobileActivity host, LinearLayout row, Button btn) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(34));
        lp.rightMargin = host.dp(6);
        row.addView(btn, lp);
    }
}
