package com.tools.cnc.ui.archive;

import android.os.Environment;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * File browser backing the picker screen. Works in three modes:
 * <ul>
 *   <li>{@link #MODE_COMPRESS} — lists every file and folder, multi-select.</li>
 *   <li>{@link #MODE_DECOMPRESS} — lists folders plus ZIP/RAR/7Z archives only,
 *       single-select.</li>
 *   <li>{@link #MODE_PICK_DIR} — lists folders only; the current folder itself is the
 *       result (used to choose the compression output directory).</li>
 * </ul>
 */
public class FilePickerViewModel extends ViewModel {

    public static final String MODE_COMPRESS = "compress";
    public static final String MODE_DECOMPRESS = "decompress";
    public static final String MODE_PICK_DIR = "pick_dir";

    /** What the picker list is ordered by; the direction is {@link #sortAscending}. */
    public enum SortField {
        NAME, MODIFIED
    }

    private final MutableLiveData<List<FileItem>> fileList = new MutableLiveData<>();
    private final MutableLiveData<String> currentPath = new MutableLiveData<>();

    private String mode = MODE_COMPRESS;
    private File currentDir;
    private SortField sortField = SortField.NAME;
    private boolean sortAscending = true;

    /** Chinese-aware name order (pinyin), so 中文文件名 do not fall back to code points. */
    private final Collator nameCollator = Collator.getInstance(Locale.CHINA);

    public FilePickerViewModel() {
        navigateTo(Environment.getExternalStorageDirectory());
    }

    public LiveData<List<FileItem>> getFileList() {
        return fileList;
    }

    public LiveData<String> getCurrentPath() {
        return currentPath;
    }

    public void setMode(String mode) {
        if (mode == null) {
            return;
        }
        this.mode = mode;
        loadFiles();
    }

    public boolean isCompressMode() {
        return MODE_COMPRESS.equals(mode);
    }

    public boolean isDirMode() {
        return MODE_PICK_DIR.equals(mode);
    }

    public SortField getSortField() {
        return sortField;
    }

    public boolean isSortAscending() {
        return sortAscending;
    }

    /**
     * Changes the ordering and re-publishes the current directory immediately.
     *
     * <p>Selection is kept: the items are immutable and reordered as-is, so a ticked
     * row still carries its selected flag after the move.</p>
     */
    public void setSort(SortField field, boolean ascending) {
        if (field == null) {
            return;
        }
        sortField = field;
        sortAscending = ascending;
        List<FileItem> items = fileList.getValue();
        if (items != null) {
            List<FileItem> sorted = new ArrayList<>(items);
            sorted.sort(comparator());
            notifyListChanged(sorted);
        }
    }

    public void navigateTo(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        currentDir = dir;
        currentPath.setValue(dir.getAbsolutePath());
        loadFiles();
    }

    public boolean navigateUp() {
        if (currentDir == null) {
            return false;
        }
        File parent = currentDir.getParentFile();
        if (parent != null && parent.canRead()) {
            navigateTo(parent);
            return true;
        }
        return false;
    }

    public File getCurrentDir() {
        return currentDir;
    }

    /**
     * Applies a selection change. In decompress mode selection is exclusive
     * (one archive at a time).
     *
     * <p>Rows are replaced with updated copies rather than mutated in place: the
     * adapter's DiffUtil compares old vs new items, and an object mutated on both
     * sides of the comparison looks unchanged, so the row would keep its old
     * background.</p>
     */
    public void applySelection(FileItem item, boolean selected) {
        if (item == null) {
            return;
        }
        List<FileItem> items = fileList.getValue();
        if (items == null) {
            return;
        }
        boolean exclusive = !isCompressMode();
        List<FileItem> updated = new ArrayList<>(items.size());
        for (FileItem current : items) {
            if (current.getFile().equals(item.getFile())) {
                updated.add(current.withSelected(selected));
            } else if (exclusive && current.isSelected()) {
                // Exclusive selection: the previous archive drops its highlight.
                updated.add(current.withSelected(false));
            } else {
                updated.add(current);
            }
        }
        notifyListChanged(updated);
    }

    public void clearSelection() {
        List<FileItem> items = fileList.getValue();
        if (items != null) {
            List<FileItem> updated = new ArrayList<>(items.size());
            for (FileItem item : items) {
                updated.add(item.isSelected() ? item.withSelected(false) : item);
            }
            notifyListChanged(updated);
        }
    }

    /**
     * Publishes the new list snapshot. Items are immutable, so a changed selection
     * arrives here as a different object and DiffUtil rebinds exactly those rows.
     */
    private void notifyListChanged(List<FileItem> items) {
        fileList.setValue(new ArrayList<>(items));
    }

    public int getSelectedCount() {
        int count = 0;
        List<FileItem> items = fileList.getValue();
        if (items != null) {
            for (FileItem item : items) {
                if (item.isSelected()) {
                    count++;
                }
            }
        }
        return count;
    }

    public List<String> getSelectedPaths() {
        List<String> paths = new ArrayList<>();
        List<FileItem> items = fileList.getValue();
        if (items != null) {
            for (FileItem item : items) {
                if (item.isSelected()) {
                    paths.add(item.getFile().getAbsolutePath());
                }
            }
        }
        return paths;
    }

    /** The selected rows themselves, in list order (decompress mode holds at most one). */
    public List<FileItem> getSelectedItems() {
        List<FileItem> selected = new ArrayList<>();
        List<FileItem> items = fileList.getValue();
        if (items != null) {
            for (FileItem item : items) {
                if (item.isSelected()) {
                    selected.add(item);
                }
            }
        }
        return selected;
    }

    public void refresh() {
        loadFiles();
    }

    /**
     * Folders always stay above files - that is what makes a folder tree
     * navigable regardless of the chosen order. Within each group the list follows
     * {@link #sortField} and {@link #sortAscending}; names use a Chinese collator
     * (pinyin order) instead of raw code points, and exact ties fall back to a
     * plain compare so the order never flickers between loads.
     */
    private Comparator<FileItem> comparator() {
        return (a, b) -> {
            boolean aFolder = a.getType() == FileItem.FileType.FOLDER;
            boolean bFolder = b.getType() == FileItem.FileType.FOLDER;
            if (aFolder != bFolder) {
                return aFolder ? -1 : 1;
            }
            int cmp;
            if (sortField == SortField.MODIFIED) {
                cmp = Long.compare(a.getLastModified(), b.getLastModified());
                if (cmp == 0) {
                    cmp = nameCollator.compare(a.getName(), b.getName());
                }
            } else {
                cmp = nameCollator.compare(a.getName(), b.getName());
                if (cmp == 0) {
                    cmp = a.getName().compareTo(b.getName());
                }
            }
            return sortAscending ? cmp : -cmp;
        };
    }

    private void loadFiles() {
        if (currentDir == null) {
            return;
        }
        File[] files = currentDir.listFiles();
        List<FileItem> items = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                if (file.getName().startsWith(".")) {
                    continue;
                }
                FileItem item = new FileItem(file);
                // Decompress mode only shows folders and supported archives.
                if (FilePickerViewModel.MODE_DECOMPRESS.equals(mode)
                        && item.getType() != FileItem.FileType.FOLDER
                        && !item.isArchive()) {
                    continue;
                }
                // Directory picker only shows folders.
                if (isDirMode() && item.getType() != FileItem.FileType.FOLDER) {
                    continue;
                }
                items.add(item);
            }
            items.sort(comparator());
        }
        fileList.setValue(items);
    }
}
