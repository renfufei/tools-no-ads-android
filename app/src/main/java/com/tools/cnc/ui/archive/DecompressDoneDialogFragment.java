package com.tools.cnc.ui.archive;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.tools.cnc.R;
import com.tools.cnc.databinding.DialogDecompressDoneBinding;
import com.tools.cnc.util.StorageHelper;

import java.io.File;

/**
 * Confirmation shown once extraction finished.
 *
 * <p>The old flow only raised a toast with the output path: easy to miss, and the
 * path is not much use on a phone. This dialog states where the files went and
 * offers to open that folder in the system file manager, which is what people
 * actually want next (check the result, move or share it).</p>
 *
 * <p>Implemented as a bare {@link Dialog} with our own card: a
 * {@code MaterialAlertDialog} renders on Material's lavender
 * {@code colorSurfaceContainerHigh} and does not pick up the app palette.</p>
 */
public class DecompressDoneDialogFragment extends DialogFragment {

    public static final String TAG = "decompress_done";

    private static final String ARG_OUTPUT_PATH = "arg_output_path";

    /** Widest the card gets on a tablet; phones use a percentage of the screen. */
    private static final int MAX_WIDTH_DP = 400;

    private DialogDecompressDoneBinding binding;
    private String outputPath;

    public static DecompressDoneDialogFragment newInstance(@NonNull String outputPath) {
        DecompressDoneDialogFragment fragment = new DecompressDoneDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_OUTPUT_PATH, outputPath);
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Bundle args = getArguments();
        outputPath = args == null ? null : args.getString(ARG_OUTPUT_PATH);

        binding = DialogDecompressDoneBinding.inflate(getLayoutInflater());
        binding.tvDonePath.setText(outputPath);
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
        if (context == null || outputPath == null) {
            return;
        }
        if (StorageHelper.openFolder(context, new File(outputPath))) {
            // The dialog would sit on top of the file manager after returning;
            // closing it keeps "back" from landing on a stale confirmation.
            dismiss();
            return;
        }
        Toast.makeText(context, R.string.decompress_open_folder_failed,
                Toast.LENGTH_LONG).show();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
