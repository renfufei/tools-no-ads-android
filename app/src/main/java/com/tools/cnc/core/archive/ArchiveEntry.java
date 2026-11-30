package com.tools.cnc.core.archive;

/**
 * One entry inside an archive, flattened to what the UI needs.
 *
 * <p>Names are already normalised (forward slashes, no leading slash) by
 * {@link ArchiveIO#normalizeEntryName}, so they can be shown as the relative
 * path the entry will be extracted to.</p>
 */
public final class ArchiveEntry {

    /** Relative path inside the archive, e.g. {@code photos/2024/a.jpg}. */
    public final String name;
    /** Uncompressed size in bytes, or {@code -1} when the header does not say. */
    public final long size;
    /** Compressed size in bytes, or {@code -1} when unknown. */
    public final long compressedSize;
    public final boolean directory;

    public ArchiveEntry(String name, long size, long compressedSize, boolean directory) {
        this.name = name;
        this.size = size;
        this.compressedSize = compressedSize;
        this.directory = directory;
    }
}
