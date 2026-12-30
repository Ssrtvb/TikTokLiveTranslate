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
import android.widget.LinearLayout;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.settings.SettingsSheet;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;

import java.util.function.Consumer;

/** Language, one-shot tone and draft comparison share a scrollable themed sheet. */
final class ComposerSheet extends SettingsSheet {
    private static final String[][] TONES = {
            {"自然口语", "Natural and conversational"}, {"礼貌正式", "Polite and formal"},
            {"幽默调侃", "Playfully humorous"}, {"可爱亲切", "Cute and friendly"},
            {"简短直接", "Short and direct"}
    };
    final Dialog dialog;
    private final Context context;

    ComposerSheet(Context context, boolean dark) {
        super(context, new Palette(dark), context.getResources().getConfiguration().getLocales().get(0));
        this.context = context;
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

    void tones(Consumer<String> onPick) {
        keepDraftKeyboard();
        LinearLayout content = sheetColumn();
        heading(content, LiveTranslation.label(context, "本次翻译语气", "Tone for this translation"));
        LinearLayout list = sheetColumn();
        for (String[] tone : TONES) {
            LinearLayout action = row(list);
            texts(action, LiveTranslation.label(context, tone[0], tone[1]), null);
            action.setOnClickListener(view -> {
                if (!dialog.isShowing()) return;
                closeSheet();
                onPick.accept(tone[1]);
            });
        }
        content.addView(capped(list));
        openSheet(content);
    }

    void comparison(String original, String translated, String back) {
        keepDraftKeyboard();
        LinearLayout list = sheetColumn();
        section(list, LiveTranslation.label(context, "原文", "Original"), original);
        section(list, LiveTranslation.label(context, "译文", "Translation"), translated);
        section(list, LiveTranslation.label(context, "回译", "Back translation"), back);
        openSheet(capped(list));
    }

    private void keepDraftKeyboard() {
        // TikTok closes its draft when the IME hides. These read-only sheets can
        // take window focus for Back while leaving the IME attached to the editor.
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
    }

    private void section(LinearLayout list, String name, String text) {
        LinearLayout item = row(list);
        item.setClickable(false);
        item.setFocusable(false);
        texts(item, name, text);
    }
}
