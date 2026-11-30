package com.tools.cnc.ui.archive;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.tools.cnc.R;
import com.tools.cnc.core.archive.ArchiveEntry;
import com.tools.cnc.databinding.ItemArchiveEntryBinding;
import com.tools.cnc.util.FileUtils;

import java.util.ArrayList;
import java.util.List;

/** Flat, virtualised list of the entries inside an archive. */
public class ArchiveEntryAdapter extends RecyclerView.Adapter<ArchiveEntryAdapter.ViewHolder> {

    private final List<ArchiveEntry> items = new ArrayList<>();

    public void setItems(List<ArchiveEntry> entries) {
        items.clear();
        if (entries != null) {
            items.addAll(entries);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemArchiveEntryBinding binding = ItemArchiveEntryBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {

        private final ItemArchiveEntryBinding binding;

        ViewHolder(ItemArchiveEntryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ArchiveEntry entry) {
            binding.ivEntryIcon.setImageResource(
                    entry.directory ? R.drawable.ic_folder : R.drawable.ic_file);
            binding.tvEntryName.setText(entry.name);
            if (entry.directory) {
                binding.tvEntrySize.setText(R.string.archive_entry_folder);
            } else if (entry.size >= 0) {
                binding.tvEntrySize.setText(FileUtils.formatFileSize(entry.size));
            } else {
                binding.tvEntrySize.setText("");
            }
        }
    }
}
