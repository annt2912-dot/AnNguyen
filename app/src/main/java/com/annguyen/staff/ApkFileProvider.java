package com.annguyen.staff;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * ContentProvider noi bo thuan Android SDK (0 phu thuoc AndroidX, sach quyen Ngan hang - v1.5.0 Build 9).
 * Phuc vu 3 luong trao doi tep an toan trong vung nho dem rieng cua ung dung:
 *   1) ota_staging/*.apk    : Cai dat ban cap nhat OTA da xac thuc SHA-256 + RSA-2048 (ANMAPK1).
 *   2) camera_staging/*.jpg : URI dem chup anh BBNT / Tem Serial qua ACTION_IMAGE_CAPTURE (0 can quyen CAMERA).
 *   3) shared_docs/*        : Chia se truc tiep Hop dong Word A4 (.docx), Bao cao (.csv/.xlsx), Ho so (.pdf/.zip)
 *                             sang Zalo / Gmail / Telegram ma KHONG xin quyen READ/WRITE_EXTERNAL_STORAGE.
 */
public class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = StaffConfig.PACKAGE_ID + ".fileprovider";

    private static final String[] DEFAULT_COLUMNS = new String[]{
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE
    };

    @Override
    public boolean onCreate() {
        return true;
    }

    public static Uri getUriForFile(Context ctx, File file) {
        if (ctx == null || file == null) {
            throw new IllegalArgumentException("Context or File must not be null.");
        }
        try {
            String cacheRoot = ctx.getCacheDir().getCanonicalPath();
            String filesRoot = ctx.getFilesDir().getCanonicalPath();
            String targetPath = file.getCanonicalPath();

            String relSegment;
            if (targetPath.startsWith(cacheRoot)) {
                String sub = targetPath.substring(cacheRoot.length());
                if (sub.startsWith(File.separator)) {
                    sub = sub.substring(1);
                }
                relSegment = "cache/" + sub.replace(File.separatorChar, '/');
            } else if (targetPath.startsWith(filesRoot)) {
                String sub = targetPath.substring(filesRoot.length());
                if (sub.startsWith(File.separator)) {
                    sub = sub.substring(1);
                }
                relSegment = "files/" + sub.replace(File.separatorChar, '/');
            } else {
                throw new IllegalArgumentException("File nam ngoai vung nho noi bo cua ung dung.");
            }

            Uri.Builder builder = new Uri.Builder()
                    .scheme("content")
                    .authority(AUTHORITY);
            for (String part : relSegment.split("/")) {
                if (!part.isEmpty()) {
                    builder.appendPath(part);
                }
            }
            return builder.build();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Khong phan giai duoc duong dan tep: " + ex.getMessage(), ex);
        }
    }

    public static Uri buildUriForFile(Context ctx, File file) {
        return getUriForFile(ctx, file);
    }

    public static Uri createTempCaptureUri(Context ctx, File file) {
        return getUriForFile(ctx, file);
    }

    public static Intent buildInstallIntent(Context ctx, File apkFile) {
        Uri apkUri = getUriForFile(ctx, apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
        }
        return intent;
    }

    /**
     * Luu mang byte (.docx / .pdf / .zip / .csv / .xlsx) vao cache/shared_docs va mo hop chia se Zalo / Email.
     */
    public static void writeAndShareDocument(
            Activity activity,
            String rawFileName,
            String mimeTypeOpt,
            byte[] dataBytes,
            String chooserTitleOpt) throws IOException {
        if (activity == null || dataBytes == null || dataBytes.length == 0) {
            throw new IOException("Dữ liệu tệp chia sẻ đang trống.");
        }
        String safeName = (rawFileName == null || rawFileName.trim().isEmpty())
                ? "TaiLieu_AnNguyen.docx"
                : rawFileName.trim().replaceAll("[\\\\/:*?\"<>|]+", "_");

        File shareDir = new File(activity.getCacheDir(), "shared_docs");
        if (!shareDir.exists() && !shareDir.mkdirs()) {
            throw new IOException("Không tạo được thư mục đệm chia sẻ tệp.");
        }

        // Don dep cac tep tam cu qua 24 gio de giu nhe bo nho may
        File[] oldFiles = shareDir.listFiles();
        if (oldFiles != null) {
            long cutoff = System.currentTimeMillis() - 24L * 3600L * 1000L;
            for (File old : oldFiles) {
                if (old.isFile() && old.lastModified() < cutoff) {
                    old.delete();
                }
            }
        }

        File outFile = new File(shareDir, safeName);
        FileOutputStream fos = new FileOutputStream(outFile);
        try {
            fos.write(dataBytes);
            fos.flush();
        } finally {
            try {
                fos.close();
            } catch (IOException ignored) {
            }
        }

        Uri contentUri = getUriForFile(activity, outFile);
        String resolvedMime = (mimeTypeOpt != null && !mimeTypeOpt.trim().isEmpty())
                ? mimeTypeOpt.trim()
                : guessMimeFromName(safeName);

        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType(resolvedMime);
        sendIntent.putExtra(Intent.EXTRA_SUBJECT, safeName);
        sendIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
        sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        String title = (chooserTitleOpt != null && !chooserTitleOpt.trim().isEmpty())
                ? chooserTitleOpt.trim()
                : ("Chia sẻ: " + safeName);
        Intent chooser = Intent.createChooser(sendIntent, title);
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(chooser);
    }

    private File resolveFileFromUri(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("Invalid URI or Provider Context.");
        }
        String path = uri.getPath();
        if (path == null || path.contains("..")) {
            throw new FileNotFoundException("Path traversal blocked.");
        }
        String clean = path.startsWith("/") ? path.substring(1) : path;
        File baseDir;
        String rel;
        if (clean.startsWith("cache/")) {
            baseDir = ctx.getCacheDir();
            rel = clean.substring("cache/".length());
        } else if (clean.startsWith("files/")) {
            baseDir = ctx.getFilesDir();
            rel = clean.substring("files/".length());
        } else {
            // Tuong thich nguoc voi duong dan ngan ota_staging/... cua ban v1.0 - v1.4
            baseDir = ctx.getCacheDir();
            rel = clean;
        }
        try {
            File candidate = new File(baseDir, rel);
            String baseCanon = baseDir.getCanonicalPath();
            String candCanon = candidate.getCanonicalPath();
            if (!candCanon.startsWith(baseCanon)) {
                throw new FileNotFoundException("Unauthorized path outside sandbox.");
            }
            return candidate;
        } catch (IOException ex) {
            throw new FileNotFoundException("Canonical resolution error.");
        }
    }

    private static String guessMimeFromName(String name) {
        String low = name == null ? "" : name.toLowerCase(Locale.US);
        if (low.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        if (low.endsWith(".docx")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (low.endsWith(".xlsx")) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }
        if (low.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (low.endsWith(".zip")) {
            return "application/zip";
        }
        if (low.endsWith(".csv")) {
            return "text/csv";
        }
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (low.endsWith(".png")) {
            return "image/png";
        }
        return "application/octet-stream";
    }

    @Override
    public Cursor query(
            Uri uri,
            String[] projection,
            String selection,
            String[] selectionArgs,
            String sortOrder) {
        File file;
        try {
            file = resolveFileFromUri(uri);
        } catch (FileNotFoundException ex) {
            return null;
        }
        String[] cols = (projection != null && projection.length > 0) ? projection : DEFAULT_COLUMNS;
        String[] outCols = new String[cols.length];
        Object[] outVals = new Object[cols.length];
        int count = 0;
        for (String col : cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) {
                outCols[count] = OpenableColumns.DISPLAY_NAME;
                outVals[count] = file.getName();
                count++;
            } else if (OpenableColumns.SIZE.equals(col)) {
                outCols[count] = OpenableColumns.SIZE;
                outVals[count] = file.exists() ? file.length() : 0L;
                count++;
            }
        }
        String[] trimmedCols = new String[count];
        Object[] trimmedVals = new Object[count];
        System.arraycopy(outCols, 0, trimmedCols, 0, count);
        System.arraycopy(outVals, 0, trimmedVals, 0, count);

        MatrixCursor cursor = new MatrixCursor(trimmedCols, 1);
        cursor.addRow(trimmedVals);
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        try {
            File f = resolveFileFromUri(uri);
            return guessMimeFromName(f.getName());
        } catch (FileNotFoundException ex) {
            return "application/octet-stream";
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolveFileFromUri(uri);
        int pfdMode = ParcelFileDescriptor.parseMode(mode);
        if ((pfdMode & ParcelFileDescriptor.MODE_WRITE_ONLY) != 0
                || (pfdMode & ParcelFileDescriptor.MODE_READ_WRITE) != 0) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
        }
        return ParcelFileDescriptor.open(file, pfdMode);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("ApkFileProvider does not support insert.");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        try {
            File f = resolveFileFromUri(uri);
            return (f.exists() && f.delete()) ? 1 : 0;
        } catch (FileNotFoundException ex) {
            return 0;
        }
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("ApkFileProvider does not support update.");
    }
}
