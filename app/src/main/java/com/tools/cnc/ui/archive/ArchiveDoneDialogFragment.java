package com.tools.cnc.ui.archive;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.tools.cnc.R;
import com.tools.cnc.databinding.DialogArchiveDoneBinding;
import com.tools.cnc.util.StorageHelper;

import java.io.File;

/**
 * Confirmation shown once an archive job finished - extraction or compression.
 *
 * <p>The old flows only raised a toast with the output path: easy to miss, and the
 * path is not much use on a phone. This dialog states where the result went and
 * offers to open that folder in the system file manager, which is what people
 * actually want next (check the files, share or move them).</p>
 *
 * <p>Implemented as a bare {@link Dialog} with our own card: a
 * {@code MaterialAlertDialog} renders on Material's lavender
 * {@code colorSurfaceContainerHigh} and does not pick up the app palette.</p>
 */
public class ArchiveDoneDialogFragment extends DialogFragment {

    public static final String TAG = "archive_done";

    private static final String ARG_TITLE = "arg_title";
    private static final String ARG_SUMMARY = "arg_summary";
    private static final String ARG_PATH = "arg_path";
    private static final String ARG_FOLDER = "arg_folder";
    private static final String ARG_HINT = "arg_hint";

    /** Widest the card gets on a tablet; phones use a percentage of the screen. */
    private static final int MAX_WIDTH_DP = 400;

    private DialogArchiveDoneBinding binding;
    private String outputPath;
    private String folderPath;

    /**
     * @param title   dialog heading, e.g. "解压完成"
     * @param summary one line naming what {@code path} is
     * @param path    the result shown (a folder for extraction, the archive file for compression)
     * @param folder  the folder "打开文件夹" should show; {@code null} uses {@code path}'s parent
     * @param hint    small print under the path; may be {@code null} to hide the line
     */
    public static ArchiveDoneDialogFragment newInstance(@NonNull String title,
                                                        @NonNull String summary,
                                                        @NonNull String path,
                                                        @Nullable String folder,
                                                        @Nullable String hint) {
        ArchiveDoneDialogFragment fragment = new ArchiveDoneDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_TITLE, title);
        args.putString(ARG_SUMMARY, summary);
        args.putString(ARG_PATH, path);
        args.putString(ARG_FOLDER, folder);
        args.putString(ARG_HINT, hint);
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Bundle args = getArguments();
        String title = args == null ? null : args.getString(ARG_TITLE);
        String summary = args == null ? null : args.getString(ARG_SUMMARY);
        String hint = args == null ? null : args.getString(ARG_HINT);
        outputPath = args == null ? null : args.getString(ARG_PATH);
        folderPath = args == null ? null : args.getString(ARG_FOLDER);

        binding = DialogArchiveDoneBinding.inflate(getLayoutInflater());
        binding.tvDoneTitle.setText(title);
        binding.tvDoneSummary.setText(summary);
        binding.tvDonePath.setText(outputPath);
        if (hint == null || hint.isEmpty()) {
            binding.tvDoneHint.setVisibility(View.GONE);
        } else {
            binding.tvDoneHint.setText(hint);
        }
        binding.btnOpenFolder.setOnClickListener(v -> openFolder());
        binding.btnDoneClose.setOnClickListener(v -> dismiss());

        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(binding.getRoot());
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog == null) {
            return;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        // Transparent window + our card: the platform dialog background would
        // otherwise draw its own (lavender) rounded rectangle behind the card.
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.CENTER);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);

        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int maxWidth = (int) (MAX_WIDTH_DP * metrics.density);
        int width = Math.min((int) (metrics.widthPixels * 0.88f), maxWidth);
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);

        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0.4f;
        window.setAttributes(params);
    }

    /**
     * Hands the folder to the system file manager. Only when no app accepts the
     * request does the path fall back to a toast - the dialog already shows it.
     */
    private void openFolder() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        File folder = resolveFolder();
        if (folder == null) {
            return;
        }
        if (StorageHelper.openFolder(context, folder)) {
            // The dialog would sit on top of the file manager after returning;
            // closing it keeps "back" from landing on a stale confirmation.
            dismiss();
            return;
        }
        Toast.makeText(context, R.string.archive_open_folder_failed,
                Toast.LENGTH_LONG).show();
    }

    @Nullable
    private File resolveFolder() {
        if (folderPath != null) {
            return new File(folderPath);
        }
        if (outputPath != null) {
            return new File(outputPath).getParentFile();
        }
        return null;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
