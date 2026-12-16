package com.tools.cnc.ui.archive;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.NavBackStackEntry;
import androidx.navigation.NavController;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.tools.cnc.R;
import com.tools.cnc.databinding.FragmentFilePickerBinding;
import com.tools.cnc.ui.UpNavigable;
import com.tools.cnc.util.FileUtils;

import java.io.File;
import java.util.List;

/**
 * File picker screen, driven by {@link #ARG_MODE}:
 * <ul>
 *   <li>compress — multi-select files and folders, then continue to the
 *       compression screen;</li>
 *   <li>decompress — single-select a ZIP/RAR/7Z, then continue to the decompression
 *       screen (folders are only entered, never selected);</li>
 *   <li>pick_dir — browse folders only and confirm the current one (used for the
 *       compression/decompression output directory).</li>
 * </ul>
 */
public class FilePickerFragment extends Fragment implements UpNavigable {

    public static final String ARG_MODE = "picker_mode";
    /** Optional initial folder, used by the directory picker. */
    public static final String ARG_START_DIR = "picker_start_dir";

    private static final String PREFS_PICKER = "picker_prefs";
    private static final String KEY_SORT_FIELD = "sort_field";
    private static final String KEY_SORT_ASCENDING = "sort_ascending";

    private FragmentFilePickerBinding binding;
    private FilePickerViewModel viewModel;
    private FileAdapter adapter;
    private String mode = FilePickerViewModel.MODE_COMPRESS;
    private boolean compressMode = true;
    private boolean dirMode = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentFilePickerBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Bundle args = getArguments();
        mode = args == null
                ? FilePickerViewModel.MODE_COMPRESS
                : args.getString(ARG_MODE, FilePickerViewModel.MODE_COMPRESS);
        compressMode = FilePickerViewModel.MODE_COMPRESS.equals(mode);
        dirMode = FilePickerViewModel.MODE_PICK_DIR.equals(mode);

        viewModel = new ViewModelProvider(this).get(FilePickerViewModel.class);
        viewModel.setMode(mode);
        applySavedSort();

        // Open on the caller's folder when it asked for one.
        String startDir = args == null ? null : args.getString(ARG_START_DIR);
        if (startDir != null) {
            viewModel.navigateTo(new File(startDir));
        }

        if (dirMode) {
            binding.tvPickerHint.setText(R.string.picker_hint_dir);
            binding.tvEmpty.setText(R.string.picker_empty_dir);
            binding.btnConfirm.setText(R.string.picker_use_current_dir);
        } else if (compressMode) {
            binding.tvPickerHint.setText(R.string.picker_hint_compress);
            binding.tvEmpty.setText(R.string.file_picker_empty);
            binding.btnConfirm.setText(R.string.file_picker_confirm);
        } else {
            binding.tvPickerHint.setText(R.string.picker_hint_decompress);
            binding.tvEmpty.setText(R.string.picker_empty_decompress);
            binding.btnConfirm.setText(R.string.file_picker_confirm);
        }
        updateToolbarTitle();

        adapter = new FileAdapter();
        // Folder rows get an explicit pick button so "enter" and "select" are distinct.
        // Decompress mode never selects folders: it only marks the chosen archive with
        // a check mark (multi-select compression keeps the checkbox instead).
        adapter.configureSelectionUi(compressMode, compressMode, !compressMode && !dirMode);
        binding.recyclerFiles.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerFiles.setAdapter(adapter);

        adapter.setOnFileClickListener(item -> viewModel.navigateTo(item.getFile()));
        adapter.setOnFolderPickListener(item ->
                applySelection(item, !item.isSelected()));
        adapter.setOnSelectionToggleListener(this::applySelection);

        viewModel.getFileList().observe(getViewLifecycleOwner(), items -> {
            adapter.submitList(items);
            binding.tvEmpty.setVisibility(
                    (items == null || items.isEmpty()) ? View.VISIBLE : View.GONE);
            updateBottomBar();
        });

        viewModel.getCurrentPath().observe(getViewLifecycleOwner(), path -> {
            binding.tvCurrentPath.setText(path);
            updateBottomBar();
        });

        binding.btnConfirm.setOnClickListener(v -> confirmSelection());
        binding.btnSort.setOnClickListener(v -> showSortDialog());

        // The sort dialog reports its choice back through the Fragment Result API;
        // the listener lives on this fragment's child manager (where the dialog is
        // shown), so it is restored along with the view.
        getChildFragmentManager().setFragmentResultListener(
                PickerSortDialogFragment.RESULT_KEY, getViewLifecycleOwner(),
                (requestKey, result) -> {
                    String field = result.getString(PickerSortDialogFragment.RESULT_FIELD,
                            PickerSortDialogFragment.FIELD_NAME);
                    boolean ascending = result.getBoolean(
                            PickerSortDialogFragment.RESULT_ASCENDING, true);
                    applySort(PickerSortDialogFragment.FIELD_MODIFIED.equals(field)
                                    ? FilePickerViewModel.SortField.MODIFIED
                                    : FilePickerViewModel.SortField.NAME,
                            ascending, true);
                });

        requireActivity().getOnBackPressedDispatcher().addCallback(
                getViewLifecycleOwner(), new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        if (viewModel.navigateUp()) {
                            return;
                        }
                        // At the file system root: back leaves the picker (the same as
                        // the "取消" action). Re-dispatching to the system here is what
                        // used to close the whole app.
                        Navigation.findNavController(requireView()).popBackStack();
                    }
                });

        updateBottomBar();
    }

    /** Toolbar title reflects what the user is picking. */
    private void updateToolbarTitle() {
        if (!(getActivity() instanceof androidx.appcompat.app.AppCompatActivity)) {
            return;
        }
        androidx.appcompat.app.ActionBar actionBar =
                ((androidx.appcompat.app.AppCompatActivity) getActivity()).getSupportActionBar();
        if (actionBar == null) {
            return;
        }
        if (dirMode) {
            actionBar.setTitle(R.string.picker_title_dir);
        } else if (compressMode) {
            actionBar.setTitle(R.string.file_picker_title);
        } else {
            actionBar.setTitle(R.string.picker_title_decompress);
        }
    }

    /**
     * The toolbar up arrow browses one directory up instead of leaving the picker: in a
     * file browser "up" means the parent folder, and exiting the picker has its own
     * "取消" action in the app bar. Only at the file system root does the arrow fall
     * back to closing the picker, which the activity does when this returns false.
     *
     * <p>Called by the activity rather than wired to the toolbar directly: a listener
     * installed here survived the fragment and crashed every later arrow tap.</p>
     */
    @Override
    public boolean navigateUpInPage() {
        return viewModel != null && viewModel.navigateUp();
    }

    private void applySelection(FileItem item, boolean selected) {
        viewModel.applySelection(item, selected);
        updateBottomBar();
    }

    /**
     * Bottom bar always answers "what am I about to act on?":
     * <ul>
     *   <li>decompress — the chosen archive's name plus size and date, because a bare
     *       "已选 1 个" leaves the user guessing which file was tapped;</li>
     *   <li>compress — the count plus the first few names;</li>
     *   <li>pick_dir — the folder that will be used.</li>
     * </ul>
     */
    private void updateBottomBar() {
        List<FileItem> selected = viewModel.getSelectedItems();

        if (dirMode) {
            // Nothing to select: the folder currently being browsed is the answer.
            File dir = viewModel.getCurrentDir();
            binding.btnConfirm.setEnabled(dir != null);
            binding.tvSelectedPrimary.setText(R.string.picker_selected_dir_label);
            binding.tvSelectedDetail.setText(dir == null ? "" : dir.getAbsolutePath());
            showSelectionMark(dir != null);
            return;
        }

        binding.btnConfirm.setEnabled(!selected.isEmpty());
        if (compressMode) {
            binding.tvSelectedPrimary.setText(selected.isEmpty()
                    ? getString(R.string.picker_selected_none_files)
                    : getString(R.string.file_picker_selected_count, selected.size()));
            binding.tvSelectedDetail.setText(selected.isEmpty() ? "" : describeSelection(selected));
        } else if (selected.isEmpty()) {
            binding.tvSelectedPrimary.setText(R.string.picker_selected_none_archive);
            binding.tvSelectedDetail.setText(R.string.picker_selected_none_hint);
        } else {
            FileItem item = selected.get(0);
            binding.tvSelectedPrimary.setText(item.getName());
            binding.tvSelectedDetail.setText(getString(R.string.picker_selected_meta,
                    FileUtils.formatFileSize(item.getSize()),
                    FileUtils.formatDate(item.getLastModified())));
        }
        showSelectionMark(!selected.isEmpty());
    }

    /** First few names joined with "、", with a "等 N 个" tail when the list is longer. */
    private String describeSelection(List<FileItem> selected) {
        StringBuilder text = new StringBuilder();
        int shown = Math.min(selected.size(), 3);
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                text.append('、');
            }
            text.append(selected.get(i).getName());
        }
        if (selected.size() > shown) {
            text.append(getString(R.string.picker_selected_more, selected.size() - shown));
        }
        return text.toString();
    }

    private void showSelectionMark(boolean visible) {
        binding.ivSelectedState.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void confirmSelection() {
        if (dirMode) {
            File dir = viewModel.getCurrentDir();
            if (dir == null) {
                return;
            }
            new ViewModelProvider(requireActivity())
                    .get(PickerResultViewModel.class)
                    .setPickedDirectory(dir.getAbsolutePath());
            Navigation.findNavController(requireView()).popBackStack();
            return;
        }

        List<String> paths = viewModel.getSelectedPaths();
        if (paths.isEmpty()) {
            return;
        }

        NavController navController = Navigation.findNavController(requireView());
        if (FilePickerViewModel.MODE_DECOMPRESS.equals(mode)) {
            // Continue to the decompression screen; the picker is popped by the action
            // so backing out of extraction returns straight to the archive menu.
            navController.navigate(R.id.action_picker_to_decompress,
                    DecompressFragment.argsFor(paths.get(0)));
            return;
        }

        // Hand the selection over to the compression screen.
        new ViewModelProvider(requireActivity())
                .get(PickerResultViewModel.class)
                .setPickedPaths(paths);

        NavBackStackEntry previous = navController.getPreviousBackStackEntry();
        if (previous != null
                && previous.getDestination().getId() == R.id.compressFragment) {
            // Adding more files to an existing selection: return to that screen
            // instead of stacking another compression screen on top of it.
            navController.popBackStack();
        } else {
            navController.navigate(R.id.action_picker_to_compress);
        }
    }

    // -------------------------------------------------------------------------
    // Sorting
    // -------------------------------------------------------------------------

    /** Restores the sort chosen on a previous visit; defaults to name A→Z. */
    private void applySavedSort() {
        SharedPreferences prefs =
                requireContext().getSharedPreferences(PREFS_PICKER, Context.MODE_PRIVATE);
        String field = prefs.getString(KEY_SORT_FIELD, null);
        if (field == null) {
            updateSortLabel();
            return;
        }
        applySort(PickerSortDialogFragment.FIELD_MODIFIED.equals(field)
                        ? FilePickerViewModel.SortField.MODIFIED
                        : FilePickerViewModel.SortField.NAME,
                prefs.getBoolean(KEY_SORT_ASCENDING, true), false);
    }

    private void applySort(FilePickerViewModel.SortField field, boolean ascending,
                           boolean persist) {
        viewModel.setSort(field, ascending);
        updateSortLabel();
        if (!persist) {
            return;
        }
        requireContext().getSharedPreferences(PREFS_PICKER, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SORT_FIELD,
                        field == FilePickerViewModel.SortField.MODIFIED
                                ? PickerSortDialogFragment.FIELD_MODIFIED
                                : PickerSortDialogFragment.FIELD_NAME)
                .putBoolean(KEY_SORT_ASCENDING, ascending)
                .apply();
    }

    /** Button label mirrors the active order, e.g. "名称 ↑" or "时间 ↓". */
    private void updateSortLabel() {
        if (binding == null || viewModel == null) {
            return;
        }
        boolean byName = viewModel.getSortField() == FilePickerViewModel.SortField.NAME;
        boolean ascending = viewModel.isSortAscending();
        int label;
        if (byName) {
            label = ascending
                    ? R.string.picker_sort_button_name_asc
                    : R.string.picker_sort_button_name_desc;
        } else {
            label = ascending
                    ? R.string.picker_sort_button_modified_asc
                    : R.string.picker_sort_button_modified_desc;
        }
        binding.btnSort.setText(label);
    }

    private void showSortDialog() {
        PickerSortDialogFragment.newInstance(
                        viewModel.getSortField() == FilePickerViewModel.SortField.MODIFIED
                                ? PickerSortDialogFragment.FIELD_MODIFIED
                                : PickerSortDialogFragment.FIELD_NAME,
                        viewModel.isSortAscending())
                .show(getChildFragmentManager(), PickerSortDialogFragment.RESULT_KEY);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
