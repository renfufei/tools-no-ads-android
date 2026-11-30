package com.tools.cnc.core.archive;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Single entry point for all archive operations.
 *
 * <p>Routing is decided by the real container, not by the extension: ZIP goes to
 * {@link ZipHandler} (zip4j), RAR4 to {@link RarHandler} (junrar), while RAR5 and
 * 7z go to {@link SevenZipHandler} (the bundled native 7-Zip engine). The
 * extension is only a fallback for files whose header could not be sniffed.</p>
 *
 * <p>Typical usage:
 * <pre>{@code
 * ArchiveManager manager = new ArchiveManager();
 *
 * // Compress
 * manager.compress(files, outputZip, "secret", 6, callback);
 *
 * // Decompress
 * manager.decompress(archiveFile, outputDir, null, callback);
 *
 * // Check encryption
 * boolean locked = manager.isEncrypted(archiveFile);
 * }</pre>
 */
public class ArchiveManager {

    private static final String EXT_ZIP = "zip";
    private static final String EXT_RAR = "rar";
    private static final String EXT_7Z = "7z";

    private final ZipHandler zipHandler;
    private final RarHandler rarHandler;
    private final SevenZipHandler sevenZipHandler;

    // -------------------------------------------------------------------------
    // Constructors
    // -------------------------------------------------------------------------

    /** Creates an {@code ArchiveManager} with default handler instances. */
    public ArchiveManager() {
        this.zipHandler = new ZipHandler();
        this.rarHandler = new RarHandler();
        this.sevenZipHandler = new SevenZipHandler();
    }

    /**
     * Creates an {@code ArchiveManager} with caller-supplied handler instances.
     * Useful for testing.
     *
     * @param zipHandler ZIP handler to use.
     * @param rarHandler RAR handler to use.
     */
    public ArchiveManager(ZipHandler zipHandler, RarHandler rarHandler) {
        this(zipHandler, rarHandler, new SevenZipHandler());
    }

    /**
     * Full constructor, including the native 7-Zip engine used for RAR5 and 7z.
     *
     * @param zipHandler       ZIP handler to use.
     * @param rarHandler       RAR4 handler to use.
     * @param sevenZipHandler  RAR5 / 7z handler (native 7-Zip) to use.
     */
    public ArchiveManager(ZipHandler zipHandler, RarHandler rarHandler,
                          SevenZipHandler sevenZipHandler) {
        this.zipHandler = zipHandler;
        this.rarHandler = rarHandler;
        this.sevenZipHandler = sevenZipHandler;
    }

    // -------------------------------------------------------------------------
    // Compression
    // -------------------------------------------------------------------------

    /**
     * Compresses a list of files into a ZIP archive.
     *
     * <p>RAR compression is not supported; calling this with a {@code .rar}
     * output path will report an error via {@code callback.onError()}.
     *
     * @param files            Files (or directories) to include.
     * @param outputZip        Destination archive file. Must have a {@code .zip}
     *                         extension.
     * @param password         Optional AES-256 password, or {@code null} / empty
     *                         for no encryption.
     * @param compressionLevel Compression level [0–9]; 0 = store, 9 = maximum.
     * @param callback         Event receiver; must not be {@code null}.
     */
    public void compress(
            List<File> files,
            File outputZip,
            String password,
            int compressionLevel,
            ArchiveCallback callback) {

        if (outputZip == null) {
            callback.onError("Output file must not be null.");
            return;
        }

        String ext = getExtension(outputZip);
        if (!EXT_ZIP.equals(ext)) {
            callback.onError("Compression is only supported for ZIP archives. Got extension: ." + ext);
            return;
        }

        zipHandler.compress(files, outputZip, password, compressionLevel, callback);
    }

    /**
     * Convenience overload that compresses a single file.
     *
     * @see #compress(List, File, String, int, ArchiveCallback)
     */
    public void compress(
            File file,
            File outputZip,
            String password,
            int compressionLevel,
            ArchiveCallback callback) {

        compress(Collections.singletonList(file), outputZip, password, compressionLevel, callback);
    }

    // -------------------------------------------------------------------------
    // Decompression
    // -------------------------------------------------------------------------

    /**
     * Extracts an archive to the specified output directory.
     *
     * <p>Supported containers: ZIP, RAR4, RAR5 and 7z. The real container is
     * sniffed first, so a {@code .rar} file that is actually RAR5 - or a
     * mislabelled {@code .7z} - is routed to the right engine.</p>
     *
     * @param archiveFile Archive to extract.
     * @param outputDir   Destination directory (created if absent).
     * @param password    Optional password, or {@code null} / empty string for
     *                    unencrypted archives.
     * @param callback    Event receiver; must not be {@code null}.
     */
    public void decompress(
            File archiveFile,
            File outputDir,
            String password,
            ArchiveCallback callback) {

        if (archiveFile == null) {
            callback.onError("Archive file must not be null.");
            return;
        }

        if (ArchiveFormat.usesNativeEngine(archiveFile)) {
            sevenZipHandler.decompress(archiveFile, outputDir, password, callback);
            return;
        }

        String ext = getExtension(archiveFile);
        switch (ext) {
            case EXT_ZIP:
                zipHandler.decompress(archiveFile, outputDir, password, callback);
                break;
            case EXT_RAR:
                rarHandler.decompress(archiveFile, outputDir, password, callback);
                break;
            case EXT_7Z:
                // Header sniffing failed (truncated or renamed file): the native
                // engine gives a far better error message than "unsupported".
                sevenZipHandler.decompress(archiveFile, outputDir, password, callback);
                break;
            default:
                callback.onError("Unsupported archive format: ." + ext);
        }
    }

    // -------------------------------------------------------------------------
    // Contents listing
    // -------------------------------------------------------------------------

    /**
     * Reads the entry list of an archive without extracting it.
     *
     * <p>Same engine routing as {@link #decompress}. This is a blocking call -
     * run it off the main thread.</p>
     *
     * @param archiveFile archive to inspect
     * @param password    optional password, needed when the entry list itself is
     *                    encrypted
     * @return the entries plus totals; check {@link ArchiveContents#error} and
     *         {@link ArchiveContents#needsPassword} before trusting the list
     */
    public ArchiveContents listContents(File archiveFile, String password) {
        if (archiveFile == null || !archiveFile.isFile()) {
            return ArchiveContents.failed("压缩包不存在");
        }

        if (ArchiveFormat.usesNativeEngine(archiveFile)) {
            return sevenZipHandler.listContents(archiveFile, password);
        }

        String ext = getExtension(archiveFile);
        switch (ext) {
            case EXT_ZIP:
                return zipHandler.listContents(archiveFile, password);
            case EXT_RAR:
                return rarHandler.listContents(archiveFile, password);
            case EXT_7Z:
                return sevenZipHandler.listContents(archiveFile, password);
            default:
                return ArchiveContents.failed("暂不支持读取 ." + ext + " 格式的内容列表");
        }
    }

    // -------------------------------------------------------------------------
    // Encryption check
    // -------------------------------------------------------------------------

    /**
     * Returns {@code true} if the archive is password-protected.
     *
     * <p>This is a synchronous, lightweight check. For ZIP files it reads only
     * the central directory; for RAR / 7z files it scans file headers. RAR5 and
     * 7z also count encrypted headers ({@code -hp}), which cannot be opened at
     * all without the password.</p>
     *
     * @param archiveFile The archive to inspect.
     * @return {@code true} if encrypted, {@code false} if not or on any error.
     */
    public boolean isEncrypted(File archiveFile) {
        if (archiveFile == null || !archiveFile.exists()) {
            return false;
        }

        if (ArchiveFormat.usesNativeEngine(archiveFile)) {
            return sevenZipHandler.isEncrypted(archiveFile);
        }

        String ext = getExtension(archiveFile);
        switch (ext) {
            case EXT_ZIP:
                return zipHandler.isEncrypted(archiveFile);
            case EXT_RAR:
                return rarHandler.isEncrypted(archiveFile);
            case EXT_7Z:
                return sevenZipHandler.isEncrypted(archiveFile);
            default:
                return false;
        }
    }

    // -------------------------------------------------------------------------
    // Format support query
    // -------------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code archiveFile} is an archive this manager can
     * handle, judged by the container header first and the extension second.
     *
     * @param archiveFile File to test.
     * @return {@code true} for ZIP, RAR4, RAR5 and 7z files.
     */
    public boolean isSupported(File archiveFile) {
        if (archiveFile == null) {
            return false;
        }
        if (ArchiveFormat.probe(archiveFile) != ArchiveFormat.Kind.UNKNOWN) {
            return true;
        }
        String ext = getExtension(archiveFile);
        return EXT_ZIP.equals(ext) || EXT_RAR.equals(ext) || EXT_7Z.equals(ext);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    /**
     * Extracts the lowercase file extension of {@code file} without the leading
     * dot, or returns an empty string if no extension is present.
     */
    private static String getExtension(File file) {
        String name = file.getName();
        int dotIndex = name.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == name.length() - 1) {
            return "";
        }
        return name.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
    }
}
