package com.tools.cnc.util;

import android.content.Context;
import android.net.Uri;

import com.tools.cnc.core.archive.ArchiveFormat;
import com.tools.cnc.core.filetype.MagicBytesDetector;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * Imports a file that another app handed to us ({@code ACTION_VIEW} /
 * {@code ACTION_SEND}).
 *
 * <p>A content URI is only readable while the receiving component keeps the
 * temporary grant, and every existing tool in this app works on a real
 * {@link File} path. So the bytes are copied once into a private cache folder
 * and the copy is what the rest of the app sees.</p>
 *
 * <p>Each import lands in its own {@code cache/incoming/<timestamp>} folder, so
 * two files with the same display name never overwrite each other and the
 * original name - which the UI and the share sheet both show - survives.</p>
 */
public final class IncomingFileStore {

    /** What the app can do with the file it was handed. */
    public enum Kind {
        IMAGE,
        ARCHIVE,
        /** Anything we have no dedicated screen for. */
        OTHER
    }

    /** A local copy of an incoming document. */
    public static final class Incoming {
        public final File file;
        public final Kind kind;
        public final Uri source;
        public final String displayName;
        public final long size;

        Incoming(File file, Kind kind, Uri source, String displayName, long size) {
            this.file = file;
            this.kind = kind;
            this.source = source;
            this.displayName = displayName;
            this.size = size;
        }
    }

    private static final String DIR_NAME = "incoming";
    /** Copies older than this are deleted on the next import. */
    private static final long MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000;
    private static final int MAX_NAME_LENGTH = 120;

    private IncomingFileStore() {
    }

    /**
     * Copies {@code uri} into the cache and classifies it.
     *
     * <p>Blocking I/O: call this from a worker thread. The declared MIME type is
     * only a hint - providers frequently report
     * {@code application/octet-stream} - so the header bytes are inspected when
     * the MIME type does not identify the file.</p>
     */
    public static Incoming importUri(Context context, Uri uri, String declaredMime)
            throws IOException {
        if (context == null || uri == null) {
            throw new IOException("没有收到文件内容");
        }
        StorageHelper.DocumentMeta meta = StorageHelper.getDocumentMeta(context, uri);
        String displayName = sanitize(meta.name);
        if (displayName.isEmpty()) {
            displayName = "file";
        }

        File targetDir = new File(new File(context.getCacheDir(), DIR_NAME),
                String.valueOf(System.currentTimeMillis()));
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("无法创建临时目录");
        }
        File target = new File(targetDir, displayName);

        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(target)) {
            if (in == null) {
                throw new IOException("无法读取文件内容");
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            throw e;
        }

        cleanupOldImports(context);

        return new Incoming(target, resolveKind(declaredMime, displayName, target),
                uri, displayName, target.length());
    }

    /** True when the app has a dedicated screen for this MIME type. */
    public static boolean isSupportedMime(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        String mime = mimeType.toLowerCase(Locale.ROOT);
        return mime.startsWith("image/") || isArchiveMime(mime);
    }

    // -------------------------------------------------------------------------
    // Classification
    // -------------------------------------------------------------------------

    private static Kind resolveKind(String declaredMime, String name, File file) {
        String mime = declaredMime == null ? "" : declaredMime.toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/")) {
            return Kind.IMAGE;
        }
        if (isArchiveMime(mime)) {
            return Kind.ARCHIVE;
        }

        // The provider said nothing useful: trust the bytes over the extension.
        MagicBytesDetector.DetectionResult detection = MagicBytesDetector.detectType(file);
        if (detection != null && detection.mimeType != null) {
            String detected = detection.mimeType.toLowerCase(Locale.ROOT);
            if (detected.startsWith("image/")) {
                return Kind.IMAGE;
            }
            if (isArchiveMime(detected)) {
                return Kind.ARCHIVE;
            }
        }
        if (ArchiveFormat.probe(file) != ArchiveFormat.Kind.UNKNOWN) {
            return Kind.ARCHIVE;
        }

        if (FileUtils.isImage(name)) {
            return Kind.IMAGE;
        }
        if (FileUtils.isArchive(name)) {
            return Kind.ARCHIVE;
        }
        return Kind.OTHER;
    }

    private static boolean isArchiveMime(String mime) {
        switch (mime) {
            case "application/zip":
            case "application/x-zip":
            case "application/x-zip-compressed":
            case "application/x-rar-compressed":
            case "application/vnd.rar":
            case "application/x-rar":
            case "application/x-7z-compressed":
                return true;
            default:
                return false;
        }
    }

    // -------------------------------------------------------------------------
    // Housekeeping
    // -------------------------------------------------------------------------

    /**
     * Drops imports older than {@link #MAX_AGE_MS}. They are only working copies
     * - the tools that need the file longer copy it again themselves - so a few
     * days is plenty, and cache pressure stays bounded.
     */
    public static void cleanupOldImports(Context context) {
        File root = new File(context.getCacheDir(), DIR_NAME);
        File[] children = root.listFiles();
        if (children == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - MAX_AGE_MS;
        for (File child : children) {
            if (child.lastModified() < cutoff) {
                deleteQuietly(child);
            }
        }
    }

    private static void deleteQuietly(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            Arrays.sort(children, Comparator.comparing(File::getName));
            for (File child : children) {
                deleteQuietly(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** Keeps the display name usable as a file name on every storage backend. */
    private static String sanitize(String rawName) {
        if (rawName == null) {
            return "";
        }
        String name = rawName.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (name.length() > MAX_NAME_LENGTH) {
            String extension = FileUtils.getExtension(name);
            int keep = MAX_NAME_LENGTH - (extension.isEmpty() ? 0 : extension.length() + 1);
            name = name.substring(0, Math.max(1, keep))
                    + (extension.isEmpty() ? "" : "." + extension);
        }
        return name;
    }
}
