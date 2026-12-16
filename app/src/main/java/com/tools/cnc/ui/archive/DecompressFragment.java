package com.tools.cnc.ui.archive;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.Navigation;

import com.tools.cnc.R;
import com.tools.cnc.core.archive.ArchiveCallback;
import com.tools.cnc.core.archive.ArchiveContents;
import com.tools.cnc.core.archive.ArchiveFormat;
import com.tools.cnc.core.archive.ArchiveManager;
import com.tools.cnc.databinding.FragmentDecompressBinding;
import com.tools.cnc.util.FileUtils;
import com.tools.cnc.util.ScreenUtils;
import com.tools.cnc.util.StorageHelper;

import java.io.File;

/**
 * Decompression screen. Mirrors the compression flow: the archive to extract, the
 * destination folder (changeable) and the output folder name are all set here, so the
 * previous dialog - which could not show any of that - is gone.
 */
public class DecompressFragment extends Fragment {

    public static final String ARG_ARCHIVE_PATH = "archive_path";

    private FragmentDecompressBinding binding;
    private DecompressViewModel viewModel;
    private ProgressDialogFragment progressDialog;

    private File archiveFile;
    private File targetDir;

    private final TextWatcher folderNameWatcher = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (binding == null) {
                return;
            }
            binding.layoutFolderName.setError(null);
            updateFinalPath();
        }
    };

    /** Builds the navigation arguments for this screen. */
    public static Bundle argsFor(String archivePath) {
        Bundle args = new Bundle();
        args.putString(ARG_ARCHIVE_PATH, archivePath);
        return args;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentDecompressBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        viewModel = new ViewModelProvider(this).get(DecompressViewModel.class);

        applyResponsiveLayout();

        Bundle args = getArguments();
        String path = args == null ? null : args.getString(ARG_ARCHIVE_PATH);
        archiveFile = path == null ? null : new File(path);

        if (archiveFile == null || !archiveFile.exists()) {
            binding.tvArchiveName.setText(path == null ? "" : path);
            binding.btnStartDecompress.setEnabled(false);
            ErrorDialogFragment.showError(getChildFragmentManager(), getString(R.string.error),
                    "压缩包不存在或已被移动：\n" + (path == null ? "（无路径）" : path));
            return;
        }

        binding.tvArchiveName.setText(archiveFile.getName());
        binding.tvArchiveInfo.setText(getString(R.string.decompress_info,
                FileUtils.formatFileSize(archiveFile.length()),
                ArchiveFormat.describe(archiveFile),
                FileUtils.formatDate(archiveFile.lastModified())));

        String savedDir = viewModel.getTargetDirPath();
        targetDir = savedDir != null ? new File(savedDir) : defaultTargetDir();
        viewModel.setTargetDirPath(targetDir.getAbsolutePath());
        binding.tvTargetDir.setText(targetDir.getAbsolutePath());

        // A restored view state overrides this with whatever the user typed.
        String savedName = viewModel.getFolderName();
        binding.etFolderName.setText(savedName != null ? savedName : defaultFolderName());
        binding.etFolderName.addTextChangedListener(folderNameWatcher);

        binding.btnChangeTargetDir.setOnClickListener(v -> openDirectoryPicker());
        binding.btnStartDecompress.setOnClickListener(v -> onStartClicked());
        binding.btnViewContents.setOnClickListener(v -> openContents());

        viewModel.getArchiveInfo().observe(getViewLifecycleOwner(), this::applyArchiveInfo);
        viewModel.getIsDecompressing().observe(getViewLifecycleOwner(), this::applyBusy);
        viewModel.getContents().observe(getViewLifecycleOwner(), this::applyContents);
        viewModel.loadArchiveInfo(archiveFile);
        viewModel.loadContents(archiveFile);

        new ViewModelProvider(requireActivity()).get(PickerResultViewModel.class)
                .getPickedDirectory().observe(getViewLifecycleOwner(), this::handlePickedDirectory);

        updateFinalPath();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    // -------------------------------------------------------------------------
    // Destination
    // -------------------------------------------------------------------------

    /**
     * Output goes next to the archive unless the user picked somewhere else.
     *
     * <p>An archive opened from another app only lives as a copy in our cache,
     * and cache folders are invisible to the user - extracting there would look
     * like nothing happened. Those archives default to the app's normal archive
     * output folder instead.</p>
     */
    private File defaultTargetDir() {
        File parent = archiveFile.getParentFile();
        if (parent != null && !isInsideCache(parent)) {
            return parent;
        }
        return StorageHelper.getArchiveOutputDir(requireContext());
    }

    private boolean isInsideCache(File file) {
        try {
            String cacheRoot = requireContext().getCacheDir().getCanonicalPath();
            return file.getCanonicalPath().startsWith(cacheRoot);
        } catch (Exception e) {
            return false;
        }
    }

    /** Default output folder name: the archive name without its extension. */
    private String defaultFolderName() {
        return FileUtils.getNameWithoutExtension(archiveFile.getName());
    }

    /**
     * Landscape: form on the left, primary action in a right-hand rail. The form plus a
     * bottom bar does not fit the short landscape viewport.
     */
    private void applyResponsiveLayout() {
        if (!ScreenUtils.isLandscape(requireContext())) {
            return;
        }
        binding.getRoot().setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout.LayoutParams bodyParams =
                (LinearLayout.LayoutParams) binding.paneBody.getLayoutParams();
        bodyParams.width = 0;
        bodyParams.height = LinearLayout.LayoutParams.MATCH_PARENT;
        bodyParams.weight = 1f;
        binding.paneBody.setLayoutParams(bodyParams);

        LinearLayout.LayoutParams actionParams =
                (LinearLayout.LayoutParams) binding.paneAction.getLayoutParams();
        actionParams.width = getResources().getDimensionPixelSize(R.dimen.action_rail_width);
        actionParams.height = LinearLayout.LayoutParams.MATCH_PARENT;
        actionParams.weight = 0f;
        actionParams.setMarginStart(
                getResources().getDimensionPixelSize(R.dimen.page_padding));
        binding.paneAction.setLayoutParams(actionParams);
    }

    private void openDirectoryPicker() {
        Bundle args = new Bundle();
        args.putString(FilePickerFragment.ARG_MODE, FilePickerViewModel.MODE_PICK_DIR);
        args.putString(FilePickerFragment.ARG_START_DIR,
                targetDir != null ? targetDir.getAbsolutePath() : null);
        Navigation.findNavController(requireView())
                .navigate(R.id.action_decompress_to_picker, args);
    }

    private void handlePickedDirectory(String path) {
        if (path == null || binding == null) {
            return;
        }
        targetDir = new File(path);
        viewModel.setTargetDirPath(path);
        binding.tvTargetDir.setText(path);
        updateFinalPath();
        new ViewModelProvider(requireActivity()).get(PickerResultViewModel.class)
                .consumeDirectory();
    }

    private void updateFinalPath() {
        if (binding == null) {
            return;
        }
        if (targetDir == null) {
            binding.tvFinalPath.setText("");
            return;
        }
        String name = binding.etFolderName.getText() == null
                ? "" : binding.etFolderName.getText().toString().trim();
        binding.tvFinalPath.setText(getString(R.string.decompress_final_path,
                new File(targetDir, name).getAbsolutePath()));
    }

    // -------------------------------------------------------------------------
    // Archive info
    // -------------------------------------------------------------------------

    private void applyArchiveInfo(DecompressViewModel.ArchiveInfo info) {
        if (binding == null || info == null) {
            return;
        }
        // RAR5 is now handled by the bundled 7-Zip engine, so only the
        // encrypted flag still changes the form.
        binding.layoutPasswordWrapper.setVisibility(info.encrypted ? View.VISIBLE : View.GONE);
        binding.btnStartDecompress.setEnabled(
                !Boolean.TRUE.equals(viewModel.getIsDecompressing().getValue()));
        if (info.encrypted) {
            binding.etPassword.requestFocus();
        }
    }

    private void applyBusy(Boolean busy) {
        if (binding == null) {
            return;
        }
        boolean isBusy = Boolean.TRUE.equals(busy);
        binding.btnChangeTargetDir.setEnabled(!isBusy);
        binding.etFolderName.setEnabled(!isBusy);
        binding.etPassword.setEnabled(!isBusy);
        binding.btnStartDecompress.setEnabled(!isBusy);
    }

    // -------------------------------------------------------------------------
    // Contents overview
    // -------------------------------------------------------------------------

    /** Fills the "what is inside" card: counts, unpacked size, or why it is unknown. */
    private void applyContents(ArchiveContents contents) {
        if (binding == null || contents == null) {
            return;
        }
        if (contents.error != null) {
            binding.tvContentSummary.setText(R.string.archive_contents_failed);
            binding.tvContentDetail.setText(contents.error);
            binding.btnViewContents.setEnabled(false);
            return;
        }
        if (contents.needsPassword) {
            binding.tvContentSummary.setText(R.string.archive_contents_header_encrypted);
            binding.tvContentDetail.setText("");
            binding.btnViewContents.setEnabled(true);
            return;
        }
        if (contents.isEmpty()) {
            binding.tvContentSummary.setText(R.string.archive_contents_empty);
            binding.tvContentDetail.setText("");
            binding.btnViewContents.setEnabled(false);
            return;
        }

        binding.btnViewContents.setEnabled(true);
        binding.tvContentSummary.setText(getString(R.string.archive_contents_summary,
                contents.fileCount, contents.folderCount));
        String detail = getString(R.string.archive_contents_unpacked,
                FileUtils.formatFileSize(contents.unpackedSize));
        if (contents.encrypted) {
            detail = detail + " · " + getString(R.string.archive_contents_encrypted_tag);
        }
        binding.tvContentDetail.setText(detail);
    }

    /** Opens the full entry list, carrying any password the user already typed. */
    private void openContents() {
        if (archiveFile == null) {
            return;
        }
        Bundle args = new Bundle();
        args.putString(ArchiveContentsFragment.ARG_ARCHIVE_PATH, archiveFile.getAbsolutePath());
        CharSequence password = binding.etPassword.getText();
        if (password != null && password.length() > 0) {
            args.putString(ArchiveContentsFragment.ARG_PASSWORD, password.toString());
        }
        Navigation.findNavController(requireView())
                .navigate(R.id.action_decompress_to_contents, args);
    }

    // -------------------------------------------------------------------------
    // Extraction
    // -------------------------------------------------------------------------

    private void onStartClicked() {
        final String folderName = validatedFolderName();
        if (folderName == null) {
            return;
        }

        File dir = targetDir != null ? targetDir : defaultTargetDir();
        if (!dir.exists() && !dir.mkdirs()) {
            ErrorDialogFragment.showError(getChildFragmentManager(), getString(R.string.error),
                    getString(R.string.compress_dir_unusable, dir.getAbsolutePath()));
            return;
        }

        String password = null;
        if (binding.layoutPasswordWrapper.getVisibility() == View.VISIBLE) {
            CharSequence typed = binding.etPassword.getText();
            password = typed == null ? "" : typed.toString();
            if (password.isEmpty()) {
                binding.layoutPassword.setError(getString(R.string.decompress_encrypted_hint));
                return;
            }
            binding.layoutPassword.setError(null);
        }

        viewModel.setTargetDirPath(dir.getAbsolutePath());
        viewModel.setFolderName(folderName);

        final File outputDir = new File(dir, folderName);

        progressDialog = ProgressDialogFragment.newInstance(getString(R.string.decompressing));
        progressDialog.show(getChildFragmentManager(), "progress");
        viewModel.setDecompressing(true);

        new ArchiveManager().decompress(archiveFile, outputDir, password, new ArchiveCallback() {
            @Override
            public void onProgress(int percentage, String currentFile) {
                if (progressDialog != null) {
                    progressDialog.updateProgress(percentage, currentFile);
                }
            }

            @Override
            public void onSuccess(String outputPath) {
                viewModel.setDecompressing(false);
                dismissProgress();
                // A toast disappears before the path can be read; the dialog states
                // where the files went and can open that folder straight away.
                ArchiveDoneDialogFragment.newInstance(
                                getString(R.string.decompress_done_title),
                                getString(R.string.decompress_done_summary),
                                outputPath,
                                outputPath,
                                getString(R.string.decompress_done_hint))
                        .show(getChildFragmentManager(), ArchiveDoneDialogFragment.TAG);
            }

            @Override
            public void onError(String message) {
                viewModel.setDecompressing(false);
                dismissProgress();
                // Wrong password: reveal the field so the user can retype it
                // without leaving the screen.
                if (binding != null && message != null && message.contains("密码")) {
                    binding.layoutPasswordWrapper.setVisibility(View.VISIBLE);
                    binding.etPassword.requestFocus();
                    binding.layoutPassword.setError(
                            getString(R.string.decompress_password_wrong));
                }
                // Full detail goes into a scrollable dialog instead of a toast.
                ErrorDialogFragment.showError(getChildFragmentManager(),
                        getString(R.string.error), message);
            }
        });
    }

    /** Trimmed folder name, or {@code null} after reporting the problem inline. */
    @Nullable
    private String validatedFolderName() {
        if (binding.etFolderName.getText() == null) {
            binding.layoutFolderName.setError(getString(R.string.decompress_folder_empty));
            return null;
        }
        String name = binding.etFolderName.getText().toString().trim();
        if (name.isEmpty()) {
            binding.layoutFolderName.setError(getString(R.string.decompress_folder_empty));
            return null;
        }
        if (name.contains("/") || name.contains("\\")) {
            binding.layoutFolderName.setError(getString(R.string.decompress_folder_invalid));
            return null;
        }
        binding.layoutFolderName.setError(null);
        return name;
    }

    private void dismissProgress() {
        if (progressDialog != null) {
            progressDialog.dismissAllowingStateLoss();
            progressDialog = null;
        }
    }
}
