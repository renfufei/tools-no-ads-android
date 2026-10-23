package com.tools.cnc.core.qrcode;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import androidx.exifinterface.media.ExifInterface;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Reader;
import com.google.zxing.Result;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * QR code decoder — pure engine, no Android UI dependencies.
 * Supports decoding from Bitmap, from a content Uri (with EXIF rotation), and
 * from camera YUV luminance frames. All methods are blocking — call from a
 * background thread.
 */
public final class QRCodeDecoder {

    private static final int MAX_DECODE_DIMENSION = 1280;

    /**
     * One QR code found in a frame: the payload plus where it sits, so the UI can
     * point at it when a frame contains several codes.
     */
    public static final class DetectedQr {

        public final String text;

        /** Bounding box in analysis-buffer pixels (not yet rotated to the display). */
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public DetectedQr(String text, float left, float top, float right, float bottom) {
            this.text = text;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    private QRCodeDecoder() {
    }

    /** Decode a QR code from a bitmap. Returns the text, or throws NotFoundException. */
    public static String decode(Bitmap src) throws NotFoundException {
        Bitmap bitmap = scaleDown(src, MAX_DECODE_DIMENSION);
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        return decodeWithRotations(new RGBLuminanceSource(width, height, pixels));
    }

    /** Decode from a camera Y plane luminance buffer (already extracted). */
    public static String decodeLuminance(byte[] luminance, int width, int height) throws NotFoundException {
        return decodeWithRotations(
                new PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false));
    }

    /**
     * Finds <em>every</em> QR code in a camera frame and reports where each one is.
     *
     * <p>Used when a frame holds more than one code: the UI points at each code and
     * lets the user choose instead of silently taking whichever the decoder hit
     * first. The boxes are returned in buffer coordinates; rotating them to the
     * display is the caller's job, since only the caller knows the sensor
     * orientation and the preview's scale type.</p>
     *
     * @return the codes found, deduplicated by payload; empty when none was found
     */
    public static List<DetectedQr> decodeMultipleLuminance(byte[] luminance, int width, int height) {
        LuminanceSource source =
                new PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false);

        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");

        QRCodeMultiReader reader = new QRCodeMultiReader();
        Result[] results = null;
        for (int attempt = 0; attempt < 2 && results == null; attempt++) {
            BinaryBitmap bitmap = new BinaryBitmap(attempt == 0
                    ? new HybridBinarizer(source)
                    : new GlobalHistogramBinarizer(source));
            try {
                results = reader.decodeMultiple(bitmap, hints);
            } catch (Exception ignored) {
                // Both binarizers failing means "nothing here"; the second pass is
                // simply the low-contrast retry.
            }
        }
        if (results == null || results.length == 0) {
            return Collections.emptyList();
        }

        List<DetectedQr> found = new ArrayList<>(results.length);
        Set<String> seen = new HashSet<>();
        for (Result result : results) {
            if (result == null || result.getText() == null
                    || !seen.add(result.getText())) {
                continue;
            }
            float left = Float.MAX_VALUE;
            float top = Float.MAX_VALUE;
            float right = -1;
            float bottom = -1;
            ResultPoint[] points = result.getResultPoints();
            if (points != null) {
                for (ResultPoint point : points) {
                    if (point == null) {
                        continue;
                    }
                    left = Math.min(left, point.getX());
                    top = Math.min(top, point.getY());
                    right = Math.max(right, point.getX());
                    bottom = Math.max(bottom, point.getY());
                }
            }
            if (right < 0) {
                // No geometry reported: fall back to the whole frame so the caller
                // can still list the code, just without a precise pointer.
                left = 0;
                top = 0;
                right = width;
                bottom = height;
            } else {
                // Result points are the finder-pattern centres, so the raw box only
                // covers the middle of the symbol (roughly the three corner squares).
                // Grow it to a printed-code size, clamped to the frame.
                float padX = (right - left) * 0.28f;
                float padY = (bottom - top) * 0.28f;
                left = Math.max(0, left - padX);
                top = Math.max(0, top - padY);
                right = Math.min(width, right + padX);
                bottom = Math.min(height, bottom + padY);
            }
            found.add(new DetectedQr(result.getText(), left, top, right, bottom));
        }
        return found;
    }

    /**
     * Decode from a content Uri. Handles downsampling of large images and EXIF
     * orientation. Throws NotFoundException when no QR code is detected.
     */
    public static String decodeUri(android.content.Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(is, null, bounds);
        }

        int sampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_DECODE_DIMENSION) {
            sampleSize *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        Bitmap bitmap;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(is, null, options);
        }
        if (bitmap == null) {
            throw NotFoundException.getNotFoundInstance();
        }
        bitmap = applyExifRotation(context, uri, bitmap);
        return decode(bitmap);
    }

    private static Bitmap applyExifRotation(android.content.Context context, Uri uri, Bitmap bitmap)
            throws Exception {
        int orientation;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            ExifInterface exif = new ExifInterface(is);
            orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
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
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private static Bitmap scaleDown(Bitmap bitmap, int maxDimension) {
        int maxSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (maxSide <= maxDimension) {
            return bitmap;
        }
        float scale = (float) maxDimension / maxSide;
        return Bitmap.createScaledBitmap(bitmap,
                Math.max(1, Math.round(bitmap.getWidth() * scale)),
                Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
    }

    /**
     * Try decoding with 4 rotations x 2 binarizers — covers camera orientations
     * and low-contrast images.
     */
    private static String decodeWithRotations(LuminanceSource source) throws NotFoundException {
        MultiFormatReader reader = new MultiFormatReader();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        reader.setHints(hints);

        LuminanceSource current = source;
        NotFoundException last = null;
        for (int rotation = 0; rotation < 4; rotation++) {
            try {
                return decodeOnce(reader, current).getText();
            } catch (NotFoundException e) {
                last = e;
            }
            current = current.rotateCounterClockwise();
        }
        throw last;
    }

    private static Result decodeOnce(Reader reader, LuminanceSource source) throws NotFoundException {
        try {
            return reader.decode(new BinaryBitmap(new HybridBinarizer(source)));
        } catch (NotFoundException e) {
            // Retry with the global histogram binarizer, better for large images.
            try {
                return reader.decode(new BinaryBitmap(new GlobalHistogramBinarizer(source)));
            } catch (NotFoundException e2) {
                throw e2;
            } catch (Exception ignored) {
                throw e; // checksum/format failures count as "not found"
            }
        } catch (Exception e) {
            throw NotFoundException.getNotFoundInstance();
        } finally {
            reader.reset();
        }
    }
}
