package com.tools.cnc.util;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Small helpers for orientation-aware layouts.
 *
 * <p>The app supports both orientations, so pages with card lists switch from a
 * single column to a grid when the screen is wide (landscape), and screens with a
 * primary action move that action from a bottom bar to a side rail.</p>
 */
public final class ScreenUtils {

    private ScreenUtils() {
    }

    /** {@code true} when the current configuration is landscape. */
    public static boolean isLandscape(Context context) {
        return context.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * Number of grid columns to use.
     *
     * @param context      any context
     * @param portrait     columns in portrait
     * @param landscape    columns in landscape
     */
    public static int columns(Context context, int portrait, int landscape) {
        return isLandscape(context) ? landscape : portrait;
    }
}
