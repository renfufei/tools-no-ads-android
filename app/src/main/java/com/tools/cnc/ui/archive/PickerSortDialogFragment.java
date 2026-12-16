package com.tools.cnc.ui.archive;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.tools.cnc.databinding.DialogPickerSortBinding;

/**
 * Sort field + direction chooser for the file picker.
 *
 * <p>Reports the choice through the Fragment Result API on the parent fragment
 * manager, keyed by {@link #RESULT_KEY}, carrying {@link #RESULT_FIELD}
 * ({@link #FIELD_NAME} / {@link #FIELD_MODIFIED}) and {@link #RESULT_ASCENDING}.
 * The picker itself owns the preference so the choice survives closing the
 * dialog and the screen. A dialog (not a popup menu) is used so the chosen row
 * is visibly ticked and the theme stays the app's own white card.</p>
 */
public class PickerSortDialogFragment extends DialogFragment {

    public static final String RESULT_KEY = "picker_sort_result";
    public static final String RESULT_FIELD = "field";
    public static final String RESULT_ASCENDING = "ascending";
    public static final String FIELD_NAME = "name";
    public static final String FIELD_MODIFIED = "modified";

    private static final String ARG_FIELD = "arg_field";
    private static final String ARG_ASCENDING = "arg_ascending";
    private static final int MAX_WIDTH_DP = 400;

    private DialogPickerSortBinding binding;

    public static PickerSortDialogFragment newInstance(@NonNull String field, boolean ascending) {
        PickerSortDialogFragment fragment = new PickerSortDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_FIELD, field);
        args.putBoolean(ARG_ASCENDING, ascending);
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        String field = FIELD_NAME;
        boolean ascending = true;
        if (getArguments() != null) {
            String saved = getArguments().getString(ARG_FIELD);
            if (saved != null) {
                field = saved;
            }
            ascending = getArguments().getBoolean(ARG_ASCENDING, true);
        }

        binding = DialogPickerSortBinding.inflate(getLayoutInflater());
        boolean byName = FIELD_NAME.equals(field);
        markSelected(binding.ivSortCheckNameAsc, binding.tvSortNameAsc, byName && ascending);
        markSelected(binding.ivSortCheckNameDesc, binding.tvSortNameDesc, byName && !ascending);
        markSelected(binding.ivSortCheckModifiedDesc, binding.tvSortModifiedDesc,
                !byName && !ascending);
        markSelected(binding.ivSortCheckModifiedAsc, binding.tvSortModifiedAsc,
                !byName && ascending);

        binding.rowSortNameAsc.setOnClickListener(v -> choose(FIELD_NAME, true));
        binding.rowSortNameDesc.setOnClickListener(v -> choose(FIELD_NAME, false));
        binding.rowSortModifiedDesc.setOnClickListener(v -> choose(FIELD_MODIFIED, false));
        binding.rowSortModifiedAsc.setOnClickListener(v -> choose(FIELD_MODIFIED, true));

        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(binding.getRoot());
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    private void markSelected(View check, TextView label, boolean on) {
        check.setVisibility(on ? View.VISIBLE : View.GONE);
        label.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void choose(String field, boolean ascending) {
        Bundle result = new Bundle();
        result.putString(RESULT_FIELD, field);
        result.putBoolean(RESULT_ASCENDING, ascending);
        if (getParentFragmentManager() != null) {
            getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
        }
        dismiss();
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

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
