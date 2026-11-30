package com.tools.cnc.ui;

/**
 * Implemented by pages that give the toolbar's up arrow a meaning of their own.
 *
 * <p>The file picker is the reason this exists: inside a browser "up" means the
 * parent folder, not the previous screen. It used to install its own click
 * listener on the shared toolbar, but that listener outlived the fragment - once
 * the picker was closed, tapping the arrow on any other page called into the
 * destroyed picker and crashed on {@code requireView()}. Asking the current
 * fragment instead keeps the toolbar under one owner.</p>
 */
public interface UpNavigable {

    /**
     * Handles the up arrow.
     *
     * @return {@code true} when the page consumed it; {@code false} to let the
     *         activity fall back to normal navigation
     */
    boolean navigateUpInPage();
}
