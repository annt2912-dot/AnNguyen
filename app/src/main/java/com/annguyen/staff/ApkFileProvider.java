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
 * ContentProvider thuan Android SDK goc (0 thu vien ngoai androidx.core):
 * 1) Nhanh /ota_apk/*.apk        : Chi doc (READ-ONLY) phuc vu cai de cap nhat OTA an toan.
 * 2) Nhanh /camera_capture/*.jpg : Vung dem tam thoi cap quyen ghi URI 1 lan cho trinh Camera
 *    he thong (ACTION_IMAGE_CAPTURE) de chup chung tu BBNT / Tem Serial ma KHONG can khai bao
 *    quyen CAMERA hay READ/WRITE_EXTERNAL_STORAGE trong AndroidManifest.xml.
 */
public final class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.annguyen.staff.apkprovider";
    public static final String OTA_SUBDIR = "ota_apk";
    public static final String CAMERA_SUBDIR = "camera_capture";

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
        if (list == null) {
            return;
        }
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
            throw new SecurityException("Tep APK nam ngoai thu muc dem OTA an toan.");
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
    // 2. Zero-Permission System Camera Voucher Capture Helpers (Stage 2.3)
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
        if (list == null) {
            return;
        }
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
            throw new SecurityException("Tep anh chup nam ngoai thu muc dem Camera an toan.");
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
    // 3. ContentProvider Implementation with Path-Traversal Guard
    // =========================================================================
    @Override
    public boolean onCreate() {
        return true;
    }

    private boolean isCameraUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        List<String> segs = uri.getPathSegments();
        return segs != null && segs.size() == 2 && CAMERA_SUBDIR.equals(segs.get(0));
    }

    private File resolveSafeScopedFile(Uri uri, boolean allowNonExistentCameraTarget) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("Khong xac dinh duoc Context hoac URI.");
        }
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2) {
            throw new FileNotFoundException("Cau truc duong dan URI khong hop le.");
        }
        String subdir = segs.get(0);
        String fileName = segs.get(1);
        if (fileName == null || fileName.trim().isEmpty()
                || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            throw new FileNotFoundException("Ten tep khong hop le: " + fileName);
        }

        String lower = fileName.toLowerCase(Locale.US);
        boolean isOta = OTA_SUBDIR.equals(subdir);
        boolean isCam = CAMERA_SUBDIR.equals(subdir);
        if (!isOta && !isCam) {
            throw new FileNotFoundException(" Phan vung ContentProvider khong duoc ho tro: " + subdir);
        }
        if (isOta && !lower.endsWith(".apk")) {
            throw new FileNotFoundException("Ten goi APK khong hop le: " + fileName);
        }
        if (isCam && !(lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
            throw new FileNotFoundException("Ten tep anh Camera khong hop le: " + fileName);
        }

        try {
            File baseDir = (isCam ? getCameraCaptureDir(ctx) : getOtaStagingDir(ctx)).getCanonicalFile();
            File candidate = new File(baseDir, fileName).getCanonicalFile();
            String rootPrefix = baseDir.getPath() + File.separator;
            if (!candidate.getPath().startsWith(rootPrefix)) {
                throw new FileNotFoundException("Chan truy cap vuot pham vi thu muc dem.");
            }
            if (!candidate.exists()) {
                if (isCam && allowNonExistentCameraTarget) {
                    //noinspection ResultOfMethodCallIgnored
                    candidate.createNewFile();
                } else {
                    throw new FileNotFoundException("Khong tim thay tep trong bo dem.");
                }
            }
            return candidate;
        } catch (IOException ioEx) {
            throw new FileNotFoundException("Loi anh xa duong dan tep: " + ioEx.getMessage());
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        boolean camTarget = isCameraUri(uri);
        String cleanMode = (mode == null || mode.isEmpty()) ? "r" : mode;
        if (!camTarget) {
            if (!"r".equals(cleanMode)) {
                throw new SecurityException("Nhanh OTA ApkFileProvider chi cho phep che do doc (read-only).");
            }
            File safeApk = resolveSafeScopedFile(uri, false);
            return ParcelFileDescriptor.open(safeApk, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        boolean wantsWrite = cleanMode.contains("w");
        File safePhoto = resolveSafeScopedFile(uri, wantsWrite);
        int pfdMode = ParcelFileDescriptor.parseMode(cleanMode);
        return ParcelFileDescriptor.open(safePhoto, pfdMode);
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
                row[count] = safeFile.getName();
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
        if (isCameraUri(uri)) {
            return JPEG_MIME;
        }
        return APK_MIME;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Scoped provider does not support SQL insert.");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        if (isCameraUri(uri)) {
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
