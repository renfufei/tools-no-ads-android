package com.tools.cnc.ui.archive;

import java.io.File;
import java.util.Objects;

/**
 * One row of the file picker.
 *
 * <p>Instances are <b>immutable</b>. {@link #withSelected(boolean)} returns a copy
 * instead of flipping a field, because the picker's adapter is a {@code ListAdapter}:
 * its DiffUtil compares the old and the new list item, and mutating a shared object
 * in place makes both sides identical, so the row is never re-bound and the selection
 * highlight never shows up.</p>
 */
public class FileItem {
    public enum FileType {
        FOLDER, ZIP, RAR, SEVEN_ZIP, OTHER
    }

    private final File file;
    private final FileType type;
    private final boolean selected;

    public FileItem(File file) {
        this(file, determineType(file), false);
    }

    private FileItem(File file, FileType type, boolean selected) {
        this.file = file;
        this.type = type;
        this.selected = selected;
    }

    private static FileType determineType(File file) {
        if (file.isDirectory()) return FileType.FOLDER;
        String name = file.getName().toLowerCase();
        if (name.endsWith(".zip")) return FileType.ZIP;
        if (name.endsWith(".rar")) return FileType.RAR;
        if (name.endsWith(".7z")) return FileType.SEVEN_ZIP;
        return FileType.OTHER;
    }

    public File getFile() { return file; }
    public String getName() { return file.getName(); }
    public FileType getType() { return type; }
    public long getSize() { return file.length(); }
    public long getLastModified() { return file.lastModified(); }
    public boolean isSelected() { return selected; }

    /** Returns a copy carrying the given selection flag; this instance is untouched. */
    public FileItem withSelected(boolean value) {
        return this.selected == value ? this : new FileItem(file, type, value);
    }

    /** {@code true} for every container the picker in decompress mode should show. */
    public boolean isArchive() {
        return type == FileType.ZIP || type == FileType.RAR || type == FileType.SEVEN_ZIP;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        FileItem fileItem = (FileItem) o;
        return Objects.equals(file, fileItem.file);
    }

    @Override
    public int hashCode() {
        return Objects.hash(file);
    }
}
