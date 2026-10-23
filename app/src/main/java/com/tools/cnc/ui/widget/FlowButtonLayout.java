package com.tools.cnc.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Lays its children out in one row as long as every child can still be at least
 * {@link #MIN_ITEM_WIDTH_DP} wide. Once that no longer fits, the children are
 * stacked into separate full-width rows instead of being squeezed into
 * unreadable half-width buttons.
 *
 * <p>Used by the QR result dialog: two half-width buttons had just enough room
 * that the labels occasionally clipped, so the row now folds into two rows on
 * phones and stays side by side on wide screens (tablets / landscape).</p>
 *
 * <p>Children are expected to be a fixed height (48dp) with
 * {@code layout_width="wrap_content"}.</p>
 */
public class FlowButtonLayout extends ViewGroup {

    /** Minimum comfortable width for one button, in dp. */
    private static final int MIN_ITEM_WIDTH_DP = 140;

    /** Horizontal/vertical gap between children, in dp. */
    private static final int GAP_DP = 8;

    private final int gap;
    private final int minItemWidth;

    private boolean singleRow;

    public FlowButtonLayout(Context context) {
        this(context, null);
    }

    public FlowButtonLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FlowButtonLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        gap = Math.round(GAP_DP * density);
        minItemWidth = Math.round(MIN_ITEM_WIDTH_DP * density);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int available = widthSize - getPaddingLeft() - getPaddingRight();
        boolean unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED;
        if (unbounded || available <= 0) {
            available = minItemWidth * Math.max(1, getChildCount());
        }

        int childCount = getChildCount();
        int[] widths = new int[childCount];
        int[] heights = new int[childCount];
        int visible = 0;
        int requiredWidth = 0;

        int atMost = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
        int heightUnspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            measureChild(child, atMost, heightUnspecified);
            widths[i] = child.getMeasuredWidth();
            heights[i] = child.getMeasuredHeight();
            // A button narrower than the comfortable minimum forces the fold.
            requiredWidth += Math.max(widths[i], minItemWidth);
            if (visible > 0) {
                requiredWidth += gap;
            }
            visible++;
        }

        singleRow = !unbounded && visible > 0 && requiredWidth <= available;

        int contentHeight = 0;
        if (visible == 0) {
            contentHeight = 0;
        } else if (singleRow) {
            int itemWidth = (available - gap * (visible - 1)) / visible;
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) {
                    continue;
                }
                child.measure(
                        MeasureSpec.makeMeasureSpec(itemWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(heights[i], MeasureSpec.EXACTLY));
                contentHeight = Math.max(contentHeight, heights[i]);
            }
        } else {
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) {
                    continue;
                }
                child.measure(
                        MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(heights[i], MeasureSpec.EXACTLY));
                contentHeight += heights[i];
            }
            contentHeight += gap * (visible - 1);
        }

        int totalHeight = contentHeight + getPaddingTop() + getPaddingBottom();
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            totalHeight = MeasureSpec.getSize(heightMeasureSpec);
        }
        int totalWidth = unbounded
                ? available + getPaddingLeft() + getPaddingRight()
                : widthSize;
        setMeasuredDimension(totalWidth, totalHeight);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int left = getPaddingLeft();
        int top = getPaddingTop();
        int available = (r - l) - getPaddingLeft() - getPaddingRight();

        if (singleRow) {
            int x = left;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) {
                    continue;
                }
                int w = child.getMeasuredWidth();
                int h = child.getMeasuredHeight();
                child.layout(x, top, x + w, top + h);
                x += w + gap;
            }
        } else {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) {
                    continue;
                }
                int h = child.getMeasuredHeight();
                child.layout(left, top, left + available, top + h);
                top += h + gap;
            }
        }
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new LayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateLayoutParams(LayoutParams p) {
        return new LayoutParams(p);
    }

    @Override
    protected boolean checkLayoutParams(LayoutParams p) {
        return p instanceof LayoutParams;
    }
}
