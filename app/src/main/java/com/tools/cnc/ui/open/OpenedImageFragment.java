package com.tools.cnc.ui.open;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.Navigation;

import com.tools.cnc.R;
import com.tools.cnc.databinding.FragmentOpenedImageBinding;
import com.tools.cnc.ui.archive.ErrorDialogFragment;
import com.tools.cnc.ui.image.CompressImageFragment;
import com.tools.cnc.ui.image.ConvertFormatFragment;
import com.tools.cnc.ui.image.CropBorderFragment;
import com.tools.cnc.util.FileUtils;
import com.tools.cnc.util.ScreenUtils;

import java.io.File;

/**
 * Landing page for a picture another app asked us to open.
 *
 * <p>It shows the picture full width, states what the file is, and offers the
 * follow-up tools this app actually has - cropping the black border, compressing,
 * converting, sharing, or handing it back to another app. The tools receive the
 * already-imported cache path, so none of them asks the user to pick a file again.</p>
 */
public class OpenedImageFragment extends Fragment {

    public static final String ARG_IMAGE_PATH = "image_path";
    public static final String ARG_DISPLAY_NAME = "display_name";
    public static final String ARG_SIZE = "size";
    /** Original content URI, used only to label where the picture came from. */
    public static final String ARG_SOURCE_URI = "source_uri";

    private FragmentOpenedImageBinding binding;
    private OpenedImageViewModel viewModel;

    private String imagePath;
    private String displayName;
    private long fallbackSize;
    @Nullable
    private String sourceUri;

    /** Builds the navigation arguments for this screen. */
    public static Bundle argsFor(String imagePath, String displayName, long size,
                                 @Nullable String sourceUri) {
        Bundle args = new Bundle();
        args.putString(ARG_IMAGE_PATH, imagePath);
        args.putString(ARG_DISPLAY_NAME, displayName);
        args.putLong(ARG_SIZE, size);
        if (sourceUri != null) {
            args.putString(ARG_SOURCE_URI, sourceUri);
        }
        return args;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentOpenedImageBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        applyResponsiveLayout();

        Bundle args = getArguments();
        imagePath = args == null ? null : args.getString(ARG_IMAGE_PATH);
        displayName = args == null ? null : args.getString(ARG_DISPLAY_NAME);
        fallbackSize = args == null ? 0 : args.getLong(ARG_SIZE, 0);
        sourceUri = args == null ? null : args.getString(ARG_SOURCE_URI);

        if (displayName == null || displayName.isEmpty()) {
            displayName = imagePath == null ? "" : new File(imagePath).getName();
        }
        binding.tvName.setText(displayName);
        binding.tvMeta.setText(FileUtils.formatFileSize(fallbackSize));

        binding.btnCrop.setOnClickListener(v -> openTool(
                R.id.action_openedImage_to_cropBorder, CropBorderFragment.ARG_IMAGE_PATH));
        binding.rowCompress.setOnClickListener(v -> openTool(
                R.id.action_openedImage_to_compressImage, CompressImageFragment.ARG_IMAGE_PATH));
        binding.rowConvert.setOnClickListener(v -> openTool(
                R.id.action_openedImage_to_convertFormat, ConvertFormatFragment.ARG_IMAGE_PATH));
        binding.rowShare.setOnClickListener(v -> shareImage());
        binding.rowOpenWith.setOnClickListener(v -> openWithAnotherApp());
        binding.btnQrCopy.setOnClickListener(v -> copyQrContent());
        binding.btnQrOpen.setOnClickListener(v -> openQrInBrowser());

        if (imagePath == null || !new File(imagePath).isFile()) {
            showFatalError("文件已不存在：" + (imagePath == null ? "（无路径）" : imagePath));
            return;
        }

        viewModel = new ViewModelProvider(this).get(OpenedImageViewModel.class);
        viewModel.getState().observe(getViewLifecycleOwner(), this::applyState);
        viewModel.load(imagePath);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    // -------------------------------------------------------------------------
    // Rendering
    // -------------------------------------------------------------------------

    private void applyState(OpenedImageViewModel.State state) {
        if (binding == null || state == null) {
            return;
        }
        binding.previewProgress.setVisibility(View.GONE);

        if (state.bitmap == null) {
            binding.ivPreview.setVisibility(View.INVISIBLE);
            binding.tvPreviewError.setVisibility(View.VISIBLE);
        } else {
            binding.ivPreview.setVisibility(View.VISIBLE);
            binding.ivPreview.setImageBitmap(state.bitmap);
        }

        String size = FileUtils.formatFileSize(state.size);
        if (state.width > 0 && state.height > 0) {
            binding.tvMeta.setText(getString(R.string.opened_image_meta,
                    state.width, state.height, state.formatLabel, size));
        } else {
            binding.tvMeta.setText(getString(R.string.opened_image_meta_unknown,
                    state.formatLabel, size));
        }
        binding.tvDate.setText(state.lastModified > 0
                ? getString(R.string.opened_image_modified,
                        FileUtils.formatDate(state.lastModified))
                : "");

        applyQrResult(state.qrText);
    }

    private void applyQrResult(@Nullable String content) {
        if (binding == null) {
            return;
        }
        if (content == null || content.trim().isEmpty()) {
            binding.qrPanel.setVisibility(View.GONE);
            return;
        }
        binding.qrPanel.setVisibility(View.VISIBLE);
        binding.tvQrContent.setText(content);
        // "Open in browser" only makes sense for a link.
        binding.btnQrOpen.setVisibility(
                com.tools.cnc.util.UrlUtils.isWebUrl(content) ? View.VISIBLE : View.GONE);
    }

    /**
     * Landscape: preview and facts on the left, the primary action in a
     * right-hand rail - the same shell the crop and decompress screens use.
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

    // -------------------------------------------------------------------------
    // Actions
    // -------------------------------------------------------------------------

    /** Opens one of the image tools with this picture already loaded. */
    private void openTool(int actionId, String argumentName) {
        if (imagePath == null) {
            return;
        }
        Bundle args = new Bundle();
        args.putString(argumentName, imagePath);
        // The crop screen can send the source to the system trash after saving;
        // an imported copy has no original to delete, so the URI is not passed.
        Navigation.findNavController(requireView()).navigate(actionId, args);
    }

    private void shareImage() {
        Uri uri = shareableUri();
        if (uri == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeType());
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (displayName != null && !displayName.isEmpty()) {
            intent.putExtra(Intent.EXTRA_SUBJECT, displayName);
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.opened_image_share)));
        } catch (Exception e) {
            toast(getString(R.string.opened_image_share_failed));
        }
    }

    private void openWithAnotherApp() {
        Uri uri = shareableUri();
        if (uri == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeType());
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.opened_image_open_with)));
        } catch (Exception e) {
            toast(getString(R.string.opened_image_open_failed));
        }
    }

    private void copyQrContent() {
        if (binding == null) {
            return;
        }
        CharSequence content = binding.tvQrContent.getText();
        if (content == null || content.length() == 0) {
            return;
        }
        ClipboardManager clipboard = (ClipboardManager)
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("qr", content));
        toast(getString(R.string.opened_image_qr_copied));
    }

    private void openQrInBrowser() {
        if (binding == null) {
            return;
        }
        CharSequence content = binding.tvQrContent.getText();
        if (content == null || content.length() == 0) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(content.toString())));
        } catch (Exception e) {
            toast(getString(R.string.opened_image_open_failed));
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** FileProvider URI for the cache copy; the grant is what lets other apps read it. */
    @Nullable
    private Uri shareableUri() {
        if (imagePath == null) {
            return null;
        }
        try {
            return FileProvider.getUriForFile(requireContext(),
                    requireContext().getPackageName() + ".fileprovider", new File(imagePath));
        } catch (Exception e) {
            toast(getString(R.string.opened_image_share_failed));
            return null;
        }
    }

    private String mimeType() {
        String name = imagePath == null ? "" : imagePath;
        return FileUtils.getMimeType(FileUtils.getExtension(name));
    }

    private void showFatalError(String detail) {
        binding.previewProgress.setVisibility(View.GONE);
        binding.tvPreviewError.setVisibility(View.VISIBLE);
        binding.btnCrop.setEnabled(false);
        binding.rowCompress.setEnabled(false);
        binding.rowConvert.setEnabled(false);
        binding.rowShare.setEnabled(false);
        binding.rowOpenWith.setEnabled(false);
        ErrorDialogFragment.showError(getChildFragmentManager(),
                getString(R.string.open_failed), detail);
    }

    private void toast(String message) {
        if (isAdded()) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
        }
    }
}
