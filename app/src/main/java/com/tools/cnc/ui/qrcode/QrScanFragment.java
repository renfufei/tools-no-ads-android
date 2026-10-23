package com.tools.cnc.ui.qrcode;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.AspectRatio;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;

import com.google.common.util.concurrent.ListenableFuture;
import com.tools.cnc.R;
import com.tools.cnc.core.qrcode.QRCodeDecoder;
import com.tools.cnc.databinding.FragmentQrScanBinding;
import com.tools.cnc.databinding.ItemQrCandidateBinding;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * QR live scan: CameraX preview + ImageAnalysis decoding, plus gallery picking.
 */
public class QrScanFragment extends Fragment implements ImageAnalysis.Analyzer {

    private FragmentQrScanBinding binding;
    private final ExecutorService decodeExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** Set while a frame is being decoded, or while a result dialog blocks scanning. */
    private final java.util.concurrent.atomic.AtomicBoolean decoding =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private ProcessCameraProvider cameraProvider;
    private boolean cameraGranted = false;
    /** True once the result has been consumed and the page is on its way out. */
    private boolean leaving = false;
    /** Non-null while the "which code did you mean?" step is on screen. */
    private FrameScan candidates;
    /** Payload set already handled; cleared once the camera sees no code at all. */
    private String lastHandledSignature;
    private OnBackPressedCallback backCallback;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                cameraGranted = granted;
                updatePermissionUi();
                if (granted) {
                    startCamera();
                }
            });

    private final ActivityResultLauncher<Intent> galleryLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK
                        && result.getData() != null && result.getData().getData() != null) {
                    decodeFromGallery(result.getData().getData());
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentQrScanBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        cameraGranted = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        updatePermissionUi();
        if (cameraGranted) {
            startCamera();
        }

        binding.btnGrantCamera.setOnClickListener(v ->
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA));
        binding.btnGallery.setOnClickListener(v -> openGallery());
        binding.btnChooserCancel.setOnClickListener(v -> cancelChooser());

        // While the chooser is open, back dismisses the chooser instead of leaving
        // the page; the callback is enabled only in that state.
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                cancelChooser();
            }
        };
        requireActivity().getOnBackPressedDispatcher()
                .addCallback(getViewLifecycleOwner(), backCallback);
    }

    private void updatePermissionUi() {
        if (binding == null) {
            return;
        }
        binding.layoutPermission.setVisibility(cameraGranted ? View.GONE : View.VISIBLE);
        binding.viewfinder.setVisibility(cameraGranted ? View.VISIBLE : View.GONE);
        binding.tvScanHint.setVisibility(cameraGranted ? View.VISIBLE : View.GONE);
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(requireContext());
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                if (binding == null) {
                    return;
                }
                // Both use cases are pinned to one aspect ratio: the selection markers
                // map analysis pixels onto the preview, which only lines up while the
                // analysed frame and the displayed frame have the same shape.
                Preview preview = new Preview.Builder()
                        .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                        .build();
                preview.setSurfaceProvider(binding.previewView.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analysis.setAnalyzer(decodeExecutor, this);

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(getViewLifecycleOwner(),
                        CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (Exception e) {
                Toast.makeText(requireContext(), R.string.error, Toast.LENGTH_SHORT).show();
            }
        }, ContextCompat.getMainExecutor(requireContext()));
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        galleryLauncher.launch(Intent.createChooser(intent, getString(R.string.qr_pick_gallery)));
    }

    private void decodeFromGallery(Uri uri) {
        final Context appContext = requireContext().getApplicationContext();
        decodeExecutor.execute(() -> {
            String text = null;
            try {
                text = QRCodeDecoder.decodeUri(appContext, uri);
            } catch (Exception ignored) {
            }
            final String result = text;
            mainHandler.post(() -> {
                if (!isAdded()) {
                    return;
                }
                if (result != null) {
                    showResult(result);
                } else {
                    Toast.makeText(requireContext(), R.string.qr_not_found,
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    @Override
    public void analyze(@NonNull ImageProxy image) {
        if (leaving || !decoding.compareAndSet(false, true)) {
            image.close();
            return;
        }
        decodeExecutor.execute(() -> {
            FrameScan scan = null;
            try {
                scan = scanFrame(image);
            } catch (Exception ignored) {
            } finally {
                image.close();
            }
            final FrameScan result = scan;
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) {
                    decoding.set(false);
                    return;
                }
                if (result == null || result.codes.isEmpty()) {
                    // Camera moved off every code: let the same code trigger again.
                    lastHandledSignature = null;
                    decoding.set(false);
                    return;
                }
                String signature = signatureOf(result.codes);
                if (signature.equals(lastHandledSignature)) {
                    // The user already dealt with exactly this set of codes; a held
                    // frame would otherwise re-open the chooser every few hundred ms.
                    decoding.set(false);
                    return;
                }
                lastHandledSignature = signature;
                vibrate();
                if (result.codes.size() == 1) {
                    showResult(result.codes.get(0).text);
                } else {
                    // Several codes in one frame: ask which one was meant first.
                    showChooser(result);
                }
                // decoding stays true while the chooser or the result dialog owns the
                // screen; both paths reset it when they close.
            });
        });
    }

    /** Extracts the Y plane and looks for every code in the frame. */
    private FrameScan scanFrame(ImageProxy image) {
        byte[] luminance = toLuminance(image);
        int width = image.getWidth();
        int height = image.getHeight();

        List<QRCodeDecoder.DetectedQr> codes =
                QRCodeDecoder.decodeMultipleLuminance(luminance, width, height);
        if (codes.isEmpty()) {
            // Not a QR code, or too small to be found by the multi reader: the
            // single-format path also covers the other barcode formats.
            try {
                String text = QRCodeDecoder.decodeLuminance(luminance, width, height);
                codes = Collections.singletonList(
                        new QRCodeDecoder.DetectedQr(text, 0, 0, width, height));
            } catch (Exception ignored) {
                // Nothing in this frame.
            }
        }
        int rotation = image.getImageInfo().getRotationDegrees();
        float aspect = (rotation % 180 == 0)
                ? (float) width / height
                : (float) height / width;
        return new FrameScan(codes, rotation, width, height, aspect);
    }

    private byte[] toLuminance(ImageProxy image) {
        ImageProxy.PlaneProxy yPlane = image.getPlanes()[0];
        ByteBuffer buffer = yPlane.getBuffer();
        int width = image.getWidth();
        int height = image.getHeight();
        int rowStride = yPlane.getRowStride();
        int pixelStride = yPlane.getPixelStride();

        byte[] luminance = new byte[width * height];
        if (pixelStride == 1 && rowStride == width) {
            buffer.get(luminance);
        } else if (pixelStride == 1) {
            for (int row = 0; row < height; row++) {
                buffer.position(row * rowStride);
                buffer.get(luminance, row * width, width);
            }
        } else {
            for (int row = 0; row < height; row++) {
                int base = row * rowStride;
                for (int col = 0; col < width; col++) {
                    luminance[row * width + col] = buffer.get(base + col * pixelStride);
                }
            }
        }
        return luminance;
    }

    // -------------------------------------------------------------------------
    // "Which code did you mean?" step
    // -------------------------------------------------------------------------

    private void showChooser(FrameScan scan) {
        candidates = scan;
        binding.candidateOverlay.setOnCandidatePickListener(this::pickCandidate);
        binding.candidateOverlay.setCandidates(toNormalizedBoxes(scan), scan.aspect);
        binding.viewfinder.setVisibility(View.GONE);
        binding.tvScanHint.setVisibility(View.GONE);
        fillChooserItems(scan.codes);
        binding.tvChooserTitle.setText(getString(R.string.qr_choose_hint, scan.codes.size()));
        binding.chooserPanel.setVisibility(View.VISIBLE);
        if (backCallback != null) {
            backCallback.setEnabled(true);
        }
    }

    /**
     * Turns analysis-buffer boxes into 0..1 boxes of the displayed frame, undoing
     * the sensor rotation so the markers land on the codes the user sees.
     */
    private static List<RectF> toNormalizedBoxes(FrameScan scan) {
        float w = scan.imageWidth;
        float h = scan.imageHeight;
        List<RectF> boxes = new ArrayList<>(scan.codes.size());
        for (QRCodeDecoder.DetectedQr code : scan.codes) {
            RectF box;
            switch (scan.rotation) {
                case 90:
                    box = new RectF((h - code.bottom) / h, code.left / w,
                            (h - code.top) / h, code.right / w);
                    break;
                case 180:
                    box = new RectF((w - code.right) / w, (h - code.bottom) / h,
                            (w - code.left) / w, (h - code.top) / h);
                    break;
                case 270:
                    box = new RectF(code.top / h, (w - code.right) / w,
                            code.bottom / h, (w - code.left) / w);
                    break;
                default:
                    box = new RectF(code.left / w, code.top / h,
                            code.right / w, code.bottom / h);
                    break;
            }
            boxes.add(box);
        }
        return boxes;
    }

    private void fillChooserItems(List<QRCodeDecoder.DetectedQr> codes) {
        binding.chooserItems.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (int i = 0; i < codes.size(); i++) {
            ItemQrCandidateBinding row =
                    ItemQrCandidateBinding.inflate(inflater, binding.chooserItems, false);
            row.tvIndex.setText(String.valueOf(i + 1));
            row.tvText.setText(snippet(codes.get(i).text));
            final int index = i;
            row.getRoot().setOnClickListener(v -> pickCandidate(index));
            binding.chooserItems.addView(row.getRoot());
        }
    }

    /** One-line preview of the payload; raw newlines would break the row height. */
    private static String snippet(String text) {
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= 64 ? flat : flat.substring(0, 64) + "…";
    }

    /** Stable identity of a set of codes, order-independent. */
    private static String signatureOf(List<QRCodeDecoder.DetectedQr> codes) {
        List<String> texts = new ArrayList<>(codes.size());
        for (QRCodeDecoder.DetectedQr code : codes) {
            texts.add(code.text);
        }
        Collections.sort(texts);
        return TextUtils.join("\u0001", texts);
    }

    private void pickCandidate(int index) {
        if (candidates == null || index < 0 || index >= candidates.codes.size()) {
            return;
        }
        String text = candidates.codes.get(index).text;
        hideChooser();
        showResult(text);
    }

    private void cancelChooser() {
        hideChooser();
        decoding.set(false);
    }

    private void hideChooser() {
        candidates = null;
        if (backCallback != null) {
            backCallback.setEnabled(false);
        }
        if (binding == null) {
            return;
        }
        binding.candidateOverlay.clearCandidates();
        binding.chooserPanel.setVisibility(View.GONE);
        binding.chooserItems.removeAllViews();
        binding.viewfinder.setVisibility(cameraGranted ? View.VISIBLE : View.GONE);
        binding.tvScanHint.setVisibility(cameraGranted ? View.VISIBLE : View.GONE);
    }

    /** Everything one analysed frame produced, kept together for the chooser step. */
    private static final class FrameScan {

        final List<QRCodeDecoder.DetectedQr> codes;
        final int rotation;
        final int imageWidth;
        final int imageHeight;
        /** Display width / height: the frame after the sensor rotation is applied. */
        final float aspect;

        FrameScan(List<QRCodeDecoder.DetectedQr> codes, int rotation,
                  int imageWidth, int imageHeight, float aspect) {
            this.codes = codes;
            this.rotation = rotation;
            this.imageWidth = imageWidth;
            this.imageHeight = imageHeight;
            this.aspect = aspect;
        }
    }

    private void showResult(String text) {
        decoding.set(true);
        QrResultHelper.show(requireContext(), text, new QrResultHelper.Listener() {
            @Override
            public void onDismiss() {
                // Closed without using the result: keep the viewfinder alive so the
                // next code can be scanned straight away.
                decoding.set(false);
            }

            @Override
            public void onActionCompleted() {
                leaveScanner();
            }
        });
    }

    /**
     * Stops the camera and returns to the QR tool list.
     *
     * <p>Called once the result has been consumed (copied, or handed to a
     * browser). Staying on the viewfinder afterwards leaves the user staring at a
     * live preview with nothing left to do — and coming back from the browser
     * would land on that same preview.</p>
     */
    private void leaveScanner() {
        leaving = true;
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        if (!isAdded()) {
            return;
        }
        if (!Navigation.findNavController(requireView()).popBackStack()) {
            // Nothing to pop (page opened as the start destination): do not leave a
            // dead preview behind, resume scanning instead.
            leaving = false;
            startCamera();
        }
    }

    private void vibrate() {
        Vibrator vibrator =
                (Vibrator) requireContext().getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(80,
                    VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            vibrator.vibrate(80);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        binding = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        decodeExecutor.shutdown();
    }
}
