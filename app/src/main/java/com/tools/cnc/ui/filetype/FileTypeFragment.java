package com.tools.cnc.ui.filetype;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.tools.cnc.R;
import com.tools.cnc.core.filetype.ContainerRefiner;
import com.tools.cnc.core.filetype.MagicBytesDetector;
import com.tools.cnc.databinding.FragmentFileTypeBinding;
import com.tools.cnc.ui.filetype.FileTypeResultAdapter.FileTypeResult;
import com.tools.cnc.ui.filetype.FileTypeResultAdapter.Status;
import com.tools.cnc.util.FileUtils;
import com.tools.cnc.util.StorageHelper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * File type identification from magic bytes.
 *
 * <p>Several files can be picked at once; every file gets its own result card that
 * compares the declared extension with what the header actually says, and adds the
 * size / modification date the provider reports. Results accumulate until the user
 * clears them, so files can be checked one batch after another.</p>
 */
public class FileTypeFragment extends Fragment {

    private FragmentFileTypeBinding binding;
    private FileTypeResultAdapter adapter;

    private final List<FileTypeResult> results = new ArrayList<>();
    /** Reading headers touches the disk / a content provider, so it stays off the UI thread. */
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<String[]> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(),
                    this::handleSelectedUris);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentFileTypeBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        adapter = new FileTypeResultAdapter();
        binding.recyclerResults.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerResults.setAdapter(adapter);

        binding.btnSelectFiles.setOnClickListener(v -> openFilePicker());
        binding.btnClearResults.setOnClickListener(v -> clearResults());

        updateSummary();
    }

    private void openFilePicker() {
        // OpenMultipleDocuments sets EXTRA_ALLOW_MULTIPLE and reads back the ClipData,
        // so the picker returns every selected file in one go.
        filePickerLauncher.launch(new String[]{"*/*"});
    }

    private void handleSelectedUris(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            return;
        }
        setBusy(true);
        Context appContext = requireContext().getApplicationContext();
        executor.execute(() -> {
            List<FileTypeResult> batch = new ArrayList<>(uris.size());
            for (Uri uri : uris) {
                batch.add(detect(appContext, uri));
            }
            if (!isAdded()) {
                return;
            }
            requireActivity().runOnUiThread(() -> {
                if (binding == null) {
                    return;
                }
                results.addAll(batch);
                adapter.setResults(new ArrayList<>(results));
                setBusy(false);
                updateSummary();
            });
        });
    }

    /** Reads the header of one document and turns it into a displayable result. */
    private FileTypeResult detect(Context context, Uri uri) {
        StorageHelper.DocumentMeta meta = StorageHelper.getDocumentMeta(context, uri);
        String name = meta.name != null ? meta.name : String.valueOf(uri.getLastPathSegment());
        String declared = FileUtils.getExtension(name);

        try {
            MagicBytesDetector.DetectionResult detection = readDetection(context, uri);
            if (detection == null) {
                return new FileTypeResult(name, declared, "", "", "",
                        meta.size, meta.lastModified, false, Status.UNKNOWN);
            }
            boolean lowConfidence =
                    detection.confidence == MagicBytesDetector.Confidence.MEDIUM;
            Status status;
            if (declared.isEmpty()) {
                status = Status.NO_EXT;
            } else if (normalize(declared).equals(normalize(detection.extension))) {
                status = Status.MATCH;
            } else {
                status = Status.MISMATCH;
            }
            return new FileTypeResult(name, declared, detection.description,
                    detection.mimeType, detection.extension, meta.size, meta.lastModified,
                    lowConfidence, status);
        } catch (Exception e) {
            return new FileTypeResult(name, declared, "", "", "",
                    meta.size, meta.lastModified, false, Status.ERROR);
        }
    }

    /**
     * Header check plus one level of container refinement.
     *
     * <p>DOCX / XLSX / PPTX are ZIP archives and DOC / XLS / PPT are OLE2 compound
     * files, so the raw header can only report the wrapper. {@link ContainerRefiner}
     * opens the wrapper and resolves the real format, otherwise every Office file
     * would be flagged as "extension does not match content".</p>
     */
    private static MagicBytesDetector.DetectionResult readDetection(Context context, Uri uri)
            throws IOException {
        MagicBytesDetector.DetectionResult detection;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            detection = MagicBytesDetector.detectType(is);
        }
        if (detection == null || !ContainerRefiner.isContainer(detection.mimeType)) {
            return detection;
        }
        // The header reader consumed this stream, so the container walk gets a fresh one.
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            return ContainerRefiner.refine(is, detection);
        }
    }

    /** Treats the common aliases as the same format (jpeg/jpg, tif/tiff, htm/html). */
    private static String normalize(String extension) {
        String ext = extension.toLowerCase(Locale.ROOT);
        switch (ext) {
            case "jpeg":
                return "jpg";
            case "tif":
                return "tiff";
            case "htm":
                return "html";
            default:
                return ext;
        }
    }

    private void clearResults() {
        if (binding == null) {
            return;
        }
        results.clear();
        adapter.setResults(new ArrayList<>());
        updateSummary();
    }

    private void setBusy(boolean busy) {
        if (binding == null) {
            return;
        }
        binding.btnSelectFiles.setEnabled(!busy);
        binding.btnSelectFiles.setText(
                busy ? R.string.filetype_scanning : R.string.select_files);
    }

    private void updateSummary() {
        if (binding == null) {
            return;
        }
        boolean hasResults = !results.isEmpty();
        binding.tvEmpty.setVisibility(hasResults ? View.GONE : View.VISIBLE);
        binding.tvSummary.setVisibility(hasResults ? View.VISIBLE : View.GONE);
        binding.btnClearResults.setVisibility(hasResults ? View.VISIBLE : View.GONE);
        if (!hasResults) {
            return;
        }
        int mismatches = 0;
        for (FileTypeResult result : results) {
            if (result.isMismatch()) {
                mismatches++;
            }
        }
        binding.tvSummary.setText(mismatches == 0
                ? getString(R.string.filetype_summary_all_match, results.size())
                : getString(R.string.filetype_summary, results.size(), mismatches));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        executor.shutdownNow();
    }
}
