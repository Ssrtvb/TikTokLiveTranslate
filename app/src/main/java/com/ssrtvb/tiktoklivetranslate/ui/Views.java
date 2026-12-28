package com.ssrtvb.tiktoklivetranslate.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class Views {
    private Views() { }

    /** The activity behind a context, through its wrappers. */
    public static Activity activity(Context context) {
        if (context instanceof Activity) return (Activity) context;
        Set<Context> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (context instanceof ContextWrapper && visited.add(context)) {
            context = ((ContextWrapper) context).getBaseContext();
            if (context instanceof Activity) return (Activity) context;
        }
        return null;
    }
}
