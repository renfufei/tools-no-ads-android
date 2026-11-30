package com.tools.cnc.ui.archive;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.tools.cnc.R;
import com.tools.cnc.core.archive.ArchiveContents;
import com.tools.cnc.databinding.FragmentArchiveContentsBinding;
import com.tools.cnc.util.FileUtils;

import java.io.File;

/**
 * "What is inside this archive" - the read-only companion to the extraction
 * screen.
 *
 * <p>Kept separate from {@link DecompressFragment} on purpose: the extraction
 * form stays short and every-archive work happens once, while this screen gets
 * the whole height for a virtualised list. Archives with encrypted headers ask
 * for the password here, because without it not even the file names are readable.</p>
 */
public class ArchiveContentsFragment extends Fragment {

    public static final String ARG_ARCHIVE_PATH = "archive_path";
    public static final String ARG_PASSWORD = "password";

    private FragmentArchiveContentsBinding binding;
    private ArchiveContentsViewModel viewModel;
    private ArchiveEntryAdapter adapter;

    private File archiveFile;
    @Nullable
    private String password;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentArchiveContentsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Bundle args = getArguments();
        String path = args == null ? null : args.getString(ARG_ARCHIVE_PATH);
        password = args == null ? null : args.getString(ARG_PASSWORD);
        archiveFile = path == null ? null : new File(path);

        adapter = new ArchiveEntryAdapter();
        binding.recyclerEntries.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerEntries.setAdapter(adapter);

        binding.btnUnlock.setOnClickListener(v -> unlockWithTypedPassword());

        viewModel = new ViewModelProvider(this).get(ArchiveContentsViewModel.class);
        viewModel.getContents().observe(getViewLifecycleOwner(), this::applyContents);
        viewModel.isLoading().observe(getViewLifecycleOwner(), this::applyLoading);

        if (archiveFile == null || !archiveFile.isFile()) {
            binding.tvSummary.setText(R.string.archive_contents_failed);
            binding.tvNotice.setText(R.string.open_unsupported);
            binding.tvEmpty.setText(R.string.archive_contents_failed);
            binding.tvEmpty.setVisibility(View.VISIBLE);
            binding.btnUnlock.setEnabled(false);
            return;
        }

        viewModel.load(archiveFile, password);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    // -------------------------------------------------------------------------
    // Rendering
    // -------------------------------------------------------------------------

    private void applyLoading(Boolean loading) {
        if (binding == null) {
            return;
        }
        boolean busy = Boolean.TRUE.equals(loading);
        binding.loading.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.recyclerEntries.setVisibility(busy ? View.INVISIBLE : View.VISIBLE);
        if (busy) {
            binding.tvEmpty.setVisibility(View.GONE);
        }
    }

    private void applyContents(ArchiveContents contents) {
        if (binding == null || contents == null) {
            return;
        }

        if (contents.error != null) {
            adapter.setItems(null);
            binding.passwordPanel.setVisibility(View.GONE);
            binding.tvSummary.setText(R.string.archive_contents_failed);
            binding.tvNotice.setText(contents.error);
            binding.tvEmpty.setText(contents.error);
            binding.tvEmpty.setVisibility(View.VISIBLE);
            return;
        }

        if (contents.needsPassword) {
            adapter.setItems(null);
            binding.passwordPanel.setVisibility(View.VISIBLE);
            binding.tvSummary.setText(R.string.archive_contents_header_encrypted);
            binding.tvNotice.setText("");
            binding.tvEmpty.setVisibility(View.GONE);
            return;
        }

        binding.passwordPanel.setVisibility(View.GONE);
        adapter.setItems(contents.entries);

        if (contents.isEmpty()) {
            binding.tvSummary.setText(R.string.archive_contents_empty);
            binding.tvNotice.setText("");
            binding.tvEmpty.setText(R.string.archive_contents_empty);
            binding.tvEmpty.setVisibility(View.VISIBLE);
            return;
        }

        binding.tvSummary.setText(getString(R.string.archive_contents_summary,
                contents.fileCount, contents.folderCount));

        StringBuilder notice = new StringBuilder(getString(R.string.archive_contents_unpacked,
                FileUtils.formatFileSize(contents.unpackedSize)));
        if (contents.encrypted) {
            notice.append(" · ").append(getString(R.string.archive_contents_encrypted_tag));
        }
        if (contents.isTruncated()) {
            notice.append('\n').append(getString(R.string.archive_contents_truncated,
                    contents.entries.size(), contents.totalCount));
        }
        binding.tvNotice.setText(notice.toString());
        binding.tvEmpty.setVisibility(View.GONE);
    }

    // -------------------------------------------------------------------------
    // Unlock
    // -------------------------------------------------------------------------

    /** Reads the archive again with the password the user typed. */
    private void unlockWithTypedPassword() {
        if (binding == null || archiveFile == null) {
            return;
        }
        CharSequence typed = binding.etPassword.getText();
        String value = typed == null ? "" : typed.toString();
        if (value.isEmpty()) {
            binding.layoutPassword.setError(
                    getString(R.string.archive_contents_password_hint));
            return;
        }
        binding.layoutPassword.setError(null);
        password = value;
        viewModel.load(archiveFile, password);
    }
}
