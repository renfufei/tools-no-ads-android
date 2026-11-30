package com.tools.cnc.ui.image;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * An image view that fits its bitmap on screen and lets the user zoom in.
 *
 * <p>Pinch zooms around the gesture focus, double tap toggles between "fit" and a
 * 2.5x detail view, and one finger pans while zoomed. Panning is clamped so the
 * image never leaves the frame.</p>
 *
 * <p>Only while the image is zoomed does the view claim the touch stream from its
 * parent: inside a {@code ScrollView} an un-zoomed image must still let the page
 * scroll, but a zoomed one has to pan instead of scrolling away.</p>
 */
public class ZoomableImageView extends AppCompatImageView {

    private static final float MAX_ZOOM_FACTOR = 5f;
    private static final float DOUBLE_TAP_FACTOR = 2.5f;
    /** Treat anything above this as "zoomed in", i.e. panning is meaningful. */
    private static final float ZOOMED_EPSILON = 1.02f;

    private final Matrix drawMatrix = new Matrix();
    private final float[] matrixValues = new float[9];
    private final TapListener tapListener = new TapListener();
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector tapDetector;

    /** Scale at which the whole bitmap fits the view. */
    private float baseScale = 1f;
    private float currentScale = 1f;
    private float maxScale = 1f;

    private int bitmapWidth;
    private int bitmapHeight;

    private float lastX;
    private float lastY;
    private boolean dragging;

    public ZoomableImageView(Context context) {
        this(context, null);
    }

    public ZoomableImageView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZoomableImageView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(context, new PinchListener());
        tapDetector = new GestureDetector(context, tapListener);
        tapDetector.setOnDoubleTapListener(tapListener);
    }

    @Override
    public void setImageBitmap(Bitmap bitmap) {
        super.setImageBitmap(bitmap);
        bitmapWidth = bitmap == null ? 0 : bitmap.getWidth();
        bitmapHeight = bitmap == null ? 0 : bitmap.getHeight();
        // The view may not be laid out yet when the bitmap arrives.
        post(this::fitToView);
    }

    /** Puts the image back to "whole picture visible, centred". */
    public void resetZoom() {
        fitToView();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        fitToView();
    }

    private void fitToView() {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) {
            return;
        }
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (viewWidth <= 0 || viewHeight <= 0) {
            return;
        }
        float scale = Math.min(viewWidth / (float) bitmapWidth, viewHeight / (float) bitmapHeight);
        baseScale = scale;
        maxScale = scale * MAX_ZOOM_FACTOR;
        currentScale = scale;

        drawMatrix.reset();
        drawMatrix.postScale(scale, scale);
        drawMatrix.postTranslate((viewWidth - bitmapWidth * scale) / 2f,
                (viewHeight - bitmapHeight * scale) / 2f);
        setImageMatrix(drawMatrix);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (bitmapWidth <= 0) {
            return super.onTouchEvent(event);
        }
        scaleDetector.onTouchEvent(event);
        tapDetector.onTouchEvent(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                dragging = true;
                requestParentDisallowIntercept(isZoomedIn());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // Two fingers: panning gives way to pinching.
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (dragging && !scaleDetector.isInProgress()
                        && event.getPointerCount() == 1) {
                    float x = event.getX();
                    float y = event.getY();
                    drawMatrix.postTranslate(x - lastX, y - lastY);
                    clampTranslation();
                    setImageMatrix(drawMatrix);
                    lastX = x;
                    lastY = y;
                } else {
                    lastX = event.getX();
                    lastY = event.getY();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                requestParentDisallowIntercept(false);
                break;
            default:
                break;
        }
        return true;
    }

    private boolean isZoomedIn() {
        return currentScale > baseScale * ZOOMED_EPSILON;
    }

    private void requestParentDisallowIntercept(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    /** Keeps the image covering the frame: no empty gutters once zoomed. */
    private void clampTranslation() {
        drawMatrix.getValues(matrixValues);
        float scale = matrixValues[Matrix.MSCALE_X];
        float transX = matrixValues[Matrix.MTRANS_X];
        float transY = matrixValues[Matrix.MTRANS_Y];

        float imageWidth = bitmapWidth * scale;
        float imageHeight = bitmapHeight * scale;
        float viewWidth = getWidth();
        float viewHeight = getHeight();

        float minX;
        float maxX;
        if (imageWidth <= viewWidth) {
            minX = maxX = (viewWidth - imageWidth) / 2f;
        } else {
            minX = viewWidth - imageWidth;
            maxX = 0f;
        }
        float minY;
        float maxY;
        if (imageHeight <= viewHeight) {
            minY = maxY = (viewHeight - imageHeight) / 2f;
        } else {
            minY = viewHeight - imageHeight;
            maxY = 0f;
        }

        float clampedX = Math.min(maxX, Math.max(minX, transX));
        float clampedY = Math.min(maxY, Math.max(minY, transY));
        if (clampedX != transX || clampedY != transY) {
            matrixValues[Matrix.MTRANS_X] = clampedX;
            matrixValues[Matrix.MTRANS_Y] = clampedY;
            drawMatrix.setValues(matrixValues);
        }
    }

    private void scaleBy(float factor, float focusX, float focusY) {
        float target = Math.max(baseScale, Math.min(maxScale, currentScale * factor));
        float applied = target / currentScale;
        if (applied == 1f) {
            return;
        }
        currentScale = target;
        drawMatrix.postScale(applied, applied, focusX, focusY);
        clampTranslation();
        setImageMatrix(drawMatrix);
    }

    private final class PinchListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScale(@NonNull ScaleGestureDetector detector) {
            scaleBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
            return true;
        }
    }

    private final class TapListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(@NonNull MotionEvent event) {
            return true;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent event) {
            if (isZoomedIn()) {
                fitToView();
            } else {
                scaleBy(DOUBLE_TAP_FACTOR, event.getX(), event.getY());
            }
            return true;
        }
    }
}
