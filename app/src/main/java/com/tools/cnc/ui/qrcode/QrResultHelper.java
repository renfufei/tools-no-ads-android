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
 * <p>Every action ends with a Toast and dismisses the dialog, so the user lands
 * back on the previous screen (scan page / tool list) instead of staying on the
 * result popup.</p>
 */
public final class QrResultHelper {

    private QrResultHelper() {
    }

    /**
     * @param context   a UI context (Activity)
     * @param content   decoded QR content
     * @param onDismiss invoked when the dialog is dismissed (may be null)
     */
    public static void show(Context context, String content, Runnable onDismiss) {
        DialogQrResultBinding binding =
                DialogQrResultBinding.inflate(LayoutInflater.from(context));
        binding.tvContent.setText(content);
        binding.btnOpenBrowser.setVisibility(
                UrlUtils.isWebUrl(content) ? View.VISIBLE : View.GONE);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.qr_result_title)
                .setView(binding.getRoot())
                .create();
        dialog.setOnDismissListener(d -> {
            if (onDismiss != null) {
                onDismiss.run();
            }
        });
        dialog.show();

        binding.btnCopyAll.setOnClickListener(v -> {
            copy(context, content);
            finishWith(context, dialog, R.string.qr_copied);
        });

        binding.btnOpenBrowser.setOnClickListener(v -> {
            if (openBrowser(context, content)) {
                finishWith(context, dialog, R.string.qr_opened);
            } else {
                Toast.makeText(context, R.string.error, Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnConfirm.setOnClickListener(v ->
                finishWith(context, dialog, R.string.qr_closed));
    }

    /** Dismiss the dialog first, then toast, so the message is not covered. */
    private static void finishWith(Context context, AlertDialog dialog, int messageRes) {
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
