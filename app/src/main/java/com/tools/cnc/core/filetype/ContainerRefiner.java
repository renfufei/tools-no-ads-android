package com.tools.cnc.core.filetype;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Refines container formats that the magic-byte table can only identify as their
 * outer wrapper.
 *
 * <p>DOCX / XLSX / PPTX are ZIP archives, and DOC / XLS / PPT are OLE2 compound
 * files, so a pure header check reports "ZIP" or "OLE2" and the UI then claims the
 * extension does not match. This class looks one level deeper:</p>
 *
 * <ul>
 *   <li>ZIP: reads entry names / the {@code [Content_Types].xml} manifest, which
 *       separates Office Open XML, OpenDocument, EPUB, APK and JAR from a plain
 *       archive.</li>
 *   <li>OLE2: scans the head of the file for the UTF-16 directory entry names
 *       ({@code WordDocument}, {@code Workbook}, {@code PowerPoint Document}).</li>
 * </ul>
 *
 * <p>Every method is best-effort: when nothing can be recognised the caller keeps
 * the plain container result.</p>
 */
public final class ContainerRefiner {

    /**
     * Stop after this many entries. APK manifests sit around entry 90 in a normal
     * build, so the window has to be wide enough to reach them.
     */
    private static final int MAX_ENTRIES = 256;

    /**
     * Hard cap on how much of the archive is streamed. Walking a ZIP means reading
     * through the payload of every entry, so without a budget a multi-gigabyte
     * archive would be read end to end just to learn its type.
     */
    private static final long MAX_SCAN_BYTES = 8L * 1024 * 1024;

    /** Cap for the small manifest files that carry the real type. */
    private static final int MAX_TEXT_BYTES = 16 * 1024;

    /**
     * How much of an OLE2 file is scanned for directory names. The directory sits
     * right after the FAT, which is inside this window for files up to ~60 MB.
     */
    private static final int OLE_SCAN_BYTES = 512 * 1024;

    private ContainerRefiner() {
    }

    /**
     * @param mimeType result of the plain header check
     * @return {@code true} when this container can be inspected one level deeper,
     *         i.e. when {@link #refine} is worth the extra stream
     */
    public static boolean isContainer(String mimeType) {
        return "application/zip".equals(mimeType)
                || "application/x-ole-storage".equals(mimeType);
    }

    /**
     * @param stream a freshly opened stream for the same file the detection used
     * @param base   the container-level result from {@link MagicBytesDetector}
     * @return a more specific result, or {@code base} when nothing was recognised
     */
    public static MagicBytesDetector.DetectionResult refine(
            InputStream stream, MagicBytesDetector.DetectionResult base) {
        if (stream == null || base == null) {
            return base;
        }
        try {
            if ("application/zip".equals(base.mimeType)) {
                MagicBytesDetector.DetectionResult refined = refineZip(stream);
                return refined != null ? refined : base;
            }
            if ("application/x-ole-storage".equals(base.mimeType)) {
                MagicBytesDetector.DetectionResult refined = refineOle(stream);
                return refined != null ? refined : base;
            }
        } catch (Exception ignored) {
            // A damaged container: the plain container answer is still truthful.
        }
        return base;
    }

    // -------------------------------------------------------------------------
    // ZIP based formats
    // -------------------------------------------------------------------------

    private static MagicBytesDetector.DetectionResult refineZip(InputStream stream)
            throws IOException {
        CountingInputStream counted = new CountingInputStream(stream);
        ZipInputStream zip = new ZipInputStream(new BufferedInputStream(counted, 8192));
        // Fallback for packages whose manifest entry is missing or unreadable: an
        // Office Open XML package always keeps its payload in one of these folders.
        boolean wordPart = false;
        boolean sheetPart = false;
        boolean slidePart = false;
        try {
            ZipEntry entry;
            int scanned = 0;
            while (counted.count < MAX_SCAN_BYTES
                    && scanned++ < MAX_ENTRIES
                    && (entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);

                if ("mimetype".equals(lower)) {
                    // ODF and EPUB store their media type in a plain first entry.
                    MagicBytesDetector.DetectionResult result =
                            fromOdfMime(readText(zip, MAX_TEXT_BYTES).trim());
                    if (result != null) {
                        return result;
                    }
                } else if ("[content_types].xml".equals(lower)) {
                    // Office Open XML declares its flavour here.
                    MagicBytesDetector.DetectionResult result =
                            fromContentTypes(readText(zip, MAX_TEXT_BYTES));
                    if (result != null) {
                        return result;
                    }
                } else if ("androidmanifest.xml".equals(lower)
                        || "classes.dex".equals(lower)
                        || "resources.arsc".equals(lower)) {
                    return build("application/vnd.android.package-archive",
                            "Android Package (APK)", "apk");
                } else if ("meta-inf/manifest.mf".equals(lower)) {
                    return build("application/java-archive", "Java Archive (JAR)", "jar");
                } else if ("meta-inf/container.xml".equals(lower)) {
                    return build("application/epub+zip", "EPUB Book", "epub");
                } else if (lower.startsWith("word/")) {
                    wordPart = true;
                } else if (lower.startsWith("xl/")) {
                    sheetPart = true;
                } else if (lower.startsWith("ppt/")) {
                    slidePart = true;
                }
            }
        } finally {
            zip.close();
        }
        if (wordPart) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document", "Word Document (DOCX)", "docx");
        }
        if (sheetPart) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet", "Excel Workbook (XLSX)", "xlsx");
        }
        if (slidePart) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".presentationml.presentation", "PowerPoint Presentation (PPTX)", "pptx");
        }
        return null;
    }

    /** Maps the {@code mimetype} entry of OpenDocument / EPUB packages. */
    private static MagicBytesDetector.DetectionResult fromOdfMime(String mime) {
        switch (mime) {
            case "application/vnd.oasis.opendocument.text":
                return build("application/vnd.oasis.opendocument.text",
                        "OpenDocument Text", "odt");
            case "application/vnd.oasis.opendocument.spreadsheet":
                return build("application/vnd.oasis.opendocument.spreadsheet",
                        "OpenDocument Spreadsheet", "ods");
            case "application/vnd.oasis.opendocument.presentation":
                return build("application/vnd.oasis.opendocument.presentation",
                        "OpenDocument Presentation", "odp");
            case "application/vnd.oasis.opendocument.graphics":
                return build("application/vnd.oasis.opendocument.graphics",
                        "OpenDocument Graphics", "odg");
            case "application/epub+zip":
                return build("application/epub+zip", "EPUB Book", "epub");
            default:
                return null;
        }
    }

    /**
     * Detects the Office Open XML flavour from the package content types.
     *
     * <p>The macro-enabled and template variants reuse the same payload folders as
     * their plain counterpart, so they are matched first: reporting a {@code .docm}
     * as {@code docx} would be the same false "extension does not match" the
     * container walk exists to remove.</p>
     */
    private static MagicBytesDetector.DetectionResult fromContentTypes(String xml) {
        if (xml == null || xml.isEmpty()) {
            return null;
        }
        String lower = xml.toLowerCase(Locale.ROOT);

        if (lower.contains("ms-word.document.macroenabled")) {
            return build("application/vnd.ms-word.document.macroEnabled.12",
                    "Word Macro-Enabled Document (DOCM)", "docm");
        }
        if (lower.contains("wordprocessingml.template")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.template", "Word Template (DOTX)", "dotx");
        }
        if (lower.contains("wordprocessingml") || lower.contains("ms-word.document")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document", "Word Document (DOCX)", "docx");
        }

        if (lower.contains("ms-excel.sheet.macroenabled")) {
            return build("application/vnd.ms-excel.sheet.macroEnabled.12",
                    "Excel Macro-Enabled Workbook (XLSM)", "xlsm");
        }
        if (lower.contains("spreadsheetml.template")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.template", "Excel Template (XLTX)", "xltx");
        }
        if (lower.contains("spreadsheetml") || lower.contains("ms-excel.sheet")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet", "Excel Workbook (XLSX)", "xlsx");
        }

        if (lower.contains("ms-powerpoint.presentation.macroenabled")
                || lower.contains("ms-powerpoint.slideshow.macroenabled")) {
            return build("application/vnd.ms-powerpoint.presentation.macroEnabled.12",
                    "PowerPoint Macro-Enabled Presentation (PPTM)", "pptm");
        }
        if (lower.contains("presentationml.template")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".presentationml.template", "PowerPoint Template (POTX)", "potx");
        }
        if (lower.contains("presentationml") || lower.contains("ms-powerpoint.presentation")) {
            return build("application/vnd.openxmlformats-officedocument"
                    + ".presentationml.presentation", "PowerPoint Presentation (PPTX)", "pptx");
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // OLE2 based formats
    // -------------------------------------------------------------------------

    private static MagicBytesDetector.DetectionResult refineOle(InputStream stream)
            throws IOException {
        byte[] head = readBytes(stream, OLE_SCAN_BYTES);
        // Directory entry names are stored as UTF-16LE inside the compound file.
        if (indexOfUtf16(head, "PowerPoint Document") >= 0) {
            return build("application/vnd.ms-powerpoint",
                    "PowerPoint 97-2003 Presentation (PPT)", "ppt");
        }
        if (indexOfUtf16(head, "WordDocument") >= 0) {
            return build("application/msword", "Word 97-2003 Document (DOC)", "doc");
        }
        if (indexOfUtf16(head, "Workbook") >= 0) {
            return build("application/vnd.ms-excel",
                    "Excel 97-2003 Workbook (XLS)", "xls");
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Wraps a synthetic signature so the result fits the existing result type. */
    private static MagicBytesDetector.DetectionResult build(
            String mimeType, String description, String extension) {
        FileSignature signature = new FileSignature(
                new byte[0], 0, mimeType, description, extension);
        // Full-header confidence: the container was inspected, not truncated.
        return new MagicBytesDetector.DetectionResult(
                signature, MagicBytesDetector.HEADER_SIZE);
    }

    private static String readText(InputStream in, int maxBytes) throws IOException {
        return new String(readBytes(in, maxBytes), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
        byte[] buffer = new byte[8192];
        int total = 0;
        while (total < maxBytes) {
            int read = in.read(buffer, 0, Math.min(buffer.length, maxBytes - total));
            if (read <= 0) {
                break;
            }
            out.write(buffer, 0, read);
            total += read;
        }
        return out.toByteArray();
    }

    /** Index of {@code text} encoded as UTF-16LE inside {@code data}, or -1. */
    private static int indexOfUtf16(byte[] data, String text) {
        byte[] needle = text.getBytes(StandardCharsets.UTF_16LE);
        outer:
        for (int i = 0; i + needle.length <= data.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** Counts the bytes pulled from the container so the scan stays bounded. */
    private static final class CountingInputStream extends FilterInputStream {

        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                count += read;
            }
            return read;
        }

        @Override
        public long skip(long byteCount) throws IOException {
            long skipped = super.skip(byteCount);
            if (skipped > 0) {
                count += skipped;
            }
            return skipped;
        }
    }
}
