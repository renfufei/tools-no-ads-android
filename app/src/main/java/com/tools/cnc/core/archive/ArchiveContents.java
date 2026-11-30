package com.tools.cnc.core.archive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What an archive contains, plus the summary a "file information" screen shows.
 *
 * <p>The entry list is capped: an archive can hold hundreds of thousands of
 * files, and inflating a model object per entry would cost more memory than the
 * preview is worth. {@link #totalCount} still reports the real number, so the UI
 * can say "showing the first N of M".</p>
 *
 * <p>Two states mean "there is no list": the archive could not be opened
 * ({@link #error} set) or its header is encrypted ({@link #needsPassword}), where
 * even the file names are unreadable without the password.</p>
 */
public final class ArchiveContents {

    /** Upper bound on how many entries are materialised for the list. */
    public static final int DEFAULT_LIMIT = 2000;

    public final List<ArchiveEntry> entries;
    /** Real number of entries, including the ones beyond {@link #entries}. */
    public final int totalCount;
    public final int fileCount;
    public final int folderCount;
    /** Sum of the uncompressed file sizes; {@code 0} when no header reported one. */
    public final long unpackedSize;
    public final boolean encrypted;
    /** True when the entry list itself is encrypted and needs a password. */
    public final boolean needsPassword;
    /** Non-null when the archive could not be opened at all. */
    public final String error;

    private ArchiveContents(List<ArchiveEntry> entries, int totalCount, int fileCount,
                            int folderCount, long unpackedSize, boolean encrypted,
                            boolean needsPassword, String error) {
        this.entries = entries;
        this.totalCount = totalCount;
        this.fileCount = fileCount;
        this.folderCount = folderCount;
        this.unpackedSize = unpackedSize;
        this.encrypted = encrypted;
        this.needsPassword = needsPassword;
        this.error = error;
    }

    public boolean isTruncated() {
        return totalCount > entries.size();
    }

    public boolean isEmpty() {
        return totalCount == 0;
    }

    /** Convenience for the "we could not even open it" case. */
    public static ArchiveContents failed(String message) {
        return new Builder(DEFAULT_LIMIT).setError(message).build();
    }

    /** Accumulates entries while walking an archive, one header at a time. */
    public static final class Builder {

        private final List<ArchiveEntry> entries = new ArrayList<>();
        private final int limit;
        private int totalCount;
        private int fileCount;
        private int folderCount;
        private long unpackedSize;
        private boolean encrypted;
        private boolean needsPassword;
        private String error;

        public Builder(int limit) {
            this.limit = Math.max(1, limit);
        }

        /** Records one entry: always counted, stored only while under the limit. */
        public Builder add(ArchiveEntry entry) {
            if (entry == null || entry.name == null || entry.name.isEmpty()) {
                return this;
            }
            // macOS's "__MACOSX" resource forks are dropped before counting, so the
            // "N files / M folders" summary describes what the user will actually get.
            if (ArchiveIO.isMacMetadataEntry(entry.name)) {
                return this;
            }
            totalCount++;
            if (entry.directory) {
                folderCount++;
            } else {
                fileCount++;
                if (entry.size > 0) {
                    unpackedSize += entry.size;
                }
            }
            if (entries.size() < limit) {
                entries.add(entry);
            }
            return this;
        }

        public Builder setEncrypted(boolean encrypted) {
            this.encrypted = encrypted;
            return this;
        }

        public Builder setNeedsPassword(boolean needsPassword) {
            this.needsPassword = needsPassword;
            return this;
        }

        public Builder setError(String error) {
            this.error = error;
            return this;
        }

        public ArchiveContents build() {
            return new ArchiveContents(Collections.unmodifiableList(entries), totalCount,
                    fileCount, folderCount, unpackedSize, encrypted, needsPassword, error);
        }
    }
}
