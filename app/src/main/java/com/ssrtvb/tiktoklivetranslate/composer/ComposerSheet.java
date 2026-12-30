package com.ssrtvb.tiktoklivetranslate.composer;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import com.ssrtvb.tiktoklivetranslate.settings.SettingsSheet;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;

/** The language picker reuses the settings sheet. */
final class ComposerSheet extends SettingsSheet {
    final Dialog dialog;

    ComposerSheet(Context context, boolean dark) {
        super(context, new Palette(dark), context.getResources().getConfiguration().getLocales().get(0));
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.60f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    @Override public void openSheet(View content) {
        dialog.setContentView(panel(content, 0));
        if (!dialog.isShowing()) dialog.show();
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override public void closeSheet() { dialog.dismiss(); }
}
