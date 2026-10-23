package com.tools.cnc.ui.filetype;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.tools.cnc.R;
import com.tools.cnc.databinding.ItemFileTypeResultBinding;
import com.tools.cnc.util.FileUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders one card per detected file: identity, what the magic bytes say, the file
 * metadata and a verdict that spells out whether the extension was telling the truth.
 */
public class FileTypeResultAdapter extends RecyclerView.Adapter<FileTypeResultAdapter.ViewHolder> {

    /** Outcome of comparing the declared extension with the detected content. */
    public enum Status {
        /** Extension and content agree. */
        MATCH,
        /** Content resolved to a different format than the name suggests. */
        MISMATCH,
        /** Content identified, but the file name carries no extension at all. */
        NO_EXT,
        /** Header matched no known signature. */
        UNKNOWN,
        /** The file could not be read at all. */
        ERROR
    }

    public static class FileTypeResult {
        public final String fileName;
        /** Extension taken from the name, without a dot; may be empty. */
        public final String declaredExtension;
        /** Human readable format name from the signature table; may be empty. */
        public final String detectedDescription;
        public final String detectedMime;
        /** Canonical extension of the detected format; may be empty. */
        public final String detectedExtension;
        /** Size in bytes, or -1 when unknown. */
        public final long size;
        /** Last modified millis, or -1 when unknown. */
        public final long lastModified;
        /** True when only part of the header could be read (small file). */
        public final boolean lowConfidence;
        public final Status status;

        public FileTypeResult(String fileName, String declaredExtension,
                              String detectedDescription, String detectedMime,
                              String detectedExtension, long size, long lastModified,
                              boolean lowConfidence, Status status) {
            this.fileName = fileName;
            this.declaredExtension = declaredExtension == null ? "" : declaredExtension;
            this.detectedDescription = detectedDescription == null ? "" : detectedDescription;
            this.detectedMime = detectedMime == null ? "" : detectedMime;
            this.detectedExtension = detectedExtension == null ? "" : detectedExtension;
            this.size = size;
            this.lastModified = lastModified;
            this.lowConfidence = lowConfidence;
            this.status = status;
        }

        public boolean isMismatch() {
            return status == Status.MISMATCH;
        }
    }

    private List<FileTypeResult> results = new ArrayList<>();

    public void setResults(List<FileTypeResult> results) {
        this.results = results;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemFileTypeResultBinding binding = ItemFileTypeResultBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(results.get(position));
    }

    @Override
    public int getItemCount() {
        return results.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {

        private final ItemFileTypeResultBinding binding;

        ViewHolder(ItemFileTypeResultBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(FileTypeResult result) {
            Context context = binding.getRoot().getContext();

            binding.tvFileName.setText(result.fileName);
            binding.ivIcon.setImageResource(iconFor(result));
            binding.ivIcon.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.primary)));

            binding.tvType.setText(typeLine(context, result));
            binding.tvMeta.setText(metaLine(context, result));

            applyStatus(context, result);
        }

        /** "JPEG 图片 · image/jpeg", or the unknown placeholder. */
        private String typeLine(Context context, FileTypeResult result) {
            if (result.detectedDescription.isEmpty()) {
                return context.getString(R.string.filetype_type_unknown);
            }
            return result.detectedMime.isEmpty()
                    ? result.detectedDescription
                    : result.detectedDescription + " · " + result.detectedMime;
        }

        /** "1.2 MB · 2026-10-18 21:03", dropping whatever the provider did not report. */
        private String metaLine(Context context, FileTypeResult result) {
            String size = result.size >= 0
                    ? FileUtils.formatFileSize(result.size)
                    : context.getString(R.string.filetype_meta_size_unknown);
            if (result.lastModified <= 0) {
                return size;
            }
            return context.getString(R.string.filetype_meta,
                    size, FileUtils.formatDate(result.lastModified));
        }

        private void applyStatus(Context context, FileTypeResult result) {
            int labelRes;
            @ColorRes int colorRes;
            switch (result.status) {
                case MATCH:
                    labelRes = R.string.filetype_status_match;
                    colorRes = R.color.match_color;
                    break;
                case MISMATCH:
                    labelRes = R.string.filetype_status_mismatch;
                    colorRes = R.color.mismatch_color;
                    break;
                case NO_EXT:
                    labelRes = R.string.filetype_status_no_ext;
                    colorRes = R.color.status_neutral;
                    break;
                case ERROR:
                    labelRes = R.string.filetype_status_error;
                    colorRes = R.color.status_neutral;
                    break;
                case UNKNOWN:
                default:
                    labelRes = R.string.filetype_status_unknown;
                    colorRes = R.color.status_neutral;
                    break;
            }
            int color = ContextCompat.getColor(context, colorRes);
            binding.tvStatus.setText(labelRes);
            binding.tvStatus.setTextColor(color);
            // Same hue at ~12% alpha keeps the chip readable in light and dark themes.
            binding.tvStatus.setBackgroundTintList(ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(color, 0x1F)));

            binding.tvVerdict.setText(verdictLine(context, result));
            binding.tvVerdict.setTextColor(color);
        }

        private String verdictLine(Context context, FileTypeResult result) {
            switch (result.status) {
                case MATCH:
                    return context.getString(R.string.filetype_verdict_match,
                            result.declaredExtension);
                case MISMATCH:
                    return context.getString(R.string.filetype_verdict_mismatch,
                            result.declaredExtension, result.detectedDescription,
                            result.detectedExtension)
                            + (result.lowConfidence
                            ? context.getString(R.string.filetype_confidence_low) : "");
                case NO_EXT:
                    return context.getString(R.string.filetype_verdict_no_ext,
                            result.detectedDescription, result.detectedExtension);
                case ERROR:
                    return context.getString(R.string.filetype_verdict_error);
                case UNKNOWN:
                default:
                    return context.getString(R.string.filetype_verdict_unknown);
            }
        }

        private int iconFor(FileTypeResult result) {
            String mime = result.detectedMime;
            if (mime.startsWith("image/")) {
                return R.drawable.ic_image;
            }
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                return R.drawable.ic_file;
            }
            if (mime.contains("zip") || mime.contains("rar")) {
                return R.drawable.ic_zip;
            }
            return R.drawable.ic_file;
        }
    }
}
