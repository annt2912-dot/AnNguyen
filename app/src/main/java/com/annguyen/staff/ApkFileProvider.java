package com.annguyen.staff;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * ContentProvider thuan Android SDK goc phuc vu cai de goi cap nhat OTA (.apk)
 * ma khong can thu vien ngoai androidx.core.
 */
public final class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.annguyen.staff.apkprovider";
    public static final String OTA_SUBDIR = "ota_apk";
    private static final String APK_MIME = "application/vnd.android.package-archive";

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

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveSafeApkFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("Khong xac dinh duoc Context hoac URI.");
        }
        String lastSeg = uri.getLastPathSegment();
        if (lastSeg == null || lastSeg.trim().isEmpty()
                || lastSeg.contains("..") || lastSeg.contains("/") || lastSeg.contains("\\")
                || !lastSeg.toLowerCase(Locale.US).endsWith(".apk")) {
            throw new FileNotFoundException("Ten goi APK khong hop le: " + lastSeg);
        }
        try {
            File stagingRoot = getOtaStagingDir(ctx).getCanonicalFile();
            File candidate = new File(stagingRoot, lastSeg).getCanonicalFile();
            String rootPrefix = stagingRoot.getPath() + File.separator;
            if (!candidate.getPath().startsWith(rootPrefix) || !candidate.isFile()) {
                throw new FileNotFoundException("Khong tim thay tep APK trong kho dem OTA.");
            }
            return candidate;
        } catch (IOException ioEx) {
            throw new FileNotFoundException("Loi anh xa duong dan APK: " + ioEx.getMessage());
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !"r".equals(mode)) {
            throw new SecurityException("ApkFileProvider chi cho phep che do doc (read-only).");
        }
        File safeFile = resolveSafeApkFile(uri);
        return ParcelFileDescriptor.open(safeFile, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File safeFile;
        try {
            safeFile = resolveSafeApkFile(uri);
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
        return APK_MIME;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider.");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider.");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider.");
    }
}
