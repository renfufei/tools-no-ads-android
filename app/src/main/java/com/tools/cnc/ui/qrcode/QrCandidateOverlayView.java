package com.tools.cnc.ui.qrcode;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Marks every QR code found in the current frame with a numbered badge, so the
 * user can tap the one they meant when a single frame holds several codes.
 *
 * <p>The boxes arrive normalised (0..1) in <em>display</em> space together with
 * the display aspect ratio; the mapping to view pixels is done here because the
 * preview is centre-cropped, so a plain stretch would misplace every marker.</p>
 */
public class QrCandidateOverlayView extends View {

    /** Told which marker the user tapped. */
    public interface OnCandidatePickListener {
        void onCandidatePicked(int index);
    }

    // Amber reads against skin, paper and dark backgrounds; dark text keeps the
    // number legible on top of it.
    private static final int MARKER_COLOR = 0xFFFFC400;
    private static final int MARKER_FILL = 0x33FFC400;
    private static final int MARKER_TEXT_COLOR = 0xFF1C1C1C;

    private final List<RectF> boxes = new ArrayList<>();
    private float displayAspect = 1f;

    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Scratch rect reused per marker while drawing. */
    private final RectF scratch = new RectF();

    private final float density;
    private OnCandidatePickListener listener;

    public QrCandidateOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public QrCandidateOverlayView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;

        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(2.5f * density);
        framePaint.setColor(MARKER_COLOR);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(MARKER_FILL);

        badgePaint.setStyle(Paint.Style.FILL);
        badgePaint.setColor(MARKER_COLOR);

        textPaint.setColor(MARKER_TEXT_COLOR);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(15f * density);
        textPaint.setFakeBoldText(true);
    }

    public void setOnCandidatePickListener(OnCandidatePickListener listener) {
        this.listener = listener;
    }

    /**
     * @param normalized boxes as fractions of the display area, ordered as listed
     * @param aspect     display width / height that produced those fractions
     */
    public void setCandidates(List<RectF> normalized, float aspect) {
        boxes.clear();
        if (normalized != null) {
            boxes.addAll(normalized);
        }
        displayAspect = aspect > 0 ? aspect : 1f;
        setVisibility(boxes.isEmpty() ? GONE : VISIBLE);
        invalidate();
    }

    public void clearCandidates() {
        boxes.clear();
        setVisibility(GONE);
        invalidate();
    }

    public boolean hasCandidates() {
        return !boxes.isEmpty();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (boxes.isEmpty() || getWidth() == 0 || getHeight() == 0) {
            return;
        }
        float badgeRadius = 13f * density;
        float corner = 10f * density;

        for (int i = 0; i < boxes.size(); i++) {
            toView(boxes.get(i), scratch);

            canvas.drawRoundRect(scratch, corner, corner, fillPaint);
            canvas.drawRoundRect(scratch, corner, corner, framePaint);

            // Badge pinned to the top edge of the code, kept inside the view.
            float cx = scratch.centerX();
            float cy = scratch.top;
            cx = Math.max(badgeRadius, Math.min(getWidth() - badgeRadius, cx));
            cy = Math.max(badgeRadius, Math.min(getHeight() - badgeRadius, cy));
            canvas.drawCircle(cx, cy, badgeRadius, badgePaint);

            String label = String.valueOf(i + 1);
            Paint.FontMetrics metrics = textPaint.getFontMetrics();
            float baseline = cy - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(label, cx, baseline, textPaint);
        }
    }

    /** Normalised display-space box to view pixels, honouring the centre crop. */
    private void toView(RectF normalized, RectF out) {
        float viewWidth = getWidth();
        float viewHeight = getHeight();
        // Treat the display area as (aspect x 1) so the arithmetic stays simple.
        float scale = Math.max(viewWidth / displayAspect, viewHeight);
        float drawnWidth = displayAspect * scale;
        float drawnHeight = scale;
        float offsetX = (viewWidth - drawnWidth) / 2f;
        float offsetY = (viewHeight - drawnHeight) / 2f;

        out.set(offsetX + normalized.left * drawnWidth,
                offsetY + normalized.top * drawnHeight,
                offsetX + normalized.right * drawnWidth,
                offsetY + normalized.bottom * drawnHeight);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (boxes.isEmpty()) {
            return false;
        }
        if (event.getAction() != MotionEvent.ACTION_UP) {
            return true;
        }
        float slop = 16f * density;
        int picked = -1;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < boxes.size(); i++) {
            toView(boxes.get(i), scratch);
            if (scratch.contains(event.getX(), event.getY())) {
                picked = i;
                break;
            }
            // Taps a little outside the code still count: the marker is small and
            // the detected box is often tighter than the visible symbol.
            float dx = Math.max(scratch.left - event.getX(), event.getX() - scratch.right);
            float dy = Math.max(scratch.top - event.getY(), event.getY() - scratch.bottom);
            float distance = (float) Math.hypot(Math.max(0, dx), Math.max(0, dy));
            if (distance <= slop && distance < bestDistance) {
                bestDistance = distance;
                picked = i;
            }
        }
        if (picked >= 0 && listener != null) {
            performClick();
            listener.onCandidatePicked(picked);
            return true;
        }
        return false;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
