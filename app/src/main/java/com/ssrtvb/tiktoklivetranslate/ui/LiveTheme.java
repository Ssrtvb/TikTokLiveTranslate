package com.ssrtvb.tiktoklivetranslate.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewParent;
import android.widget.EditText;

/** Colors shared by the composer and inline feedback in a LIVE room. */
public final class LiveTheme {
    private static final LiveTheme LIGHT = new LiveTheme(false);
    private static final LiveTheme DARK = new LiveTheme(true);

    public final boolean dark;
    public final int background, primary, border;

    private LiveTheme(boolean dark) {
        this.dark = dark;
        background = dark ? 0xf52a2b30 : 0xfafafafb;
        primary = dark ? 0xfff2f3f5 : 0xff25272d;
        border = dark ? 0x29ffffff : 0x1a000000;
    }

    // TikTok's theme selector uses the night resource qualifier of the current screen.
    // White LIVE comment text appears in both themes.
    public static LiveTheme forHost(Context context) {
        int mode = context.getResources().getConfiguration().uiMode;
        return (mode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ? DARK : LIGHT;
    }

    public static LiveTheme forInput(EditText input, Context context) {
        View current = input;
        for (int depth = 0; current != null && depth <= 3; depth++) {
            Drawable background = current.getBackground();
            Integer color = null;
            if (background != null && background.getAlpha() == 255) {
                if (background instanceof ColorDrawable) color = ((ColorDrawable) background).getColor();
                else if (background instanceof GradientDrawable) {
                    ColorStateList solid = ((GradientDrawable) background).getColor();
                    if (solid != null) color = solid.getColorForState(current.getDrawableState(), solid.getDefaultColor());
                }
            }
            if (color != null && Color.alpha(color) == 255) return luminance(color) < .5 ? DARK : LIGHT;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (input != null && Color.alpha(input.getCurrentTextColor()) >= 192) {
            return luminance(input.getCurrentTextColor()) > .5 ? DARK : LIGHT;
        }
        return forHost(context);
    }

    private static double luminance(int color) {
        return .2126 * linear(Color.red(color)) + .7152 * linear(Color.green(color)) + .0722 * linear(Color.blue(color));
    }

    private static double linear(int value) {
        double channel = value / 255.0;
        return channel <= .04045 ? channel / 12.92 : Math.pow((channel + .055) / 1.055, 2.4);
    }
}
