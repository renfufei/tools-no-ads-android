package com.tools.cnc.ui.image;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.cnc.R;
import com.tools.cnc.core.image.BorderCropper;
import com.tools.cnc.core.image.ImageCallback;
import com.tools.cnc.databinding.FragmentCropBorderBinding;
import com.tools.cnc.util.PermissionHelper;
import com.tools.cnc.util.StorageHelper;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Removes the status bar, the navigation bar and any solid dark border from an
 * image.
 *
 * <p>The screen is built around a live preview: two amber dashed lines mark the
 * top and bottom ignore bands (drag them directly, or use the sliders), and the
 * red rectangle shows the region that will survive the crop.</p>
 *
 * <p>Detection always runs off the main thread. The preview and the live
 * detection both work on a down-scaled copy of the image; the final crop
 * re-detects at full resolution, so preview geometry and saved output can differ
 * by a pixel or two.</p>
 */
public class CropBorderFragment extends Fragment {

    /** Optional image to start with, passed when another screen (or another app) opens the tool. */
    public static final String ARG_IMAGE_PATH = "image_path";

    /** Longest edge used for the on-screen preview and for live detection. */
    private static final int PREVIEW_MAX_DIMENSION = 1280;

    private static final int DEFAULT_IGNORE_PERCENT = 3;
    private static final int DEFAULT_THRESHOLD = 30;
    private static final int DEFAULT_NOISE_PERCENT = 1;
    private static final int MAX_IGNORE_PERCENT = 30;
    private static final long DETECT_DEBOUNCE_MS = 60L;

    /** Last-used parameters, restored the next time the screen opens. */
    private static final String PREFS_NAME = "crop_border_prefs";
    private static final String KEY_DELETE_ORIGINAL = "delete_original";
    private static final String KEY_IGNORE_TOP = "ignore_top";
    private static final String KEY_IGNORE_BOTTOM = "ignore_bottom";
    private static final String KEY_THRESHOLD = "threshold";
    private static final String KEY_NOISE = "noise";

    private FragmentCropBorderBinding binding;

    private File selectedFile;
    /** The document the user picked; kept so it can be deleted after a save. */
    @Nullable
    private Uri selectedUri;
    /**
     * True when {@link #selectedFile} is a cache copy this screen created and may
     * delete. A path handed in through {@link #ARG_IMAGE_PATH} belongs to the
     * caller, whose preview would break if it disappeared.
     */
    private boolean ownsSelectedFile;
    private Bitmap previewBitmap;
    private int originalWidth;
    private int originalHeight;

    private SharedPreferences prefs;
    /** Guards the switch listener while the value is set programmatically. */
    private boolean suppressSwitchCallback;
    /** True while a crop is running; the image chips are locked meanwhile. */
    private boolean cropping;
    /** Uri handed to the system trash dialog; null when no trash request is open. */
    @Nullable
    private Uri pendingTrashUri;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable detectTask = this::runDetection;
    /** Guards against a stale detection result landing after a newer request. */
    private int detectToken;

    private final ActivityResultLauncher<Intent> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && result.getData().getData() != null) {
                    handleSelectedImage(result.getData().getData());
                }
            });

    /** Result of the system "move to trash" confirmation, API 30+. */
    private final ActivityResultLauncher<IntentSenderRequest> trashLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(),
                    result -> {
                        boolean trashed = result.getResultCode() == Activity.RESULT_OK
                                && pendingTrashUri != null;
                        pendingTrashUri = null;
                        toast(getString(trashed
                                ? R.string.crop_border_trashed_suffix
                                : R.string.crop_border_delete_cancelled_suffix));
                    });

    private final ActivityResultLauncher<Intent> storagePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (PermissionHelper.hasStoragePermission(requireContext())) {
                    performCrop();
                } else {
                    toast(getString(R.string.error) + ": 存储权限被拒绝");
                }
            });

    private final ActivityResultLauncher<String[]> legacyPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), results -> {
                if (PermissionHelper.hasStoragePermission(requireContext())) {
                    performCrop();
                } else {
                    toast(getString(R.string.error) + ": 存储权限被拒绝");
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentCropBorderBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.previewContainer.setOnClickListener(v -> openImagePicker());
        binding.btnChangeImage.setOnClickListener(v -> openImagePicker());
        binding.btnClearImage.setOnClickListener(v -> clearSelection());
        binding.btnAutoDetect.setOnClickListener(v -> {
            if (previewBitmap == null) {
                toast(getString(R.string.crop_border_no_image));
                return;
            }
            runAutoDetect();
        });
        binding.btnCrop.setOnClickListener(v -> performCrop());
        binding.btnReset.setOnClickListener(v -> resetToDefaults());

        binding.cropPreview.setOnIgnoreLineChangeListener(new CropPreviewView.OnIgnoreLineChangeListener() {
            @Override
            public void onIgnoreLineDragging(int topInset, int bottomInset) {
                syncSlidersFromPreview();
                updateIgnoreLabels();
                scheduleDetect(DETECT_DEBOUNCE_MS);
            }

            @Override
            public void onIgnoreLineChanged(int topInset, int bottomInset) {
                syncSlidersFromPreview();
                updateIgnoreLabels();
                scheduleDetect(0L);
            }
        });

        setupIgnoreSlider(binding.sliderIgnoreTop, true);
        setupIgnoreSlider(binding.sliderIgnoreBottom, false);

        binding.sliderThreshold.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            binding.tvThresholdValue.setText(
                    getString(R.string.crop_border_value_plain, (int) value));
            scheduleDetect(DETECT_DEBOUNCE_MS);
        });

        binding.sliderNoise.addOnChangeListener((slider, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            binding.tvNoiseValue.setText(
                    getString(R.string.crop_border_value_percent_only, (int) value));
            scheduleDetect(DETECT_DEBOUNCE_MS);
        });

        prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        setUpDeleteOriginalSwitch();
        loadSettings();

        // Opened from the image preview page (or another app) with a picture ready:
        // no picking step, straight into the editor.
        Bundle args = getArguments();
        String presetPath = args == null ? null : args.getString(ARG_IMAGE_PATH);
        if (presetPath != null) {
            File preset = new File(presetPath);
            if (preset.isFile()) {
                loadImage(preset, null, false);
            } else {
                toast(getString(R.string.crop_border_no_image));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Image selection
    // -------------------------------------------------------------------------

    private void openImagePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Needed so the optional "delete original" step can actually remove the
        // document from providers that honour a write grant.
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        imagePickerLauncher.launch(intent);
    }

    private void handleSelectedImage(Uri uri) {
        File cached;
        try {
            String name = StorageHelper.getFileName(requireContext(), uri);
            cached = StorageHelper.copyUriToCache(requireContext(), uri, name);
        } catch (Exception e) {
            toast(getString(R.string.error));
            return;
        }
        if (!loadImage(cached, uri, true)) {
            //noinspection ResultOfMethodCallIgnored
            cached.delete();
        }
    }

    /**
     * Loads a local image into the preview.
     *
     * @param file      working copy to crop
     * @param sourceUri document to delete after a save, or {@code null}
     * @param ownsFile  whether {@code file} is a cache copy this screen may delete
     * @return false when the image could not be decoded
     */
    private boolean loadImage(File file, @Nullable Uri sourceUri, boolean ownsFile) {
        BitmapFactory.Options boundsOnly = new BitmapFactory.Options();
        boundsOnly.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), boundsOnly);
        if (boundsOnly.outWidth <= 0 || boundsOnly.outHeight <= 0) {
            toast(getString(R.string.error));
            return false;
        }

        Bitmap decoded = decodePreview(file);
        if (decoded == null) {
            toast(getString(R.string.error));
            return false;
        }

        selectedFile = file;
        selectedUri = sourceUri;
        ownsSelectedFile = ownsFile;
        originalWidth = boundsOnly.outWidth;
        originalHeight = boundsOnly.outHeight;
        previewBitmap = decoded;

        binding.cropPreview.setBitmap(previewBitmap);
        setEmptyState(false);
        binding.btnCrop.setEnabled(true);
        // Deleting "the original" is only offered when the user picked a real
        // document themselves; an imported cache copy has no original here.
        binding.rowDeleteOriginal.setVisibility(ownsFile ? View.VISIBLE : View.GONE);

        // Reuse the parameters from last time; auto-detect only on a first run.
        applyStoredParameters();
        return true;
    }

    /** Decodes a down-scaled copy of {@code file} for display and live detection. */
    @Nullable
    private Bitmap decodePreview(File file) {
        BitmapFactory.Options boundsOnly = new BitmapFactory.Options();
        boundsOnly.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), boundsOnly);

        int width = boundsOnly.outWidth;
        int height = boundsOnly.outHeight;
        if (width <= 0 || height <= 0) {
            return null;
        }

        int sampleSize = 1;
        while (Math.max(width, height) / sampleSize > PREVIEW_MAX_DIMENSION) {
            sampleSize *= 2;
        }

        BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
        decodeOptions.inSampleSize = sampleSize;
        decodeOptions.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), decodeOptions);
    }

    // -------------------------------------------------------------------------
    // Parameter plumbing
    // -------------------------------------------------------------------------

    private BorderCropper.Options readOptions() {
        return new BorderCropper.Options(
                (int) binding.sliderThreshold.getValue(),
                binding.sliderNoise.getValue() / 100f,
                binding.cropPreview.getIgnoreTop(),
                binding.cropPreview.getIgnoreBottom());
    }

    private void setupIgnoreSlider(com.google.android.material.slider.Slider slider, boolean isTop) {
        slider.addOnChangeListener((s, value, fromUser) -> {
            if (!fromUser || previewBitmap == null) {
                return;
            }
            int height = previewBitmap.getHeight();
            int inset = Math.round(height * value / 100f);
            if (isTop) {
                binding.cropPreview.setIgnoreInsets(inset, binding.cropPreview.getIgnoreBottom());
                binding.sliderIgnoreBottom.setValue(
                        percentOf(binding.cropPreview.getIgnoreBottom(), height));
            } else {
                binding.cropPreview.setIgnoreInsets(binding.cropPreview.getIgnoreTop(), inset);
                binding.sliderIgnoreTop.setValue(
                        percentOf(binding.cropPreview.getIgnoreTop(), height));
            }
            updateIgnoreLabels();
            scheduleDetect(DETECT_DEBOUNCE_MS);
        });
    }

    /** Mirrors the preview's ignore bands onto the two sliders. */
    private void syncSlidersFromPreview() {
        if (previewBitmap == null) {
            return;
        }
        int height = previewBitmap.getHeight();
        float top = percentOf(binding.cropPreview.getIgnoreTop(), height);
        float bottom = percentOf(binding.cropPreview.getIgnoreBottom(), height);

        if (binding.sliderIgnoreTop.getValue() != top) {
            binding.sliderIgnoreTop.setValue(top);
        }
        if (binding.sliderIgnoreBottom.getValue() != bottom) {
            binding.sliderIgnoreBottom.setValue(bottom);
        }
    }

    private float percentOf(int pixels, int height) {
        if (height <= 0) {
            return 0f;
        }
        int percent = clamp(Math.round(pixels * 100f / height), 0, MAX_IGNORE_PERCENT);
        return percent;
    }

    private void updateIgnoreLabels() {
        if (previewBitmap == null) {
            return;
        }
        int height = previewBitmap.getHeight();
        int topPx = binding.cropPreview.getIgnoreTop();
        int bottomPx = binding.cropPreview.getIgnoreBottom();

        binding.tvIgnoreTopValue.setText(getString(R.string.crop_border_value_percent,
                Math.round(topPx * 100f / height), topPx));
        binding.tvIgnoreBottomValue.setText(getString(R.string.crop_border_value_percent,
                Math.round(bottomPx * 100f / height), bottomPx));
    }

    // -------------------------------------------------------------------------
    // Persisted settings
    // -------------------------------------------------------------------------

    private void setUpDeleteOriginalSwitch() {
        binding.rowDeleteOriginal.setOnClickListener(v ->
                binding.switchDeleteOriginal.toggle());
        binding.switchDeleteOriginal.setOnCheckedChangeListener((button, checked) -> {
            if (suppressSwitchCallback) {
                return;
            }
            if (checked) {
                confirmEnableDeleteOriginal();
            } else {
                // Switching it off is harmless, so it is stored right away -
                // otherwise the next visit would show a state the user turned off.
                saveSettings();
            }
        });
    }

    /**
     * Restores the last-used parameters. Runs before any image is picked, so the
     * sliders already show what the user left behind last time.
     */
    private void loadSettings() {
        setSliderValue(binding.sliderIgnoreTop,
                prefs.getInt(KEY_IGNORE_TOP, DEFAULT_IGNORE_PERCENT));
        setSliderValue(binding.sliderIgnoreBottom,
                prefs.getInt(KEY_IGNORE_BOTTOM, 0));
        setSliderValue(binding.sliderThreshold,
                prefs.getInt(KEY_THRESHOLD, DEFAULT_THRESHOLD));
        setSliderValue(binding.sliderNoise,
                prefs.getInt(KEY_NOISE, DEFAULT_NOISE_PERCENT));

        suppressSwitchCallback = true;
        binding.switchDeleteOriginal.setChecked(
                prefs.getBoolean(KEY_DELETE_ORIGINAL, false));
        suppressSwitchCallback = false;

        updateValueLabels();
    }

    /** Remembers the current parameters; called after a successful save. */
    private void saveSettings() {
        if (prefs == null) {
            return;
        }
        prefs.edit()
                .putBoolean(KEY_DELETE_ORIGINAL, binding.switchDeleteOriginal.isChecked())
                .putInt(KEY_IGNORE_TOP, Math.round(binding.sliderIgnoreTop.getValue()))
                .putInt(KEY_IGNORE_BOTTOM, Math.round(binding.sliderIgnoreBottom.getValue()))
                .putInt(KEY_THRESHOLD, Math.round(binding.sliderThreshold.getValue()))
                .putInt(KEY_NOISE, Math.round(binding.sliderNoise.getValue()))
                .apply();
    }

    private boolean hasStoredParameters() {
        return prefs != null && prefs.contains(KEY_IGNORE_TOP);
    }

    /** Places a slider on a legal step, so {@code setValue} never throws. */
    private static void setSliderValue(
            com.google.android.material.slider.Slider slider, int value) {
        float from = slider.getValueFrom();
        float to = slider.getValueTo();
        float step = slider.getStepSize();
        float snapped = from + Math.round((value - from) / step) * step;
        slider.setValue(Math.max(from, Math.min(to, snapped)));
    }

    /** Refreshes the four value labels; pixel counts stay 0 while nothing is loaded. */
    private void updateValueLabels() {
        int height = previewBitmap == null ? 0 : previewBitmap.getHeight();
        int topPercent = Math.round(binding.sliderIgnoreTop.getValue());
        int bottomPercent = Math.round(binding.sliderIgnoreBottom.getValue());

        binding.tvIgnoreTopValue.setText(getString(R.string.crop_border_value_percent,
                topPercent, Math.round(height * topPercent / 100f)));
        binding.tvIgnoreBottomValue.setText(getString(R.string.crop_border_value_percent,
                bottomPercent, Math.round(height * bottomPercent / 100f)));
        binding.tvThresholdValue.setText(getString(R.string.crop_border_value_plain,
                Math.round(binding.sliderThreshold.getValue())));
        binding.tvNoiseValue.setText(getString(R.string.crop_border_value_percent_only,
                Math.round(binding.sliderNoise.getValue())));
    }

    /**
     * Applies the remembered bands to a freshly loaded image. Auto-detection runs
     * only on the very first use: once the user has tuned the bands, that tuning
     * is what should come back.
     */
    private void applyStoredParameters() {
        if (!hasStoredParameters() || previewBitmap == null) {
            resetToDefaults();
            return;
        }
        int height = previewBitmap.getHeight();
        applyInsets(
                Math.round(height * binding.sliderIgnoreTop.getValue() / 100f),
                Math.round(height * binding.sliderIgnoreBottom.getValue() / 100f));
    }

    /** Deleting the source is irreversible, so switching it on needs a heads-up. */
    private void confirmEnableDeleteOriginal() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.crop_border_delete_confirm_title)
                .setMessage(R.string.crop_border_delete_confirm_message)
                .setNegativeButton(R.string.cancel, (dialog, which) -> revertDeleteSwitch())
                .setOnCancelListener(dialog -> revertDeleteSwitch())
                .setPositiveButton(R.string.crop_border_delete_confirm_action,
                        (dialog, which) -> saveSettings())
                .show();
    }

    private void revertDeleteSwitch() {
        suppressSwitchCallback = true;
        binding.switchDeleteOriginal.setChecked(false);
        suppressSwitchCallback = false;
    }

    // -------------------------------------------------------------------------
    // Detection
    // -------------------------------------------------------------------------

    private void scheduleDetect(long delayMs) {
        mainHandler.removeCallbacks(detectTask);
        if (delayMs <= 0L) {
            runDetection();
        } else {
            mainHandler.postDelayed(detectTask, delayMs);
        }
    }

    private void runDetection() {
        final Bitmap bitmap = previewBitmap;
        if (bitmap == null || bitmap.isRecycled()) {
            return;
        }
        final BorderCropper.Options options = readOptions();
        final int token = ++detectToken;

        worker.execute(() -> {
            Rect bounds = new BorderCropper().detectContentBounds(bitmap, options);
            if (bounds == null) {
                // Nothing survived the border scan - fall back to just honouring
                // the ignore bands so the preview still shows something sensible.
                bounds = BorderCropper.scanRegion(bitmap.getWidth(), bitmap.getHeight(), options);
            }
            final Rect result = bounds;

            mainHandler.post(() -> {
                if (token != detectToken || binding == null) {
                    return;
                }
                binding.cropPreview.setContentBounds(result);
                updateSizeInfo(result);
            });
        });
    }

    private void updateSizeInfo(Rect bounds) {
        if (previewBitmap == null || originalHeight <= 0 || previewBitmap.getHeight() <= 0) {
            return;
        }
        float scale = originalHeight / (float) previewBitmap.getHeight();

        int newWidth = Math.round(bounds.width() * scale);
        int newHeight = Math.round(bounds.height() * scale);

        int trimTop = Math.round(bounds.top * scale);
        int trimLeft = Math.round(bounds.left * scale);
        int trimBottom = Math.round((previewBitmap.getHeight() - bounds.bottom) * scale);
        int trimRight = Math.round((previewBitmap.getWidth() - bounds.right) * scale);

        binding.tvSizeInfo.setText(getString(R.string.crop_border_size_info,
                originalWidth, originalHeight, newWidth, newHeight));
        binding.tvTrimInfo.setText(getString(R.string.crop_border_trim_info,
                trimTop, trimBottom, trimLeft, trimRight));
    }

    /**
     * Restores the default parameters. Re-detect only when an image is loaded;
     * without one this still puts the sliders back and remembers that.
     */
    private void resetToDefaults() {
        binding.sliderThreshold.setValue(DEFAULT_THRESHOLD);
        binding.sliderNoise.setValue(DEFAULT_NOISE_PERCENT);
        binding.sliderIgnoreTop.setValue(DEFAULT_IGNORE_PERCENT);
        binding.sliderIgnoreBottom.setValue(0);
        saveSettings();

        if (previewBitmap == null) {
            updateValueLabels();
            return;
        }
        runAutoDetect();
    }

    /** Asks the estimator for a status / navigation bar height and pre-fills the sliders. */
    private void runAutoDetect() {
        final Bitmap bitmap = previewBitmap;
        if (bitmap == null) {
            return;
        }
        final BorderCropper.Options base = new BorderCropper.Options(
                (int) binding.sliderThreshold.getValue(),
                binding.sliderNoise.getValue() / 100f, 0, 0);

        binding.btnAutoDetect.setEnabled(false);

        worker.execute(() -> {
            final int[] insets = BorderCropper.estimateInsets(bitmap, base);

            mainHandler.post(() -> {
                if (binding == null) {
                    return;
                }
                binding.btnAutoDetect.setEnabled(true);
                applyInsets(insets[0], insets[1]);
                toast(getString(R.string.crop_border_auto_done, insets[0], insets[1]));
            });
        });
    }

    private void applyInsets(int topPx, int bottomPx) {
        if (previewBitmap == null) {
            return;
        }
        int height = previewBitmap.getHeight();
        int topPercent = clamp(Math.round(topPx * 100f / height), 0, MAX_IGNORE_PERCENT);
        int bottomPercent = clamp(Math.round(bottomPx * 100f / height), 0, MAX_IGNORE_PERCENT);

        binding.cropPreview.setIgnoreInsets(
                Math.round(height * topPercent / 100f),
                Math.round(height * bottomPercent / 100f));

        binding.sliderIgnoreTop.setValue(topPercent);
        binding.sliderIgnoreBottom.setValue(bottomPercent);

        updateIgnoreLabels();
        scheduleDetect(0L);
    }

    // -------------------------------------------------------------------------
    // Cropping
    // -------------------------------------------------------------------------

    private void performCrop() {
        if (selectedFile == null) {
            toast(getString(R.string.crop_border_no_image));
            return;
        }

        File outputDir = StorageHelper.getImageOutputDir(requireContext());
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            requestStoragePermission();
            return;
        }

        // The preview measures the ignore bands against a down-scaled bitmap, so
        // lift them back to original-resolution pixels before cropping.
        float scale = (previewBitmap != null && previewBitmap.getHeight() > 0)
                ? originalHeight / (float) previewBitmap.getHeight()
                : 1f;
        final BorderCropper.Options cropOptions = readOptions().scaledInsets(scale);

        binding.btnCrop.setEnabled(false);
        binding.btnCrop.setText(R.string.crop_border_cropping);
        setBusy(true);

        new BorderCropper().cropBatch(Collections.singletonList(selectedFile), outputDir,
                cropOptions, new ImageCallback() {
                    @Override
                    public void onProgress(int current, int total, String currentFile) {
                    }

                    @Override
                    public void onComplete(List<File> outputFiles) {
                        if (binding == null) {
                            return;
                        }
                        binding.btnCrop.setEnabled(true);
                        binding.btnCrop.setText(R.string.crop_border_save);
                        setBusy(false);

                        if (outputFiles.isEmpty()) {
                            toast(getString(R.string.error));
                            return;
                        }
                        File saved = outputFiles.get(0);
                        // Without this the file sits on disk but stays invisible to
                        // gallery / WeChat / the SAF picker, which all read MediaStore.
                        StorageHelper.publishToMediaStore(requireContext(), outputFiles);
                        // Keep the bands and the switch for the next image.
                        saveSettings();

                        final Uri sourceUri = selectedUri;
                        final boolean deleteRequested =
                                binding.switchDeleteOriginal.isChecked();

                        toast(getString(R.string.crop_border_saved, displayPath(saved)));
                        clearSelection();

                        // Runs last: on API 30+ this opens the system trash dialog,
                        // so the toast above must already be on screen.
                        if (deleteRequested) {
                            deleteSourceImage(sourceUri);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (binding == null) {
                            return;
                        }
                        binding.btnCrop.setEnabled(true);
                        binding.btnCrop.setText(R.string.crop_border_save);
                        setBusy(false);
                        toast(message);
                    }
                });
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
            storagePermissionLauncher.launch(intent);
        } else {
            legacyPermissionLauncher.launch(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            });
        }
    }

    // -------------------------------------------------------------------------
    // Post-save housekeeping
    // -------------------------------------------------------------------------

    /**
     * Removes the picked document with the safest mechanism the platform offers.
     *
     * <p>On Android 11+ a MediaStore image is sent to the system trash
     * ({@link MediaStore#createTrashRequest}), where it stays recoverable for
     * about 30 days. That path is asynchronous and shows a system confirmation
     * dialog, because the image usually belongs to another app. Everything else
     * - SAF documents and Android 10 and below - has no trash API and is deleted
     * outright.</p>
     */
    private void deleteSourceImage(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isMediaStoreUri(uri)) {
            try {
                PendingIntent request = MediaStore.createTrashRequest(
                        requireContext().getContentResolver(),
                        Collections.singletonList(uri), true);
                pendingTrashUri = uri;
                trashLauncher.launch(
                        new IntentSenderRequest.Builder(request.getIntentSender()).build());
                return;
            } catch (Exception ignored) {
                // This item cannot be trashed; fall through to a real delete.
            }
        }
        toast(getString(deletePermanently(uri)
                ? R.string.crop_border_deleted_suffix
                : R.string.crop_border_delete_failed_suffix));
    }

    /** Irreversible delete, used where no trash API exists. */
    private boolean deletePermanently(Uri uri) {
        ContentResolver resolver = requireContext().getContentResolver();
        try {
            if (DocumentsContract.isDocumentUri(requireContext(), uri)) {
                return DocumentsContract.deleteDocument(resolver, uri);
            }
            return resolver.delete(uri, null, null) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Trash only accepts {@code content://media/...} URIs. */
    private static boolean isMediaStoreUri(Uri uri) {
        return ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                && MediaStore.AUTHORITY.equals(uri.getAuthority());
    }

    /** Empties the preview so the next image can be picked right away. */
    private void clearSelection() {
        if (binding == null || cropping) {
            return;
        }
        if (selectedFile != null && ownsSelectedFile) {
            // The cache copy is only a working file for the cropper; a path handed
            // in by the caller is left alone so its preview keeps working.
            //noinspection ResultOfMethodCallIgnored
            selectedFile.delete();
        }
        ownsSelectedFile = false;
        selectedFile = null;
        selectedUri = null;
        previewBitmap = null;
        originalWidth = 0;
        originalHeight = 0;
        // Invalidate any detection that is still in flight.
        detectToken++;

        binding.cropPreview.setBitmap(null);
        binding.cropPreview.setContentBounds(null);
        binding.btnCrop.setEnabled(false);
        binding.tvSizeInfo.setText("");
        binding.tvTrimInfo.setText("");
        setEmptyState(true);
        updateValueLabels();
    }

    /**
     * Switches between the onboarding state (empty panel, tap to pick) and the
     * editing state (image + parameters).
     *
     * <p>The empty panel is the tap target while nothing is loaded. Once an image
     * is in place that tap target is switched off, because the preview itself
     * belongs to the two draggable ignore lines; changing the image then goes
     * through the floating chips instead.</p>
     */
    private void setEmptyState(boolean empty) {
        if (binding == null) {
            return;
        }
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.previewActions.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.paramGroup.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.previewContainer.setClickable(empty);
        if (empty) {
            binding.btnCrop.setEnabled(false);
        }
    }

    /** Blocks the image chips and the band actions while a crop is running. */
    private void setBusy(boolean busy) {
        if (binding == null) {
            return;
        }
        cropping = busy;
        binding.btnChangeImage.setEnabled(!busy);
        binding.btnClearImage.setEnabled(!busy);
        binding.btnAutoDetect.setEnabled(!busy);
        binding.btnReset.setEnabled(!busy);
    }

    /** Path shown in the toast, relative to the shared storage root. */
    private String displayPath(File file) {
        String root = Environment.getExternalStorageDirectory().getAbsolutePath();
        String absolute = file.getAbsolutePath();
        return absolute.startsWith(root + File.separator)
                ? absolute.substring(root.length() + 1)
                : absolute;
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    private void toast(String message) {
        if (!isAdded()) {
            return;
        }
        int duration = message.indexOf('\n') >= 0 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT;
        Toast.makeText(requireContext(), message, duration).show();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mainHandler.removeCallbacks(detectTask);
        // Invalidate any in-flight detection so it cannot touch a torn-down view.
        detectToken++;
        // The preview bitmap is deliberately not recycled here: a detection task
        // may still be reading it. It is small (<= 1280px) and the GC reclaims it.
        previewBitmap = null;
        binding = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        worker.shutdown();
    }
}
