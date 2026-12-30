package com.annguyen.staff;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * ContentProvider thuan Android SDK goc (v2.0.0 - 0 thu vien ngoai, sach RASP Ngan hang):
 * 1) Nhanh /ota_apk/*.apk         : Chi doc (READ-ONLY) phuc vu cai de cap nhat phien ban an toan.
 * 2) Nhanh /camera_capture/*.jpg  : Vung dem cap quyen ghi URI 1 lan cho Camera he thong chup chung tu.
 * 3) Nhanh /viewer_temp/*         : Chi doc (READ-ONLY) phuc vu mo xem tuc thi & chia se Zalo/Email
 *    cac tai nguyen da giai ma tu kho luu tam 30 ngay (PDF, Word, Excel, XML, Anh, EML...)
 *    ma khong can xin quyen READ/WRITE_EXTERNAL_STORAGE.
 */
public final class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.annguyen.staff.apkprovider";
    public static final String OTA_SUBDIR = "ota_apk";
    public static final String CAMERA_SUBDIR = "camera_capture";
    public static final String VIEWER_SUBDIR = "viewer_temp";

    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String JPEG_MIME = "image/jpeg";

    // =========================================================================
    // 1. OTA APK Staging Helpers (Strictly Read-Only)
    // =========================================================================
    public static File getOtaStagingDir(Context ctx) {
        File dir = new File(ctx.getCacheDir(), OTA_SUBDIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static void cleanOldStagedApks(Context ctx, String keepFileName) {
        File dir = getOtaStagingDir(ctx);
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f != null && f.isFile()) {
                if (keepFileName == null || !keepFileName.equals(f.getName())) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    public static Uri buildUriForApkFile(Context ctx, File apkFile) throws IOException {
        File stagingRoot = getOtaStagingDir(ctx).getCanonicalFile();
        File target = apkFile.getCanonicalFile();
        String rootPrefix = stagingRoot.getPath() + File.separator;
        if (!target.getPath().startsWith(rootPrefix)) {
            throw new SecurityException("APK file outside safe staging directory.");
        }
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(OTA_SUBDIR)
                .appendPath(target.getName())
                .build();
    }

    public static Intent buildInstallApkIntent(Context ctx, File apkFile) throws IOException {
        Uri contentUri = buildUriForApkFile(ctx, apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(contentUri, APK_MIME);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    // =========================================================================
    // 2. System Camera Voucher Capture Helpers
    // =========================================================================
    public static File getCameraCaptureDir(Context ctx) {
        File dir = new File(ctx.getCacheDir(), CAMERA_SUBDIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static void cleanTempCameraPhotos(Context ctx, String keepFileName) {
        File dir = getCameraCaptureDir(ctx);
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f != null && f.isFile()) {
                if (keepFileName == null || !keepFileName.equals(f.getName())) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    public static File createTempCameraPhotoFile(Context ctx) throws IOException {
        File dir = getCameraCaptureDir(ctx);
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File target = new File(dir, "ANM_CAM_" + stamp + ".jpg");
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        target.createNewFile();
        return target;
    }

    public static Uri buildUriForCameraPhoto(Context ctx, File photoFile) throws IOException {
        File camRoot = getCameraCaptureDir(ctx).getCanonicalFile();
        File target = photoFile.getCanonicalFile();
        String rootPrefix = camRoot.getPath() + File.separator;
        if (!target.getPath().startsWith(rootPrefix)) {
            throw new SecurityException("Camera file outside safe capture directory.");
        }
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(CAMERA_SUBDIR)
                .appendPath(target.getName())
                .build();
    }

    public static Intent buildSystemCameraCaptureIntent(Context ctx, File tempPhotoFile) throws IOException {
        Uri photoUri = buildUriForCameraPhoto(ctx, tempPhotoFile);
        Intent captureIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        captureIntent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
        captureIntent.setClipData(ClipData.newRawUri("AnNguyenVoucherCapture", photoUri));
        captureIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return captureIntent;
    }

    // =========================================================================
    // 3. 30-Day Cached Resource Viewer & Share Helpers (Strictly Read-Only)
    // =========================================================================
    public static File getViewerTempDir(Context ctx) {
        File dir = new File(ctx.getCacheDir(), VIEWER_SUBDIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static void cleanExpiredViewerTempFiles(Context ctx, long maxAgeMs) {
        if (ctx == null) return;
        File dir = getViewerTempDir(ctx);
        File[] list = dir.listFiles();
        if (list == null) return;
        long now = System.currentTimeMillis();
        for (File f : list) {
            if (f != null && f.isFile()) {
                if (maxAgeMs <= 0L || (now - f.lastModified()) >= maxAgeMs) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    public static String guessMimeTypeFromFileName(String fileName) {
        String low = (fileName == null ? "" : fileName.trim().toLowerCase(Locale.US));
        if (low.endsWith(".pdf")) return "application/pdf";
        if (low.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (low.endsWith(".doc")) return "application/msword";
        if (low.endsWith(".xlsx") || low.endsWith(".xlsm")) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }
        if (low.endsWith(".xls")) return "application/vnd.ms-excel";
        if (low.endsWith(".csv")) return "text/csv";
        if (low.endsWith(".xml")) return "text/xml";
        if (low.endsWith(".html") || low.endsWith(".htm")) return "text/html";
        if (low.endsWith(".txt") || low.endsWith(".lic")) return "text/plain";
        if (low.endsWith(".eml")) return "message/rfc822";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return JPEG_MIME;
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".zip")) return "application/zip";
        return "application/octet-stream";
    }

    public static Uri buildUriForViewerFile(Context ctx, File viewerFile) throws IOException {
        File viewerRoot = getViewerTempDir(ctx).getCanonicalFile();
        File target = viewerFile.getCanonicalFile();
        String rootPrefix = viewerRoot.getPath() + File.separator;
        if (!target.getPath().startsWith(rootPrefix)) {
            throw new SecurityException("Viewer file outside safe scoped directory.");
        }
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(VIEWER_SUBDIR)
                .appendPath(target.getName())
                .build();
    }

    public static Intent buildOpenDocumentIntent(Context ctx, File viewerFile, String explicitMime) throws IOException {
        Uri uri = buildUriForViewerFile(ctx, viewerFile);
        String mime = (explicitMime == null || explicitMime.trim().isEmpty())
                ? guessMimeTypeFromFileName(viewerFile.getName())
                : explicitMime.trim();
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mime);
        intent.setClipData(ClipData.newRawUri(viewerFile.getName(), uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    public static Intent buildShareDocumentIntent(Context ctx, File viewerFile, String explicitMime, String chooserTitle)
            throws IOException {
        Uri uri = buildUriForViewerFile(ctx, viewerFile);
        String mime = (explicitMime == null || explicitMime.trim().isEmpty())
                ? guessMimeTypeFromFileName(viewerFile.getName())
                : explicitMime.trim();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri(viewerFile.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(send, chooserTitle == null ? viewerFile.getName() : chooserTitle);
    }

    // =========================================================================
    // 4. ContentProvider Implementation with Path-Traversal Guard
    // =========================================================================
    @Override
    public boolean onCreate() {
        return true;
    }

    private String extractSubdir(Uri uri) {
        if (uri == null) return "";
        List<String> segs = uri.getPathSegments();
        return (segs != null && segs.size() == 2) ? segs.get(0) : "";
    }

    private File resolveSafeScopedFile(Uri uri, boolean allowNonExistentCameraTarget) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("Missing Context or URI.");
        }
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2) {
            throw new FileNotFoundException("Malformed ContentProvider URI path.");
        }
        String subdir = segs.get(0);
        String fileName = segs.get(1);
        if (fileName == null || fileName.trim().isEmpty()
                || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            throw new FileNotFoundException("Invalid file name.");
        }

        String lower = fileName.toLowerCase(Locale.US);
        boolean isOta = OTA_SUBDIR.equals(subdir);
        boolean isCam = CAMERA_SUBDIR.equals(subdir);
        boolean isViewer = VIEWER_SUBDIR.equals(subdir);
        if (!isOta && !isCam && !isViewer) {
            throw new FileNotFoundException("Unsupported provider scope.");
        }
        if (isOta && !lower.endsWith(".apk")) {
            throw new FileNotFoundException("Invalid APK file extension.");
        }
        if (isCam && !(lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
            throw new FileNotFoundException("Invalid camera image extension.");
        }
        if (isViewer && lower.endsWith(".apk")) {
            throw new FileNotFoundException("APK packages are not served from viewer scope.");
        }

        try {
            File baseDir = isCam
                    ? getCameraCaptureDir(ctx).getCanonicalFile()
                    : (isViewer ? getViewerTempDir(ctx).getCanonicalFile() : getOtaStagingDir(ctx).getCanonicalFile());
            File candidate = new File(baseDir, fileName).getCanonicalFile();
            String rootPrefix = baseDir.getPath() + File.separator;
            if (!candidate.getPath().startsWith(rootPrefix)) {
                throw new FileNotFoundException("Blocked path traversal outside scoped cache.");
            }
            if (!candidate.exists()) {
                if (isCam && allowNonExistentCameraTarget) {
                    //noinspection ResultOfMethodCallIgnored
                    candidate.createNewFile();
                } else {
                    throw new FileNotFoundException("Cached file does not exist.");
                }
            }
            return candidate;
        } catch (IOException ioEx) {
            throw new FileNotFoundException("Path resolution error.");
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        boolean camTarget = CAMERA_SUBDIR.equals(extractSubdir(uri));
        String cleanMode = (mode == null || mode.isEmpty()) ? "r" : mode;
        if (!camTarget) {
            if (!"r".equals(cleanMode)) {
                throw new SecurityException("Provider scope is strictly read-only.");
            }
            File safeReadOnly = resolveSafeScopedFile(uri, false);
            return ParcelFileDescriptor.open(safeReadOnly, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        boolean wantsWrite = cleanMode.contains("w");
        File safePhoto = resolveSafeScopedFile(uri, wantsWrite);
        return ParcelFileDescriptor.open(safePhoto, ParcelFileDescriptor.parseMode(cleanMode));
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File safeFile;
        try {
            safeFile = resolveSafeScopedFile(uri, false);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};

        String[] finalCols = new String[cols.length];
        Object[] row = new Object[cols.length];
        int count = 0;
        for (String col : cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) {
                finalCols[count] = OpenableColumns.DISPLAY_NAME;
                String rawName = safeFile.getName();
                if (VIEWER_SUBDIR.equals(extractSubdir(uri)) && rawName.length() > 10 && rawName.charAt(8) == '_') {
                    rawName = rawName.substring(9);
                }
                row[count] = rawName;
                count++;
            } else if (OpenableColumns.SIZE.equals(col)) {
                finalCols[count] = OpenableColumns.SIZE;
                row[count] = safeFile.length();
                count++;
            }
        }
        String[] trimmedCols = new String[count];
        Object[] trimmedRow = new Object[count];
        System.arraycopy(finalCols, 0, trimmedCols, 0, count);
        System.arraycopy(row, 0, trimmedRow, 0, count);

        MatrixCursor cursor = new MatrixCursor(trimmedCols, 1);
        cursor.addRow(trimmedRow);
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        String sub = extractSubdir(uri);
        if (CAMERA_SUBDIR.equals(sub)) {
            return JPEG_MIME;
        }
        if (VIEWER_SUBDIR.equals(sub)) {
            List<String> segs = uri.getPathSegments();
            String fn = (segs != null && segs.size() == 2) ? segs.get(1) : "";
            return guessMimeTypeFromFileName(fn);
        }
        return APK_MIME;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Scoped provider does not support SQL insert.");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        String sub = extractSubdir(uri);
        if (CAMERA_SUBDIR.equals(sub) || VIEWER_SUBDIR.equals(sub)) {
            try {
                File f = resolveSafeScopedFile(uri, false);
                return f.delete() ? 1 : 0;
            } catch (FileNotFoundException e) {
                return 0;
            }
        }
        throw new UnsupportedOperationException("Read-only OTA provider.");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Scoped provider does not support SQL update.");
    }
}
