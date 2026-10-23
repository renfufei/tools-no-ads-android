package com.tools.cnc.ui.qrcode;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.cnc.R;
import com.tools.cnc.databinding.DialogQrResultBinding;
import com.tools.cnc.util.UrlUtils;

/**
 * Shows a decoded QR result in a dialog: full copy, and an "open in browser"
 * action when the content is a web URL.
 *
 * <p>Copying or opening the link finishes the job, so the caller is told to
 * leave the page — otherwise the live camera keeps running behind a result the
 * user has already used. Closing the dialog only dismisses it and leaves the
 * scanner ready for the next code.</p>
 */
public final class QrResultHelper {

    /** How the dialog ended, so the caller can resume or leave the page. */
    public interface Listener {

        /** The dialog was dismissed; scanning may resume. */
        void onDismiss();

        /**
         * A result action finished and the content has been consumed: the caller
         * should navigate away from the result page.
         */
        void onActionCompleted();
    }

    private QrResultHelper() {
    }

    /**
     * @param context   a UI context (Activity)
     * @param content   decoded QR content
     * @param listener  notified when the dialog ends (may be null)
     */
    public static void show(Context context, String content, Listener listener) {
        DialogQrResultBinding binding =
                DialogQrResultBinding.inflate(LayoutInflater.from(context));
        binding.tvContent.setText(content);

        // A URL payload gets the extra "open in browser" action. The row folds
        // into two stacked full-width buttons on its own when the labels would
        // no longer fit side by side (see FlowButtonLayout).
        boolean isUrl = UrlUtils.isWebUrl(content);
        binding.btnOpenBrowser.setVisibility(isUrl ? View.VISIBLE : View.GONE);

        // No setTitle(): the title row is drawn inside the content layout so the
        // close button can sit at its trailing edge.
        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .create();
        dialog.setOnDismissListener(d -> {
            if (listener != null) {
                listener.onDismiss();
            }
        });
        dialog.show();

        binding.btnCopyAll.setOnClickListener(v -> {
            copy(context, content);
            finishWith(context, dialog, R.string.qr_copied, listener, true);
        });

        binding.btnOpenBrowser.setOnClickListener(v -> {
            if (openBrowser(context, content)) {
                finishWith(context, dialog, R.string.qr_opened, listener, true);
            } else {
                Toast.makeText(context, R.string.error, Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnClose.setOnClickListener(v ->
                finishWith(context, dialog, R.string.qr_closed, listener, false));
    }

    /**
     * @param completed {@code true} when the result was used and the caller should
     *                  leave the page, {@code false} for a plain close
     */
    private static void finishWith(Context context, AlertDialog dialog, int messageRes,
                                   Listener listener, boolean completed) {
        if (completed && listener != null) {
            // Leave before dismissing: the caller stops the camera and pops the page,
            // so no frame can decode the same code again behind the closing dialog.
            listener.onActionCompleted();
        }
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
        Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show();
    }

    private static boolean openBrowser(Context context, String content) {
        Intent intent = new Intent(Intent.ACTION_VIEW,
                Uri.parse(UrlUtils.normalize(content)));
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copy(Context context, String text) {
        ClipboardManager cm =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("QR", text));
    }
}
