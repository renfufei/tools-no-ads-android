package com.tools.cnc.core.archive;

import android.os.Handler;
import android.os.Looper;

import net.sf.sevenzipjbinding.ExtractAskMode;
import net.sf.sevenzipjbinding.ExtractOperationResult;
import net.sf.sevenzipjbinding.IArchiveExtractCallback;
import net.sf.sevenzipjbinding.IArchiveOpenCallback;
import net.sf.sevenzipjbinding.ICryptoGetTextPassword;
import net.sf.sevenzipjbinding.IInArchive;
import net.sf.sevenzipjbinding.ISequentialOutStream;
import net.sf.sevenzipjbinding.PropID;
import net.sf.sevenzipjbinding.SevenZip;
import net.sf.sevenzipjbinding.SevenZipException;
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Extracts RAR5, 7z (and any other format the bundled 7-Zip engine understands)
 * through 7-Zip-JBinding's JNI bridge.
 *
 * <p>junrar only handles the RAR4 container, so RAR5 - the WinRAR 5.0+ default -
 * is routed here, and so is 7z, which has no pure-Java reader on Android. The
 * container is auto-detected by the engine itself ({@code openInArchive(null,
 * ...)}), so the same code path serves both. Unlike a pure-Java reader it also
 * copes with AES-encrypted entries and {@code -hp} encrypted headers, which is
 * why the password is handed to both the open callback and the extract
 * callback.</p>
 *
 * <p>All work happens on a dedicated background thread; callbacks are posted to
 * the main thread.</p>
 */
public class SevenZipHandler {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Extracts {@code archiveFile} into {@code outputDir}.
     *
     * @param archiveFile archive to extract (RAR5, RAR4, 7z, ...)
     * @param outputDir   destination directory, created when missing
     * @param password    password for encrypted entries / encrypted headers,
     *                    {@code null} or empty when the archive is not encrypted
     * @param callback    progress / success / error sink
     */
    public void decompress(
            File archiveFile,
            File outputDir,
            String password,
            ArchiveCallback callback) {

        if (archiveFile == null || !archiveFile.exists()) {
            postError(callback, "压缩包不存在：" + (archiveFile != null ? archiveFile.getPath() : "null"));
            return;
        }
        if (archiveFile.isDirectory()) {
            postError(callback, "所选路径是一个文件夹，不是压缩包：\n" + archiveFile.getPath());
            return;
        }
        if (outputDir == null) {
            postError(callback, "输出目录不能为空。");
            return;
        }

        final String pwd = password == null ? "" : password;

        executor.execute(() -> {
            if (!outputDir.exists() && !outputDir.mkdirs()) {
                postError(callback, "无法创建输出目录：\n" + outputDir.getAbsolutePath()
                        + "\n\n请检查存储权限，或换一个输出目录。");
                return;
            }
            if (!ArchiveIO.isWritable(outputDir)) {
                postError(callback, "输出目录不可写：\n" + outputDir.getAbsolutePath()
                        + "\n\n常见原因：\n"
                        + "· 应用没有存储权限（Android 11 及以上需在系统设置中授予「所有文件访问」权限）\n"
                        + "· 目标目录属于其他应用或系统保护目录\n"
                        + "· 存储空间不足\n\n"
                        + "请更换输出目录后重试。");
                return;
            }

            RandomAccessFile randomAccessFile = null;
            RandomAccessFileInStream inStream = null;
            IInArchive archive = null;
            OpenCallback openCallback = new OpenCallback(pwd);
            ExtractCallback extractCallback = null;
            try {
                randomAccessFile = new RandomAccessFile(archiveFile, "r");
                inStream = new RandomAccessFileInStream(randomAccessFile);
                archive = SevenZip.openInArchive(null, inStream, openCallback);

                int count = archive.getNumberOfItems();
                if (count <= 0) {
                    postProgress(callback, 100, "");
                    postSuccess(callback, outputDir.getAbsolutePath());
                    return;
                }

                String[] paths = new String[count];
                boolean[] folders = new boolean[count];
                long totalBytes = 0L;
                // Item indices handed to 7-Zip. macOS metadata entries are left out
                // entirely, so no __MACOSX folder is ever created.
                java.util.List<Integer> selected = new java.util.ArrayList<>(count);

                String canonicalRoot = outputDir.getCanonicalPath();
                if (!canonicalRoot.endsWith(File.separator)) {
                    canonicalRoot += File.separator;
                }

                for (int i = 0; i < count; i++) {
                    paths[i] = ArchiveIO.normalizeEntryName(
                            archive.getStringProperty(i, PropID.PATH));
                    folders[i] = Boolean.TRUE.equals(archive.getProperty(i, PropID.IS_FOLDER));
                    if (!ArchiveIO.isMacMetadataEntry(paths[i])) {
                        selected.add(i);
                        if (!folders[i]) {
                            Object size = archive.getProperty(i, PropID.SIZE);
                            if (size instanceof Long) {
                                totalBytes += (Long) size;
                            }
                        }
                    }
                }

                if (selected.isEmpty()) {
                    postProgress(callback, 100, "");
                    postSuccess(callback, outputDir.getAbsolutePath());
                    return;
                }

                int[] indices = new int[selected.size()];
                for (int i = 0; i < indices.length; i++) {
                    indices[i] = selected.get(i);
                }

                extractCallback = new ExtractCallback(
                        callback, paths, folders, outputDir, canonicalRoot,
                        totalBytes, pwd);

                archive.extract(indices, false, extractCallback);

                extractCallback.closeCurrentStream();
                if (extractCallback.failure != null) {
                    postError(callback, extractCallback.failure);
                    return;
                }
                postProgress(callback, 100, "");
                postSuccess(callback, outputDir.getAbsolutePath());

            } catch (SevenZipException e) {
                postError(callback, describeSevenZipException(e, archiveFile, openCallback, pwd));
            } catch (IOException e) {
                postError(callback, "解压失败（读写错误）。\n\n" + ArchiveIO.describe(e));
            } catch (Throwable t) {
                postError(callback, "解压失败。\n\n" + ArchiveIO.describe(t));
            } finally {
                if (extractCallback != null) {
                    // Also runs on the failure path, otherwise the last entry's
                    // FileOutputStream would stay open.
                    extractCallback.closeCurrentStream();
                }
                closeQuietly(archive);
                closeQuietly(inStream);
                closeQuietly(randomAccessFile);
            }
        });
    }

    /**
     * Lists what is inside an archive the 7-Zip engine can open (RAR5, and any
     * other container routed here), without extracting anything.
     *
     * <p>When the header is encrypted ({@code -hp}) 7-Zip asks for a password
     * before it can return a single file name, which is exactly what
     * {@link ArchiveContents#needsPassword} reports.</p>
     *
     * @param archiveFile archive to inspect
     * @param password    optional password; required for encrypted headers
     */
    public ArchiveContents listContents(File archiveFile, String password) {
        ArchiveContents.Builder builder =
                new ArchiveContents.Builder(ArchiveContents.DEFAULT_LIMIT);
        if (archiveFile == null || !archiveFile.isFile()) {
            return builder.setError("压缩包不存在").build();
        }

        final String pwd = password == null ? "" : password;
        RandomAccessFile randomAccessFile = null;
        RandomAccessFileInStream inStream = null;
        IInArchive archive = null;
        OpenCallback openCallback = new OpenCallback(pwd);
        try {
            randomAccessFile = new RandomAccessFile(archiveFile, "r");
            inStream = new RandomAccessFileInStream(randomAccessFile);
            archive = SevenZip.openInArchive(null, inStream, openCallback);

            if (openCallback.passwordRequested && pwd.isEmpty()) {
                return builder.setEncrypted(true).setNeedsPassword(true).build();
            }

            int count = archive.getNumberOfItems();
            for (int i = 0; i < count; i++) {
                String path = ArchiveIO.normalizeEntryName(
                        archive.getStringProperty(i, PropID.PATH));
                boolean folder = Boolean.TRUE.equals(archive.getProperty(i, PropID.IS_FOLDER));
                if (Boolean.TRUE.equals(archive.getProperty(i, PropID.ENCRYPTED))) {
                    builder.setEncrypted(true);
                }
                Object size = archive.getProperty(i, PropID.SIZE);
                builder.add(new ArchiveEntry(path,
                        size instanceof Long ? (Long) size : -1L, -1L, folder));
            }
            return builder.build();
        } catch (Throwable t) {
            if (openCallback.passwordRequested) {
                return builder.setEncrypted(true).setNeedsPassword(true).build();
            }
            return builder.setError(ArchiveIO.describe(t)).build();
        } finally {
            closeQuietly(archive);
            closeQuietly(inStream);
            closeQuietly(randomAccessFile);
        }
    }

    /**
     * Returns {@code true} when the archive needs a password.
     *
     * <p>Two cases are covered: entries flagged {@code ENCRYPTED}, and archives
     * whose headers are encrypted ({@code -hp}); the latter cannot even be opened
     * without the password, so an open failure mentioning a password is treated
     * as "encrypted" too.</p>
     */
    public boolean isEncrypted(File archiveFile) {
        if (archiveFile == null || !archiveFile.isFile()) {
            return false;
        }
        RandomAccessFile randomAccessFile = null;
        RandomAccessFileInStream inStream = null;
        IInArchive archive = null;
        OpenCallback openCallback = new OpenCallback("");
        try {
            randomAccessFile = new RandomAccessFile(archiveFile, "r");
            inStream = new RandomAccessFileInStream(randomAccessFile);
            archive = SevenZip.openInArchive(null, inStream, openCallback);
            // Encrypted headers: 7-Zip had to ask for a password before it could
            // even read the entry list.
            if (openCallback.passwordRequested) {
                return true;
            }
            int count = archive.getNumberOfItems();
            for (int i = 0; i < count; i++) {
                if (Boolean.TRUE.equals(archive.getProperty(i, PropID.ENCRYPTED))) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            if (openCallback.passwordRequested) {
                return true;
            }
            String message = t.getMessage();
            return message != null
                    && message.toLowerCase(Locale.ROOT).contains("password");
        } finally {
            closeQuietly(archive);
            closeQuietly(inStream);
            closeQuietly(randomAccessFile);
        }
    }

    // -------------------------------------------------------------------------
    // Callbacks
    // -------------------------------------------------------------------------

    /** Supplies the password while 7-Zip opens the archive (encrypted headers). */
    private static final class OpenCallback
            implements IArchiveOpenCallback, ICryptoGetTextPassword {

        private final String password;
        /** Set when 7-Zip asks for a password, i.e. the headers are encrypted. */
        boolean passwordRequested;

        OpenCallback(String password) {
            this.password = password == null ? "" : password;
        }

        @Override
        public void setTotal(Long files, Long bytes) {
            // Nothing to report: opening is fast for local files.
        }

        @Override
        public void setCompleted(Long files, Long bytes) {
            // Nothing to report.
        }

        @Override
        public String cryptoGetTextPassword() {
            passwordRequested = true;
            return password;
        }
    }

    /** Writes entries out, tracks progress and records the first failure. */
    private final class ExtractCallback
            implements IArchiveExtractCallback, ICryptoGetTextPassword {

        private final ArchiveCallback callback;
        private final String[] paths;
        private final boolean[] folders;
        private final File outputDir;
        private final String canonicalRoot;
        private final long totalBytes;
        private final String password;

        private OutputStream currentStream;
        private long writtenBytes;
        private int lastPercent = -1;
        String failure;

        ExtractCallback(ArchiveCallback callback, String[] paths,
                        boolean[] folders, File outputDir, String canonicalRoot,
                        long totalBytes, String password) {
            this.callback = callback;
            this.paths = paths;
            this.folders = folders;
            this.outputDir = outputDir;
            this.canonicalRoot = canonicalRoot;
            this.totalBytes = totalBytes;
            this.password = password;
        }

        @Override
        public ISequentialOutStream getStream(int index, ExtractAskMode askMode)
                throws SevenZipException {
            if (askMode != ExtractAskMode.EXTRACT || index < 0 || index >= paths.length) {
                return null;
            }
            String entryName = paths[index];
            if (entryName == null || entryName.isEmpty()) {
                return null;
            }
            // Belt and braces: the index list already excludes these, and a null
            // stream tells 7-Zip to skip the entry without writing it.
            if (ArchiveIO.isMacMetadataEntry(entryName)) {
                return null;
            }
            File destination = new File(outputDir, entryName);
            String canonical;
            try {
                canonical = destination.getCanonicalPath();
            } catch (IOException e) {
                return null;
            }

            if (folders[index] || entryName.endsWith("/")) {
                destination.mkdirs();
                return null;
            }
            // Zip Slip protection: silently skip entries escaping the target dir.
            if (!canonical.startsWith(canonicalRoot)) {
                return data -> data.length;
            }
            File parent = destination.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            if (destination.isDirectory()) {
                failure = "解压失败：压缩包中的文件「" + entryName
                        + "」与已存在的同名文件夹冲突。\n目标路径：" + canonical
                        + "\n\n请删除或重命名该文件夹，或更换输出文件夹名后重试。";
                return data -> data.length;
            }

            closeCurrentStream();
            try {
                currentStream = new FileOutputStream(destination);
            } catch (IOException e) {
                failure = "解压失败：目标文件无法写入。\n条目：" + entryName
                        + "\n\n" + ArchiveIO.describe(e)
                        + "\n\n提示：若目标目录已有同名文件夹，请清理后重试；"
                        + "若提示权限不足，请在系统设置中授予「所有文件访问」权限。";
                return data -> data.length;
            }

            final OutputStream out = currentStream;
            final int itemIndex = index;
            return data -> {
                try {
                    out.write(data);
                } catch (IOException e) {
                    throw new SevenZipException("写入目标文件失败：" + e.getMessage());
                }
                writtenBytes += data.length;
                reportProgress(itemIndex);
                return data.length;
            };
        }

        @Override
        public void prepareOperation(ExtractAskMode askMode) {
            // No-op.
        }

        @Override
        public void setOperationResult(ExtractOperationResult result) {
            closeCurrentStream();
            if (result != ExtractOperationResult.OK && failure == null) {
                failure = describeResult(result);
            }
        }

        @Override
        public void setTotal(long total) {
            // 7-Zip reports per-entry totals; we use the archive total instead.
        }

        @Override
        public void setCompleted(long completed) {
            // Progress is driven by writtenBytes in the output stream.
        }

        @Override
        public String cryptoGetTextPassword() {
            return password;
        }

        void closeCurrentStream() {
            if (currentStream != null) {
                try {
                    currentStream.close();
                } catch (IOException ignored) {
                    // Nothing useful to do here.
                }
                currentStream = null;
            }
        }

        private void reportProgress(int index) {
            int percent = totalBytes > 0
                    ? (int) Math.min(100, (writtenBytes * 100) / totalBytes)
                    : 0;
            if (percent != lastPercent) {
                lastPercent = percent;
                String name = index >= 0 && index < paths.length ? paths[index] : "";
                postProgress(callback, percent, name);
            }
        }

        private String describeResult(ExtractOperationResult result) {
            switch (result) {
                case WRONG_PASSWORD:
                    return "密码错误，无法解压。\n\n请确认压缩包密码后重试。";
                case CRCERROR:
                    return "解压校验失败（CRC 错误），文件内容可能已损坏。";
                case UNSUPPORTEDMETHOD:
                    return "该压缩包使用了当前引擎不支持的压缩方法，无法解压。";
                case DATAERROR:
                case UNEXPECTED_END:
                case DATA_AFTER_END:
                    return "解压失败：压缩数据损坏或不完整。\n\n"
                            + "文件可能没有下载完整，建议重新获取后再试。";
                case UNAVAILABLE:
                    return "解压失败：有文件无法读取（可能已被占用或权限不足）。";
                default:
                    return "解压失败：" + result;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static String describeSevenZipException(SevenZipException e, File archiveFile,
                                                    OpenCallback openCallback, String password) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        String lower = message.toLowerCase(Locale.ROOT);
        boolean passwordIssue = openCallback.passwordRequested || lower.contains("password");
        if (passwordIssue) {
            if (password == null || password.isEmpty()) {
                return "该压缩包已加密（含加密的文件头），请输入密码后重试。\n文件："
                        + archiveFile.getName();
            }
            return "密码错误，无法解压。\n\n请确认压缩包密码后重试。\n文件："
                    + archiveFile.getName();
        }
        if (lower.contains("unsupported") || lower.contains("can not open")) {
            return "无法打开该压缩包，格式或压缩方法不受支持。\n文件："
                    + archiveFile.getName() + "\n\n" + message;
        }
        return "解压失败（" + ArchiveFormat.describe(archiveFile) + "）。\n文件："
                + archiveFile.getName() + "\n\n" + ArchiveIO.describe(e);
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    private void postProgress(ArchiveCallback callback, int percentage, String currentFile) {
        mainHandler.post(() -> callback.onProgress(percentage, currentFile));
    }

    private void postSuccess(ArchiveCallback callback, String outputPath) {
        mainHandler.post(() -> callback.onSuccess(outputPath));
    }

    private void postError(ArchiveCallback callback, String message) {
        mainHandler.post(() -> callback.onError(message));
    }
}
