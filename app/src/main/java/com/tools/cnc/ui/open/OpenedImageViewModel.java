package com.tools.cnc.ui.open;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.exifinterface.media.ExifInterface;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.tools.cnc.core.qrcode.QRCodeDecoder;
import com.tools.cnc.util.FileUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Decodes the image handed to us by another app and looks for a QR code in it.
 *
 * <p>Everything here is deliberately off the main thread: a camera JPEG can be
 * 50 megapixels, and even the down-scaled copy costs tens of milliseconds to
 * build. The decoded bitmap lives in the ViewModel so a rotation does not have
 * to decode it again.</p>
 */
public class OpenedImageViewModel extends ViewModel {

    private static final String TAG = "OpenedImageViewModel";

    /** Longest edge of the on-screen preview. */
    private static final int PREVIEW_MAX_DIMENSION = 1440;
    /** Never decode more than this before the final down-scale. */
    private static final int DECODE_MAX_DIMENSION = PREVIEW_MAX_DIMENSION * 2;

    /** Everything the screen needs, produced in one background pass. */
    public static final class State {
        @Nullable
        public final Bitmap bitmap;
        public final int width;
        public final int height;
        public final long size;
        public final String formatLabel;
        public final long lastModified;
        @Nullable
        public final String qrText;
        @Nullable
        public final String error;

        State(@Nullable Bitmap bitmap, int width, int height, long size,
              String formatLabel, long lastModified, @Nullable String qrText,
              @Nullable String error) {
            this.bitmap = bitmap;
            this.width = width;
            this.height = height;
            this.size = size;
            this.formatLabel = formatLabel;
            this.lastModified = lastModified;
            this.qrText = qrText;
            this.error = error;
        }

        /** Same picture, now with the decoded QR payload. */
        State withQrText(String qrText) {
            return new State(bitmap, width, height, size, formatLabel, lastModified,
                    qrText, error);
        }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean requested;

    public LiveData<State> getState() {
        return state;
    }

    /** Decodes once; subsequent calls (rotations, re-attached views) reuse the result. */
    public void load(String path) {
        if (requested || path == null) {
            return;
        }
        requested = true;
        worker.execute(() -> {
            State base = decode(path);
            // Publish the picture first: QR detection walks the whole bitmap and
            // must never be the reason the user stares at an empty frame.
            state.postValue(base);
            if (base.bitmap == null) {
                return;
            }
            String qrText = readQrCode(base.bitmap);
            if (qrText != null) {
                state.postValue(base.withQrText(qrText));
            }
        });
    }

    @Nullable
    private String readQrCode(Bitmap bitmap) {
        try {
            String text = QRCodeDecoder.decode(bitmap);
            return text == null || text.trim().isEmpty() ? null : text;
        } catch (Throwable t) {
            // "No QR code here" is the normal case and must stay silent.
            Log.d(TAG, "no QR code in image: " + t.getMessage());
            return null;
        }
    }

    private State decode(String path) {
        File file = new File(path);
        if (!file.isFile()) {
            return new State(null, 0, 0, 0, "", 0, null, "文件已不存在");
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int originalWidth = bounds.outWidth;
        int originalHeight = bounds.outHeight;
        String mimeType = bounds.outMimeType;
        if (originalWidth <= 0 || originalHeight <= 0) {
            return new State(null, 0, 0, file.length(), labelFor(file, mimeType),
                    file.lastModified(), null, "无法解码这张图片");
        }

        Bitmap preview = decodePreview(file);
        if (preview == null) {
            return new State(null, originalWidth, originalHeight, file.length(),
                    labelFor(file, mimeType), file.lastModified(), null, "无法解码这张图片");
        }

        return new State(preview, originalWidth, originalHeight, file.length(),
                labelFor(file, mimeType), file.lastModified(), null, null);
    }

    /**
     * Two-step down-scale: {@code inSampleSize} keeps the first decode within
     * ~2880px, then a bilinear rescale brings it to the preview size with far
     * better quality than a large power-of-two sample alone.
     */
    @Nullable
    private Bitmap decodePreview(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        int width = options.outWidth;
        int height = options.outHeight;
        if (width <= 0 || height <= 0) {
            return null;
        }

        int sampleSize = 1;
        while (Math.max(width, height) / (sampleSize * 2) >= DECODE_MAX_DIMENSION) {
            sampleSize *= 2;
        }

        BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
        decodeOptions.inSampleSize = sampleSize;
        decodeOptions.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), decodeOptions);
        if (decoded == null) {
            return null;
        }

        Bitmap scaled = decoded;
        int longest = Math.max(decoded.getWidth(), decoded.getHeight());
        if (longest > PREVIEW_MAX_DIMENSION) {
            float ratio = PREVIEW_MAX_DIMENSION / (float) longest;
            int targetWidth = Math.max(1, Math.round(decoded.getWidth() * ratio));
            int targetHeight = Math.max(1, Math.round(decoded.getHeight() * ratio));
            scaled = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true);
        }

        return applyExifRotation(file, scaled);
    }

    /**
     * Camera images are frequently stored landscape with an EXIF rotation flag;
     * without this the preview would be sideways.
     */
    private Bitmap applyExifRotation(File file, Bitmap bitmap) {
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = new FileInputStream(file)) {
            orientation = new ExifInterface(in).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) {
            return bitmap;
        }

        int degrees;
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                degrees = 90;
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                degrees = 180;
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                degrees = 270;
                break;
            default:
                return bitmap;
        }

        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        try {
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(),
                    matrix, true);
        } catch (Throwable t) {
            return bitmap;
        }
    }

    /** "JPEG" / "PNG" rather than "image/jpeg". */
    private static String labelFor(File file, @Nullable String mimeType) {
        if (mimeType != null) {
            int slash = mimeType.indexOf('/');
            String subtype = slash >= 0 ? mimeType.substring(slash + 1) : mimeType;
            if (!subtype.isEmpty()) {
                return subtype.replace("x-", "").toUpperCase(Locale.ROOT);
            }
        }
        String extension = FileUtils.getExtension(file.getName());
        return extension.isEmpty() ? "图片" : extension.toUpperCase(Locale.ROOT);
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        worker.shutdownNow();
    }
}
