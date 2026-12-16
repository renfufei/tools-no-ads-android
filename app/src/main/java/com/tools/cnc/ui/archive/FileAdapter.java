package com.tools.cnc.ui.archive;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.tools.cnc.R;
import com.tools.cnc.databinding.ItemFileBinding;
import com.tools.cnc.util.FileUtils;
import com.tools.cnc.util.ThumbnailLoader;

import java.util.Locale;

/**
 * Row list for the file picker and archive browser.
 *
 * <p>Three selection affordances exist, and only the ones a mode actually needs are
 * shown:
 * <ul>
 *   <li>folder rows — a trailing "选择 / 已选" button, used when folders can be added
 *       to a compression list (never in decompress mode);</li>
 *   <li>file rows — a checkbox, used for multi-select compression;</li>
 *   <li>file rows — a trailing check mark, used for single-select modes such as
 *       decompression so the chosen archive is visibly marked.</li>
 * </ul>
 */
public class FileAdapter extends ListAdapter<FileItem, FileAdapter.ViewHolder> {

    public interface OnFileClickListener {
        /** Row body tapped on a folder: enter it. */
        void onFileClick(FileItem item);
    }

    public interface OnFolderPickListener {
        /** Trailing button tapped on a folder: select/deselect the folder. */
        void onFolderPick(FileItem item);
    }

    public interface OnSelectionToggleListener {
        void onSelectionToggle(FileItem item, boolean selected);
    }

    private boolean showFileCheckBox = false;
    private boolean folderPickEnabled = false;
    private boolean showSelectionMark = false;

    private OnFileClickListener clickListener;
    private OnFolderPickListener folderPickListener;
    private OnSelectionToggleListener selectionToggleListener;

    public FileAdapter() {
        super(DIFF_CALLBACK);
    }

    private static final DiffUtil.ItemCallback<FileItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<FileItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull FileItem oldItem, @NonNull FileItem newItem) {
                    return oldItem.getFile().equals(newItem.getFile());
                }

                @Override
                public boolean areContentsTheSame(@NonNull FileItem oldItem, @NonNull FileItem newItem) {
                    return oldItem.equals(newItem) && oldItem.isSelected() == newItem.isSelected();
                }
            };

    public void setOnFileClickListener(OnFileClickListener listener) {
        this.clickListener = listener;
    }

    public void setOnFolderPickListener(OnFolderPickListener listener) {
        this.folderPickListener = listener;
    }

    public void setOnSelectionToggleListener(OnSelectionToggleListener listener) {
        this.selectionToggleListener = listener;
    }

    /**
     * @param showFileCheckBox  show a checkbox on file rows (compress mode)
     * @param folderPickEnabled show the trailing select button on folder rows
     * @param showSelectionMark show a check mark on selected rows (single-select modes)
     */
    public void configureSelectionUi(boolean showFileCheckBox,
                                     boolean folderPickEnabled,
                                     boolean showSelectionMark) {
        this.showFileCheckBox = showFileCheckBox;
        this.folderPickEnabled = folderPickEnabled;
        this.showSelectionMark = showSelectionMark;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemFileBinding binding = ItemFileBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemFileBinding binding;

        ViewHolder(ItemFileBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(FileItem item) {
            binding.tvFileName.setText(item.getName());

            // Selected rows get the tinted fill from bg_file_item plus a stronger
            // label, so the choice stays readable for users who cannot tell the
            // two background shades apart.
            final boolean selected = item.isSelected();
            // Theme attributes live in the library R classes; this module declares no
            // attrs of its own, so com.tools.cnc.R has no R.attr.
            binding.tvFileName.setTextColor(MaterialColors.getColor(binding.tvFileName,
                    selected ? com.google.android.material.R.attr.colorPrimary
                            : com.google.android.material.R.attr.colorOnSurface));
            binding.tvFileName.setTypeface(null,
                    selected ? Typeface.BOLD : Typeface.NORMAL);

            final boolean isFolder = item.getType() == FileItem.FileType.FOLDER;
            bindLeadingTile(item);

            // Folder rows: explicit "select this folder" button, separate from entering it.
            boolean showPickButton = folderPickEnabled && isFolder;
            binding.btnPickFolder.setVisibility(showPickButton ? View.VISIBLE : View.GONE);
            if (showPickButton) {
                binding.btnPickFolder.setText(item.isSelected()
                        ? R.string.picker_selected : R.string.picker_select);
                binding.btnPickFolder.setIconResource(item.isSelected()
                        ? R.drawable.ic_check_circle : R.drawable.ic_add_circle);
                binding.btnPickFolder.setOnClickListener(v -> {
                    if (folderPickListener != null) {
                        folderPickListener.onFolderPick(item);
                    }
                });
            } else {
                binding.btnPickFolder.setOnClickListener(null);
            }

            // Check mark for single-select modes: folders are entered, never selected.
            boolean showMark = showSelectionMark && !isFolder && item.isSelected();
            binding.ivSelectedMark.setVisibility(showMark ? View.VISIBLE : View.GONE);

            boolean showCheckBox = showFileCheckBox && !isFolder;
            binding.cbSelect.setVisibility(showCheckBox ? View.VISIBLE : View.GONE);
            if (showCheckBox) {
                binding.cbSelect.setChecked(item.isSelected());
                binding.cbSelect.setOnClickListener(v -> {
                    if (selectionToggleListener != null) {
                        selectionToggleListener.onSelectionToggle(item,
                                binding.cbSelect.isChecked());
                    }
                });
            } else {
                binding.cbSelect.setOnClickListener(null);
            }

            itemView.setActivated(item.isSelected());
            itemView.setOnClickListener(v -> {
                if (isFolder) {
                    // Enter the folder.
                    if (clickListener != null) {
                        clickListener.onFileClick(item);
                    }
                } else if (selectionToggleListener != null) {
                    selectionToggleListener.onSelectionToggle(item, !item.isSelected());
                } else if (clickListener != null) {
                    clickListener.onFileClick(item);
                }
            });

            itemView.setOnLongClickListener(null);
        }

        /**
         * Draws the leading 44dp tile: a thumbnail for images, the folder / archive
         * icon for those, and a coloured extension tile for everything else. Every
         * branch resets the three children first because rows are recycled.
         */
        private void bindLeadingTile(FileItem item) {
            binding.tvFileExt.setVisibility(View.GONE);
            binding.ivFileThumb.setVisibility(View.GONE);
            binding.ivFileThumb.setTag(null);
            binding.ivFileThumb.setImageDrawable(null);
            binding.ivFileIcon.setVisibility(View.VISIBLE);

            if (item.getType() == FileItem.FileType.FOLDER) {
                binding.ivFileIcon.setImageResource(R.drawable.ic_folder);
                binding.tvFileInfo.setText(FileUtils.formatDate(item.getLastModified()));
                return;
            }

            binding.tvFileInfo.setText(FileUtils.formatFileSize(item.getSize()));

            if (item.isArchive()) {
                binding.ivFileIcon.setImageResource(R.drawable.ic_zip);
                return;
            }

            String name = item.getName();
            if (FileUtils.isImage(name)) {
                binding.ivFileIcon.setImageResource(R.drawable.ic_file_image);
                loadThumbnail(item);
                return;
            }

            String ext = FileUtils.getExtension(name);
            if (ext.isEmpty()) {
                binding.ivFileIcon.setImageResource(R.drawable.ic_file);
                return;
            }
            binding.ivFileIcon.setVisibility(View.GONE);
            binding.tvFileExt.setVisibility(View.VISIBLE);
            binding.tvFileExt.setText(extensionLabel(ext));
            binding.tvFileExt.setBackgroundTintList(
                    ColorStateList.valueOf(extensionColor(ext)));
        }

        /**
         * Loads an image's thumbnail. The tile's tag holds the key of the file it
         * was last bound to: a decode that arrives after the row has been recycled
         * (or rebound to another file) no longer matches and is dropped.
         */
        private void loadThumbnail(FileItem item) {
            final String key = ThumbnailLoader.keyOf(item.getFile());
            binding.ivFileThumb.setTag(key);
            int targetPx = Math.round(48f
                    * binding.fileIconBox.getResources().getDisplayMetrics().density);
            ThumbnailLoader.get().load(item.getFile(), targetPx, bitmap -> {
                if (!key.equals(binding.ivFileThumb.getTag())) {
                    return;
                }
                if (bitmap != null) {
                    binding.ivFileThumb.setImageBitmap(bitmap);
                    binding.ivFileThumb.setVisibility(View.VISIBLE);
                    binding.ivFileIcon.setVisibility(View.GONE);
                }
            });
        }
    }

    /** Up to four upper-case characters for the extension tile ("PDF", "DOCX", "MP4"). */
    private static String extensionLabel(String ext) {
        String upper = ext.toUpperCase(Locale.ROOT);
        return upper.length() > 4 ? upper.substring(0, 4) : upper;
    }

    /** Tile colour by file family, so document types stand apart at a glance. */
    private static int extensionColor(String ext) {
        switch (ext) {
            case "pdf":
                return 0xFFE53935;
            case "doc":
            case "docx":
            case "odt":
            case "rtf":
            case "pages":
                return 0xFF1E88E5;
            case "xls":
            case "xlsx":
            case "csv":
            case "ods":
            case "numbers":
                return 0xFF43A047;
            case "ppt":
            case "pptx":
            case "odp":
            case "key":
                return 0xFFFB8C00;
            case "txt":
            case "md":
            case "log":
                return 0xFF607D8B;
            case "mp3":
            case "wav":
            case "flac":
            case "aac":
            case "ogg":
            case "m4a":
            case "amr":
                return 0xFFEF6C00;
            case "mp4":
            case "mkv":
            case "mov":
            case "avi":
            case "webm":
            case "3gp":
                return 0xFFD81B60;
            case "apk":
            case "apks":
            case "xapk":
                return 0xFF2E7D32;
            case "java":
            case "kt":
            case "py":
            case "js":
            case "ts":
            case "html":
            case "css":
            case "json":
            case "xml":
            case "yml":
            case "yaml":
            case "sh":
            case "c":
            case "cpp":
            case "h":
            case "go":
            case "rs":
                return 0xFF00897B;
            default:
                return 0xFF546E7A;
        }
    }
}
