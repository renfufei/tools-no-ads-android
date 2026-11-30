package com.tools.cnc.ui.archive;

import android.os.Environment;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

    private final MutableLiveData<List<FileItem>> fileList = new MutableLiveData<>();
    private final MutableLiveData<String> currentPath = new MutableLiveData<>();

    private String mode = MODE_COMPRESS;
    private File currentDir;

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

    private void loadFiles() {
        if (currentDir == null) {
            return;
        }
        File[] files = currentDir.listFiles();
        List<FileItem> items = new ArrayList<>();
        if (files != null) {
            Arrays.sort(files, (a, b) -> {
                if (a.isDirectory() && !b.isDirectory()) return -1;
                if (!a.isDirectory() && b.isDirectory()) return 1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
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
        }
        fileList.setValue(items);
    }
}
