package com.tools.cnc.util;

import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class StorageHelper {

    public static File getDefaultStorageDir() {
        return Environment.getExternalStorageDirectory();
    }

    public static File getOutputDir(Context context) {
        File dir = new File(Environment.getExternalStorageDirectory(), "ToolsCNC");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File getArchiveOutputDir(Context context) {
        File dir = new File(getOutputDir(context), "Archive");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * Images go to {@code Download/ToolsCNC/Images} so that they are separated
     * from the archives written to {@code Download/ToolsCNC} - a gallery only
     * ever shows the Images subtree, and it keeps both folders readable.
     */
    public static File getImageOutputDir(Context context) {
        File dir = new File(getCompressOutputDir(), "Images");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File getQrCodeOutputDir(Context context) {
        if (PermissionHelper.hasStoragePermission(context)) {
            File dir = new File(getOutputDir(context), "QRCode");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            return dir;
        }
        // Fallback to public Downloads/ToolsCNC/QRCode when no full storage access
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "ToolsCNC/QRCode");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File getCompressOutputDir() {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "ToolsCNC");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static String getFileName(Context context, Uri uri) {
        return getDocumentMeta(context, uri).name;
    }

    /** Name / size / last-modified of a SAF document, as far as the provider reports them. */
    public static final class DocumentMeta {
        public final String name;
        /** Size in bytes, or {@code -1} when the provider does not report it. */
        public final long size;
        /** Last modified timestamp in millis, or {@code -1} when unknown. */
        public final long lastModified;

        DocumentMeta(String name, long size, long lastModified) {
            this.name = name;
            this.size = size;
            this.lastModified = lastModified;
        }
    }

    /**
     * Reads the display name plus the optional size / last-modified columns of a
     * content URI in a single query. Providers are free to leave those columns out,
     * so both values fall back to {@code -1}.
     */
    public static DocumentMeta getDocumentMeta(Context context, Uri uri) {
        String name = null;
        long size = -1;
        long lastModified = -1;

        if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        name = cursor.getString(nameIndex);
                    }
                    int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex);
                    }
                    int modifiedIndex =
                            cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                    if (modifiedIndex < 0) {
                        // Some providers expose the raw column only.
                        modifiedIndex = cursor.getColumnIndex("last_modified");
                    }
                    if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) {
                        lastModified = cursor.getLong(modifiedIndex);
                    }
                }
            } catch (Exception ignored) {
                // Provider refused the query: the caller still gets the fallbacks below.
            }
        }
        if (name == null) {
            name = uri.getLastPathSegment();
        }
        return new DocumentMeta(name, size, lastModified);
    }

    public static File copyUriToCache(Context context, Uri uri, String fileName) throws IOException {
        File cacheFile = new File(context.getCacheDir(), fileName);
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(cacheFile)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
        }
        return cacheFile;
    }

    // -------------------------------------------------------------------------
    // MediaStore registration
    // -------------------------------------------------------------------------

    /**
     * Registers freshly written files with MediaStore.
     *
     * <p>Writing into a public folder with a {@link FileOutputStream} only lays
     * bytes on disk. Gallery, WeChat and the system file picker (SAF) query
     * MediaStore instead of the file system, so an unscanned file is invisible to
     * them even though a file manager lists it. Renaming such a file makes it
     * appear, because the rename makes MediaProvider rescan the directory - which
     * is exactly the step this call performs explicitly.</p>
     *
     * <p>The scan is asynchronous and best-effort: the file is already saved, so
     * a failure here must never look like a failed save.</p>
     */
    public static void publishToMediaStore(Context context, List<File> files) {
        if (context == null || files == null || files.isEmpty()) {
            return;
        }
        String[] paths = new String[files.size()];
        String[] mimeTypes = new String[files.size()];
        int count = 0;
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            paths[count] = file.getAbsolutePath();
            mimeTypes[count] = guessMimeType(file.getName());
            count++;
        }
        if (count == 0) {
            return;
        }
        if (count < paths.length) {
            // Some entries were skipped: trim both arrays so they stay in step.
            String[] trimmedPaths = new String[count];
            String[] trimmedMimes = new String[count];
            System.arraycopy(paths, 0, trimmedPaths, 0, count);
            System.arraycopy(mimeTypes, 0, trimmedMimes, 0, count);
            paths = trimmedPaths;
            mimeTypes = trimmedMimes;
        }
        try {
            MediaScannerConnection.scanFile(
                    context.getApplicationContext(), paths, mimeTypes, null);
        } catch (Exception ignored) {
            // Only affects whether other apps see the file immediately.
        }
    }

    /** Convenience overload for single-file save paths. */
    public static void publishToMediaStore(Context context, File file) {
        publishToMediaStore(context, Collections.singletonList(file));
    }

    /**
     * MIME type for MediaStore, or {@code null} for an unknown extension so the
     * scanner falls back to its own guess.
     */
    private static String guessMimeType(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return null;
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.US);
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
    }

    // -------------------------------------------------------------------------
    // Opening a folder in the system file manager
    // -------------------------------------------------------------------------

    /** MIME type DocumentsUI uses for a directory document. */
    private static final String MIME_DIRECTORY = "vnd.android.document/directory";

    /** Authority of the built-in "external storage" documents provider. */
    private static final String AUTHORITY_EXTERNAL_STORAGE =
            "com.android.externalstorage.documents";

    /**
     * Hands {@code dir} to whichever app the system uses for folders, so the user can
     * see the extracted files in a familiar UI instead of being told a path.
     *
     * <p>Android has no "open folder" API. What works on every device that ships the
     * AOSP file manager is a {@code DocumentsUI} document URI ({@code
     * content://com.android.externalstorage.documents/document/primary:Download/…})
     * with the directory MIME type: {@code Files} opens right at that folder. Other
     * file managers instead advertise {@code resource/folder}, which needs a
     * {@code content://} URI of ours - hence the FileProvider fallback.</p>
     *
     * @return {@code false} when no app on this device accepted the request
     */
    public static boolean openFolder(Context context, File dir) {
        if (context == null || dir == null || !dir.isDirectory()) {
            return false;
        }
        Intent documents = buildDocumentsIntent(dir);
        if (documents != null && startActivity(context, documents)) {
            return true;
        }
        Intent fileProvider = buildFileProviderFolderIntent(context, dir);
        if (fileProvider != null && startActivity(context, fileProvider)) {
            return true;
        }
        return false;
    }

    /**
     * Folder URI inside the primary shared storage volume, e.g.
     * {@code primary:Download/ToolsCNC/Archive/foo}. Returns {@code null} for a folder
     * outside that volume (app-private directories), which DocumentsUI cannot show.
     */
    @Nullable
    private static Intent buildDocumentsIntent(File dir) {
        File root = Environment.getExternalStorageDirectory();
        if (root == null) {
            return null;
        }
        String rootPath = root.getAbsolutePath();
        String path;
        try {
            path = dir.getCanonicalPath();
        } catch (IOException e) {
            path = dir.getAbsolutePath();
        }
        if (!path.startsWith(rootPath + File.separator)) {
            return null;
        }
        String relative = path.substring(rootPath.length() + 1);
        if (relative.isEmpty()) {
            return null;
        }
        Uri document = DocumentsContract.buildDocumentUri(
                AUTHORITY_EXTERNAL_STORAGE, "primary:" + relative);
        // No FLAG_GRANT_* here: the folder belongs to the external-storage provider,
        // which the file manager reads itself. Asking to grant a URI we do not own
        // throws SecurityException and this whole path would be skipped.
        return new Intent(Intent.ACTION_VIEW).setDataAndType(document, MIME_DIRECTORY);
    }

    /** Fallback for file managers (MiXplorer, Solid, …) that accept {@code resource/folder}. */
    @Nullable
    private static Intent buildFileProviderFolderIntent(Context context, File dir) {
        try {
            Uri uri = FileProvider.getUriForFile(context,
                    context.getPackageName() + ".fileprovider", dir);
            return new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "resource/folder")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception e) {
            // No provider entry for this path, or the provider is not configured.
            return null;
        }
    }

    private static boolean startActivity(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (SecurityException e) {
            // A provider that refuses the grant: try the next strategy.
            return false;
        }
    }
}
